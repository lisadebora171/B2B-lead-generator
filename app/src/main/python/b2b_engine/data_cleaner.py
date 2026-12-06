"""
Intelligent Data Cleaning & Quality Scoring Engine.

Strict accuracy rule:
- Never merge businesses based solely on similar names.
- Duplicate detection relies strictly on exact normalized website domain,
  exact normalized email, or exact normalized phone digits.
"""

from __future__ import annotations

import re
from collections import defaultdict
from typing import Dict, List
from urllib.parse import urlparse

from .email_validator import check_syntax, normalize_email
from .url_classifier import extract_root_domain, normalize_url

LEGAL_SUFFIX_MAP = {
    "llc": "LLC",
    "inc": "Inc.",
    "inc.": "Inc.",
    "ltd": "Ltd.",
    "ltd.": "Ltd.",
    "corp": "Corp.",
    "corp.": "Corp.",
    "co": "Co.",
    "co.": "Co.",
    "gmbh": "GmbH",
    "plc": "PLC",
    "pvt": "Pvt.",
    "llp": "LLP",
    "sa": "S.A.",
}


def normalize_company_name(name: str) -> str:
    if not name:
        return ""
    cleaned = re.sub(r"\s+", " ", name).strip()
    cleaned = cleaned.strip("|•—–-:,")
    if not cleaned:
        return ""
    # Fix all-caps or all-lowercase names conservatively
    if cleaned.isupper() or cleaned.islower():
        words = cleaned.split(" ")
        fixed = []
        for w in words:
            low = w.lower()
            if low in LEGAL_SUFFIX_MAP:
                fixed.append(LEGAL_SUFFIX_MAP[low])
            elif len(w) <= 3 and cleaned.isupper():
                fixed.append(w)
            else:
                fixed.append(w.capitalize())
        cleaned = " ".join(fixed)
    return cleaned


def normalize_phone_display(phone: str) -> str:
    if not phone:
        return ""
    raw = phone.strip()
    has_plus = raw.startswith("+") or raw.startswith("00")
    digits = re.sub(r"\D", "", raw)
    if raw.startswith("00") and len(digits) > 8:
        digits = digits[2:]
        has_plus = True
    if len(digits) < 7 or len(digits) > 15:
        return raw
    if has_plus:
        return "+" + digits
    if len(digits) == 10:
        return f"({digits[:3]}) {digits[3:6]}-{digits[6:]}"
    return digits


def phone_digits_key(phone: str) -> str:
    digits = re.sub(r"\D", "", phone or "")
    if len(digits) < 7:
        return ""
    return digits[-10:] if len(digits) >= 10 else digits


def compute_quality_score(rec: Dict) -> int:
    """Compute a deterministic 0–100 B2B record completeness & verification score."""
    score = 0
    if (rec.get("business_name") or "").strip():
        score += 18
    if (rec.get("website") or "").strip():
        score += 12
    if (rec.get("business_email") or "").strip():
        score += 20
        es = (rec.get("email_status") or "").strip()
        if es == "MX Available":
            score += 10
        elif es == "Domain Valid":
            score += 6
        elif es == "Syntax Valid":
            score += 3
    if (rec.get("phone_number") or "").strip():
        score += 12
    if (rec.get("full_address") or "").strip() or (rec.get("city") or "").strip():
        score += 8
    if (rec.get("country") or "").strip():
        score += 4
    if (rec.get("industry") or "").strip() or (rec.get("business_category") or "").strip():
        score += 6
    if any((rec.get(k) or "").strip() for k in ("facebook_url", "linkedin_url", "instagram_url", "google_maps_url")):
        score += 6
    if (rec.get("first_name") or "").strip() and (rec.get("job_title") or "").strip():
        score += 4
    return min(100, score)


