"""SSRF protection and URL destination safety validation."""

from __future__ import annotations

import ipaddress
import socket
from typing import Tuple
from urllib.parse import urlparse

BLOCKED_HOSTNAMES = {
    "localhost",
    "localhost.localdomain",
    "ip6-localhost",
    "ip6-loopback",
    "metadata.google.internal",
    "metadata.goog",
    "169.254.169.254",
    "100.100.100.200",
    "0.0.0.0",
}

BLOCKED_SUFFIXES = (
    ".local",
    ".localhost",
    ".internal",
    ".localdomain",
    ".home.arpa",
    ".lan",
    ".corp",
    ".intranet",
)

ALLOWED_SCHEMES = {"http", "https"}


def _is_disallowed_ip(ip_str: str) -> bool:
    try:
        ip = ipaddress.ip_address(ip_str.split("%")[0])
    except ValueError:
        return True
    return bool(
        ip.is_private
        or ip.is_loopback
        or ip.is_link_local
        or ip.is_multicast
        or ip.is_reserved
        or ip.is_unspecified
    )


def validate_url_syntax_safe(url: str) -> Tuple[bool, str]:
    """Fast static SSRF and scheme check without performing DNS resolution."""
    if not url or not url.strip():
        return False, "Empty URL"
    try:
        parsed = urlparse(url.strip())
    except Exception:
        return False, "Malformed URL"

    scheme = (parsed.scheme or "").lower()
    if scheme not in ALLOWED_SCHEMES:
        return False, f"Disallowed scheme '{scheme or 'none'}' (only http/https permitted)"

    if parsed.username or parsed.password:
        return False, "URLs containing embedded credentials are blocked for security"

    host = (parsed.hostname or "").strip().lower().rstrip(".")
    if not host:
        return False, "Missing hostname"

    if host in BLOCKED_HOSTNAMES or any(host.endswith(suf) for suf in BLOCKED_SUFFIXES):
        return False, f"Blocked local/internal host '{host}' (SSRF protection)"

    # If hostname is an IP literal, validate it immediately
    try:
        ipaddress.ip_address(host)
        if _is_disallowed_ip(host):
            return False, f"Blocked private/loopback IP '{host}' (SSRF protection)"
    except ValueError:
        # Must contain at least one dot and a valid TLD-like suffix
        if "." not in host:
            return False, f"Invalid public domain '{host}'"
        labels = host.split(".")
        if any(not lbl or len(lbl) > 63 for lbl in labels):
            return False, f"Invalid domain label in '{host}'"
        if len(labels[-1]) < 2 or labels[-1].isdigit():
            return False, f"Invalid top-level domain in '{host}'"

    if parsed.port is not None and parsed.port not in (80, 443, 8080, 8443):
        return False, f"Restricted port {parsed.port}"

    return True, ""


def validate_url_dns_safe(url: str) -> Tuple[bool, str]:
    """Resolves hostname via DNS and ensures no target IP is private/loopback/reserved."""
    ok, reason = validate_url_syntax_safe(url)
    if not ok:
        return False, reason

    parsed = urlparse(url.strip())
    host = (parsed.hostname or "").strip().lower()
    try:
        ipaddress.ip_address(host)
        return True, ""
    except ValueError:
        pass

    try:
        infos = socket.getaddrinfo(host, parsed.port or (443 if parsed.scheme == "https" else 80), type=socket.SOCK_STREAM)
    except socket.gaierror:
        return False, f"DNS resolution failed for '{host}'"
    except Exception as exc:
        return False, f"DNS lookup error: {exc}"

    if not infos:
        return False, f"No DNS address records found for '{host}'"

    for info in infos:
        sockaddr = info[4]
        if sockaddr and _is_disallowed_ip(sockaddr[0]):
            return False, f"Host '{host}' resolves to private/restricted IP (SSRF protection)"

    return True, ""
