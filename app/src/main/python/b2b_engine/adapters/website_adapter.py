"""Public business website multi-page extraction adapter using BeautifulSoup4 & HTTPX."""

from __future__ import annotations

import json
import re
from typing import Dict, List, Set, Tuple
from urllib.parse import urljoin, urlparse

from bs4 import BeautifulSoup

from ..models import BusinessExtraction
from .base import BaseAdapter, detect_restriction, record_provenance, safe_fetch_html

EMAIL_RE = re.compile(r"\b[a-zA-Z0-9._%+\-]{1,64}@[a-zA-Z0-9.\-]{1,253}\.[a-zA-Z]{2,24}\b")
PHONE_RE = re.compile(
    r"(?:(?:\+|00)[1-9]\d{0,3}[\s.\-()]*)?(?:\(?\d{2,4}\)?[\s.\-]*)\d{3,4}[\s.\-]*\d{3,4}(?:[\s.\-]*\d{1,3})?"
)

IGNORED_EMAIL_DOMAINS = {
    "example.com", "example.org", "example.net", "domain.com", "yourdomain.com",
    "email.com", "sentry.io", "sentry-next.wixpress.com", "wixpress.com",
    "w3.org", "schema.org", "googleapis.com", "googleusercontent.com",
    "apple.com", "placeholder.com", "test.com",
}

IGNORED_EMAIL_EXTENSIONS = (
    ".png", ".jpg", ".jpeg", ".gif", ".svg", ".webp", ".ico", ".css", ".js", ".woff", ".woff2", ".pdf",
)

GENERIC_EMAIL_PREFIXES = (
    "info@", "contact@", "hello@", "support@", "sales@", "office@", "admin@",
    "help@", "enquiries@", "inquiries@", "general@", "team@", "mail@", "service@",
)

KEY_SUBPAGE_PATTERNS = (
    ("contact", ("contact", "contact-us", "contactus", "get-in-touch", "reach-us")),
    ("about", ("about", "about-us", "aboutus", "company", "who-we-are", "company-profile", "overview")),
    ("team", ("team", "our-team", "leadership", "management", "executives", "founders", "people")),
    ("services", ("services", "solutions", "products", "what-we-do")),
)

INDUSTRY_KEYWORDS = {
    "Software & Technology": ("software", "saas", "cloud", "technology", "ai ", "cybersecurity", "app development", "it services"),
    "Marketing & Advertising": ("marketing", "seo", "digital agency", "branding", "advertising", "social media"),
    "Finance & Accounting": ("accounting", "financial", "fintech", "banking", "tax", "investment", "wealth", "insurance"),
    "Healthcare & Medical": ("healthcare", "medical", "clinic", "hospital", "dental", "pharma", "biotech", "wellness"),
    "Legal Services": ("law firm", "attorney", "legal", "lawyer", "litigation", "counsel"),
    "Real Estate & Construction": ("real estate", "property", "construction", "architecture", "contractor", "housing"),
    "Manufacturing & Industrial": ("manufacturing", "industrial", "factory", "engineering", "machinery", "automation"),
    "E-Commerce & Retail": ("ecommerce", "e-commerce", "retail", "store", "shop", "wholesale"),
    "Logistics & Supply Chain": ("logistics", "freight", "shipping", "supply chain", "warehousing", "transport"),
    "Education & Training": ("education", "university", "academy", "training", "school", "learning", "courses"),
    "Hospitality & Food": ("restaurant", "hotel", "hospitality", "catering", "coffee", "bakery", "travel"),
    "Consulting": ("consulting", "consultancy", "advisory", "strategy"),
}

MAX_SUBPAGES = 3


def _clean_text(val: str, max_len: int = 500) -> str:
    if not val:
        return ""
    cleaned = re.sub(r"\s+", " ", val).strip()
    return cleaned[:max_len]


