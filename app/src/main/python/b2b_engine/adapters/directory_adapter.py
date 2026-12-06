"""Public business directory listing extraction adapter."""

from __future__ import annotations

from bs4 import BeautifulSoup

from ..models import BusinessExtraction
from .base import BaseAdapter, detect_restriction, safe_fetch_html
from .website_adapter import _extract_page_signals


class DirectoryAdapter(BaseAdapter):
    name = "directory_adapter"

    def extract(
        self,
        url: str,
        source_type: str = "DIRECTORY",
        timeout_sec: float = 15.0,
        retries: int = 1,
    ) -> BusinessExtraction:
        res = BusinessExtraction(
            source_url=url,
            normalized_url=url,
            source_type=source_type,
            adapter_used=self.name,
        )

        html, status, final_url, err = safe_fetch_html(url, timeout_sec=timeout_sec, retries=retries)
        res.http_status = status

        if err and not html:
            res.extraction_status = "FAILED"
            res.status_message = err
            return res

        restriction = detect_restriction(status, html or "", final_url)
        if restriction:
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = (
                f"Directory blocked automated access: {restriction} "
                "Try extracting the company's direct official website URL instead."
            )
            return res

        if status >= 400:
            res.extraction_status = "FAILED"
            res.status_message = f"Directory returned HTTP {status}"
            return res

        soup = BeautifulSoup(html or "", "html.parser")
        emails_set = set()
        phones_set = set()
        _extract_page_signals(soup, final_url, res, emails_set, phones_set)
        res.pages_inspected = 1

        if emails_set:
            sorted_emails = sorted(emails_set)
            res.contact.all_emails = sorted_emails
            res.contact.official_email = sorted_emails[0]
            res.email_status = "Extracted"
        if phones_set:
            sorted_phones = sorted(phones_set)
            res.contact.all_phones = sorted_phones
            res.contact.public_phone = sorted_phones[0]

        if res.business_name or emails_set or phones_set:
            res.extraction_status = "SUCCESS" if (res.business_name and (emails_set or phones_set or res.full_address)) else "PARTIAL"
            res.status_message = f"Extracted public directory listing ({len(emails_set)} email(s), {len(phones_set)} phone(s))."
        else:
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = "Directory returned dynamic/restricted markup with no public structured fields."

        return res
