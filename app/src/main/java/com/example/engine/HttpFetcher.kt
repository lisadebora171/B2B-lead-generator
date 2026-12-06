package com.example.engine

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class FetchResult(
    val html: String?,
    val statusCode: Int,
    val finalUrl: String,
    val error: String = ""
)

/**
 * Memory-safe OkHttp fetcher with manual SSRF-validated redirects,
 * gzip compression, bounded response size, retry backoff, and optional robots.txt cache.
 */
object HttpFetcher {

    private const val MAX_REDIRECTS = 6
    private const val MAX_RESPONSE_BYTES = 2_500_000 // 2.5 MB cap for mid-range phones

    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()

    // origin -> isRootDisallowedForAll
    private val robotsDisallowCache = ConcurrentHashMap<String, Boolean>()

    fun clientWithTimeout(timeoutSec: Int): OkHttpClient {
        val t = timeoutSec.coerceIn(4, 45).toLong()
        return baseClient.newBuilder()
            .connectTimeout(minOf(t, 10L), TimeUnit.SECONDS)
            .readTimeout(t, TimeUnit.SECONDS)
            .callTimeout(t + 5L, TimeUnit.SECONDS)
            .build()
    }

    fun isDisallowedByRobots(url: String, timeoutSec: Int): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val origin = "${uri.scheme}://${uri.host}"
        robotsDisallowCache[origin]?.let { return it }

        val robotsUrl = "$origin/robots.txt"
        val (safe, _) = SecurityGuard.validateDnsSafe(robotsUrl)
        if (!safe) return false

        val disallowed = runCatching {
            val req = Request.Builder()
                .url(robotsUrl)
                .header("User-Agent", USER_AGENT)
                .build()
            clientWithTimeout(minOf(timeoutSec, 4)).newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val text = resp.body?.string()?.take(32_000).orEmpty()
                parseRobotsRootDisallow(text)
            }
        }.getOrDefault(false)

        robotsDisallowCache[origin] = disallowed
        return disallowed
    }

    private fun parseRobotsRootDisallow(content: String): Boolean {
        var inWildcardAgent = false
        for (rawLine in content.lineSequence()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val low = line.lowercase()
            if (low.startsWith("user-agent:")) {
                val agent = line.substringAfter(':').trim()
                inWildcardAgent = (agent == "*")
            } else if (inWildcardAgent && low.startsWith("disallow:")) {
                val path = line.substringAfter(':').trim()
                if (path == "/") return true
            }
        }
        return false
    }

    fun detectRestriction(statusCode: Int, html: String?, finalUrl: String): String? {
        when (statusCode) {
            999 -> return "Platform returned HTTP 999 (automated access restricted)."
            401 -> return "Authentication required (HTTP 401). Login walls are not bypassed."
            403 -> return "Access forbidden by host or WAF (HTTP 403)."
            429 -> return "Rate limited by remote host (HTTP 429). Retry later."
        }
        val lowUrl = finalUrl.lowercase()
        if (listOf("/login", "/signin", "/authwall", "checkpoint/challenge", "/uas/login").any { it in lowUrl }) {
            return "Redirected to platform login/authentication wall. Login is not bypassed."
        }
        val sample = (html ?: "").take(14_000).lowercase()
        if (statusCode in listOf(200, 403, 503)) {
            if ("just a moment..." in sample && "cloudflare" in sample) {
                return "Cloudflare browser challenge detected. Anti-bot controls are not bypassed."
            }
            if ("cf-browser-verification" in sample || "attention required! | cloudflare" in sample) {
                return "Cloudflare protection page detected."
            }
            if ("verify you are human" in sample && "captcha" in sample) {
                return "CAPTCHA challenge detected. CAPTCHAs are not bypassed."
            }
        }
        return null
    }

    fun safeFetchHtml(url: String, timeoutSec: Int = 15, retries: Int = 1): FetchResult {
        val client = clientWithTimeout(timeoutSec)
        val attempts = (retries.coerceIn(0, 3)) + 1
        var lastError = ""

        for (attempt in 0 until attempts) {
            var currentUrl = url
            try {
                for (hop in 0..MAX_REDIRECTS) {
                    val (safe, reason) = SecurityGuard.validateDnsSafe(currentUrl)
                    if (!safe) return FetchResult(null, 0, currentUrl, reason)

                    val req = Request.Builder()
                        .url(currentUrl)
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                        .header("Accept-Language", "en-US,en;q=0.9")
                        .header("Cache-Control", "no-cache")
                        .build()

                    client.newCall(req).execute().use { resp ->
                        val code = resp.code
                        if (code in setOf(301, 302, 303, 307, 308)) {
                            val loc = resp.header("Location")?.trim().orEmpty()
                            if (loc.isEmpty()) {
                                return FetchResult(null, code, currentUrl, "Redirect HTTP $code missing Location header")
                            }
                            currentUrl = URI(currentUrl).resolve(loc).toString()
                            return@use
                        }

                        val contentType = resp.header("Content-Type")?.lowercase().orEmpty()
                        if (contentType.isNotEmpty() &&
                            listOf("text/html", "application/xhtml", "text/plain", "application/xml").none { it in contentType }
                        ) {
                            return FetchResult(null, code, currentUrl, "Unsupported content-type '$contentType'")
                        }

                        val bodyStream = resp.body?.byteStream()
                            ?: return FetchResult("", code, currentUrl, "")

                        val baos = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (total < MAX_RESPONSE_BYTES) {
                            val read = bodyStream.read(buf, 0, minOf(buf.size, MAX_RESPONSE_BYTES - total))
                            if (read <= 0) break
                            baos.write(buf, 0, read)
                            total += read
                        }
                        val charset = resp.body?.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                        val html = baos.toString(charset.name())
                        return FetchResult(html, code, currentUrl, "")
                    }
                }
                return FetchResult(null, 0, currentUrl, "Exceeded maximum redirects ($MAX_REDIRECTS)")
            } catch (e: java.net.SocketTimeoutException) {
                lastError = "Request timed out after ${timeoutSec}s"
            } catch (e: java.net.ConnectException) {
                lastError = "Connection refused or unreachable"
            } catch (e: java.net.UnknownHostException) {
                lastError = "Host could not be resolved"
            } catch (e: javax.net.ssl.SSLException) {
                lastError = "SSL/TLS handshake failed: ${e.message ?: "certificate error"}"
            } catch (e: Exception) {
                lastError = "Fetch error: ${e.message ?: e.javaClass.simpleName}"
            }

            if (attempt < attempts - 1) {
                runCatching { Thread.sleep(minOf(2000L, 650L * (attempt + 1))) }
            }
        }

        return FetchResult(null, 0, url, lastError.ifEmpty { "Unknown network error" })
    }
}