def _is_valid_extracted_email(email: str) -> bool:
    e = email.strip().lower()
    if len(e) < 6 or len(e) > 120 or "@" not in e:
        return False
    if any(e.endswith(ext) for ext in IGNORED_EMAIL_EXTENSIONS):
        return False
    local, domain = e.rsplit("@", 1)
    if not local or not domain or "." not in domain:
        return False
    if domain in IGNORED_EMAIL_DOMAINS or domain.startswith("noreply"):
        return False
    if local in ("noreply", "no-reply", "donotreply", "mailer-daemon", "postmaster"):
        return False
    return True


def _clean_phone(raw: str) -> str:
    raw = (raw or "").strip()
    if not raw:
        return ""
    has_plus = raw.startswith("+") or raw.startswith("00")
    digits = re.sub(r"\D", "", raw)
    if raw.startswith("00") and len(digits) > 8:
        digits = digits[2:]
        has_plus = True
    # Filter obvious non-phone numbers (dates, years, tiny ids, huge tracking numbers)
    if len(digits) < 7 or len(digits) > 15:
        return ""
    if re.match(r"^(19|20)\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])$", digits):
        return ""
    if len(set(digits)) <= 2:
        return ""
    if has_plus:
        return "+" + digits
    return re.sub(r"\s+", " ", raw).strip()


def _extract_json_ld_objects(soup: BeautifulSoup) -> List[Dict]:
    objects: List[Dict] = []
    for script in soup.find_all("script", attrs={"type": re.compile(r"ld\+json", re.I)}):
        content = script.string or script.get_text() or ""
        content = content.strip()
        if not content:
            continue
        try:
            data = json.loads(content)
        except Exception:
            continue
        _flatten_json_ld(data, objects)
    return objects


def _flatten_json_ld(node, out: List[Dict]) -> None:
    if isinstance(node, list):
        for item in node:
            _flatten_json_ld(item, out)
    elif isinstance(node, dict):
        if "@graph" in node and isinstance(node["@graph"], list):
            _flatten_json_ld(node["@graph"], out)
        out.append(node)


def _node_types(node: Dict) -> Set[str]:
    t = node.get("@type")
    if isinstance(t, str):
        return {t.lower()}
    if isinstance(t, list):
        return {str(x).lower() for x in t}
    return set()


def _infer_industry(text: str) -> str:
    sample = (text or "").lower()
    if not sample:
        return ""
    best = ""
    best_hits = 0
    for industry, keywords in INDUSTRY_KEYWORDS.items():
        hits = sum(1 for kw in keywords if kw in sample)
        if hits > best_hits:
            best_hits = hits
            best = industry
    return best if best_hits >= 1 else ""


def _parse_social_link(href: str, res: BusinessExtraction, page_url: str) -> None:
    if not href or not href.startswith("http"):
        return
    lower = href.lower()
    # Skip share/intent links
    if any(x in lower for x in ("sharer.php", "share?", "intent/tweet", "/dialog/", "plugins/")):
        return
    parsed = urlparse(href)
    host = (parsed.hostname or "").lower()
    if host.startswith("www."):
        host = host[4:]

    if host in ("facebook.com", "fb.com") and not res.social.facebook_url:
        if len(parsed.path.strip("/")) >= 2:
            res.social.facebook_url = href.split("?")[0].rstrip("/")
            record_provenance(res, "facebook_url", page_url, "anchor_link")
    elif host == "linkedin.com" and not res.social.linkedin_url:
        if "/company/" in lower or "/school/" in lower:
            res.social.linkedin_url = href.split("?")[0].rstrip("/")
            record_provenance(res, "linkedin_url", page_url, "anchor_link")
    elif host == "instagram.com" and not res.social.instagram_url:
        if len(parsed.path.strip("/")) >= 2 and "/p/" not in lower:
            res.social.instagram_url = href.split("?")[0].rstrip("/")
            record_provenance(res, "instagram_url", page_url, "anchor_link")
    elif host in ("twitter.com", "x.com") and not res.social.twitter_url:
        if len(parsed.path.strip("/")) >= 2 and "/status/" not in lower:
            res.social.twitter_url = href.split("?")[0].rstrip("/")
            record_provenance(res, "twitter_url", page_url, "anchor_link")
    elif host in ("youtube.com", "youtu.be") and not res.social.youtube_url:
        if any(seg in lower for seg in ("/@", "/channel/", "/c/", "/user/")):
            res.social.youtube_url = href.split("?")[0].rstrip("/")
            record_provenance(res, "youtube_url", page_url, "anchor_link")
    elif ("maps.google." in host or "maps.app.goo.gl" in host or (host.startswith("google.") and "/maps" in lower)) and not res.google_maps_url:
        res.google_maps_url = href
        record_provenance(res, "google_maps_url", page_url, "anchor_link")


