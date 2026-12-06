package com.example.engine

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI
import java.net.URLDecoder

/**
 * High-recall, high-accuracy public business website extraction adapter
 * powered by OkHttp + Jsoup.
 *
 * Upgraded extraction signals:
 * 1. JSON-LD structured data (Organization, LocalBusiness, PostalAddress, ContactPoint, Person, founder)
 * 2. Schema.org Microdata (itemprop attributes)
 * 3. Cloudflare email XOR de-obfuscation (data-cfemail & /cdn-cgi/l/email-protection#)
 * 4. Conservative obfuscated email decoding ([at]/[dot])
 * 5. Multi-page same-origin crawl up to 5 key pages (Contact, About, Team, Legal/Imprint, Locations)
 * 6. Labeled phone extraction (excluding Fax numbers) + tel: links
 * 7. OpenGraph, Twitter Card, Meta tags, <address>, embedded Google Maps iframe
 * 8. Public executive decision-maker extraction from structured team cards / JSON-LD Person
 *
 * Strict rule: NEVER guess or invent missing data.
 */
object WebsiteAdapter : SourceAdapter {
    override val name: String = "website_adapter"

    private const val MAX_SUBPAGES = 5

    private val EMAIL_RE = Regex("\\b[a-zA-Z0-9._%+\\-]{1,64}@[a-zA-Z0-9.\\-]{1,253}\\.[a-zA-Z]{2,24}\\b")
    private val OBFUSCATED_EMAIL_RE = Regex(
        "\\b([a-zA-Z0-9._%+\\-]{1,50})\\s*(?:\\[at\\]|\\(at\\)|\\{at\\})\\s*([a-zA-Z0-9.\\-]{1,100})\\s*(?:\\[dot\\]|\\(dot\\)|\\{dot\\})\\s*([a-zA-Z]{2,14})\\b",
        RegexOption.IGNORE_CASE
    )
    private val LABELED_PHONE_RE = Regex(
        "(?:phone|tel|telephone|call|mobile|office|whatsapp|hotline|support)\\s*[:\\-]?\\s*(\\+?[\\d][\\d\\s().\\-]{6,20}\\d)",
        RegexOption.IGNORE_CASE
    )
    private val PHONE_RE = Regex(
        "(?:(?:\\+|00)[1-9]\\d{0,3}[\\s.\\-()]*)?(?:\\(?\\d{2,4}\\)?[\\s.\\-]*)\\d{3,4}[\\s.\\-]*\\d{3,4}(?:[\\s.\\-]*\\d{1,3})?"
    )
    private val DATE_LIKE_RE = Regex("^(19|20)\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])$")
    private val TITLE_SPLIT_RE = Regex("\\s*[|•—–]\\s*|\\s+-\\s+|\\s*:\\s+")
    private val WHITESPACE_RE = Regex("\\s+")
    private val EXEC_TITLE_RE = Regex(
        "\\b(Chief Executive Officer|CEO|Co-?Founder|Founder|Managing Director|Managing Partner|President|CTO|CFO|COO|CMO|CIO|Vice President|VP of [A-Za-z &]+|Director of [A-Za-z &]+|Head of [A-Za-z &]+|Owner|Principal|Partner)\\b",
        RegexOption.IGNORE_CASE
    )
    private val PERSON_NAME_RE = Regex("^[A-Z][a-z'\\-]{1,20}(?:\\s+[A-Z]\\.?)?\\s+[A-Z][a-z'\\-]{1,24}$")

    private val IGNORED_EMAIL_DOMAINS = setOf(
        "example.com", "example.org", "example.net", "domain.com", "yourdomain.com",
        "email.com", "sentry.io", "sentry-next.wixpress.com", "wixpress.com",
        "w3.org", "schema.org", "googleapis.com", "googleusercontent.com",
        "apple.com", "placeholder.com", "test.com", "mysite.com", "company.com",
        "wordpress.org", "cloudflare.com"
    )

    private val IGNORED_EMAIL_EXTS = listOf(
        ".png", ".jpg", ".jpeg", ".gif", ".svg", ".webp", ".ico", ".css", ".js",
        ".woff", ".woff2", ".ttf", ".pdf", ".mp4", ".webm"
    )

    private val IGNORED_LOCAL_PARTS = setOf(
        "noreply", "no-reply", "donotreply", "do-not-reply", "mailer-daemon", "postmaster", "bounce"
    )

    private val GENERIC_PREFIXES = listOf(
        "info@", "contact@", "hello@", "support@", "sales@", "office@", "admin@",
        "help@", "enquiries@", "inquiries@", "general@", "team@", "mail@", "service@", "hi@", "business@"
    )

