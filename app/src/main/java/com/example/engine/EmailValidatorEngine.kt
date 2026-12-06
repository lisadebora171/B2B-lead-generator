package com.example.engine

import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.URLEncoder

data class EmailCheckResult(
    val email: String,
    val normalizedEmail: String,
    val domain: String,
    val isBusinessDomain: Boolean,
    val status: String, // Extracted, Syntax Valid, Domain Valid, MX Available, Unknown, Invalid
    val syntaxValid: Boolean,
    val domainValid: Boolean,
    val mxAvailable: Boolean,
    val mxRecords: List<String>,
    val details: String,
    val checkedAt: String = utcNowIso()
)

/**
 * Pure Kotlin Email Validation Engine.
 * Supports RFC-style syntax validation, corporate vs webmail detection,
 * disposable domain filtering, DNS resolution, and real MX record lookup
 * via Google DoH with Cloudflare DoH fallback (works across all Android networks).
 *
 * IMPORTANT: MX availability confirms domain mail routing only.
 * It does NOT prove mailbox existence or deliverability.
 * Never performs SMTP mailbox probing or generates guessed emails.
 */
object EmailValidatorEngine {

    private val RFC_EMAIL_RE = Regex(
        "^[a-zA-Z0-9.!#\$%&'*+/=?^_`{|}~\\-]{1,64}@" +
            "(?:[a-zA-Z0-9](?:[a-zA-Z0-9\\-]{0,61}[a-zA-Z0-9])?\\.)+" +
            "[a-zA-Z]{2,24}\$"
    )

    private val FREE_WEBMAIL_DOMAINS = setOf(
        "gmail.com", "googlemail.com", "yahoo.com", "yahoo.co.uk", "outlook.com",
        "hotmail.com", "live.com", "msn.com", "icloud.com", "me.com", "mac.com",
        "aol.com", "proton.me", "protonmail.com", "zoho.com", "yandex.com",
        "mail.com", "gmx.com", "gmx.net", "fastmail.com", "tutanota.com",
        "rediffmail.com", "qq.com", "163.com", "126.com"
    )

    private val DISPOSABLE_DOMAINS = setOf(
        "mailinator.com", "guerrillamail.com", "10minutemail.com", "tempmail.com",
        "yopmail.com", "throwaway.email", "sharklasers.com", "trashmail.com"
    )

    fun normalizeEmail(raw: String?): String =
        raw?.trim()?.lowercase()?.trimEnd('.', ',', ';', ':').orEmpty()

    fun checkSyntax(email: String): Pair<Boolean, String> {
        val e = normalizeEmail(email)
        if (e.isEmpty() || e.length > 254) return false to "Empty or exceeds 254 character limit"
        if (".." in e) return false to "Contains consecutive dots"
        if (!RFC_EMAIL_RE.matches(e)) return false to "Does not match standard email format"
        val local = e.substringBefore('@')
        val domain = e.substringAfter('@')
        if (local.startsWith('.') || local.endsWith('.')) return false to "Local part starts or ends with a dot"
        if (domain in DISPOSABLE_DOMAINS) return false to "Known disposable email domain"
        return true to "Valid RFC-style email syntax"
    }

