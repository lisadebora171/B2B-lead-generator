package com.example.engine

import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder

object AdapterRegistry {
    fun get(sourceType: String): SourceAdapter = when (sourceType) {
        "WEBSITE", "CONTACT_PAGE", "ABOUT_PAGE" -> WebsiteAdapter
        "DIRECTORY" -> DirectoryAdapter
        "FACEBOOK_PAGE", "FACEBOOK_PAGE_CUSTOM", "FACEBOOK_PAGE_NUMERIC", "FACEBOOK_PROFILE" -> FacebookAdapter
        "LINKEDIN_COMPANY", "LINKEDIN_PROFILE" -> LinkedInAdapter
        "GOOGLE_MAPS", "GOOGLE_MAPS_SHORT" -> GoogleMapsAdapter
        else -> WebsiteAdapter
    }
}

object DirectoryAdapter : SourceAdapter {
    override val name: String = "directory_adapter"

    override fun extract(
        url: String,
        sourceType: String,
        timeoutSec: Int,
        retries: Int,
        respectRobots: Boolean
    ): ExtractionDraft {
        val draft = ExtractionDraft(
            sourceUrl = url,
            normalizedUrl = url,
            sourceType = sourceType,
            adapterUsed = name
        )

        val fetched = HttpFetcher.safeFetchHtml(url, timeoutSec = timeoutSec, retries = retries)
        draft.httpStatus = fetched.statusCode

        if (fetched.error.isNotEmpty() && fetched.html == null) {
            draft.extractionStatus = "FAILED"
            draft.statusMessage = fetched.error
            return draft
        }

        val restriction = HttpFetcher.detectRestriction(fetched.statusCode, fetched.html, fetched.finalUrl)
        if (restriction != null) {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage = "Directory blocked automated access: $restriction Try the business's official website URL."
            return draft
        }

        if (fetched.statusCode >= 400) {
            draft.extractionStatus = "FAILED"
            draft.statusMessage = "Directory returned HTTP ${fetched.statusCode}"
            return draft
        }

        val doc = Jsoup.parse(fetched.html.orEmpty(), fetched.finalUrl)
        val emails = linkedSetOf<String>()
        val phones = linkedSetOf<String>()
        WebsiteAdapter.extractDocumentSignals(doc, fetched.finalUrl, draft, emails, phones)
        draft.pagesInspected = 1

        if (emails.isNotEmpty()) {
            draft.allEmails = emails.sorted()
            draft.officialEmail = draft.allEmails.first()
            draft.emailStatus = "Extracted"
        }
        if (phones.isNotEmpty()) {
            draft.allPhones = phones.sorted()
            draft.publicPhone = draft.allPhones.first()
        }

        if (draft.businessName.isNotEmpty() || emails.isNotEmpty() || phones.isNotEmpty()) {
            draft.extractionStatus = if (draft.businessName.isNotEmpty() && (emails.isNotEmpty() || phones.isNotEmpty() || draft.fullAddress.isNotEmpty())) {
                "SUCCESS"
            } else {
                "PARTIAL"
            }
            draft.statusMessage = "Extracted public directory listing (${emails.size} email, ${phones.size} phone)."
        } else {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage = "Directory returned restricted/dynamic markup with no publicly accessible fields."
        }
        return draft
    }
}

/**
 * Dedicated Facebook adapter.
 * Distinguishes Business Page, Custom URL Page, Numeric ID Page, and Personal Profile.
 * Never bypasses login walls, CAPTCHA, or anti-bot protections.
 * Returns exact status RESTRICTED_OR_UNAVAILABLE when blocked.
 */
object FacebookAdapter : SourceAdapter {
    override val name: String = "facebook_adapter"
    private val FB_SUFFIX_RE = Regex("\\s*[|\\-]\\s*Facebook$", RegexOption.IGNORE_CASE)

