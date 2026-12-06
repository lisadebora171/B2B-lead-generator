"""
Dedicated zero-configuration adapters for Facebook, LinkedIn, and Google Maps.

Compliance & Accuracy Guarantee:
- Never bypass login walls, CAPTCHAs, or anti-bot restrictions.
- Never fabricate or guess missing business/contact data.
- Extract ONLY openly accessible public metadata or URL-embedded coordinates/names,
  and report restricted sources transparently.
"""

from __future__ import annotations

import re
from urllib.parse import parse_qs, unquote_plus, urlparse

from bs4 import BeautifulSoup

from ..models import BusinessExtraction
from .base import BaseAdapter, detect_restriction, record_provenance, safe_fetch_html
from .website_adapter import _clean_phone, _clean_text, _extract_page_signals


class FacebookAdapter(BaseAdapter):
    name = "facebook_adapter"

    def extract(
        self,
        url: str,
        source_type: str = "FACEBOOK_PAGE",
        timeout_sec: float = 12.0,
        retries: int = 0,
    ) -> BusinessExtraction:
        res = BusinessExtraction(
            source_url=url,
            normalized_url=url,
            source_type=source_type,
            adapter_used=self.name,
        )
        res.social.facebook_url = url
        record_provenance(res, "facebook_url", url, "url_input")

        if source_type == "FACEBOOK_PROFILE":
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = (
                "Personal Facebook profiles require authentication and are restricted from automated extraction. "
                "Use the business's official public website URL instead."
            )
            return res

        html, status, final_url, err = safe_fetch_html(url, timeout_sec=timeout_sec, retries=retries)
        res.http_status = status

        if err and not html:
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = f"Facebook page could not be accessed publicly ({err})."
            return res

        restriction = detect_restriction(status, html or "", final_url)
        if restriction:
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = (
                f"Facebook requires login/authorized access for this page ({restriction}). "
                "No data was fabricated."
            )
            return res

        soup = BeautifulSoup(html or "", "html.parser")
        og_title = soup.find("meta", attrs={"property": "og:title"})
        og_desc = soup.find("meta", attrs={"property": "og:description"})
        title_val = _clean_text(og_title["content"], 140) if og_title and og_title.get("content") else ""
        desc_val = _clean_text(og_desc["content"], 500) if og_desc and og_desc.get("content") else ""

        # Check if Facebook served a generic login prompt title
        if not title_val or title_val.lower() in ("facebook", "log in or sign up to view", "log into facebook"):
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = (
                "Facebook returned a login gate in zero-config mode. Login walls are never bypassed. "
                "Paste the business's official website URL to extract full details."
            )
            return res

        res.business_name = re.sub(r"\s*[|\-]\s*Facebook$", "", title_val, flags=re.I).strip()
        res.company_name = res.business_name
        record_provenance(res, "business_name", final_url, "meta_og")
        if desc_val:
            res.business_description = desc_val
            record_provenance(res, "business_description", final_url, "meta_og")

        emails_set = set()
        phones_set = set()
        _extract_page_signals(soup, final_url, res, emails_set, phones_set)
        if emails_set:
            res.contact.all_emails = sorted(emails_set)
            res.contact.official_email = res.contact.all_emails[0]
            res.email_status = "Extracted"
        if phones_set:
            res.contact.all_phones = sorted(phones_set)
            res.contact.public_phone = res.contact.all_phones[0]

        res.pages_inspected = 1
        res.extraction_status = "PARTIAL"
        res.status_message = (
            "Collected openly available Facebook OpenGraph metadata only. "
            "Full page contact fields require authorized Meta access or the official website URL."
        )
        return res


class LinkedInAdapter(BaseAdapter):
    name = "linkedin_adapter"

    def extract(
        self,
        url: str,
        source_type: str = "LINKEDIN_COMPANY",
        timeout_sec: float = 12.0,
        retries: int = 0,
    ) -> BusinessExtraction:
        res = BusinessExtraction(
            source_url=url,
            normalized_url=url,
            source_type=source_type,
            adapter_used=self.name,
        )
        res.social.linkedin_url = url
        record_provenance(res, "linkedin_url", url, "url_input")

        if source_type == "LINKEDIN_PROFILE":
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = (
                "Personal LinkedIn profile scraping is restricted and not supported without authorized access or user-provided exports. "
                "No personal data was fabricated."
            )
            return res

        # Extract company slug cleanly for reference without fabricating unverified fields
        html, status, final_url, err = safe_fetch_html(url, timeout_sec=timeout_sec, retries=retries)
        res.http_status = status

        if err and not html:
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = f"LinkedIn company page is not accessible directly ({err})."
            return res

        restriction = detect_restriction(status, html or "", final_url)
        if restriction or status in (999, 403, 401, 429):
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = (
                "LinkedIn restricts direct automated access (authwall/HTTP 999) in zero-config mode. "
                "Platform restrictions are respected and not bypassed. Use the company's official website URL."
            )
            return res

        soup = BeautifulSoup(html or "", "html.parser")
        og_title = soup.find("meta", attrs={"property": "og:title"})
        og_desc = soup.find("meta", attrs={"property": "og:description"})
        title_val = _clean_text(og_title["content"], 140) if og_title and og_title.get("content") else ""

        if not title_val or any(tok in title_val.lower() for tok in ("sign in", "sign up", "linkedin login", "security verification")):
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = (
                "LinkedIn served an authentication gate. Restrictions are not bypassed. "
                "Provide the company's official website URL for full extraction."
            )
            return res

        clean_name = re.sub(r"\s*[|\-]\s*LinkedIn$", "", title_val, flags=re.I).strip()
        res.business_name = clean_name
        res.company_name = clean_name
        record_provenance(res, "business_name", final_url, "meta_og")

        if og_desc and og_desc.get("content"):
            res.business_description = _clean_text(og_desc["content"], 500)
            record_provenance(res, "business_description", final_url, "meta_og")

        res.pages_inspected = 1
        res.extraction_status = "PARTIAL"
        res.status_message = (
            "Extracted openly returned public LinkedIn metadata only. "
            "Full organization fields require authorized LinkedIn API access or official website URL."
        )
        return res