    private fun lookupMxDoH(endpoint: String, domain: String, timeoutSec: Int): Triple<Boolean, List<String>, Boolean> {
        // Returns (mxFound, records, lookupCompleted)
        return runCatching {
            val encoded = URLEncoder.encode(domain, "UTF-8")
            val req = Request.Builder()
                .url("$endpoint?name=$encoded&type=MX")
                .header("Accept", "application/dns-json")
                .build()
            HttpFetcher.clientWithTimeout(timeoutSec).newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use Triple(false, emptyList(), false)
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)
                val status = json.optInt("Status", -1)
                if (status == 3) return@use Triple(false, emptyList(), true) // NXDOMAIN
                val answers = json.optJSONArray("Answer")
                val records = mutableListOf<String>()
                if (answers != null) {
                    for (i in 0 until answers.length()) {
                        val a = answers.optJSONObject(i) ?: continue
                        if (a.optInt("type") == 15) {
                            val data = a.optString("data").trim().trimEnd('.')
                            if (data.isNotEmpty()) records.add(data)
                        }
                    }
                }
                Triple(records.isNotEmpty(), records.sorted().take(5), true)
            }
        }.getOrDefault(Triple(false, emptyList(), false))
    }

    private fun checkDomainResolves(domain: String): Boolean = runCatching {
        InetAddress.getAllByName(domain).isNotEmpty()
    }.getOrDefault(false)

    fun validate(rawEmail: String, checkDns: Boolean = true, timeoutSec: Int = 5): EmailCheckResult {
        val normalized = normalizeEmail(rawEmail)
        if (normalized.isEmpty()) {
            return EmailCheckResult(
                email = rawEmail,
                normalizedEmail = "",
                domain = "",
                isBusinessDomain = false,
                status = "Invalid",
                syntaxValid = false,
                domainValid = false,
                mxAvailable = false,
                mxRecords = emptyList(),
                details = "Empty email address"
            )
        }

        val (syntaxOk, syntaxMsg) = checkSyntax(normalized)
        val domain = if ('@' in normalized) normalized.substringAfter('@') else ""
        if (!syntaxOk) {
            return EmailCheckResult(
                email = rawEmail,
                normalizedEmail = normalized,
                domain = domain,
                isBusinessDomain = false,
                status = "Invalid",
                syntaxValid = false,
                domainValid = false,
                mxAvailable = false,
                mxRecords = emptyList(),
                details = syntaxMsg
            )
        }

        val isBusiness = domain !in FREE_WEBMAIL_DOMAINS
        if (!checkDns) {
            return EmailCheckResult(
                email = rawEmail,
                normalizedEmail = normalized,
                domain = domain,
                isBusinessDomain = isBusiness,
                status = "Syntax Valid",
                syntaxValid = true,
                domainValid = false,
                mxAvailable = false,
                mxRecords = emptyList(),
                details = "Syntax validated (DNS/MX check skipped)"
            )
        }

        var (mxFound, mxRecords, completed) = lookupMxDoH("https://dns.google/resolve", domain, timeoutSec)
        if (!completed) {
            val cf = lookupMxDoH("https://cloudflare-dns.com/dns-query", domain, timeoutSec)
            mxFound = cf.first
            mxRecords = cf.second
            completed = cf.third
        }

        if (mxFound) {
            return EmailCheckResult(
                email = rawEmail,
                normalizedEmail = normalized,
                domain = domain,
                isBusinessDomain = isBusiness,
                status = "MX Available",
                syntaxValid = true,
                domainValid = true,
                mxAvailable = true,
                mxRecords = mxRecords,
                details = "Found ${mxRecords.size} MX record(s). Note: MX availability does not guarantee mailbox existence."
            )
        }

        if (checkDomainResolves(domain)) {
            return EmailCheckResult(
                email = rawEmail,
                normalizedEmail = normalized,
                domain = domain,
                isBusinessDomain = isBusiness,
                status = "Domain Valid",
                syntaxValid = true,
                domainValid = true,
                mxAvailable = false,
                mxRecords = emptyList(),
                details = "Domain resolves via DNS, but no MX record was found."
            )
        }

        if (completed) {
            return EmailCheckResult(
                email = rawEmail,
                normalizedEmail = normalized,
                domain = domain,
                isBusinessDomain = isBusiness,
                status = "Invalid",
                syntaxValid = true,
                domainValid = false,
                mxAvailable = false,
                mxRecords = emptyList(),
                details = "Domain does not resolve (NXDOMAIN / no DNS records)."
            )
        }

        return EmailCheckResult(
            email = rawEmail,
            normalizedEmail = normalized,
            domain = domain,
            isBusinessDomain = isBusiness,
            status = "Unknown",
            syntaxValid = true,
            domainValid = false,
            mxAvailable = false,
            mxRecords = emptyList(),
            details = "DNS/MX lookup unavailable (offline or timeout). Syntax is valid."
        )
    }
}
