"""Intelligent URL normalization, validation, deduplication, and source classification."""

from __future__ import annotations

import csv
import io
import re
from typing import Dict, List, Tuple
from urllib.parse import parse_qsl, urlencode, urlparse, urlunparse

from .models import ClassifiedUrl
from .security import validate_url_syntax_safe

MAX_URLS_PER_JOB = 500

TRACKING_PARAMS = {
    "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
    "fbclid", "gclid", "msclkid", "mc_cid", "mc_eid", "ref", "trk",
    "igsh", "igshid", "_ga", "_gl", "si",
}

DIRECTORY_DOMAINS = {
    "yelp.com", "yellowpages.com", "bbb.org", "crunchbase.com", "clutch.co",
    "g2.com", "capterra.com", "trustpilot.com", "foursquare.com", "manta.com",
    "dnb.com", "kompass.com", "europages.com", "hotfrog.com", "angieslist.com",
    "angi.com", "thumbtack.com", "glassdoor.com", "indeed.com", "zoominfo.com",
    "apollo.io", "opencorporates.com", "yell.com", "pagesjaunes.fr",
    "justdial.com", "indiamart.com", "sulekha.com", "truelocal.com.au",
}

CONTACT_PATH_HINTS = ("/contact", "/contact-us", "/contactus", "/get-in-touch", "/reach-us", "/support/contact")
ABOUT_PATH_HINTS = ("/about", "/about-us", "/aboutus", "/company", "/who-we-are", "/our-story", "/our-team", "/team")

SOURCE_TO_ADAPTER = {
    "WEBSITE": "website_adapter",
    "CONTACT_PAGE": "website_adapter",
    "ABOUT_PAGE": "website_adapter",
    "DIRECTORY": "directory_adapter",
    "FACEBOOK_PAGE": "facebook_adapter",
    "FACEBOOK_PROFILE": "facebook_adapter",
    "LINKEDIN_COMPANY": "linkedin_adapter",
    "LINKEDIN_PROFILE": "linkedin_adapter",
    "GOOGLE_MAPS": "google_maps_adapter",
    "GOOGLE_MAPS_SHORT": "google_maps_adapter",
    "INVALID": "none",
}

URL_SPLIT_RE = re.compile(r"[\r\n\t,;]+")


def normalize_url(raw: str) -> str:
    """Normalize raw URL string: trim, default to https, lowercase host, drop tracking params."""
    text = (raw or "").strip().strip('"').strip("'").strip("<>()[]")
    if not text:
        return ""

    # Remove leading bullets or numbering (e.g. "1. example.com" or "- https://...")
    text = re.sub(r"^\s*(?:[-*•]+|\d+[.)])\s+", "", text)
    text = text.strip()
    if not text:
        return ""

    if not re.match(r"^[a-zA-Z][a-zA-Z0-9+.-]*://", text):
        if "." in text and " " not in text and "@" not in text:
            text = "https://" + text

    try:
        parsed = urlparse(text)
    except Exception:
        return text

    scheme = (parsed.scheme or "https").lower()
    host = (parsed.hostname or "").lower().rstrip(".")
    if not host:
        return text

    netloc = host
    if parsed.port and not ((scheme == "http" and parsed.port == 80) or (scheme == "https" and parsed.port == 443)):
        netloc = f"{host}:{parsed.port}"

    path = re.sub(r"/{2,}", "/", parsed.path or "")
    if path == "/":
        path = ""
    elif path.endswith("/") and len(path) > 1:
        path = path.rstrip("/")

    # Strip tracking query parameters while keeping meaningful ones (e.g. Google Maps/FB id)
    if parsed.query:
        kept = [
            (k, v)
            for k, v in parse_qsl(parsed.query, keep_blank_values=False)
            if k.lower() not in TRACKING_PARAMS
        ]
        query = urlencode(kept, doseq=True)
    else:
        query = ""

    return urlunparse((scheme, netloc, path, "", query, ""))


def extract_root_domain(host: str) -> str:
    host = (host or "").lower().strip().rstrip(".")
    if host.startswith("www."):
        host = host[4:]
    if host.startswith("m."):
        host = host[2:]
    if host.startswith("mobile."):
        host = host[7:]
    return host


