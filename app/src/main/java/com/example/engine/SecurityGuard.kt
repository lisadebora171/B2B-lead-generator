package com.example.engine

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * Strict SSRF and URL destination security guard.
 * Blocks non-HTTP(S) schemes, embedded credentials, localhost, RFC1918 private networks,
 * link-local / cloud metadata IPs, IPv6 loopback/ULA, and non-standard ports.
 */
object SecurityGuard {

    private val BLOCKED_HOSTNAMES = setOf(
        "localhost",
        "localhost.localdomain",
        "ip6-localhost",
        "ip6-loopback",
        "metadata.google.internal",
        "metadata.goog",
        "169.254.169.254",
        "100.100.100.200",
        "0.0.0.0"
    )

    private val BLOCKED_SUFFIXES = listOf(
        ".local",
        ".localhost",
        ".internal",
        ".localdomain",
        ".home.arpa",
        ".lan",
        ".corp",
        ".intranet"
    )

    private val ALLOWED_SCHEMES = setOf("http", "https")
    private val ALLOWED_PORTS = setOf(-1, 80, 443, 8080, 8443)
    private val IPV4_LITERAL_RE = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")

    fun isDisallowedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        if (addr is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // 0.0.0.0/8, 10.0.0.0/8, 100.64.0.0/10 (CGNAT), 127.0.0.0/8, 169.254.0.0/16,
            // 172.16.0.0/12, 192.0.0.0/24, 192.168.0.0/16, 198.18.0.0/15, 224.0.0.0+
            if (b0 == 0 || b0 == 10 || b0 == 127 || b0 >= 224) return true
            if (b0 == 100 && b1 in 64..127) return true
            if (b0 == 169 && b1 == 254) return true
            if (b0 == 172 && b1 in 16..31) return true
            if (b0 == 192 && b1 == 168) return true
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true
        } else if (addr is Inet6Address && bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            // Unique local addresses fc00::/7
            if ((b0 and 0xFE) == 0xFC) return true
        }
        return false
    }

    fun validateSyntaxSafe(rawUrl: String): Pair<Boolean, String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false to "Empty URL"

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false to "Malformed URL syntax"
        }

        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme !in ALLOWED_SCHEMES) {
            return false to "Disallowed scheme '${scheme.ifEmpty { "none" }}' (HTTP/HTTPS only)"
        }

        if (!uri.rawUserInfo.isNullOrEmpty()) {
            return false to "Embedded credentials blocked for security"
        }

        val host = uri.host?.trim()?.lowercase()?.trimEnd('.').orEmpty()
        if (host.isEmpty()) return false to "Missing hostname"

        if (host in BLOCKED_HOSTNAMES || BLOCKED_SUFFIXES.any { host.endsWith(it) }) {
            return false to "Blocked local/internal host '$host' (SSRF protection)"
        }

        if (uri.port !in ALLOWED_PORTS) {
            return false to "Restricted port ${uri.port}"
        }

        if (IPV4_LITERAL_RE.matches(host) || host.contains(':')) {
            val ip = runCatching { InetAddress.getByName(host) }.getOrNull()
                ?: return false to "Invalid IP literal '$host'"
            if (isDisallowedAddress(ip)) {
                return false to "Blocked private/loopback IP '$host' (SSRF protection)"
            }
        } else {
            if (!host.contains('.')) return false to "Invalid public domain '$host'"
            val labels = host.split('.')
            if (labels.any { it.isEmpty() || it.length > 63 }) {
                return false to "Invalid domain label in '$host'"
            }
            val tld = labels.last()
            if (tld.length < 2 || tld.all { it.isDigit() }) {
                return false to "Invalid top-level domain '$tld'"
            }
        }

        return true to ""
    }

    fun validateDnsSafe(rawUrl: String): Pair<Boolean, String> {
        val (ok, reason) = validateSyntaxSafe(rawUrl)
        if (!ok) return false to reason

        val host = runCatching { URI(rawUrl.trim()).host?.lowercase().orEmpty() }.getOrDefault("")
        if (host.isEmpty()) return false to "Missing hostname"

        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (_: Exception) {
            return false to "DNS resolution failed for '$host'"
        }

        if (addresses.isEmpty()) return false to "No DNS records found for '$host'"
        for (addr in addresses) {
            if (isDisallowedAddress(addr)) {
                return false to "Host '$host' resolves to private/restricted IP (SSRF protection)"
            }
        }
        return true to ""
    }
}