    override fun extract(
        url: String,
        sourceType: String,
        timeoutSec: Int,
        retries: Int,
        respectRobots: Boolean
    ): ExtractionDraft {
        val draft = ExtractionDraft(
            sourceUrl = url,
            normalizedUrl = url,
            sourceType = sourceType,
            adapterUsed = name,
            facebookUrl = url
        )
        draft.recordProvenance("facebook_url", url, "url_input")

        if (sourceType == "FACEBOOK_PROFILE") {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage =
                "STATUS: RESTRICTED_OR_UNAVAILABLE — Facebook public profiles require authentication. Use the official business website URL."
            return draft
        }

        val fetched = HttpFetcher.safeFetchHtml(url, timeoutSec = minOf(timeoutSec, 12), retries = 0)
        draft.httpStatus = fetched.statusCode

        if (fetched.error.isNotEmpty() && fetched.html == null) {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage = "STATUS: RESTRICTED_OR_UNAVAILABLE (${fetched.error})."
            return draft
        }

        val restriction = HttpFetcher.detectRestriction(fetched.statusCode, fetched.html, fetched.finalUrl)
        if (restriction != null) {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage = "STATUS: RESTRICTED_OR_UNAVAILABLE — $restriction"
            return draft
        }

        val doc = Jsoup.parse(fetched.html.orEmpty(), fetched.finalUrl)
        val ogTitle = WebsiteAdapter.cleanText(doc.selectFirst("meta[property=og:title]")?.attr("content"), 140)
        val ogDesc = WebsiteAdapter.cleanText(doc.selectFirst("meta[property=og:description]")?.attr("content"), 500)

        if (ogTitle.isEmpty() || ogTitle.lowercase() in setOf("facebook", "log in or sign up to view", "log into facebook")) {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage =
                "STATUS: RESTRICTED_OR_UNAVAILABLE — Facebook returned a login gate. Authentication is never bypassed."
            return draft
        }

        draft.businessName = FB_SUFFIX_RE.replace(ogTitle, "").trim()
        draft.companyName = draft.businessName
        draft.recordProvenance("business_name", fetched.finalUrl, "meta_og")
        if (ogDesc.isNotEmpty()) {
            draft.businessDescription = ogDesc
            draft.recordProvenance("business_description", fetched.finalUrl, "meta_og")
        }

        val emails = linkedSetOf<String>()
        val phones = linkedSetOf<String>()
        WebsiteAdapter.extractDocumentSignals(doc, fetched.finalUrl, draft, emails, phones)
        if (emails.isNotEmpty()) {
            draft.allEmails = emails.sorted()
            draft.officialEmail = draft.allEmails.first()
            draft.emailStatus = "Extracted"
        }
        if (phones.isNotEmpty()) {
            draft.allPhones = phones.sorted()
            draft.publicPhone = draft.allPhones.first()
        }

        draft.pagesInspected = 1
        draft.extractionStatus = "PARTIAL"
        draft.statusMessage =
            "Collected openly available Facebook metadata ($sourceType). Full page contact fields require authorized access or official website URL."
        return draft
    }
}

/**
 * Dedicated LinkedIn adapter.
 * Never performs unauthorized automated scraping of personal LinkedIn profiles.
 */
object LinkedInAdapter : SourceAdapter {
    override val name: String = "linkedin_adapter"
    private val LI_SUFFIX_RE = Regex("\\s*[|\\-]\\s*LinkedIn$", RegexOption.IGNORE_CASE)

    override fun extract(
        url: String,
        sourceType: String,
        timeoutSec: Int,
        retries: Int,
        respectRobots: Boolean
    ): ExtractionDraft {
        val draft = ExtractionDraft(
            sourceUrl = url,
            normalizedUrl = url,
            sourceType = sourceType,
            adapterUsed = name,
            linkedinUrl = url
        )
        draft.recordProvenance("linkedin_url", url, "url_input")

        if (sourceType == "LINKEDIN_PROFILE") {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage =
                "Personal LinkedIn profile scraping is prohibited without authorized access or user-provided data exports. No personal details fabricated."
            return draft
        }

        val fetched = HttpFetcher.safeFetchHtml(url, timeoutSec = minOf(timeoutSec, 12), retries = 0)
        draft.httpStatus = fetched.statusCode

        val restriction = HttpFetcher.detectRestriction(fetched.statusCode, fetched.html, fetched.finalUrl)
        if (fetched.html == null || restriction != null || fetched.statusCode in setOf(999, 401, 403, 429)) {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage =
                "LinkedIn requires authentication (HTTP ${fetched.statusCode}). Platform restrictions are respected. Paste the company's official website URL instead."
            return draft
        }

        val doc = Jsoup.parse(fetched.html, fetched.finalUrl)
        val ogTitle = WebsiteAdapter.cleanText(doc.selectFirst("meta[property=og:title]")?.attr("content"), 140)
        if (ogTitle.isEmpty() || listOf("sign in", "sign up", "linkedin login", "security verification").any { it in ogTitle.lowercase() }) {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage =
                "LinkedIn returned an authentication wall. Restrictions are not bypassed. Use the company's official website URL."
            return draft
        }

        draft.businessName = LI_SUFFIX_RE.replace(ogTitle, "").trim()
        draft.companyName = draft.businessName
        draft.recordProvenance("business_name", fetched.finalUrl, "meta_og")
        val ogDesc = WebsiteAdapter.cleanText(doc.selectFirst("meta[property=og:description]")?.attr("content"), 500)
        if (ogDesc.isNotEmpty()) {
            draft.businessDescription = ogDesc
            draft.recordProvenance("business_description", fetched.finalUrl, "meta_og")
        }

        draft.pagesInspected = 1
        draft.extractionStatus = "PARTIAL"
        draft.statusMessage = "Extracted openly returned public LinkedIn company metadata only."
        return draft
    }
}

