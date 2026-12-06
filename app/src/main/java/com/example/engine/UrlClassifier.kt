package com.example.engine

import com.example.data.ClassifiedUrlItem
import com.example.data.UrlAnalysisResult
import com.example.data.UrlStats
import java.net.URI

/**
 * Intelligent Kotlin URL normalization, validation, deduplication,
 * CSV/TXT bulk parsing, and granular source classification engine.
 */
object UrlClassifier {

    const val MAX_URLS_PER_JOB = 500

    private val TRACKING_PARAMS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "fbclid", "gclid", "msclkid", "mc_cid", "mc_eid", "ref", "trk",
        "igsh", "igshid", "_ga", "_gl", "si"
    )

    private val DIRECTORY_DOMAINS = setOf(
        "yelp.com", "yellowpages.com", "bbb.org", "crunchbase.com", "clutch.co",
        "g2.com", "capterra.com", "trustpilot.com", "foursquare.com", "manta.com",
        "dnb.com", "kompass.com", "europages.com", "hotfrog.com", "angieslist.com",
        "angi.com", "thumbtack.com", "glassdoor.com", "indeed.com", "zoominfo.com",
        "apollo.io", "opencorporates.com", "yell.com", "pagesjaunes.fr",
        "justdial.com", "indiamart.com", "sulekha.com", "truelocal.com.au",
        "goodfirms.co", "sortlist.com", "designrush.com", "bark.com"
    )

    private val CONTACT_HINTS = listOf(
        "/contact", "/contact-us", "/contactus", "/get-in-touch", "/reach-us", "/support/contact"
    )

    private val ABOUT_HINTS = listOf(
        "/about", "/about-us", "/aboutus", "/company", "/who-we-are", "/our-story", "/our-team", "/team"
    )

    private val LEADING_BULLET_RE = Regex("^\\s*(?:[-*•]+|\\d+[.)])\\s+")
    private val SCHEME_RE = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    private val MULTI_SLASH_RE = Regex("/{2,}")
    private val GOOGLE_DOMAIN_RE = Regex("^(?:www\\.)?google\\.[a-z.]+$")
    private val SPLIT_RE = Regex("[\\r\\n\\t,;]+")
    private val INLINE_URL_RE = Regex("https?://[^\\s,;\\t\"'<>]+")
    private val FB_NUMERIC_RE = Regex("^/(?:pages/[^/]+/)?\\d{6,}(?:/.*)?$")

    fun normalizeUrl(raw: String): String {
        var text = raw.trim().trim('"', '\'', '<', '>', '(', ')', '[', ']')
        if (text.isEmpty()) return ""
        text = LEADING_BULLET_RE.replace(text, "").trim()
        if (text.isEmpty()) return ""

        if (!SCHEME_RE.containsMatchIn(text)) {
            if (text.contains('.') && !text.contains(' ') && !text.contains('@')) {
                text = "https://$text"
            }
        }

        val uri = try {
            URI(text.replace(" ", "%20"))
        } catch (_: Exception) {
            return text
        }

        val scheme = (uri.scheme ?: "https").lowercase()
        val host = uri.host?.lowercase()?.trimEnd('.').orEmpty()
        if (host.isEmpty()) return text

        val portPart = if (uri.port != -1 &&
            !((scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443))
        ) ":${uri.port}" else ""

        var path = MULTI_SLASH_RE.replace(uri.rawPath ?: "", "/")
        if (path == "/") path = "" else if (path.endsWith("/") && path.length > 1) path = path.trimEnd('/')

        val filteredQuery = uri.rawQuery
            ?.split('&')
            ?.filter { pair ->
                val key = pair.substringBefore('=').lowercase()
                pair.isNotBlank() && key !in TRACKING_PARAMS
            }
            ?.joinToString("&")
            .orEmpty()

        return buildString {
            append(scheme).append("://").append(host).append(portPart).append(path)
            if (filteredQuery.isNotEmpty()) append('?').append(filteredQuery)
        }
    }

    fun extractRootDomain(host: String): String {
        var h = host.lowercase().trim().trimEnd('.')
        for (prefix in listOf("www.", "m.", "mobile.", "web.")) {
            if (h.startsWith(prefix)) h = h.removePrefix(prefix)
        }
        return h
    }

    fun classifySingle(rawUrl: String): ClassifiedUrlItem {
        val normalized = normalizeUrl(rawUrl)
        val (ok, reason) = SecurityGuard.validateSyntaxSafe(normalized)
        if (!ok) {
            return ClassifiedUrlItem(
                rawUrl = rawUrl.trim(),
                normalizedUrl = normalized,
                domain = "",
                sourceType = "INVALID",
                adapterName = "none",
                isValid = false,
                isDuplicate = false,
                errorReason = reason
            )
        }

        val uri = URI(normalized)
        val host = uri.host?.lowercase().orEmpty()
        val root = extractRootDomain(host)
        val path = (uri.path ?: "").lowercase()
        val query = (uri.query ?: "").lowercase()

        val sourceType = when {
            root == "maps.app.goo.gl" || root == "g.page" ||
                (root == "goo.gl" && path.startsWith("/maps")) -> "GOOGLE_MAPS_SHORT"

            host.startsWith("maps.google.") || root == "maps.google.com" ||
                (GOOGLE_DOMAIN_RE.matches(host) && path.startsWith("/maps")) -> "GOOGLE_MAPS"

            root == "facebook.com" || root == "fb.com" || root == "fb.me" || root.endsWith(".facebook.com") -> when {
                path.startsWith("/profile.php") || path.startsWith("/people/") -> "FACEBOOK_PROFILE"
                path.startsWith("/pages/") -> "FACEBOOK_PAGE"
                FB_NUMERIC_RE.matches(path) || query.contains("id=") -> "FACEBOOK_PAGE_NUMERIC"
                path.length > 1 -> "FACEBOOK_PAGE_CUSTOM"
                else -> "FACEBOOK_PAGE"
            }

            root == "linkedin.com" || root.endsWith(".linkedin.com") -> when {
                path.startsWith("/in/") || path.startsWith("/pub/") -> "LINKEDIN_PROFILE"
                else -> "LINKEDIN_COMPANY"
            }

            DIRECTORY_DOMAINS.any { root == it || root.endsWith(".$it") } -> "DIRECTORY"

            CONTACT_HINTS.any { path == it || path.startsWith("$it/") || path.endsWith(it) } -> "CONTACT_PAGE"

            ABOUT_HINTS.any { path == it || path.startsWith("$it/") || path.endsWith(it) } -> "ABOUT_PAGE"

            else -> "WEBSITE"
        }

        val adapter = when (sourceType) {
            "WEBSITE", "CONTACT_PAGE", "ABOUT_PAGE" -> "website_adapter"
            "DIRECTORY" -> "directory_adapter"
            "FACEBOOK_PAGE", "FACEBOOK_PAGE_CUSTOM", "FACEBOOK_PAGE_NUMERIC", "FACEBOOK_PROFILE" -> "facebook_adapter"
            "LINKEDIN_COMPANY", "LINKEDIN_PROFILE" -> "linkedin_adapter"
            "GOOGLE_MAPS", "GOOGLE_MAPS_SHORT" -> "google_maps_adapter"
            else -> "website_adapter"
        }

        return ClassifiedUrlItem(
            rawUrl = rawUrl.trim(),
            normalizedUrl = normalized,
            domain = root,
            sourceType = sourceType,
            adapterName = adapter,
            isValid = true,
            isDuplicate = false,
            errorReason = ""
        )
    }

    fun parseBulkText(rawText: String, maxLimit: Int = MAX_URLS_PER_JOB): Pair<List<String>, Boolean> {
        if (rawText.isBlank()) return emptyList<String>() to false
        val cap = maxLimit.coerceIn(1, MAX_URLS_PER_JOB)
        val tokens = mutableListOf<String>()
        for (part in SPLIT_RE.split(rawText)) {
            val cleaned = part.trim()
            if (cleaned.isEmpty() || cleaned.startsWith("#")) continue
            if (cleaned.contains(' ') && (cleaned.contains("http://") || cleaned.contains("https://"))) {
                val found = INLINE_URL_RE.findAll(cleaned).map { it.value }.toList()
                if (found.isNotEmpty()) {
                    tokens.addAll(found)
                    continue
                }
            }
            tokens.add(cleaned)
        }
        val truncated = tokens.size > cap
        return tokens.take(cap) to truncated
    }

    fun parseCsvContent(csvText: String, maxLimit: Int = MAX_URLS_PER_JOB): Pair<List<String>, Boolean> {
        if (csvText.isBlank()) return emptyList<String>() to false
        val cap = maxLimit.coerceIn(1, MAX_URLS_PER_JOB)
        val lines = csvText.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.isEmpty()) return emptyList<String>() to false

        val headerHints = setOf("url", "urls", "website", "websites", "link", "links", "domain", "site", "source_url")
        val firstCells = parseCsvLine(lines.first())
        val urlColIdx = firstCells.indexOfFirst { it.trim().lowercase() in headerHints }
        val startRow = if (urlColIdx >= 0) 1 else 0

        val out = mutableListOf<String>()
        for (i in startRow until lines.size) {
            val cells = parseCsvLine(lines[i])
            if (cells.isEmpty()) continue
            if (urlColIdx in cells.indices) {
                val v = cells[urlColIdx].trim()
                if (v.isNotEmpty()) out.add(v)
            } else {
                val candidate = cells.firstOrNull { c ->
                    val v = c.trim()
                    v.isNotEmpty() && v.contains('.') && !v.contains(' ') && !v.contains('@')
                }?.trim()
                if (!candidate.isNullOrEmpty()) out.add(candidate)
            }
        }
        val truncated = out.size > cap
        return out.take(cap) to truncated
    }

    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                    cur.append('"')
                    i++
                }
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result.add(cur.toString())
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
            i++
        }
        result.add(cur.toString())
        return result
    }

    fun analyzeUrls(
        rawUrls: List<String>,
        deduplicate: Boolean = false,
        truncated: Boolean = false
    ): UrlAnalysisResult {
        val seen = HashSet<String>()
        val items = mutableListOf<ClassifiedUrlItem>()

        var total = 0
        var valid = 0
        var invalid = 0
        var duplicate = 0
        var website = 0
        var fbPage = 0
        var fbProfile = 0
        var liCompany = 0
        var liProfile = 0
        var maps = 0
        var directory = 0
        var other = 0

        for (raw in rawUrls) {
            val cleaned = raw.trim()
            if (cleaned.isEmpty()) continue
            val classified = classifySingle(cleaned)
            val dedupKey = if (classified.isValid) classified.normalizedUrl.lowercase() else cleaned.lowercase()
            val isDup = !seen.add(dedupKey)
            val item = classified.copy(isDuplicate = isDup)

            total++
            if (isDup) {
                duplicate++
                if (deduplicate) continue
            }

            if (item.isValid) {
                if (!isDup) valid++
                when (item.sourceType) {
                    "WEBSITE", "CONTACT_PAGE", "ABOUT_PAGE" -> website++
                    "FACEBOOK_PAGE", "FACEBOOK_PAGE_CUSTOM", "FACEBOOK_PAGE_NUMERIC" -> fbPage++
                    "FACEBOOK_PROFILE" -> fbProfile++
                    "LINKEDIN_COMPANY" -> liCompany++
                    "LINKEDIN_PROFILE" -> liProfile++
                    "GOOGLE_MAPS", "GOOGLE_MAPS_SHORT" -> maps++
                    "DIRECTORY" -> directory++
                    else -> other++
                }
            } else {
                invalid++
            }
            items.add(item)
        }

        return UrlAnalysisResult(
            items = items,
            stats = UrlStats(
                total = total,
                valid = valid,
                invalid = invalid,
                duplicate = duplicate,
                website = website,
                facebookPage = fbPage,
                facebookProfile = fbProfile,
                linkedinCompany = liCompany,
                linkedinProfile = liProfile,
                googleMaps = maps,
                directory = directory,
                other = other
            ),
            truncated = truncated
        )
    }
}