def detect_duplicate_groups(records: List[Dict]) -> List[Dict]:
    """
    Detect duplicate business records using STRICT identifier matching:
    1. Exact normalized website root domain
    2. Exact normalized business email
    3. Exact normalized phone digits (10+ digits)
    Does NOT merge or flag based solely on similar business names.
    """
    by_domain: Dict[str, List[int]] = defaultdict(list)
    by_email: Dict[str, List[int]] = defaultdict(list)
    by_phone: Dict[str, List[int]] = defaultdict(list)
    rec_map: Dict[int, Dict] = {}

    for rec in records:
        rid = int(rec["id"])
        rec_map[rid] = rec
        website = (rec.get("website") or "").strip()
        if website:
            host = extract_root_domain(urlparse(normalize_url(website)).hostname or "")
            if host and host not in ("facebook.com", "linkedin.com", "google.com", "maps.google.com"):
                by_domain[host].append(rid)
        email = normalize_email(rec.get("business_email") or "")
        if email and "@" in email:
            by_email[email].append(rid)
        pk = phone_digits_key(rec.get("phone_number") or "")
        if len(pk) >= 10:
            by_phone[pk].append(rid)

    groups: List[Dict] = []
    seen_sets = set()

    def _add_groups(index: Dict[str, List[int]], reason: str) -> None:
        for key, ids in index.items():
            uniq = sorted(set(ids))
            if len(uniq) < 2:
                continue
            sig = (reason, tuple(uniq))
            if sig in seen_sets:
                continue
            seen_sets.add(sig)
            groups.append({
                "match_type": reason,
                "match_key": key,
                "record_ids": uniq,
                "business_names": [rec_map[i].get("business_name") or "N/A" for i in uniq],
                "source_urls": [rec_map[i].get("source_url") or "" for i in uniq],
            })

    _add_groups(by_domain, "EXACT_DOMAIN")
    _add_groups(by_email, "EXACT_EMAIL")
    _add_groups(by_phone, "EXACT_PHONE")
    return groups


def analyze_missing_and_invalid(records: List[Dict]) -> Dict:
    total = len(records)
    if total == 0:
        return {
            "total_records": 0,
            "avg_quality_score": 0,
            "high_quality_count": 0,
            "medium_quality_count": 0,
            "low_quality_count": 0,
            "missing_email": 0,
            "missing_phone": 0,
            "missing_address": 0,
            "missing_industry": 0,
            "missing_name": 0,
            "invalid_emails": 0,
            "duplicate_email_count": 0,
        }

    scores = []
    missing_email = missing_phone = missing_address = missing_industry = missing_name = 0
    invalid_emails = 0
    email_counts: Dict[str, int] = defaultdict(int)

    for r in records:
        s = compute_quality_score(r)
        scores.append(s)
        name = (r.get("business_name") or "").strip()
        email = normalize_email(r.get("business_email") or "")
        phone = (r.get("phone_number") or "").strip()
        addr = (r.get("full_address") or "").strip()
        ind = (r.get("industry") or "").strip() or (r.get("business_category") or "").strip()

        if not name:
            missing_name += 1
        if not email:
            missing_email += 1
        else:
            email_counts[email] += 1
            ok, _ = check_syntax(email)
            if not ok or r.get("email_status") == "Invalid":
                invalid_emails += 1
        if not phone:
            missing_phone += 1
        if not addr:
            missing_address += 1
        if not ind:
            missing_industry += 1

    dup_email_count = sum(c - 1 for c in email_counts.values() if c > 1)
    return {
        "total_records": total,
        "avg_quality_score": round(sum(scores) / total),
        "high_quality_count": sum(1 for s in scores if s >= 70),
        "medium_quality_count": sum(1 for s in scores if 40 <= s < 70),
        "low_quality_count": sum(1 for s in scores if s < 40),
        "missing_email": missing_email,
        "missing_phone": missing_phone,
        "missing_address": missing_address,
        "missing_industry": missing_industry,
        "missing_name": missing_name,
        "invalid_emails": invalid_emails,
        "duplicate_email_count": dup_email_count,
    }