def _discover_subpages(soup: BeautifulSoup, base_url: str, already_visited: Set[str]) -> List[str]:
    base_host = (urlparse(base_url).hostname or "").lower().lstrip("www.")
    prioritized: Dict[str, str] = {}

    for a in soup.find_all("a", href=True):
        href = (a.get("href") or "").strip()
        if not href or href.startswith(("#", "mailto:", "tel:", "javascript:")):
            continue
        full = urljoin(base_url, href).split("#")[0].rstrip("/")
        parsed = urlparse(full)
        if parsed.scheme not in ("http", "https"):
            continue
        host = (parsed.hostname or "").lower().lstrip("www.")
        if host != base_host:
            continue
        if full in already_visited:
            continue
        path = (parsed.path or "").lower().strip("/")
        if not path or len(path) > 80:
            continue
        if any(path.endswith(ext) for ext in (".pdf", ".jpg", ".png", ".zip", ".xml", ".svg")):
            continue

        link_text = _clean_text(a.get_text(" "), 40).lower()
        for bucket, hints in KEY_SUBPAGE_PATTERNS:
            if bucket in prioritized:
                continue
            if any(path == h or path.endswith("/" + h) or path.startswith(h + "/") for h in hints) or any(
                link_text == h.replace("-", " ") for h in hints
            ):
                prioritized[bucket] = full
                break

    ordered = []
    for bucket in ("contact", "about", "team", "services"):
        if bucket in prioritized:
            ordered.append(prioritized[bucket])
    return ordered[:MAX_SUBPAGES]