    private val SUBPAGE_BUCKETS = listOf(
        "contact" to listOf("contact", "contact-us", "contactus", "get-in-touch", "reach-us", "connect"),
        "about" to listOf("about", "about-us", "aboutus", "company", "who-we-are", "company-profile", "our-story"),
        "team" to listOf("team", "our-team", "leadership", "management", "executives", "founders", "people"),
        "imprint" to listOf("imprint", "impressum", "legal", "corporate", "locations", "offices"),
        "services" to listOf("services", "solutions", "what-we-do", "products")
    )

    private val INDUSTRY_KEYWORDS = linkedMapOf(
        "Software & Technology" to listOf("software", "saas", "cloud", "technology", "artificial intelligence", "cybersecurity", "app development", "it services", "web development", "platform"),
        "Marketing & Advertising" to listOf("marketing", "seo", "digital agency", "branding", "advertising", "social media", "lead generation", "creative agency"),
        "Finance & Accounting" to listOf("accounting", "financial", "fintech", "banking", "tax", "investment", "wealth", "insurance", "bookkeeping", "audit"),
        "Healthcare & Medical" to listOf("healthcare", "medical", "clinic", "hospital", "dental", "pharma", "biotech", "wellness", "therapy", "doctor"),
        "Legal Services" to listOf("law firm", "attorney", "legal", "lawyer", "litigation", "counsel", "solicitor"),
        "Real Estate & Construction" to listOf("real estate", "property", "construction", "architecture", "contractor", "housing", "realtor", "brokerage"),
        "Manufacturing & Industrial" to listOf("manufacturing", "industrial", "factory", "engineering", "machinery", "automation", "fabrication"),
        "E-Commerce & Retail" to listOf("ecommerce", "e-commerce", "retail", "online store", "wholesale", "merchandise"),
        "Logistics & Supply Chain" to listOf("logistics", "freight", "shipping", "supply chain", "warehousing", "transport", "courier"),
        "Education & Training" to listOf("education", "university", "academy", "training", "school", "e-learning", "courses", "edtech"),
        "Hospitality & Food" to listOf("restaurant", "hotel", "hospitality", "catering", "coffee", "bakery", "travel", "resort"),
        "Consulting" to listOf("consulting", "consultancy", "advisory", "strategy", "management consulting"),
        "Energy & Utilities" to listOf("solar", "renewable", "energy", "power", "utilities", "oil and gas"),
        "HR & Recruiting" to listOf("recruiting", "staffing", "human resources", "talent acquisition", "headhunting")
    )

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

        if (respectRobots && HttpFetcher.isDisallowedByRobots(url, timeoutSec)) {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage = "Site robots.txt disallows automated crawling (Disallow: /). Respected policy."
            return draft
        }

        val fetched = HttpFetcher.safeFetchHtml(url, timeoutSec = timeoutSec, retries = retries)
        draft.httpStatus = fetched.statusCode
        if (fetched.finalUrl.isNotBlank()) {
            runCatching {
                val u = URI(fetched.finalUrl)
                draft.website = "${u.scheme}://${u.host}"
            }
        }

        if (fetched.error.isNotEmpty() && fetched.html == null) {
            draft.extractionStatus = "FAILED"
            draft.statusMessage = fetched.error
            return draft
        }

        val restriction = HttpFetcher.detectRestriction(fetched.statusCode, fetched.html, fetched.finalUrl)
        if (restriction != null) {
            draft.extractionStatus = "RESTRICTED_OR_UNAVAILABLE"
            draft.statusMessage = restriction
            return draft
        }

        if (fetched.statusCode >= 400) {
            draft.extractionStatus = "FAILED"
            draft.statusMessage = "Remote server returned HTTP ${fetched.statusCode}"
            return draft
        }

        val visited = linkedSetOf(
            fetched.finalUrl.trimEnd('/').lowercase(),
            url.trimEnd('/').lowercase()
        )
        val emails = linkedSetOf<String>()
        val phones = linkedSetOf<String>()

        val doc = Jsoup.parse(fetched.html.orEmpty(), fetched.finalUrl)
        val subpages = discoverSubpages(doc, fetched.finalUrl, visited)
        extractDocumentSignals(doc, fetched.finalUrl, draft, emails, phones, isTeamPage = isTeamLikeUrl(fetched.finalUrl))
        draft.pagesInspected = 1

        // Crawl up to MAX_SUBPAGES high-value same-origin public pages (contact/about/team/imprint/services)
        for (subUrl in subpages) {
            val key = subUrl.trimEnd('/').lowercase()
            if (!visited.add(key)) continue
            val subFetched = HttpFetcher.safeFetchHtml(
                subUrl,
                timeoutSec = minOf(timeoutSec, 10),
                retries = 0
            )
            if (subFetched.html != null && subFetched.statusCode == 200 &&
                HttpFetcher.detectRestriction(subFetched.statusCode, subFetched.html, subFetched.finalUrl) == null
            ) {
                val subDoc = Jsoup.parse(subFetched.html, subFetched.finalUrl)
                extractDocumentSignals(
                    subDoc,
                    subFetched.finalUrl,
                    draft,
                    emails,
                    phones,
                    isTeamPage = isTeamLikeUrl(subFetched.finalUrl)
                )
                draft.pagesInspected++
            }
        }