class GoogleMapsAdapter(BaseAdapter):
    name = "google_maps_adapter"

    COORD_RE = re.compile(r"@(-?\d+\.\d+),(-?\d+\.\d+)")
    PLACE_RE = re.compile(r"/maps/place/([^/@?]+)")

    def extract(
        self,
        url: str,
        source_type: str = "GOOGLE_MAPS",
        timeout_sec: float = 12.0,
        retries: int = 0,
    ) -> BusinessExtraction:
        res = BusinessExtraction(
            source_url=url,
            normalized_url=url,
            source_type=source_type,
            adapter_used=self.name,
            google_maps_url=url,
        )
        record_provenance(res, "google_maps_url", url, "url_input")

        html, status, final_url, err = safe_fetch_html(url, timeout_sec=timeout_sec, retries=retries)
        res.http_status = status
        target_url = final_url or url
        res.google_maps_url = target_url

        # Parse publicly embedded place name & coordinates from URL (works for resolved short links too!)
        place_match = self.PLACE_RE.search(target_url)
        if place_match:
            decoded = unquote_plus(place_match.group(1)).strip()
            if decoded and decoded.lower() != "data":
                res.business_name = _clean_text(decoded, 160)
                res.company_name = res.business_name
                record_provenance(res, "business_name", target_url, "maps_url_parse")
        else:
            qs = parse_qs(urlparse(target_url).query)
            q_val = (qs.get("q") or qs.get("query") or [""])[0].strip()
            if q_val and not re.match(r"^-?\d+\.\d+,\s*-?\d+\.\d+$", q_val):
                res.business_name = _clean_text(q_val, 160)
                res.company_name = res.business_name
                record_provenance(res, "business_name", target_url, "maps_url_query")

        coord_match = self.COORD_RE.search(target_url)
        if coord_match:
            try:
                res.latitude = float(coord_match.group(1))
                res.longitude = float(coord_match.group(2))
                record_provenance(res, "coordinates", target_url, "maps_url_parse")
            except ValueError:
                pass

        # Parse openly returned OpenGraph tags if Google returned them (no JS rendering/CAPTCHA bypass)
        if html and status == 200 and not detect_restriction(status, html, target_url):
            soup = BeautifulSoup(html, "html.parser")
            og_title = soup.find("meta", attrs={"property": "og:title"})
            og_desc = soup.find("meta", attrs={"property": "og:description"})
            if og_title and og_title.get("content") and not res.business_name:
                t = _clean_text(og_title["content"], 160)
                if t.lower() not in ("google maps", "before you continue to google maps"):
                    parts = t.split("·")
                    res.business_name = parts[0].strip()
                    res.company_name = res.business_name
                    record_provenance(res, "business_name", target_url, "meta_og")
                    if len(parts) > 1 and not res.full_address:
                        res.full_address = parts[1].strip()
                        record_provenance(res, "full_address", target_url, "meta_og")
            if og_desc and og_desc.get("content"):
                desc = _clean_text(og_desc["content"], 400)
                if "google maps" not in desc.lower() and not res.business_category:
                    res.business_description = desc
                    rating_match = re.search(r"★+\s*·\s*([^·]+)", desc)
                    if rating_match:
                        res.business_category = rating_match.group(1).strip()
            res.pages_inspected = 1

        if res.business_name or (res.latitude is not None and res.longitude is not None):
            res.extraction_status = "PARTIAL"
            res.status_message = (
                "Parsed Google Maps URL/metadata in zero-config mode. "
                "Phone/email/full profile require the business's official website URL (no API key configured)."
            )
        else:
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = (
                f"Google Maps dynamic listing could not be parsed without API credentials"
                f"{f' ({err})' if err else ''}. Paste the business's official website URL for full extraction."
            )

        return res