def _extract_page_signals(soup: BeautifulSoup, page_url: str, res: BusinessExtraction, emails_set: Set[str], phones_set: Set[str]) -> None:
    # 1. JSON-LD Structured Data (highest accuracy)
    for node in _extract_json_ld_objects(soup):
        types = _node_types(node)
        is_org = any(
            t in types or t.endswith("business") or t.endswith("organization")
            for t in ("organization", "corporation", "localbusiness", "store", "professionalservice", "medicalbusiness", "financialservice", "legalservice", "restaurant", "hotel", "softwareapplication")
        )
        if is_org:
            name = _clean_text(str(node.get("legalName") or node.get("name") or ""), 160)
            if name and not res.business_name:
                res.business_name = name
                res.company_name = name
                record_provenance(res, "business_name", page_url, "json_ld")
            desc = _clean_text(str(node.get("description") or ""), 600)
            if desc and not res.business_description:
                res.business_description = desc
                res.company_overview = desc
                record_provenance(res, "business_description", page_url, "json_ld")
            cat = _clean_text(str(node.get("@type") if isinstance(node.get("@type"), str) else ""), 80)
            if cat and cat.lower() not in ("organization", "webpage", "website") and not res.business_category:
                res.business_category = cat
                record_provenance(res, "business_category", page_url, "json_ld")
            email_val = node.get("email")
            if isinstance(email_val, str):
                cleaned_e = email_val.replace("mailto:", "").strip().lower()
                if _is_valid_extracted_email(cleaned_e):
                    emails_set.add(cleaned_e)
            tel_val = node.get("telephone")
            if isinstance(tel_val, str):
                cp = _clean_phone(tel_val)
                if cp:
                    phones_set.add(cp)
            # ContactPoint array
            cp_nodes = node.get("contactPoint")
            if isinstance(cp_nodes, dict):
                cp_nodes = [cp_nodes]
            if isinstance(cp_nodes, list):
                for cp_node in cp_nodes:
                    if isinstance(cp_node, dict):
                        if isinstance(cp_node.get("email"), str):
                            ce = cp_node["email"].replace("mailto:", "").strip().lower()
                            if _is_valid_extracted_email(ce):
                                emails_set.add(ce)
                        if isinstance(cp_node.get("telephone"), str):
                            ct = _clean_phone(cp_node["telephone"])
                            if ct:
                                phones_set.add(ct)
            # Address
            addr = node.get("address")
            if isinstance(addr, list) and addr:
                addr = addr[0]
            if isinstance(addr, dict):
                street = _clean_text(str(addr.get("streetAddress") or ""), 200)
                city = _clean_text(str(addr.get("addressLocality") or ""), 100)
                state = _clean_text(str(addr.get("addressRegion") or ""), 100)
                postal = _clean_text(str(addr.get("postalCode") or ""), 40)
                country = addr.get("addressCountry")
                if isinstance(country, dict):
                    country = country.get("name") or country.get("@id") or ""
                country = _clean_text(str(country or ""), 80)

                if city and not res.city:
                    res.city = city
                    record_provenance(res, "city", page_url, "json_ld")
                if state and not res.state:
                    res.state = state
                    record_provenance(res, "state", page_url, "json_ld")
                if postal and not res.postal_code:
                    res.postal_code = postal
                if country and not res.country:
                    res.country = country
                    record_provenance(res, "country", page_url, "json_ld")
                parts = [p for p in (street, city, state, postal, country) if p]
                if parts and not res.full_address:
                    res.full_address = ", ".join(parts)
                    res.headquarters = ", ".join(p for p in (city, state, country) if p)
                    record_provenance(res, "full_address", page_url, "json_ld")
            elif isinstance(addr, str) and addr.strip() and not res.full_address:
                res.full_address = _clean_text(addr, 260)
                record_provenance(res, "full_address", page_url, "json_ld")

            # Geo coordinates
            geo = node.get("geo")
            if isinstance(geo, dict):
                try:
                    if res.latitude is None and geo.get("latitude") is not None:
                        res.latitude = float(geo["latitude"])
                    if res.longitude is None and geo.get("longitude") is not None:
                        res.longitude = float(geo["longitude"])
                except (ValueError, TypeError):
                    pass

            # Rating
            agg = node.get("aggregateRating")
            if isinstance(agg, dict) and res.rating is None and agg.get("ratingValue") is not None:
                try:
                    res.rating = float(agg["ratingValue"])
                except (ValueError, TypeError):
                    pass

            # sameAs social links
            same_as = node.get("sameAs")
            if isinstance(same_as, str):
                same_as = [same_as]
            if isinstance(same_as, list):
                for link in same_as:
                    if isinstance(link, str):
                        _parse_social_link(link.strip(), res, page_url)

        # Publicly published Person in JSON-LD (e.g. founder/CEO on About page)
        if "person" in types and not res.decision_maker.first_name:
            job = _clean_text(str(node.get("jobTitle") or ""), 120)
            full_name = _clean_text(str(node.get("name") or ""), 120)
            given = _clean_text(str(node.get("givenName") or ""), 60)
            family = _clean_text(str(node.get("familyName") or ""), 60)
            if not given and full_name and " " in full_name and len(full_name.split()) <= 4:
                pieces = full_name.split()
                given, family = pieces[0], " ".join(pieces[1:])
            if given and job:
                res.decision_maker.first_name = given
                res.decision_maker.last_name = family
                res.decision_maker.job_title = job
                res.decision_maker.professional_position = job
                res.decision_maker.company_association = res.business_name
                if isinstance(node.get("url"), str) and node["url"].startswith("http"):
                    res.decision_maker.profile_url = node["url"]
                record_provenance(res, "decision_maker", page_url, "json_ld")

    # 2. OpenGraph / Meta / Title fallbacks
    if not res.business_name:
        og_site = soup.find("meta", attrs={"property": "og:site_name"})
        if og_site and og_site.get("content"):
            res.business_name = _clean_text(og_site["content"], 140)
            res.company_name = res.business_name
            record_provenance(res, "business_name", page_url, "meta_og")
    if not res.business_name:
        title_tag = soup.find("title")
        if title_tag and title_tag.get_text():
            raw_title = _clean_text(title_tag.get_text(), 160)
            # Strip taglines after | or - or —
            short = re.split(r"\s*[|•—–]\s*|\s+-\s+", raw_title)[0].strip()
            if short and len(short) >= 2:
                res.business_name = short
                res.company_name = short
                record_provenance(res, "business_name", page_url, "html_title")

    if not res.business_description:
        for attr_key, attr_val in (("name", "description"), ("property", "og:description"), ("name", "twitter:description")):
            m = soup.find("meta", attrs={attr_key: attr_val})
            if m and m.get("content"):
                res.business_description = _clean_text(m["content"], 600)
                res.company_overview = res.business_description
                record_provenance(res, "business_description", page_url, "meta_description")
                break

    # 3. Anchors: mailto, tel, social links, contact page URL
    for a in soup.find_all("a", href=True):
        href = (a.get("href") or "").strip()
        low = href.lower()
        if low.startswith("mailto:"):
            addr = href[7:].split("?")[0].strip().lower()
            if _is_valid_extracted_email(addr):
                emails_set.add(addr)
        elif low.startswith("tel:"):
            cp = _clean_phone(href[4:].split("?")[0])
            if cp:
                phones_set.add(cp)
        elif low.startswith("http"):
            _parse_social_link(href, res, page_url)
            if not res.contact.contact_page_url and any(tok in low for tok in ("/contact", "/contact-us")):
                res.contact.contact_page_url = urljoin(page_url, href).split("#")[0]
        elif not res.contact.contact_page_url and any(tok in low for tok in ("contact",)):
            full = urljoin(page_url, href).split("#")[0]
            if full.startswith("http"):
                res.contact.contact_page_url = full

    # 4. Contact form URL detection
    if not res.contact.contact_form_url and ("contact" in page_url.lower() or soup.find("form")):
        for form in soup.find_all("form"):
            inputs = form.find_all(["input", "textarea"])
            input_names = " ".join((i.get("name") or "") + " " + (i.get("type") or "") for i in inputs).lower()
            if "email" in input_names and ("message" in input_names or "textarea" in str(form).lower() or "contact" in page_url.lower()):
                action = (form.get("action") or "").strip()
                res.contact.contact_form_url = urljoin(page_url, action) if action else page_url
                record_provenance(res, "contact_form_url", page_url, "html_form")
                break

    # 5. <address> tag fallback
    if not res.full_address:
        addr_tag = soup.find("address")
        if addr_tag:
            text_addr = _clean_text(addr_tag.get_text(", "), 240)
            if 10 <= len(text_addr) <= 220:
                res.full_address = text_addr
                record_provenance(res, "full_address", page_url, "html_address")

    # 6. Visible text regex scan for emails and phones
    # Remove scripts/styles before scanning text
    for tag in soup(["script", "style", "noscript", "svg"]):
        tag.decompose()
    visible_text = soup.get_text(" ", strip=True)

    for match in EMAIL_RE.findall(visible_text):
        m_low = match.lower()
        if _is_valid_extracted_email(m_low):
            emails_set.add(m_low)

    if len(phones_set) < 4:
        for match in PHONE_RE.findall(visible_text[:40000]):
            if any(ch in match for ch in ("+", "(", "-", " ")):
                cp = _clean_phone(match)
                if cp and len(re.sub(r"\D", "", cp)) >= 10:
                    phones_set.add(cp)
                    if len(phones_set) >= 4:
                        break

    # 7. Industry inference from public text
    if not res.industry:
        inferred = _infer_industry(f"{res.business_name} {res.business_description} {res.business_category}")
        if inferred:
            res.industry = inferred
            record_provenance(res, "industry", page_url, "keyword_classification")