        // Prioritize same-domain business emails over third-party/generic emails
        val siteHost = runCatching {
            UrlClassifier.extractRootDomain(URI(draft.website.ifEmpty { url }).host.orEmpty())
        }.getOrDefault("")

        val sortedEmails = emails.sortedWith(
            compareBy<String>(
                { if (siteHost.isNotEmpty() && (it.endsWith("@$siteHost") || it.substringAfter('@').endsWith(".$siteHost"))) 0 else 1 },
                { if (GENERIC_PREFIXES.any { p -> it.startsWith(p) }) 1 else 0 },
                { it }
            )
        )
        draft.allEmails = sortedEmails
        if (sortedEmails.isNotEmpty()) {
            val general = sortedEmails.firstOrNull { e -> GENERIC_PREFIXES.any { e.startsWith(it) } }.orEmpty()
            val official = sortedEmails.firstOrNull { siteHost.isNotEmpty() && it.endsWith("@$siteHost") } ?: sortedEmails.first()
            draft.officialEmail = official
            draft.generalEmail = general.ifEmpty { sortedEmails.getOrNull(1).orEmpty() }
            draft.emailStatus = "Extracted"
            draft.recordProvenance("official_email", fetched.finalUrl, "html_extract")
        }

        val sortedPhones = phones.sortedWith(
            compareBy<String>({ if (it.startsWith("+")) 0 else 1 }, { it.length })
        )
        draft.allPhones = sortedPhones
        if (sortedPhones.isNotEmpty()) {
            draft.publicPhone = sortedPhones.first()
            draft.internationalPhone = sortedPhones.firstOrNull { it.startsWith("+") }.orEmpty()
            draft.recordProvenance("public_phone", fetched.finalUrl, "html_extract")
        }

        if (draft.contactPageUrl.isEmpty() && sourceType == "CONTACT_PAGE") {
            draft.contactPageUrl = fetched.finalUrl
        }

        val hasContact = sortedEmails.isNotEmpty() || sortedPhones.isNotEmpty() || draft.fullAddress.isNotEmpty()
        if (draft.businessName.isNotEmpty() && hasContact) {
            draft.extractionStatus = "SUCCESS"
            draft.statusMessage =
                "Inspected ${draft.pagesInspected} public page(s). Found ${sortedEmails.size} email(s), ${sortedPhones.size} phone(s)."
        } else if (draft.businessName.isNotEmpty() || hasContact || draft.facebookUrl.isNotEmpty() || draft.linkedinUrl.isNotEmpty()) {
            draft.extractionStatus = "PARTIAL"
            draft.statusMessage =
                "Inspected ${draft.pagesInspected} page(s). Extracted partial public fields (${sortedEmails.size} email, ${sortedPhones.size} phone)."
        } else {
            draft.extractionStatus = "PARTIAL"
            draft.statusMessage = "Page loaded (HTTP ${fetched.statusCode}), but no structured public business details were detected."
        }

