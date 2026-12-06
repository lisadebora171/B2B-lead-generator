"""Base adapter contract and safe HTTPX fetch utilities with SSRF checks."""

from __future__ import annotations

import time
from abc import ABC, abstractmethod
from typing import Optional, Tuple
from urllib.parse import urljoin

import httpx

from ..models import BusinessExtraction, FieldProvenance, utc_now_iso
from ..security import validate_url_dns_safe

DEFAULT_HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
        "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36 "
        "B2BDataCollectorPro/1.0"
    ),
    "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "Accept-Language": "en-US,en;q=0.9",
    "Cache-Control": "no-cache",
}

MAX_RESPONSE_BYTES = 2 * 1024 * 1024  # 2 MB cap to protect mid-range Android memory
MAX_REDIRECTS = 5

CAPTCHA_HINTS = (
    "captcha", "cf-browser-verification", "just a moment...",
    "attention required! | cloudflare", "verify you are human",
    "are you a robot", "access denied", "bot protection",
    "recaptcha", "hcaptcha", "perimeterx", "datadome",
)


def detect_restriction(status_code: int, html: str, final_url: str = "") -> Optional[str]:
    """Detect HTTP restrictions, login walls, or anti-bot challenges honestly."""
    if status_code == 999:
        return "Platform returned HTTP 999 (automated access restricted)."
    if status_code == 401:
        return "Authentication required (HTTP 401). Login is not bypassed."
    if status_code == 403:
        return "Access forbidden by host or WAF (HTTP 403)."
    if status_code == 429:
        return "Rate limited by remote host (HTTP 429). Retry later."

    lower_url = (final_url or "").lower()
    if any(tok in lower_url for tok in ("/login", "/signin", "/authwall", "checkpoint/challenge", "/uas/login")):
        return "Redirected to platform login/authentication wall. Login is not bypassed."

    sample = (html or "")[:12000].lower()
    if status_code in (200, 403, 503):
        if "just a moment..." in sample and "cloudflare" in sample:
            return "Cloudflare browser challenge detected. Anti-bot controls are not bypassed."
        if "cf-browser-verification" in sample or "attention required! | cloudflare" in sample:
            return "Cloudflare protection page detected."
        if "verify you are human" in sample and "captcha" in sample:
            return "CAPTCHA challenge detected. CAPTCHAs are not bypassed."
    return None


def safe_fetch_html(
    url: str,
    timeout_sec: float = 15.0,
    retries: int = 1,
) -> Tuple[Optional[str], int, str, str]:
    """
    Fetch public HTML with SSRF DNS validation on initial URL and every redirect hop.
    Returns (html_text_or_none, status_code, final_url, error_message).
    """
    last_err = ""
    attempts = max(1, retries + 1)

    for attempt in range(attempts):
        current_url = url
        try:
            with httpx.Client(
                headers=DEFAULT_HEADERS,
                timeout=httpx.Timeout(timeout_sec, connect=min(10.0, timeout_sec)),
                follow_redirects=False,
                verify=True,
            ) as client:
                for _ in range(MAX_REDIRECTS + 1):
                    ok, reason = validate_url_dns_safe(current_url)
                    if not ok:
                        return None, 0, current_url, reason

                    with client.stream("GET", current_url) as resp:
                        status = resp.status_code
                        if status in (301, 302, 303, 307, 308):
                            loc = resp.headers.get("location", "").strip()
                            if not loc:
                                return None, status, current_url, f"Redirect HTTP {status} missing Location header"
                            current_url = urljoin(current_url, loc)
                            continue

                        content_type = (resp.headers.get("content-type") or "").lower()
                        if content_type and not any(
                            ct in content_type for ct in ("text/html", "application/xhtml", "text/plain", "application/xml")
                        ):
                            return None, status, current_url, f"Unsupported content-type '{content_type}'"

                        chunks = []
                        total = 0
                        for chunk in resp.iter_bytes():
                            total += len(chunk)
                            if total > MAX_RESPONSE_BYTES:
                                chunks.append(chunk[: MAX_RESPONSE_BYTES - (total - len(chunk))])
                                break
                            chunks.append(chunk)

                        raw_bytes = b"".join(chunks)
                        encoding = resp.encoding or "utf-8"
                        try:
                            text = raw_bytes.decode(encoding, errors="replace")
                        except LookupError:
                            text = raw_bytes.decode("utf-8", errors="replace")

                        return text, status, current_url, ""

                return None, 0, current_url, f"Exceeded maximum redirects ({MAX_REDIRECTS})"

        except httpx.TimeoutException:
            last_err = f"Request timed out after {timeout_sec:.0f}s"
        except httpx.ConnectError as exc:
            last_err = f"Connection failed: {exc}"
        except httpx.HTTPError as exc:
            last_err = f"HTTP error: {exc}"
        except Exception as exc:
            last_err = f"Unexpected fetch error: {exc}"

        if attempt < attempts - 1:
            time.sleep(min(2.0, 0.6 * (attempt + 1)))

    return None, 0, url, last_err


def record_provenance(
    extraction: BusinessExtraction,
    field_name: str,
    source_url: str,
    method: str = "html_parse",
    status: str = "Extracted",
) -> None:
    if field_name not in extraction.provenance:
        extraction.provenance[field_name] = FieldProvenance(
            source_url=source_url,
            extraction_timestamp=utc_now_iso(),
            extraction_method=method,
            verification_status=status,
        )


class BaseAdapter(ABC):
    name: str = "base_adapter"

    @abstractmethod
    def extract(
        self,
        url: str,
        source_type: str,
        timeout_sec: float = 15.0,
        retries: int = 1,
    ) -> BusinessExtraction:
        """Extract publicly available business fields for the given URL."""
        raise NotImplementedError
