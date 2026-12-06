package com.example.engine

import com.example.data.BusinessRecord
import com.example.data.CleaningSummary
import com.example.data.DuplicateGroup
import java.net.URI
import kotlin.math.roundToInt

/**
 * Pure Kotlin Data Cleaning, Normalization, Duplicate Detection, and Quality Scoring Engine.
 *
 * Strict rule: NEVER merges businesses based solely on similar names.
 * Duplicates require exact normalized website domain, exact normalized email, or exact 10-digit phone.
 */
object DataCleanerEngine {

    private val MULTI_SPACE_RE = Regex("\\s+")
    private val LEGAL_SUFFIX_MAP = mapOf(
        "llc" to "LLC",
        "inc" to "Inc.",
        "inc." to "Inc.",
        "ltd" to "Ltd.",
        "ltd." to "Ltd.",
        "corp" to "Corp.",
        "corp." to "Corp.",
        "co" to "Co.",
        "co." to "Co.",
        "gmbh" to "GmbH",
        "plc" to "PLC",
        "pvt" to "Pvt.",
        "llp" to "LLP",
        "sa" to "S.A."
    )

    private val SHARED_SOCIAL_HOSTS = setOf(
        "facebook.com", "fb.com", "linkedin.com", "google.com", "maps.google.com",
        "instagram.com", "twitter.com", "x.com", "youtube.com"
    )

    fun normalizeCompanyName(raw: String?): String {
        val cleaned = MULTI_SPACE_RE.replace(raw.orEmpty(), " ")
            .trim()
            .trim('|', '•', '—', '–', '-', ':', ',')
        if (cleaned.isEmpty()) return ""
        val letters = cleaned.filter { it.isLetter() }
        if (letters.isEmpty()) return cleaned
        val allUpper = letters.all { it.isUpperCase() }
        val allLower = letters.all { it.isLowerCase() }
        if (!allUpper && !allLower) return cleaned

        return cleaned.split(' ').joinToString(" ") { w ->
            val low = w.lowercase()
            when {
                low in LEGAL_SUFFIX_MAP -> LEGAL_SUFFIX_MAP.getValue(low)
                w.length <= 3 && allUpper -> w
                else -> low.replaceFirstChar { it.titlecase() }
            }
        }
    }

    fun normalizePhoneDisplay(raw: String?): String {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return ""
        var hasPlus = s.startsWith("+") || s.startsWith("00")
        var digits = s.filter { it.isDigit() }
        if (s.startsWith("00") && digits.length > 8) {
            digits = digits.drop(2)
            hasPlus = true
        }
        if (digits.length < 7 || digits.length > 15) return s
        if (hasPlus) return "+$digits"
        if (digits.length == 10) return "(${digits.substring(0, 3)}) ${digits.substring(3, 6)}-${digits.substring(6)}"
        return digits
    }

    fun phoneDigitsKey(phone: String?): String {
        val digits = phone.orEmpty().filter { it.isDigit() }
        if (digits.length < 7) return ""
        return if (digits.length >= 10) digits.takeLast(10) else digits
    }

    fun computeQualityScore(
        businessName: String,
        website: String,
        businessEmail: String,
        emailStatus: String,
        phoneNumber: String,
        fullAddress: String,
        city: String,
        country: String,
        industry: String,
        category: String,
        hasAnySocial: Boolean,
        hasDecisionMaker: Boolean
    ): Int {
        var score = 0
        if (businessName.isNotBlank()) score += 18
        if (website.isNotBlank()) score += 12
        if (businessEmail.isNotBlank()) {
            score += 20
            score += when (emailStatus) {
                "MX Available" -> 10
                "Domain Valid" -> 6
                "Syntax Valid" -> 3
                else -> 0
            }
        }
        if (phoneNumber.isNotBlank()) score += 12
        if (fullAddress.isNotBlank() || city.isNotBlank()) score += 8
        if (country.isNotBlank()) score += 4
        if (industry.isNotBlank() || category.isNotBlank()) score += 6
        if (hasAnySocial) score += 6
        if (hasDecisionMaker) score += 4
        return score.coerceIn(0, 100)
    }