/**
 * Dedicated Google Maps adapter.
 * Safely resolves shortened links (maps.app.goo.gl, g.page, goo.gl/maps) with SSRF checks,
 * extracts place name, @lat,lng coordinates, and publicly available OpenGraph metadata.
 */
object GoogleMapsAdapter : SourceAdapter {
    override val name: String = "google_maps_adapter"
    private val COORD_RE = Regex("@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)")
    private val PLACE_RE = Regex("/maps/place/([^/@?]+)")
    private val LAT_LNG_ONLY_RE = Regex("^-?\\d+\\.\\d+,\\s*-?\\d+\\.\\d+$")
    private val RATING_CAT_RE = Regex("★+\\s*·\\s*([^·]+)")

    override fun extract(
        url: String,
        sourceType: String,
        timeoutSec: Int,
        retries: Int,
        respectRobots: Boolean
    ): ExtractionDraft {
        val draft = ExtractionDraft(
            sourceUrl = url,
            normalizedUrl = url,
            sourceType = sourceType,
            adapterUsed = name,
            googleMapsUrl = url
        )
        draft.recordProvenance("google_maps_url", url, "url_input")

        val fetched = HttpFetcher.safeFetchHtml(url, timeoutSec = minOf(timeoutSec, 12), retries = 0)
        draft.httpStatus = fetched.statusCode
        val targetUrl = fetched.finalUrl.ifBlank { url }
        draft.googleMapsUrl = targetUrl

        // Parse embedded place name from resolved URL
        val placeMatch = PLACE_RE.find(targetUrl)
        if (placeMatch != null) {
            val decoded = runCatching { URLDecoder.decode(placeMatch.groupValues[1], "UTF-8") }
                .getOrDefault(placeMatch.groupValues[1])
                .replace('+', ' ')
                .trim()
            if (decoded.isNotEmpty() && decoded.lowercase() != "data") {
                draft.businessName = WebsiteAdapter.cleanText(decoded, 160)
                draft.companyName = draft.businessName
                draft.recordProvenance("business_name", targetUrl, "maps_url_parse")
            }
        } else {
            val query = runCatching { URI(targetUrl).rawQuery.orEmpty() }.getOrDefault("")
            val qVal = query.split('&')
                .firstOrNull { it.startsWith("q=") || it.startsWith("query=") }
                ?.substringAfter('=')
                ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                ?.trim()
                .orEmpty()
            if (qVal.isNotEmpty() && !LAT_LNG_ONLY_RE.matches(qVal)) {
                draft.businessName = WebsiteAdapter.cleanText(qVal, 160)
                draft.companyName = draft.businessName
                draft.recordProvenance("business_name", targetUrl, "maps_url_query")
            }
        }

        // Parse @lat,lng coordinates
        COORD_RE.find(targetUrl)?.let { m ->
            draft.latitude = m.groupValues[1].toDoubleOrNull()
            draft.longitude = m.groupValues[2].toDoubleOrNull()
            if (draft.latitude != null && draft.longitude != null) {
                draft.recordProvenance("coordinates", targetUrl, "maps_url_parse")
            }
        }

        // Parse open OpenGraph tags if Google returned them
        if (fetched.html != null && fetched.statusCode == 200 &&
            HttpFetcher.detectRestriction(fetched.statusCode, fetched.html, targetUrl) == null
        ) {
            val doc = Jsoup.parse(fetched.html, targetUrl)
            val ogTitle = WebsiteAdapter.cleanText(doc.selectFirst("meta[property=og:title]")?.attr("content"), 160)
            if (ogTitle.isNotEmpty() && draft.businessName.isEmpty() &&
                ogTitle.lowercase() !in setOf("google maps", "before you continue to google maps")
            ) {
                val parts = ogTitle.split('·')
                draft.businessName = parts.first().trim()
                draft.companyName = draft.businessName
                draft.recordProvenance("business_name", targetUrl, "meta_og")
                if (parts.size > 1 && draft.fullAddress.isEmpty()) {
                    draft.fullAddress = parts[1].trim()
                    draft.recordProvenance("full_address", targetUrl, "meta_og")
                }
            }
            val ogDesc = WebsiteAdapter.cleanText(doc.selectFirst("meta[property=og:description]")?.attr("content"), 400)
            if (ogDesc.isNotEmpty() && "google maps" !in ogDesc.lowercase()) {
                draft.businessDescription = ogDesc
                RATING_CAT_RE.find(ogDesc)?.let { rc ->
                    draft.businessCategory = rc.groupValues[1].trim()
                }
            }
            draft.pagesInspected = 1
        }

        if (draft.businessName.isNotEmpty() || (draft.latitude != null && draft.longitude != null)) {
            draft.extractionStatus = "PARTIAL"
            draft.statusMessage =
                "Parsed Google Maps URL/metadata. Full phone/email details require authorized Places access or the official business website URL."
        } else {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage =
                "Google Maps listing requires authorized access for full extraction. Paste the business's official website URL instead."
        }
        return draft
    }
}