def classify_single_url(raw_url: str) -> ClassifiedUrl:
    """Validate and classify a single URL into its platform/source type."""
    normalized = normalize_url(raw_url)
    ok, reason = validate_url_syntax_safe(normalized)
    if not ok:
        return ClassifiedUrl(
            raw_url=raw_url.strip(),
            normalized_url=normalized,
            source_type="INVALID",
            adapter_name="none",
            is_valid=False,
            error_reason=reason,
        )

    parsed = urlparse(normalized)
    host = (parsed.hostname or "").lower()
    root = extract_root_domain(host)
    path = (parsed.path or "").lower()
    query = (parsed.query or "").lower()

    source_type = "WEBSITE"

    # Google Maps short links
    if root in ("maps.app.goo.gl", "g.page") or (root == "goo.gl" and path.startswith("/maps")):
        source_type = "GOOGLE_MAPS_SHORT"
    # Full Google Maps URLs
    elif (
        (host.startswith("maps.google.") or (re.match(r"^(?:www\.)?google\.[a-z.]+$", host) and path.startswith("/maps")))
        or root == "maps.google.com"
    ):
        source_type = "GOOGLE_MAPS"
    # Facebook
    elif root in ("facebook.com", "fb.com", "fb.me") or root.endswith(".facebook.com"):
        if path.startswith("/profile.php") or path.startswith("/people/"):
            source_type = "FACEBOOK_PROFILE"
        else:
            source_type = "FACEBOOK_PAGE"
    # LinkedIn
    elif root == "linkedin.com" or root.endswith(".linkedin.com"):
        if path.startswith("/in/") or path.startswith("/pub/"):
            source_type = "LINKEDIN_PROFILE"
        elif path.startswith("/company/") or path.startswith("/school/") or path.startswith("/showcase/"):
            source_type = "LINKEDIN_COMPANY"
        else:
            source_type = "LINKEDIN_COMPANY"
    # Public Business Directories
    elif any(root == d or root.endswith("." + d) for d in DIRECTORY_DOMAINS):
        source_type = "DIRECTORY"
    # Contact / About subpages on standard websites
    elif any(path == h or path.startswith(h + "/") or path.endswith(h) for h in CONTACT_PATH_HINTS):
        source_type = "CONTACT_PAGE"
    elif any(path == h or path.startswith(h + "/") or path.endswith(h) for h in ABOUT_PATH_HINTS):
        source_type = "ABOUT_PAGE"
    else:
        source_type = "WEBSITE"

    return ClassifiedUrl(
        raw_url=raw_url.strip(),
        normalized_url=normalized,
        domain=root,
        source_type=source_type,
        adapter_name=SOURCE_TO_ADAPTER[source_type],
        is_valid=True,
        error_reason="",
    )


def parse_bulk_text(raw_text: str, max_limit: int = MAX_URLS_PER_JOB) -> Tuple[List[str], bool]:
    """Extract raw candidate tokens from pasted text or TXT file."""
    if not raw_text:
        return [], False
    tokens: List[str] = []
    for part in URL_SPLIT_RE.split(raw_text):
        cleaned = part.strip()
        if not cleaned or cleaned.startswith("#"):
            continue
        # Handle space-separated URLs on a single line if clearly multiple URLs
        if " " in cleaned and ("http://" in cleaned or "https://" in cleaned):
            found = re.findall(r"https?://[^\s,;\t\"'<>]+", cleaned)
            if found:
                tokens.extend(found)
                continue
        tokens.append(cleaned)

    truncated = len(tokens) > max_limit
    return tokens[:max_limit], truncated


def parse_csv_content(csv_text: str, max_limit: int = MAX_URLS_PER_JOB) -> Tuple[List[str], bool]:
    """Extract URLs from CSV file content (auto-detecting URL column or scanning all cells)."""
    if not csv_text:
        return [], False
    reader = csv.reader(io.StringIO(csv_text))
    rows = list(reader)
    if not rows:
        return [], False

    header_hints = {"url", "urls", "website", "websites", "link", "links", "domain", "site", "source_url"}
    url_col_idx = None
    start_row = 0

    first_row_lower = [c.strip().lower() for c in rows[0]]
    for idx, col in enumerate(first_row_lower):
        if col in header_hints:
            url_col_idx = idx
            start_row = 1
            break

    candidates: List[str] = []
    for row in rows[start_row:]:
        if not row:
            continue
        if url_col_idx is not None and url_col_idx < len(row):
            val = row[url_col_idx].strip()
            if val:
                candidates.append(val)
        else:
            for cell in row:
                val = cell.strip()
                if val and ("." in val) and (" " not in val) and ("@" not in val):
                    candidates.append(val)
                    break

    truncated = len(candidates) > max_limit
    return candidates[:max_limit], truncated


def analyze_url_list(raw_urls: List[str], deduplicate: bool = False) -> Dict:
    """Classify a list of URLs and compute complete statistics."""
    seen = set()
    items: List[Dict] = []

    stats = {
        "total": 0,
        "valid": 0,
        "invalid": 0,
        "duplicate": 0,
        "website": 0,
        "facebook": 0,
        "linkedin": 0,
        "google_maps": 0,
        "other": 0,
    }

    for raw in raw_urls:
        raw_clean = (raw or "").strip()
        if not raw_clean:
            continue
        classified = classify_single_url(raw_clean)
        dedup_key = classified.normalized_url.lower() if classified.is_valid else raw_clean.lower()

        is_dup = dedup_key in seen
        classified.is_duplicate = is_dup
        if not is_dup:
            seen.add(dedup_key)

        stats["total"] += 1
        if is_dup:
            stats["duplicate"] += 1
            if deduplicate:
                continue

        if classified.is_valid:
            if not is_dup:
                stats["valid"] += 1
            st = classified.source_type
            if st in ("WEBSITE", "CONTACT_PAGE", "ABOUT_PAGE"):
                stats["website"] += 1
            elif st in ("FACEBOOK_PAGE", "FACEBOOK_PROFILE"):
                stats["facebook"] += 1
            elif st in ("LINKEDIN_COMPANY", "LINKEDIN_PROFILE"):
                stats["linkedin"] += 1
            elif st in ("GOOGLE_MAPS", "GOOGLE_MAPS_SHORT"):
                stats["google_maps"] += 1
            else:
                stats["other"] += 1
        else:
            stats["invalid"] += 1

        items.append(classified.dict())

    return {
        "items": items,
        "stats": stats,
    }