    fun computeQualityScore(rec: BusinessRecord): Int = computeQualityScore(
        businessName = rec.businessName,
        website = rec.website,
        businessEmail = rec.businessEmail,
        emailStatus = rec.emailStatus,
        phoneNumber = rec.phoneNumber,
        fullAddress = rec.fullAddress,
        city = rec.city,
        country = rec.country,
        industry = rec.industry,
        category = rec.businessCategory,
        hasAnySocial = rec.facebookUrl.isNotBlank() || rec.linkedinUrl.isNotBlank() ||
            rec.instagramUrl.isNotBlank() || rec.googleMapsUrl.isNotBlank(),
        hasDecisionMaker = rec.firstName.isNotBlank() && rec.jobTitle.isNotBlank()
    )

    fun detectDuplicateGroups(records: List<BusinessRecord>): List<DuplicateGroup> {
        val byDomain = linkedMapOf<String, MutableList<Int>>()
        val byEmail = linkedMapOf<String, MutableList<Int>>()
        val byPhone = linkedMapOf<String, MutableList<Int>>()
        val recMap = records.associateBy { it.id }

        for (rec in records) {
            if (rec.website.isNotBlank()) {
                val host = runCatching {
                    UrlClassifier.extractRootDomain(URI(UrlClassifier.normalizeUrl(rec.website)).host.orEmpty())
                }.getOrDefault("")
                if (host.isNotEmpty() && host !in SHARED_SOCIAL_HOSTS) {
                    byDomain.getOrPut(host) { mutableListOf() }.add(rec.id)
                }
            }
            val email = EmailValidatorEngine.normalizeEmail(rec.businessEmail)
            if (email.contains('@')) {
                byEmail.getOrPut(email) { mutableListOf() }.add(rec.id)
            }
            val pk = phoneDigitsKey(rec.phoneNumber)
            if (pk.length >= 10) {
                byPhone.getOrPut(pk) { mutableListOf() }.add(rec.id)
            }
        }

        val groups = mutableListOf<DuplicateGroup>()
        val seen = hashSetOf<Pair<String, List<Int>>>()

        fun collect(index: Map<String, List<Int>>, type: String) {
            for ((key, ids) in index) {
                val uniq = ids.distinct().sorted()
                if (uniq.size < 2) continue
                if (seen.add(type to uniq)) {
                    groups.add(
                        DuplicateGroup(
                            matchType = type,
                            matchKey = key,
                            recordIds = uniq,
                            businessNames = uniq.map { recMap[it]?.businessName?.ifBlank { "N/A" } ?: "N/A" },
                            sourceUrls = uniq.map { recMap[it]?.sourceUrl.orEmpty() }
                        )
                    )
                }
            }
        }

        collect(byDomain, "EXACT_DOMAIN")
        collect(byEmail, "EXACT_EMAIL")
        collect(byPhone, "EXACT_PHONE")
        return groups
    }

    fun analyzeSummary(records: List<BusinessRecord>): CleaningSummary {
        val total = records.size
        if (total == 0) return CleaningSummary()

        var scoreSum = 0
        var high = 0
        var med = 0
        var low = 0
        var missName = 0
        var missEmail = 0
        var missPhone = 0
        var missAddr = 0
        var missInd = 0
        var invalidEmails = 0
        val emailCounts = hashMapOf<String, Int>()

        for (r in records) {
            val s = computeQualityScore(r)
            scoreSum += s
            when {
                s >= 70 -> high++
                s >= 40 -> med++
                else -> low++
            }
            if (r.businessName.isBlank()) missName++
            val email = EmailValidatorEngine.normalizeEmail(r.businessEmail)
            if (email.isEmpty()) {
                missEmail++
            } else {
                emailCounts[email] = (emailCounts[email] ?: 0) + 1
                val (ok, _) = EmailValidatorEngine.checkSyntax(email)
                if (!ok || r.emailStatus == "Invalid") invalidEmails++
            }
            if (r.phoneNumber.isBlank()) missPhone++
            if (r.fullAddress.isBlank()) missAddr++
            if (r.industry.isBlank() && r.businessCategory.isBlank()) missInd++
        }

        val dupEmailCount = emailCounts.values.sumOf { if (it > 1) it - 1 else 0 }
        return CleaningSummary(
            totalRecords = total,
            avgQualityScore = (scoreSum.toDouble() / total).roundToInt(),
            highQualityCount = high,
            mediumQualityCount = med,
            lowQualityCount = low,
            missingEmail = missEmail,
            missingPhone = missPhone,
            missingAddress = missAddr,
            missingIndustry = missInd,
            missingName = missName,
            invalidEmails = invalidEmails,
            duplicateEmailCount = dupEmailCount
        )
    }
}