class WebsiteAdapter(BaseAdapter):
    name = "website_adapter"

    def extract(
        self,
        url: str,
        source_type: str = "WEBSITE",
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
        if final_url:
            parsed_final = urlparse(final_url)
            res.website = f"{parsed_final.scheme}://{parsed_final.netloc}"

        if err and not html:
            res.extraction_status = "FAILED"
            res.status_message = err
            return res

        restriction = detect_restriction(status, html or "", final_url)
        if restriction:
            res.extraction_status = "RESTRICTED_SOURCE"
            res.status_message = restriction
            return res

        if status >= 400:
            res.extraction_status = "FAILED"
            res.status_message = f"Remote server returned HTTP {status}"
            return res

        visited: Set[str] = {final_url.rstrip("/"), url.rstrip("/")}
        emails_set: Set[str] = set()
        phones_set: Set[str] = set()

        soup = BeautifulSoup(html or "", "html.parser")
        subpages = _discover_subpages(soup, final_url, visited)
        _extract_page_signals(soup, final_url, res, emails_set, phones_set)
        res.pages_inspected = 1

        # Inspect discovered internal Contact / About / Team pages for richer public B2B info
        for sub_url in subpages:
            if sub_url.rstrip("/") in visited:
                continue
            visited.add(sub_url.rstrip("/"))
            sub_html, sub_status, sub_final, _ = safe_fetch_html(
                sub_url, timeout_sec=min(timeout_sec, 10.0), retries=0
            )
            if sub_html and sub_status == 200 and not detect_restriction(sub_status, sub_html, sub_final):
                sub_soup = BeautifulSoup(sub_html, "html.parser")
                _extract_page_signals(sub_soup, sub_final, res, emails_set, phones_set)
                res.pages_inspected += 1

        # Organize extracted emails (prioritize same-domain business emails)
        site_host = (urlparse(res.website or url).hostname or "").lower().lstrip("www.")
        sorted_emails = sorted(
            emails_set,
            key=lambda e: (
                0 if e.endswith("@" + site_host) else 1,
                1 if e.startswith(GENERIC_EMAIL_PREFIXES) else 0,
                e,
            ),
        )
        res.contact.all_emails = sorted_emails
        if sorted_emails:
            general = next((e for e in sorted_emails if e.startswith(GENERIC_EMAIL_PREFIXES)), "")
            official = next((e for e in sorted_emails if e.endswith("@" + site_host)), sorted_emails[0])
            res.contact.official_email = official
            res.contact.general_email = general or (sorted_emails[1] if len(sorted_emails) > 1 else "")
            res.email_status = "Extracted"
            record_provenance(res, "official_email", final_url, "html_extract")

        # Organize extracted phones
        sorted_phones = sorted(phones_set, key=lambda p: (0 if p.startswith("+") else 1, len(p)))
        res.contact.all_phones = sorted_phones
        if sorted_phones:
            res.contact.public_phone = sorted_phones[0]
            intl = next((p for p in sorted_phones if p.startswith("+")), "")
            res.contact.international_phone = intl
            record_provenance(res, "public_phone", final_url, "html_extract")

        if res.contact.contact_page_url == "" and source_type == "CONTACT_PAGE":
            res.contact.contact_page_url = final_url

        if res.business_name or sorted_emails or sorted_phones:
            has_contact = bool(sorted_emails or sorted_phones or res.full_address)
            res.extraction_status = "SUCCESS" if (res.business_name and has_contact) else "PARTIAL"
            res.status_message = (
                f"Inspected {res.pages_inspected} public page(s). "
                f"Found {len(sorted_emails)} email(s), {len(sorted_phones)} phone(s)."
            )
        else:
            res.extraction_status = "PARTIAL"
            res.status_message = "Page loaded, but no structured public business details were detected."

        return res
