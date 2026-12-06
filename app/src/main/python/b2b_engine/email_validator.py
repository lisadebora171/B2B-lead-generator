"""
Python Email Validation Engine.

Statuses (strictly matching specification):
1. Extracted
2. Syntax Valid
3. Domain Valid
4. MX Available
5. Unknown
6. Invalid

IMPORTANT: MX availability confirms mail routing at the domain level only.
It does NOT prove mailbox existence or email deliverability.
Never guesses emails or performs unauthorized SMTP mailbox probing.
"""

from __future__ import annotations

import re
import socket
from typing import List, Tuple

import httpx

from .models import EmailValidationOutcome

try:
    import dns.resolver
    HAS_DNSPYTHON = True
except Exception:
    HAS_DNSPYTHON = False

RFC_EMAIL_RE = re.compile(
    r"^[a-zA-Z0-9.!#$%&'*+/=?^_`{|}~-]{1,64}@"
    r"(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)+"
    r"[a-zA-Z]{2,24}$"
)

FREE_WEBMAIL_DOMAINS = {
    "gmail.com", "googlemail.com", "yahoo.com", "yahoo.co.uk", "outlook.com",
    "hotmail.com", "live.com", "msn.com", "icloud.com", "me.com", "mac.com",
    "aol.com", "proton.me", "protonmail.com", "zoho.com", "yandex.com",
    "mail.com", "gmx.com", "gmx.net", "fastmail.com", "tutanota.com",
    "rediffmail.com", "qq.com", "163.com", "126.com",
}

DISPOSABLE_DOMAINS = {
    "mailinator.com", "guerrillamail.com", "10minutemail.com", "tempmail.com",
    "yopmail.com", "throwaway.email", "sharklasers.com", "trashmail.com",
}


def normalize_email(raw: str) -> str:
    return (raw or "").strip().lower().rstrip(".,;:")


def check_syntax(email: str) -> Tuple[bool, str]:
    e = normalize_email(email)
    if not e or len(e) > 254:
        return False, "Empty or exceeds 254 character limit"
    if ".." in e:
        return False, "Contains consecutive dots"
    if not RFC_EMAIL_RE.match(e):
        return False, "Does not match standard email format"
    local, domain = e.rsplit("@", 1)
    if local.startswith(".") or local.endswith("."):
        return False, "Local part starts or ends with a dot"
    if domain in DISPOSABLE_DOMAINS:
        return False, "Known disposable email domain"
    return True, "Valid RFC-style email syntax"


def _check_domain_exists(domain: str) -> bool:
    try:
        infos = socket.getaddrinfo(domain, None)
        if infos:
            return True
    except Exception:
        pass
    return False


def _lookup_mx_dnspython(domain: str, timeout_sec: float = 4.0) -> Tuple[bool, List[str], bool]:
    """Returns (mx_found, records, lookup_completed)."""
    if not HAS_DNSPYTHON:
        return False, [], False
    try:
        resolver = dns.resolver.Resolver(configure=False)
        resolver.nameservers = ["8.8.8.8", "1.1.1.1"]
        resolver.lifetime = timeout_sec
        resolver.timeout = timeout_sec
        answers = resolver.resolve(domain, "MX")
        records = sorted(
            [f"{r.preference} {str(r.exchange).rstrip('.')}" for r in answers]
        )
        return len(records) > 0, records[:5], True
    except Exception as exc:
        name = type(exc).__name__
        if name in ("NXDOMAIN", "NoAnswer", "NoNameservers"):
            return False, [], name != "NoNameservers"
        return False, [], False


def _lookup_mx_doh(domain: str, timeout_sec: float = 4.0) -> Tuple[bool, List[str], bool]:
    """Fallback DNS-over-HTTPS MX check (works reliably on Android networks blocking UDP/53)."""
    try:
        with httpx.Client(timeout=timeout_sec) as client:
            resp = client.get(
                "https://dns.google/resolve",
                params={"name": domain, "type": "MX"},
                headers={"Accept": "application/dns-json"},
            )
            if resp.status_code != 200:
                return False, [], False
            data = resp.json()
            status = data.get("Status", -1)
            if status == 3:  # NXDOMAIN
                return False, [], True
            answers = data.get("Answer") or []
            records = []
            for ans in answers:
                if ans.get("type") == 15 and ans.get("data"):
                    records.append(str(ans["data"]).rstrip("."))
            return len(records) > 0, records[:5], True
    except Exception:
        return False, [], False


def validate_email(raw_email: str, check_dns: bool = True, timeout_sec: float = 4.0) -> EmailValidationOutcome:
    """Validate email syntax, corporate domain status, DNS existence, and MX records."""
    normalized = normalize_email(raw_email)
    if not normalized:
        return EmailValidationOutcome(
            email=raw_email or "",
            normalized_email="",
            status="Invalid",
            details="Empty email address",
        )

    syntax_ok, syntax_msg = check_syntax(normalized)
    if not syntax_ok:
        domain = normalized.rsplit("@", 1)[1] if "@" in normalized else ""
        return EmailValidationOutcome(
            email=raw_email,
            normalized_email=normalized,
            domain=domain,
            status="Invalid",
            syntax_valid=False,
            details=syntax_msg,
        )

    domain = normalized.rsplit("@", 1)[1]
    is_business = domain not in FREE_WEBMAIL_DOMAINS

    if not check_dns:
        return EmailValidationOutcome(
            email=raw_email,
            normalized_email=normalized,
            domain=domain,
            is_business_domain=is_business,
            status="Syntax Valid",
            syntax_valid=True,
            details="Syntax validated (DNS/MX check skipped)",
        )

    mx_found, mx_records, mx_completed = _lookup_mx_dnspython(domain, timeout_sec=timeout_sec)
    if not mx_completed:
        mx_found, mx_records, mx_completed = _lookup_mx_doh(domain, timeout_sec=timeout_sec)

    if mx_found:
        return EmailValidationOutcome(
            email=raw_email,
            normalized_email=normalized,
            domain=domain,
            is_business_domain=is_business,
            status="MX Available",
            syntax_valid=True,
            domain_valid=True,
            mx_available=True,
            mx_records=mx_records,
            details=(
                f"Found {len(mx_records)} MX record(s). "
                "Note: MX availability does not guarantee mailbox existence."
            ),
        )

    domain_ok = _check_domain_exists(domain)
    if domain_ok:
        return EmailValidationOutcome(
            email=raw_email,
            normalized_email=normalized,
            domain=domain,
            is_business_domain=is_business,
            status="Domain Valid",
            syntax_valid=True,
            domain_valid=True,
            mx_available=False,
            details="Domain resolves via DNS, but no MX record was found.",
        )

    if mx_completed:
        return EmailValidationOutcome(
            email=raw_email,
            normalized_email=normalized,
            domain=domain,
            is_business_domain=is_business,
            status="Invalid",
            syntax_valid=True,
            domain_valid=False,
            mx_available=False,
            details="Domain does not resolve (NXDOMAIN / no DNS records).",
        )

    return EmailValidationOutcome(
        email=raw_email,
        normalized_email=normalized,
        domain=domain,
        is_business_domain=is_business,
        status="Unknown",
        syntax_valid=True,
        domain_valid=False,
        mx_available=False,
        details="DNS/MX lookup unavailable (network offline or timeout). Syntax is valid.",
    )