        return draft
    }

    private fun isTeamLikeUrl(url: String): Boolean {
        val low = url.lowercase()
        return listOf("/team", "/our-team", "/leadership", "/about", "/management", "/founders", "/people").any { it in low }
    }

    /** Decode Cloudflare email protection hex string: first byte is XOR key. */
    fun decodeCloudflareEmail(hex: String): String {
        val clean = hex.trim()
        if (clean.length < 4 || clean.length % 2 != 0) return ""
        return runCatching {
            val key = clean.substring(0, 2).toInt(16)
            val sb = StringBuilder()
            var i = 2
            while (i < clean.length) {
                val b = clean.substring(i, i + 2).toInt(16) xor key
                sb.append(b.toChar())
                i += 2
            }
            sb.toString().trim().lowercase()
        }.getOrDefault("")
    }

    fun cleanText(raw: String?, maxLen: Int = 500): String {
        if (raw.isNullOrBlank()) return ""
        return WHITESPACE_RE.replace(raw, " ").trim().take(maxLen)
    }

    fun isValidExtractedEmail(raw: String): Boolean {
        val e = raw.trim().lowercase().trimEnd('.', ',', ';', ':', ')')
        if (e.length < 6 || e.length > 120 || !e.contains('@')) return false
        if (IGNORED_EMAIL_EXTS.any { e.endsWith(it) }) return false
        val local = e.substringBefore('@')
        val domain = e.substringAfter('@')
        if (local.isEmpty() || domain.isEmpty() || !domain.contains('.')) return false
        if (domain in IGNORED_EMAIL_DOMAINS || local in IGNORED_LOCAL_PARTS) return false
        if (local.startsWith('.') || local.endsWith('.') || ".." in e) return false
        return EMAIL_RE.matches(e)
    }

    fun cleanPhone(raw: String?): String {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return ""
        var hasPlus = s.startsWith("+") || s.startsWith("00")
        var digits = s.filter { it.isDigit() }
        if (s.startsWith("00") && digits.length > 8) {
            digits = digits.drop(2)
            hasPlus = true
        }
        if (digits.length < 7 || digits.length > 15) return ""
        if (DATE_LIKE_RE.matches(digits)) return ""
        if (digits.toSet().size <= 2) return ""
        return if (hasPlus) "+$digits" else WHITESPACE_RE.replace(s, " ").trim()
    }

    private fun discoverSubpages(doc: Document, baseUrl: String, visited: Set<String>): List<String> {
        val baseRoot = runCatching { UrlClassifier.extractRootDomain(URI(baseUrl).host.orEmpty()) }.getOrDefault("")
        val prioritized = linkedMapOf<String, String>()

        for (a in doc.select("a[href]")) {
            val href = a.attr("href").trim()
            if (href.isEmpty() || href.startsWith("#") || href.startsWith("mailto:") ||
                href.startsWith("tel:") || href.startsWith("javascript:")
            ) continue

            val absUrl = a.absUrl("href").substringBefore('#').trimEnd('/')
            if (absUrl.isEmpty()) continue
            val uri = runCatching { URI(absUrl) }.getOrNull() ?: continue
            if (uri.scheme != "http" && uri.scheme != "https") continue
            val hostRoot = UrlClassifier.extractRootDomain(uri.host.orEmpty())
            if (hostRoot != baseRoot) continue
            if (absUrl.lowercase() in visited) continue

            val path = (uri.path ?: "").lowercase().trim('/')
            if (path.isEmpty() || path.length > 85) continue
            if (listOf(".pdf", ".jpg", ".jpeg", ".png", ".zip", ".xml", ".svg", ".webp").any { path.endsWith(it) }) continue

            val text = cleanText(a.text(), 40).lowercase()
            for ((bucket, hints) in SUBPAGE_BUCKETS) {
                if (prioritized.containsKey(bucket)) continue
                val pathMatch = hints.any { h -> path == h || path.endsWith("/$h") || path.startsWith("$h/") }
                val textMatch = hints.any { h -> text == h.replace('-', ' ') }
                if (pathMatch || textMatch) {
                    prioritized[bucket] = absUrl
                    break
                }
            }
            if (prioritized.size >= MAX_SUBPAGES) break
        }

        return SUBPAGE_BUCKETS.mapNotNull { prioritized[it.first] }.take(MAX_SUBPAGES)
    }

    fun extractDocumentSignals(
        doc: Document,
        pageUrl: String,
        draft: ExtractionDraft,
        emails: MutableSet<String>,
        phones: MutableSet<String>,
        isTeamPage: Boolean = false
    ) {
        // 1. JSON-LD Structured Data (highest accuracy)
        for (script in doc.select("script[type*=ld+json]")) {
            val raw = script.data().trim()
            if (raw.isEmpty()) continue
            val objects = mutableListOf<JSONObject>()
            runCatching {
                when {
                    raw.startsWith("{") -> flattenJsonLd(JSONObject(raw), objects)
                    raw.startsWith("[") -> flattenJsonLdArray(JSONArray(raw), objects)
                }
            }
            for (node in objects) parseJsonLdNode(node, pageUrl, draft, emails, phones)
        }

        // 2. Schema.org Microdata (itemprop)
        extractMicrodata(doc, pageUrl, draft, emails, phones)

        // 3. Cloudflare Email Protection De-obfuscation
        for (el in doc.select("[data-cfemail]")) {
            val decoded = decodeCloudflareEmail(el.attr("data-cfemail"))
            if (isValidExtractedEmail(decoded)) emails.add(decoded)
        }
        for (a in doc.select("a[href*=/cdn-cgi/l/email-protection#]")) {
            val hex = a.attr("href").substringAfter('#').substringBefore('?')
            val decoded = decodeCloudflareEmail(hex)
            if (isValidExtractedEmail(decoded)) emails.add(decoded)
        }

        // 4. OpenGraph / Meta / Title fallbacks
        if (draft.businessName.isEmpty()) {
            val ogSite = doc.selectFirst("meta[property=og:site_name]")?.attr("content")
            if (!ogSite.isNullOrBlank()) {
                draft.businessName = cleanText(ogSite, 140)
                draft.companyName = draft.businessName
                draft.recordProvenance("business_name", pageUrl, "meta_og")
            }
        }
        if (draft.businessName.isEmpty()) {
            val rawTitle = cleanText(doc.title(), 160)
            if (rawTitle.isNotEmpty()) {
                val short = TITLE_SPLIT_RE.split(rawTitle).firstOrNull()?.trim().orEmpty()
                if (short.length in 2..100) {
                    draft.businessName = short
                    draft.companyName = short
                    draft.recordProvenance("business_name", pageUrl, "html_title")
                }
            }
        }
        if (draft.businessDescription.isEmpty()) {
            val desc = doc.selectFirst("meta[name=description]")?.attr("content")
                ?: doc.selectFirst("meta[property=og:description]")?.attr("content")
                ?: doc.selectFirst("meta[name=twitter:description]")?.attr("content")
            if (!desc.isNullOrBlank()) {
                draft.businessDescription = cleanText(desc, 600)
                draft.companyOverview = draft.businessDescription
                draft.recordProvenance("business_description", pageUrl, "meta_description")
            }
        }

        // 5. Anchors: mailto, tel, social profiles, contact page URL
        for (a in doc.select("a[href]")) {
            val href = a.attr("href").trim()
            val low = href.lowercase()
            when {
                low.startsWith("mailto:") -> {
                    val decoded = runCatching {
                        URLDecoder.decode(href.removePrefix("mailto:").substringBefore('?'), "UTF-8")
                    }.getOrDefault(href.removePrefix("mailto:").substringBefore('?'))
                    decoded.split(',', ';').forEach { part ->
                        val e = part.trim().lowercase()
                        if (isValidExtractedEmail(e)) emails.add(e)
                    }
                }
                low.startsWith("tel:") -> {
                    val p = cleanPhone(href.removePrefix("tel:").substringBefore('?'))
                    if (p.isNotEmpty()) phones.add(p)
                }
                low.startsWith("http") -> {
                    parseSocialLink(href, draft, pageUrl)
                    if (draft.contactPageUrl.isEmpty() && ("/contact" in low || "/get-in-touch" in low)) {
                        draft.contactPageUrl = a.absUrl("href").substringBefore('#')
                    }
                }
                draft.contactPageUrl.isEmpty() && "contact" in low -> {
                    val full = a.absUrl("href").substringBefore('#')
                    if (full.startsWith("http")) draft.contactPageUrl = full
                }
            }
        }

        // 6. Embedded Google Maps iframe detection
        if (draft.googleMapsUrl.isEmpty()) {
            val mapIframe = doc.selectFirst("iframe[src*=google.com/maps], iframe[src*=maps.google]")
            val src = mapIframe?.attr("src")?.trim().orEmpty()
            if (src.startsWith("http")) {
                draft.googleMapsUrl = src
                draft.recordProvenance("google_maps_url", pageUrl, "iframe_embed")
            }
        }

        // 7. Contact form URL detection
        if (draft.contactFormUrl.isEmpty()) {
            for (form in doc.select("form")) {
                val inputs = form.select("input, textarea")
                val sig = inputs.joinToString(" ") { "${it.attr("name")} ${it.attr("type")} ${it.attr("placeholder")}" }.lowercase()
                if ("email" in sig && ("message" in sig || form.select("textarea").isNotEmpty() || "contact" in pageUrl.lowercase())) {
                    val action = form.absUrl("action").trim()
                    draft.contactFormUrl = action.ifEmpty { pageUrl }
                    draft.recordProvenance("contact_form_url", pageUrl, "html_form")
                    break
                }
            }
        }

        // 8. <address> tag fallback
        if (draft.fullAddress.isEmpty()) {
            for (addrEl in doc.select("address")) {
                val txt = cleanText(addrEl.text(), 240)
                if (txt.length in 10..220 && txt.any { it.isDigit() }) {
                    draft.fullAddress = txt
                    draft.recordProvenance("full_address", pageUrl, "html_address")
                    break
                }
            }
        }

        // 9. Public decision-maker scan on Team / Leadership / About pages (conservative!)
        if (isTeamPage && draft.firstName.isEmpty()) {
            extractTeamCardDecisionMaker(doc, pageUrl, draft)
        }

        // 10. Clean visible text scan for emails, obfuscated emails, and labeled phones
        val clone = doc.clone()
        clone.select("script, style, noscript, svg, template").remove()
        val visibleText = clone.body()?.text().orEmpty()

        for (m in EMAIL_RE.findAll(visibleText)) {
            val e = m.value.lowercase()
            if (isValidExtractedEmail(e)) emails.add(e)
        }
        for (m in OBFUSCATED_EMAIL_RE.findAll(visibleText)) {
            val candidate = "${m.groupValues[1]}@${m.groupValues[2]}.${m.groupValues[3]}".lowercase()
            if (isValidExtractedEmail(candidate)) emails.add(candidate)
        }

        // High-precision labeled phones first (avoids fax/order IDs)
        for (m in LABELED_PHONE_RE.findAll(visibleText.take(60_000))) {
            val p = cleanPhone(m.groupValues[1])
            if (p.isNotEmpty() && p.count { it.isDigit() } >= 8) {
                phones.add(p)
                if (phones.size >= 5) break
            }
        }
        // Fallback general formatted phone regex if still none
        if (phones.isEmpty()) {
            for (m in PHONE_RE.findAll(visibleText.take(40_000))) {
                val raw = m.value
                if (raw.any { it in "+(- " }) {
                    val p = cleanPhone(raw)
                    if (p.isNotEmpty() && p.count { it.isDigit() } in 10..15) {
                        phones.add(p)
                        if (phones.size >= 3) break
                    }
                }
            }
        }

        // 11. Infer industry from public business text if not explicitly provided
        if (draft.industry.isEmpty()) {
            val sample = "${draft.businessName} ${draft.businessDescription} ${draft.businessCategory}".lowercase()
            var best = ""
            var bestHits = 0
            for ((ind, kws) in INDUSTRY_KEYWORDS) {
                val hits = kws.count { it in sample }
                if (hits > bestHits) {
                    bestHits = hits
                    best = ind
                }
            }
            if (bestHits >= 1) {
                draft.industry = best
                draft.recordProvenance("industry", pageUrl, "keyword_classification")
            }
        }
    }

    private fun extractMicrodata(
        doc: Document,
        pageUrl: String,
        draft: ExtractionDraft,
        emails: MutableSet<String>,
        phones: MutableSet<String>
    ) {
        for (el in doc.select("[itemprop=email]")) {
            val v = (el.attr("content").ifBlank { el.attr("href").removePrefix("mailto:") }.ifBlank { el.text() }).trim().lowercase()
            if (isValidExtractedEmail(v)) emails.add(v)
        }
        for (el in doc.select("[itemprop=telephone]")) {
            val v = cleanPhone(el.attr("content").ifBlank { el.text() })
            if (v.isNotEmpty()) phones.add(v)
        }
        if (draft.fullAddress.isEmpty()) {
            val street = cleanText(doc.selectFirst("[itemprop=streetAddress]")?.text(), 150)
            val city = cleanText(doc.selectFirst("[itemprop=addressLocality]")?.text(), 80)
            val state = cleanText(doc.selectFirst("[itemprop=addressRegion]")?.text(), 80)
            val postal = cleanText(doc.selectFirst("[itemprop=postalCode]")?.text(), 30)
            val country = cleanText(doc.selectFirst("[itemprop=addressCountry]")?.let { it.attr("content").ifBlank { it.text() } }, 80)
            if (city.isNotEmpty() && draft.city.isEmpty()) draft.city = city
            if (state.isNotEmpty() && draft.state.isEmpty()) draft.state = state
            if (postal.isNotEmpty() && draft.postalCode.isEmpty()) draft.postalCode = postal
            if (country.isNotEmpty() && draft.country.isEmpty()) draft.country = country
            val parts = listOf(street, city, state, postal, country).filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                draft.fullAddress = parts.joinToString(", ")
                draft.headquarters = listOf(city, state, country).filter { it.isNotEmpty() }.joinToString(", ")
                draft.recordProvenance("full_address", pageUrl, "microdata")
            }
        }
    }

    private fun extractTeamCardDecisionMaker(doc: Document, pageUrl: String, draft: ExtractionDraft) {
        for (heading in doc.select("h2, h3, h4, h5")) {
            val nameCandidate = cleanText(heading.text(), 60)
            if (!PERSON_NAME_RE.matches(nameCandidate)) continue
            val siblingText = cleanText(heading.nextElementSibling()?.text(), 100)
            val titleMatch = EXEC_TITLE_RE.find(siblingText) ?: continue
            val parts = nameCandidate.split(' ')
            if (parts.size >= 2) {
                draft.firstName = parts.first()
                draft.lastName = parts.drop(1).joinToString(" ")
                draft.jobTitle = titleMatch.value.trim()
                draft.professionalPosition = draft.jobTitle
                draft.companyAssociation = draft.businessName
                draft.recordProvenance("decision_maker", pageUrl, "team_page_card")
                return
            }
        }
    }

    private fun flattenJsonLd(obj: JSONObject, out: MutableList<JSONObject>) {
        val graph = obj.optJSONArray("@graph")
        if (graph != null) flattenJsonLdArray(graph, out)
        out.add(obj)
    }

    private fun flattenJsonLdArray(arr: JSONArray, out: MutableList<JSONObject>) {
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            when (item) {
                is JSONObject -> flattenJsonLd(item, out)
                is JSONArray -> flattenJsonLdArray(item, out)
            }
        }
    }

    private fun jsonLdTypes(node: JSONObject): Set<String> {
        val raw = node.opt("@type") ?: return emptySet()
        return when (raw) {
            is String -> setOf(raw.lowercase())
            is JSONArray -> (0 until raw.length()).mapNotNull { raw.optString(it).lowercase().ifEmpty { null } }.toSet()
            else -> emptySet()
        }
    }

    private fun parseJsonLdNode(
        node: JSONObject,
        pageUrl: String,
        draft: ExtractionDraft,
        emails: MutableSet<String>,
        phones: MutableSet<String>
    ) {
        val types = jsonLdTypes(node)
        val isOrg = types.any { t ->
            t in setOf(
                "organization", "corporation", "localbusiness", "store", "professionalservice",
                "medicalbusiness", "financialservice", "legalservice", "restaurant", "hotel",
                "educationalorganization", "ngo", "governmentorganization", "realestateagent",
                "accountingservice", "dentist", "physician", "automotivebusiness", "homeservice"
            ) || t.endsWith("business") || t.endsWith("organization")
        }

        if (isOrg) {
            val name = cleanText(node.optString("legalName").ifBlank { node.optString("name") }, 160)
            if (name.isNotEmpty() && draft.businessName.isEmpty()) {
                draft.businessName = name
                draft.companyName = name
                draft.recordProvenance("business_name", pageUrl, "json_ld")
            }
            val desc = cleanText(node.optString("description"), 600)
            if (desc.isNotEmpty() && draft.businessDescription.isEmpty()) {
                draft.businessDescription = desc
                draft.companyOverview = desc
                draft.recordProvenance("business_description", pageUrl, "json_ld")
            }
            val rawType = node.optString("@type")
            if (rawType.isNotBlank() && rawType.lowercase() !in setOf("organization", "webpage", "website") && draft.businessCategory.isEmpty()) {
                draft.businessCategory = cleanText(rawType, 80)
                draft.recordProvenance("business_category", pageUrl, "json_ld")
            }
            val emailVal = node.optString("email").removePrefix("mailto:").trim().lowercase()
            if (isValidExtractedEmail(emailVal)) emails.add(emailVal)
            val telVal = cleanPhone(node.optString("telephone"))
            if (telVal.isNotEmpty()) phones.add(telVal)

            // contactPoint
            val cpRaw = node.opt("contactPoint")
            val cpList = when (cpRaw) {
                is JSONObject -> listOf(cpRaw)
                is JSONArray -> (0 until cpRaw.length()).mapNotNull { cpRaw.optJSONObject(it) }
                else -> emptyList()
            }
            for (cp in cpList) {
                val ce = cp.optString("email").removePrefix("mailto:").trim().lowercase()
                if (isValidExtractedEmail(ce)) emails.add(ce)
                val ct = cleanPhone(cp.optString("telephone"))
                if (ct.isNotEmpty()) phones.add(ct)
            }

            // address
            val addrRaw = node.opt("address")
            val addrObj = when (addrRaw) {
                is JSONObject -> addrRaw
                is JSONArray -> addrRaw.optJSONObject(0)
                else -> null
            }
            if (addrObj != null) {
                val street = cleanText(addrObj.optString("streetAddress"), 200)
                val city = cleanText(addrObj.optString("addressLocality"), 100)
                val state = cleanText(addrObj.optString("addressRegion"), 100)
                val postal = cleanText(addrObj.optString("postalCode"), 40)
                val countryRaw = addrObj.opt("addressCountry")
                val country = cleanText(
                    when (countryRaw) {
                        is JSONObject -> countryRaw.optString("name").ifBlank { countryRaw.optString("@id") }
                        is String -> countryRaw
                        else -> ""
                    },
                    80
                )
                if (city.isNotEmpty() && draft.city.isEmpty()) {
                    draft.city = city
                    draft.recordProvenance("city", pageUrl, "json_ld")
                }
                if (state.isNotEmpty() && draft.state.isEmpty()) {
                    draft.state = state
                    draft.recordProvenance("state", pageUrl, "json_ld")
                }
                if (postal.isNotEmpty() && draft.postalCode.isEmpty()) draft.postalCode = postal
                if (country.isNotEmpty() && draft.country.isEmpty()) {
                    draft.country = country
                    draft.recordProvenance("country", pageUrl, "json_ld")
                }
                val parts = listOf(street, city, state, postal, country).filter { it.isNotEmpty() }
                if (parts.isNotEmpty() && draft.fullAddress.isEmpty()) {
                    draft.fullAddress = parts.joinToString(", ")
                    draft.headquarters = listOf(city, state, country).filter { it.isNotEmpty() }.joinToString(", ")
                    draft.recordProvenance("full_address", pageUrl, "json_ld")
                }
            } else if (addrRaw is String && addrRaw.isNotBlank() && draft.fullAddress.isEmpty()) {
                draft.fullAddress = cleanText(addrRaw, 260)
                draft.recordProvenance("full_address", pageUrl, "json_ld")
            }

            // geo
            node.optJSONObject("geo")?.let { geo ->
                if (draft.latitude == null && geo.has("latitude")) {
                    draft.latitude = geo.optString("latitude").toDoubleOrNull()
                }
                if (draft.longitude == null && geo.has("longitude")) {
                    draft.longitude = geo.optString("longitude").toDoubleOrNull()
                }
            }

            // aggregateRating
            node.optJSONObject("aggregateRating")?.let { agg ->
                if (draft.rating == null && agg.has("ratingValue")) {
                    draft.rating = agg.optString("ratingValue").toDoubleOrNull()
                }
            }

            // sameAs social links
            when (val sa = node.opt("sameAs")) {
                is String -> parseSocialLink(sa.trim(), draft, pageUrl)
                is JSONArray -> for (i in 0 until sa.length()) {
                    parseSocialLink(sa.optString(i).trim(), draft, pageUrl)
                }
            }

            // Embedded founder object
            if (draft.firstName.isEmpty()) {
                val founder = when (val f = node.opt("founder")) {
                    is JSONObject -> f
                    is JSONArray -> f.optJSONObject(0)
                    else -> null
                }
                if (founder != null) parsePersonNode(founder, pageUrl, draft, fallbackTitle = "Founder")
            }
        }

        if ("person" in types && draft.firstName.isEmpty()) {
            parsePersonNode(node, pageUrl, draft, fallbackTitle = "")
        }
    }

    private fun parsePersonNode(
        node: JSONObject,
        pageUrl: String,
        draft: ExtractionDraft,
        fallbackTitle: String
    ) {
        val job = cleanText(node.optString("jobTitle").ifBlank { fallbackTitle }, 120)
        if (job.isEmpty()) return
        var given = cleanText(node.optString("givenName"), 60)
        var family = cleanText(node.optString("familyName"), 60)
        val fullName = cleanText(node.optString("name"), 120)
        if (given.isEmpty() && fullName.contains(' ')) {
            val parts = fullName.split(' ')
            if (parts.size in 2..4) {
                given = parts.first()
                family = parts.drop(1).joinToString(" ")
            }
        }
        if (given.isNotEmpty()) {
            draft.firstName = given
            draft.lastName = family
            draft.jobTitle = job
            draft.professionalPosition = job
            draft.companyAssociation = draft.businessName
            val pUrl = node.optString("url")
            if (pUrl.startsWith("http")) draft.profileUrl = pUrl
            draft.recordProvenance("decision_maker", pageUrl, "json_ld")
        }
    }

    fun parseSocialLink(href: String, draft: ExtractionDraft, pageUrl: String) {
        if (!href.startsWith("http")) return
        val low = href.lowercase()
        if (listOf("sharer.php", "share?", "intent/tweet", "/dialog/", "plugins/").any { it in low }) return
        val uri = runCatching { URI(href) }.getOrNull() ?: return
        val host = UrlClassifier.extractRootDomain(uri.host.orEmpty())
        val pathTrimmed = (uri.path ?: "").trim('/')

        when {
            (host == "facebook.com" || host == "fb.com") && draft.facebookUrl.isEmpty() && pathTrimmed.length >= 2 -> {
                draft.facebookUrl = href.substringBefore('?').trimEnd('/')
                draft.recordProvenance("facebook_url", pageUrl, "anchor_link")
            }
            host == "linkedin.com" && draft.linkedinUrl.isEmpty() && ("/company/" in low || "/school/" in low) -> {
                draft.linkedinUrl = href.substringBefore('?').trimEnd('/')
                draft.recordProvenance("linkedin_url", pageUrl, "anchor_link")
            }
            host == "instagram.com" && draft.instagramUrl.isEmpty() && pathTrimmed.length >= 2 && "/p/" !in low -> {
                draft.instagramUrl = href.substringBefore('?').trimEnd('/')
                draft.recordProvenance("instagram_url", pageUrl, "anchor_link")
            }
            (host == "twitter.com" || host == "x.com") && draft.twitterUrl.isEmpty() && pathTrimmed.length >= 2 && "/status/" !in low -> {
                draft.twitterUrl = href.substringBefore('?').trimEnd('/')
                draft.recordProvenance("twitter_url", pageUrl, "anchor_link")
            }
            (host == "youtube.com" || host == "youtu.be") && draft.youtubeUrl.isEmpty() &&
                listOf("/@", "/channel/", "/c/", "/user/").any { it in low } -> {
                draft.youtubeUrl = href.substringBefore('?').trimEnd('/')
                draft.recordProvenance("youtube_url", pageUrl, "anchor_link")
            }
            ("maps.google." in host || "maps.app.goo.gl" in host || (host.startsWith("google.") && "/maps" in low)) &&
                draft.googleMapsUrl.isEmpty() -> {
                draft.googleMapsUrl = href
                draft.recordProvenance("google_maps_url", pageUrl, "anchor_link")
            }
        }
    }
}
