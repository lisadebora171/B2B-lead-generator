"""
Local SQLite persistence engine for B2B Data Collector Pro.

Implements all 8 required tables:
1. submitted_urls
2. business_records
3. contact_information
4. social_links
5. email_validation
6. processing_jobs
7. extraction_logs
8. export_history

Uses WAL mode, foreign keys, indexes, and transaction-safe updates.
All data stays strictly local on the user's Android device.
"""

from __future__ import annotations

import json
import os
import shutil
import sqlite3
import threading
from contextlib import contextmanager
from typing import Dict, List, Optional

from .data_cleaner import (
    analyze_missing_and_invalid,
    compute_quality_score,
    detect_duplicate_groups,
    normalize_company_name,
    normalize_phone_display,
)
from .email_validator import normalize_email
from .models import BusinessExtraction, EmailValidationOutcome, utc_now_iso
from .url_classifier import normalize_url

_DB_LOCK = threading.RLock()
_DB_PATH: str = ""

SCHEMA_SQL = """
PRAGMA foreign_keys = ON;
PRAGMA journal_mode = WAL;
PRAGMA synchronous = NORMAL;

CREATE TABLE IF NOT EXISTS processing_jobs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    job_name TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'PENDING', -- PENDING, RUNNING, PAUSED, COMPLETED, STOPPED, FAILED
    total_urls INTEGER NOT NULL DEFAULT 0,
    processed_urls INTEGER NOT NULL DEFAULT 0,
    successful_urls INTEGER NOT NULL DEFAULT 0,
    partial_urls INTEGER NOT NULL DEFAULT 0,
    restricted_urls INTEGER NOT NULL DEFAULT 0,
    failed_urls INTEGER NOT NULL DEFAULT 0,
    businesses_found INTEGER NOT NULL DEFAULT 0,
    emails_found INTEGER NOT NULL DEFAULT 0,
    phones_found INTEGER NOT NULL DEFAULT 0,
    concurrency INTEGER NOT NULL DEFAULT 3,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    completed_at TEXT DEFAULT ''
);

CREATE TABLE IF NOT EXISTS submitted_urls (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    job_id INTEGER NOT NULL,
    raw_url TEXT NOT NULL,
    normalized_url TEXT NOT NULL,
    domain TEXT DEFAULT '',
    source_type TEXT NOT NULL,
    adapter_name TEXT NOT NULL,
    queue_status TEXT NOT NULL DEFAULT 'PENDING', -- PENDING, PROCESSING, SUCCESS, PARTIAL, RESTRICTED_SOURCE, FAILED, SKIPPED
    http_status INTEGER DEFAULT 0,
    error_message TEXT DEFAULT '',
    retry_count INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL,
    processed_at TEXT DEFAULT '',
    FOREIGN KEY(job_id) REFERENCES processing_jobs(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS business_records (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    job_id INTEGER,
    submitted_url_id INTEGER,
    business_name TEXT DEFAULT '',
    company_name TEXT DEFAULT '',
    first_name TEXT DEFAULT '',
    last_name TEXT DEFAULT '',
    job_title TEXT DEFAULT '',
    professional_position TEXT DEFAULT '',
    profile_url TEXT DEFAULT '',
    business_category TEXT DEFAULT '',
    industry TEXT DEFAULT '',
    business_description TEXT DEFAULT '',
    company_overview TEXT DEFAULT '',
    headquarters TEXT DEFAULT '',
    full_address TEXT DEFAULT '',
    city TEXT DEFAULT '',
    state TEXT DEFAULT '',
    postal_code TEXT DEFAULT '',
    country TEXT DEFAULT '',
    website TEXT DEFAULT '',
    google_maps_url TEXT DEFAULT '',
    latitude REAL,
    longitude REAL,
    rating REAL,
    source_url TEXT NOT NULL UNIQUE,
    source_type TEXT NOT NULL DEFAULT 'WEBSITE',
    adapter_used TEXT DEFAULT '',
    extraction_status TEXT NOT NULL DEFAULT 'SUCCESS',
    status_message TEXT DEFAULT '',
    quality_score INTEGER NOT NULL DEFAULT 0,
    provenance_json TEXT DEFAULT '{}',
    extraction_timestamp TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    FOREIGN KEY(job_id) REFERENCES processing_jobs(id) ON DELETE SET NULL,
    FOREIGN KEY(submitted_url_id) REFERENCES submitted_urls(id) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS contact_information (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    business_id INTEGER NOT NULL UNIQUE,
    official_email TEXT DEFAULT '',
    general_email TEXT DEFAULT '',
    all_emails_json TEXT DEFAULT '[]',
    public_phone TEXT DEFAULT '',
    international_phone TEXT DEFAULT '',
    all_phones_json TEXT DEFAULT '[]',
    contact_page_url TEXT DEFAULT '',
    contact_form_url TEXT DEFAULT '',
    updated_at TEXT NOT NULL,
    FOREIGN KEY(business_id) REFERENCES business_records(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS social_links (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    business_id INTEGER NOT NULL UNIQUE,
    facebook_url TEXT DEFAULT '',
    linkedin_url TEXT DEFAULT '',
    instagram_url TEXT DEFAULT '',
    twitter_url TEXT DEFAULT '',
    youtube_url TEXT DEFAULT '',
    updated_at TEXT NOT NULL,
    FOREIGN KEY(business_id) REFERENCES business_records(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS email_validation (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    business_id INTEGER,
    email TEXT NOT NULL UNIQUE,
    domain TEXT DEFAULT '',
    is_business_domain INTEGER NOT NULL DEFAULT 0,
    status TEXT NOT NULL DEFAULT 'Extracted', -- Extracted, Syntax Valid, Domain Valid, MX Available, Unknown, Invalid
    syntax_valid INTEGER NOT NULL DEFAULT 0,
    domain_valid INTEGER NOT NULL DEFAULT 0,
    mx_available INTEGER NOT NULL DEFAULT 0,
    mx_records_json TEXT DEFAULT '[]',
    source_url TEXT DEFAULT '',
    details TEXT DEFAULT '',
    checked_at TEXT NOT NULL,
    FOREIGN KEY(business_id) REFERENCES business_records(id) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS extraction_logs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    job_id INTEGER,
    level TEXT NOT NULL DEFAULT 'INFO', -- INFO, SUCCESS, WARN, ERROR
    url TEXT DEFAULT '',
    source_type TEXT DEFAULT '',
    message TEXT NOT NULL,
    created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS export_history (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    filename TEXT NOT NULL,
    format TEXT NOT NULL,
    scope TEXT NOT NULL,
    record_count INTEGER NOT NULL DEFAULT 0,
    column_count INTEGER NOT NULL DEFAULT 0,
    file_size_bytes INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS app_control (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_submitted_urls_job_status ON submitted_urls(job_id, queue_status);
CREATE INDEX IF NOT EXISTS idx_submitted_urls_norm ON submitted_urls(normalized_url);
CREATE INDEX IF NOT EXISTS idx_business_records_source_type ON business_records(source_type);
CREATE INDEX IF NOT EXISTS idx_business_records_country ON business_records(country);
CREATE INDEX IF NOT EXISTS idx_business_records_industry ON business_records(industry);
CREATE INDEX IF NOT EXISTS idx_business_records_status ON business_records(extraction_status);
CREATE INDEX IF NOT EXISTS idx_contact_email ON contact_information(official_email);
CREATE INDEX IF NOT EXISTS idx_email_validation_status ON email_validation(status);
CREATE INDEX IF NOT EXISTS idx_extraction_logs_created ON extraction_logs(created_at DESC);
"""

SORT_COLUMN_MAP = {
    "id": "b.id",
    "business_name": "LOWER(b.business_name)",
    "first_name": "LOWER(b.first_name)",
    "last_name": "LOWER(b.last_name)",
    "job_title": "LOWER(b.job_title)",
    "business_email": "LOWER(COALESCE(c.official_email, ''))",
    "phone_number": "COALESCE(c.public_phone, '')",
    "website": "LOWER(b.website)",
    "business_category": "LOWER(b.business_category)",
    "industry": "LOWER(b.industry)",
    "city": "LOWER(b.city)",
    "state": "LOWER(b.state)",
    "country": "LOWER(b.country)",
    "email_status": "COALESCE(ev.status, 'Unknown')",
    "extraction_status": "b.extraction_status",
    "quality_score": "b.quality_score",
    "extraction_timestamp": "b.extraction_timestamp",
}


def init_db(db_path: str) -> None:
    global _DB_PATH
    with _DB_LOCK:
        _DB_PATH = db_path
        parent = os.path.dirname(db_path)
        if parent:
            os.makedirs(parent, exist_ok=True)
        conn = sqlite3.connect(db_path, timeout=30.0)
        try:
            conn.executescript(SCHEMA_SQL)
            # Recover any URLs stuck in PROCESSING after an unexpected app restart
            conn.execute(
                "UPDATE submitted_urls SET queue_status = 'PENDING' WHERE queue_status = 'PROCESSING'"
            )
            conn.commit()
        finally:
            conn.close()


@contextmanager
def get_conn():
    if not _DB_PATH:
        raise RuntimeError("Database not initialized. Call init_db(path) first.")
    with _DB_LOCK:
        conn = sqlite3.connect(_DB_PATH, timeout=30.0, check_same_thread=False)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys = ON;")
        try:
            yield conn
            conn.commit()
        except Exception:
            conn.rollback()
            raise
        finally:
            conn.close()


def set_control(key: str, value: str) -> None:
    with get_conn() as conn:
        conn.execute(
            "INSERT INTO app_control(key, value) VALUES (?, ?) "
            "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            (key, value),
        )


def get_control(key: str, default: str = "") -> str:
    with get_conn() as conn:
        row = conn.execute("SELECT value FROM app_control WHERE key = ?", (key,)).fetchone()
        return row["value"] if row else default


def add_log(job_id: Optional[int], level: str, message: str, url: str = "", source_type: str = "") -> None:
    with get_conn() as conn:
        conn.execute(
            "INSERT INTO extraction_logs(job_id, level, url, source_type, message, created_at) "
            "VALUES (?, ?, ?, ?, ?, ?)",
            (job_id, level, url, source_type, message, utc_now_iso()),
        )
        # Keep log table bounded for mid-range phone storage hygiene
        conn.execute(
            "DELETE FROM extraction_logs WHERE id NOT IN "
            "(SELECT id FROM extraction_logs ORDER BY id DESC LIMIT 1500)"
        )


def create_job_with_urls(job_name: str, items: List[Dict], concurrency: int = 3) -> int:
    now = utc_now_iso()
    valid_items = [it for it in items if it.get("is_valid") and not it.get("is_duplicate")]
    with get_conn() as conn:
        cur = conn.execute(
            "INSERT INTO processing_jobs(job_name, status, total_urls, concurrency, created_at, updated_at) "
            "VALUES (?, 'PENDING', ?, ?, ?, ?)",
            (job_name or f"Collection {now[:10]}", len(valid_items), concurrency, now, now),
        )
        job_id = int(cur.lastrowid)
        conn.executemany(
            "INSERT INTO submitted_urls(job_id, raw_url, normalized_url, domain, source_type, adapter_name, queue_status, created_at) "
            "VALUES (?, ?, ?, ?, ?, ?, 'PENDING', ?)",
            [
                (
                    job_id,
                    it.get("raw_url", ""),
                    it.get("normalized_url", ""),
                    it.get("domain", ""),
                    it.get("source_type", "WEBSITE"),
                    it.get("adapter_name", "website_adapter"),
                    now,
                )
                for it in valid_items
            ],
        )
        conn.execute(
            "INSERT INTO app_control(key, value) VALUES ('active_job_id', ?) "
            "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            (str(job_id),),
        )
        conn.execute(
            "INSERT INTO app_control(key, value) VALUES ('queue_state', 'RUNNING') "
            "ON CONFLICT(key) DO UPDATE SET value = excluded.value"
        )
    add_log(job_id, "INFO", f"Created job '{job_name}' with {len(valid_items)} valid URL(s).")
    return job_id


def claim_next_pending_url(job_id: int) -> Optional[Dict]:
    with get_conn() as conn:
        row = conn.execute(
            "SELECT * FROM submitted_urls WHERE job_id = ? AND queue_status = 'PENDING' "
            "ORDER BY id ASC LIMIT 1",
            (job_id,),
        ).fetchone()
        if not row:
            return None
        conn.execute(
            "UPDATE submitted_urls SET queue_status = 'PROCESSING' WHERE id = ?",
            (row["id"],),
        )
        return dict(row)


def update_job_status(job_id: int, status: str) -> None:
    now = utc_now_iso()
    completed_at = now if status in ("COMPLETED", "STOPPED", "FAILED") else ""
    with get_conn() as conn:
        if completed_at:
            conn.execute(
                "UPDATE processing_jobs SET status = ?, updated_at = ?, completed_at = ? WHERE id = ?",
                (status, now, completed_at, job_id),
            )
        else:
            conn.execute(
                "UPDATE processing_jobs SET status = ?, updated_at = ? WHERE id = ?",
                (status, now, job_id),
            )


def _refresh_job_counters(conn: sqlite3.Connection, job_id: int) -> None:
    counts = conn.execute(
        """
        SELECT
            COUNT(*) AS total,
            SUM(CASE WHEN queue_status IN ('SUCCESS','PARTIAL','RESTRICTED_SOURCE','FAILED','SKIPPED') THEN 1 ELSE 0 END) AS processed,
            SUM(CASE WHEN queue_status = 'SUCCESS' THEN 1 ELSE 0 END) AS ok,
            SUM(CASE WHEN queue_status = 'PARTIAL' THEN 1 ELSE 0 END) AS partial,
            SUM(CASE WHEN queue_status = 'RESTRICTED_SOURCE' THEN 1 ELSE 0 END) AS restricted,
            SUM(CASE WHEN queue_status = 'FAILED' THEN 1 ELSE 0 END) AS failed
        FROM submitted_urls WHERE job_id = ?
        """,
        (job_id,),
    ).fetchone()

    biz = conn.execute(
        """
        SELECT
            COUNT(b.id) AS biz_cnt,
            SUM(CASE WHEN COALESCE(c.official_email,'') != '' THEN 1 ELSE 0 END) AS email_cnt,
            SUM(CASE WHEN COALESCE(c.public_phone,'') != '' THEN 1 ELSE 0 END) AS phone_cnt
        FROM business_records b
        LEFT JOIN contact_information c ON c.business_id = b.id
        WHERE b.job_id = ?
        """,
        (job_id,),
    ).fetchone()

    conn.execute(
        """
        UPDATE processing_jobs
        SET total_urls = ?, processed_urls = ?, successful_urls = ?, partial_urls = ?,
            restricted_urls = ?, failed_urls = ?, businesses_found = ?,
            emails_found = ?, phones_found = ?, updated_at = ?
        WHERE id = ?
        """,
        (
            counts["total"] or 0,
            counts["processed"] or 0,
            counts["ok"] or 0,
            counts["partial"] or 0,
            counts["restricted"] or 0,
            counts["failed"] or 0,
            biz["biz_cnt"] or 0,
            biz["email_cnt"] or 0,
            biz["phone_cnt"] or 0,
            utc_now_iso(),
            job_id,
        ),
    )


def save_extraction_result(job_id: int, submitted_url_id: int, ext: BusinessExtraction) -> int:
    now = utc_now_iso()
    norm_name = normalize_company_name(ext.business_name)
    norm_email = normalize_email(ext.contact.official_email)
    norm_phone = normalize_phone_display(ext.contact.public_phone)

    temp_rec = {
        "business_name": norm_name,
        "website": ext.website,
        "business_email": norm_email,
        "email_status": ext.email_status if norm_email else "Unknown",
        "phone_number": norm_phone,
        "full_address": ext.full_address,
        "city": ext.city,
        "country": ext.country,
        "industry": ext.industry,
        "business_category": ext.business_category,
        "facebook_url": ext.social.facebook_url,
        "linkedin_url": ext.social.linkedin_url,
        "instagram_url": ext.social.instagram_url,
        "google_maps_url": ext.google_maps_url,
        "first_name": ext.decision_maker.first_name,
        "job_title": ext.decision_maker.job_title,
    }
    quality = compute_quality_score(temp_rec)
    prov_json = json.dumps({k: v.dict() for k, v in ext.provenance.items()}, ensure_ascii=False)

    with get_conn() as conn:
        conn.execute(
            """
            UPDATE submitted_urls
            SET queue_status = ?, http_status = ?, error_message = ?, processed_at = ?
            WHERE id = ?
            """,
            (ext.extraction_status, ext.http_status, ext.status_message, now, submitted_url_id),
        )

        # Upsert business_records by unique source_url (preserves provenance & avoids blind duplicates)
        existing = conn.execute(
            "SELECT id FROM business_records WHERE source_url = ?",
            (ext.source_url,),
        ).fetchone()

        if existing:
            biz_id = int(existing["id"])
            conn.execute(
                """
                UPDATE business_records SET
                    job_id = ?, submitted_url_id = ?, business_name = ?, company_name = ?,
                    first_name = ?, last_name = ?, job_title = ?, professional_position = ?,
                    profile_url = ?, business_category = ?, industry = ?, business_description = ?,
                    company_overview = ?, headquarters = ?, full_address = ?, city = ?, state = ?,
                    postal_code = ?, country = ?, website = ?, google_maps_url = ?,
                    latitude = ?, longitude = ?, rating = ?, source_type = ?, adapter_used = ?,
                    extraction_status = ?, status_message = ?, quality_score = ?,
                    provenance_json = ?, extraction_timestamp = ?, updated_at = ?
                WHERE id = ?
                """,
                (
                    job_id, submitted_url_id, norm_name, normalize_company_name(ext.company_name or norm_name),
                    ext.decision_maker.first_name, ext.decision_maker.last_name,
                    ext.decision_maker.job_title, ext.decision_maker.professional_position,
                    ext.decision_maker.profile_url, ext.business_category, ext.industry,
                    ext.business_description, ext.company_overview, ext.headquarters,
                    ext.full_address, ext.city, ext.state, ext.postal_code, ext.country,
                    ext.website, ext.google_maps_url, ext.latitude, ext.longitude, ext.rating,
                    ext.source_type, ext.adapter_used, ext.extraction_status, ext.status_message,
                    quality, prov_json, ext.extraction_timestamp, now, biz_id,
                ),
            )
        else:
            cur = conn.execute(
                """
                INSERT INTO business_records(
                    job_id, submitted_url_id, business_name, company_name,
                    first_name, last_name, job_title, professional_position, profile_url,
                    business_category, industry, business_description, company_overview,
                    headquarters, full_address, city, state, postal_code, country,
                    website, google_maps_url, latitude, longitude, rating,
                    source_url, source_type, adapter_used, extraction_status, status_message,
                    quality_score, provenance_json, extraction_timestamp, updated_at
                ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,
                (
                    job_id, submitted_url_id, norm_name, normalize_company_name(ext.company_name or norm_name),
                    ext.decision_maker.first_name, ext.decision_maker.last_name,
                    ext.decision_maker.job_title, ext.decision_maker.professional_position,
                    ext.decision_maker.profile_url, ext.business_category, ext.industry,
                    ext.business_description, ext.company_overview, ext.headquarters,
                    ext.full_address, ext.city, ext.state, ext.postal_code, ext.country,
                    ext.website, ext.google_maps_url, ext.latitude, ext.longitude, ext.rating,
                    ext.source_url, ext.source_type, ext.adapter_used, ext.extraction_status,
                    ext.status_message, quality, prov_json, ext.extraction_timestamp, now,
                ),
            )
            biz_id = int(cur.lastrowid)

        # Contact information table
        conn.execute(
            """
            INSERT INTO contact_information(
                business_id, official_email, general_email, all_emails_json,
                public_phone, international_phone, all_phones_json,
                contact_page_url, contact_form_url, updated_at
            ) VALUES (?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(business_id) DO UPDATE SET
                official_email=excluded.official_email,
                general_email=excluded.general_email,
                all_emails_json=excluded.all_emails_json,
                public_phone=excluded.public_phone,
                international_phone=excluded.international_phone,
                all_phones_json=excluded.all_phones_json,
                contact_page_url=excluded.contact_page_url,
                contact_form_url=excluded.contact_form_url,
                updated_at=excluded.updated_at
            """,
            (
                biz_id,
                norm_email,
                normalize_email(ext.contact.general_email),
                json.dumps([normalize_email(e) for e in ext.contact.all_emails if e]),
                norm_phone,
                ext.contact.international_phone,
                json.dumps(ext.contact.all_phones),
                ext.contact.contact_page_url,
                ext.contact.contact_form_url,
                now,
            ),
        )

        # Social links table
        conn.execute(
            """
            INSERT INTO social_links(
                business_id, facebook_url, linkedin_url, instagram_url, twitter_url, youtube_url, updated_at
            ) VALUES (?,?,?,?,?,?,?)
            ON CONFLICT(business_id) DO UPDATE SET
                facebook_url=excluded.facebook_url,
                linkedin_url=excluded.linkedin_url,
                instagram_url=excluded.instagram_url,
                twitter_url=excluded.twitter_url,
                youtube_url=excluded.youtube_url,
                updated_at=excluded.updated_at
            """,
            (
                biz_id,
                ext.social.facebook_url,
                ext.social.linkedin_url,
                ext.social.instagram_url,
                ext.social.twitter_url,
                ext.social.youtube_url,
                now,
            ),
        )

        # Email validation table (register all discovered emails as Extracted if new)
        for raw_e in ext.contact.all_emails:
            ne = normalize_email(raw_e)
            if not ne or "@" not in ne:
                continue
            dom = ne.rsplit("@", 1)[1]
            conn.execute(
                """
                INSERT INTO email_validation(
                    business_id, email, domain, is_business_domain, status, source_url, details, checked_at
                ) VALUES (?, ?, ?, 0, 'Extracted', ?, 'Extracted from public HTML (pending validation)', ?)
                ON CONFLICT(email) DO NOTHING
                """,
                (biz_id, ne, dom, ext.source_url, now),
            )

        _refresh_job_counters(conn, job_id)

    level = "SUCCESS" if ext.extraction_status == "SUCCESS" else ("WARN" if ext.extraction_status in ("PARTIAL", "RESTRICTED_SOURCE") else "ERROR")
    add_log(job_id, level, f"[{ext.extraction_status}] {ext.status_message}", url=ext.source_url, source_type=ext.source_type)
    return biz_id


def save_email_validation(outcome: EmailValidationOutcome) -> None:
    with get_conn() as conn:
        conn.execute(
            """
            INSERT INTO email_validation(
                email, domain, is_business_domain, status, syntax_valid, domain_valid,
                mx_available, mx_records_json, details, checked_at
            ) VALUES (?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(email) DO UPDATE SET
                domain=excluded.domain,
                is_business_domain=excluded.is_business_domain,
                status=excluded.status,
                syntax_valid=excluded.syntax_valid,
                domain_valid=excluded.domain_valid,
                mx_available=excluded.mx_available,
                mx_records_json=excluded.mx_records_json,
                details=excluded.details,
                checked_at=excluded.checked_at
            """,
            (
                outcome.normalized_email,
                outcome.domain,
                1 if outcome.is_business_domain else 0,
                outcome.status,
                1 if outcome.syntax_valid else 0,
                1 if outcome.domain_valid else 0,
                1 if outcome.mx_available else 0,
                json.dumps(outcome.mx_records),
                outcome.details,
                outcome.checked_at,
            ),
        )
        # Recompute quality score for linked business records
        rows = conn.execute(
            "SELECT business_id FROM contact_information WHERE official_email = ?",
            (outcome.normalized_email,),
        ).fetchall()
        for r in rows:
            rec = _fetch_joined_business_by_id(conn, int(r["business_id"]))
            if rec:
                conn.execute(
                    "UPDATE business_records SET quality_score = ? WHERE id = ?",
                    (compute_quality_score(rec), rec["id"]),
                )


def _fetch_joined_business_by_id(conn: sqlite3.Connection, biz_id: int) -> Optional[Dict]:
    row = conn.execute(
        """
        SELECT
            b.*,
            COALESCE(c.official_email, '') AS business_email,
            COALESCE(c.general_email, '') AS general_email,
            COALESCE(c.public_phone, '') AS phone_number,
            COALESCE(c.international_phone, '') AS international_phone,
            COALESCE(c.contact_page_url, '') AS contact_page_url,
            COALESCE(c.contact_form_url, '') AS contact_form_url,
            COALESCE(s.facebook_url, '') AS facebook_url,
            COALESCE(s.linkedin_url, '') AS linkedin_url,
            COALESCE(s.instagram_url, '') AS instagram_url,
            COALESCE(s.twitter_url, '') AS twitter_url,
            COALESCE(s.youtube_url, '') AS youtube_url,
            CASE
                WHEN COALESCE(c.official_email, '') = '' THEN 'N/A'
                ELSE COALESCE(ev.status, 'Extracted')
            END AS email_status
        FROM business_records b
        LEFT JOIN contact_information c ON c.business_id = b.id
        LEFT JOIN social_links s ON s.business_id = b.id
        LEFT JOIN email_validation ev ON ev.email = c.official_email
        WHERE b.id = ?
        """,
        (biz_id,),
    ).fetchone()
    return dict(row) if row else None


def query_businesses(
    search: str = "",
    source_filter: str = "ALL",
    status_filter: str = "ALL",
    email_status_filter: str = "ALL",
    country_filter: str = "",
    industry_filter: str = "",
    only_with_email: bool = False,
    only_with_phone: bool = False,
    only_validated: bool = False,
    selected_ids: Optional[List[int]] = None,
    sort_by: str = "id",
    sort_dir: str = "DESC",
    limit: int = 200,
    offset: int = 0,
) -> Dict:
    where = ["1=1"]
    params: List = []

    if search and search.strip():
        q = f"%{search.strip().lower()}%"
        where.append(
            "(LOWER(b.business_name) LIKE ? OR LOWER(COALESCE(c.official_email,'')) LIKE ? "
            "OR LOWER(b.website) LIKE ? OR LOWER(b.city) LIKE ? OR LOWER(b.country) LIKE ? "
            "OR LOWER(b.industry) LIKE ? OR LOWER(b.source_url) LIKE ? OR COALESCE(c.public_phone,'') LIKE ?)"
        )
        params.extend([q] * 8)

    if source_filter and source_filter != "ALL":
        if source_filter == "WEBSITE":
            where.append("b.source_type IN ('WEBSITE','CONTACT_PAGE','ABOUT_PAGE')")
        elif source_filter == "FACEBOOK":
            where.append("b.source_type IN ('FACEBOOK_PAGE','FACEBOOK_PROFILE')")
        elif source_filter == "LINKEDIN":
            where.append("b.source_type IN ('LINKEDIN_COMPANY','LINKEDIN_PROFILE')")
        elif source_filter == "GOOGLE_MAPS":
            where.append("b.source_type IN ('GOOGLE_MAPS','GOOGLE_MAPS_SHORT')")
        else:
            where.append("b.source_type = ?")
            params.append(source_filter)

    if status_filter and status_filter != "ALL":
        where.append("b.extraction_status = ?")
        params.append(status_filter)

    if email_status_filter and email_status_filter != "ALL":
        where.append("COALESCE(ev.status, 'Extracted') = ? AND COALESCE(c.official_email,'') != ''")
        params.append(email_status_filter)

    if country_filter and country_filter.strip() and country_filter != "ALL":
        where.append("LOWER(b.country) = ?")
        params.append(country_filter.strip().lower())

    if industry_filter and industry_filter.strip() and industry_filter != "ALL":
        where.append("LOWER(b.industry) = ?")
        params.append(industry_filter.strip().lower())

    if only_with_email:
        where.append("COALESCE(c.official_email, '') != ''")
    if only_with_phone:
        where.append("COALESCE(c.public_phone, '') != ''")
    if only_validated:
        where.append("COALESCE(ev.status, '') IN ('MX Available', 'Domain Valid', 'Syntax Valid')")
    if selected_ids is not None:
        if not selected_ids:
            return {"records": [], "total_count": 0}
        placeholders = ",".join("?" for _ in selected_ids)
        where.append(f"b.id IN ({placeholders})")
        params.extend([int(x) for x in selected_ids])

    where_sql = " AND ".join(where)
    order_col = SORT_COLUMN_MAP.get(sort_by, "b.id")
    order_dir = "ASC" if (sort_dir or "").upper() == "ASC" else "DESC"

    base_from = """
        FROM business_records b
        LEFT JOIN contact_information c ON c.business_id = b.id
        LEFT JOIN social_links s ON s.business_id = b.id
        LEFT JOIN email_validation ev ON ev.email = c.official_email
    """

    with get_conn() as conn:
        total = conn.execute(f"SELECT COUNT(*) AS cnt {base_from} WHERE {where_sql}", params).fetchone()["cnt"]
        rows = conn.execute(
            f"""
            SELECT
                b.id, b.job_id, b.business_name, b.company_name,
                b.first_name, b.last_name, b.job_title, b.professional_position, b.profile_url,
                b.business_category, b.industry, b.business_description,
                b.full_address, b.city, b.state, b.postal_code, b.country,
                b.website, b.google_maps_url, b.latitude, b.longitude, b.rating,
                b.source_url, b.source_type, b.adapter_used,
                b.extraction_status, b.status_message, b.quality_score,
                b.provenance_json, b.extraction_timestamp,
                COALESCE(c.official_email, '') AS business_email,
                COALESCE(c.general_email, '') AS general_email,
                COALESCE(c.public_phone, '') AS phone_number,
                COALESCE(c.international_phone, '') AS international_phone,
                COALESCE(c.contact_page_url, '') AS contact_page_url,
                COALESCE(c.contact_form_url, '') AS contact_form_url,
                COALESCE(s.facebook_url, '') AS facebook_url,
                COALESCE(s.linkedin_url, '') AS linkedin_url,
                COALESCE(s.instagram_url, '') AS instagram_url,
                COALESCE(s.twitter_url, '') AS twitter_url,
                COALESCE(s.youtube_url, '') AS youtube_url,
                CASE
                    WHEN COALESCE(c.official_email, '') = '' THEN 'N/A'
                    ELSE COALESCE(ev.status, 'Extracted')
                END AS email_status
            {base_from}
            WHERE {where_sql}
            ORDER BY {order_col} {order_dir}, b.id DESC
            LIMIT ? OFFSET ?
            """,
            params + [limit, offset],
        ).fetchall()

        records = []
        for r in rows:
            d = dict(r)
            try:
                d["provenance_json"] = json.loads(d.get("provenance_json") or "{}")
            except Exception:
                d["provenance_json"] = {}
            records.append(d)

        return {"records": records, "total_count": int(total)}


def update_business_record(biz_id: int, fields: Dict) -> bool:
    now = utc_now_iso()
    with get_conn() as conn:
        exists = conn.execute("SELECT id, source_url FROM business_records WHERE id = ?", (biz_id,)).fetchone()
        if not exists:
            return False

        conn.execute(
            """
            UPDATE business_records SET
                business_name = COALESCE(?, business_name),
                first_name = COALESCE(?, first_name),
                last_name = COALESCE(?, last_name),
                job_title = COALESCE(?, job_title),
                website = COALESCE(?, website),
                business_category = COALESCE(?, business_category),
                industry = COALESCE(?, industry),
                full_address = COALESCE(?, full_address),
                city = COALESCE(?, city),
                state = COALESCE(?, state),
                country = COALESCE(?, country),
                google_maps_url = COALESCE(?, google_maps_url),
                updated_at = ?
            WHERE id = ?
            """,
            (
                fields.get("business_name"),
                fields.get("first_name"),
                fields.get("last_name"),
                fields.get("job_title"),
                fields.get("website"),
                fields.get("business_category"),
                fields.get("industry"),
                fields.get("full_address"),
                fields.get("city"),
                fields.get("state"),
                fields.get("country"),
                fields.get("google_maps_url"),
                now,
                biz_id,
            ),
        )

        if "business_email" in fields or "phone_number" in fields:
            new_email = normalize_email(fields.get("business_email") or "")
            new_phone = normalize_phone_display(fields.get("phone_number") or "")
            conn.execute(
                """
                UPDATE contact_information SET
                    official_email = CASE WHEN ? IS NOT NULL THEN ? ELSE official_email END,
                    public_phone = CASE WHEN ? IS NOT NULL THEN ? ELSE public_phone END,
                    updated_at = ?
                WHERE business_id = ?
                """,
                (
                    fields.get("business_email"), new_email,
                    fields.get("phone_number"), new_phone,
                    now, biz_id,
                ),
            )
            if new_email and "@" in new_email:
                conn.execute(
                    """
                    INSERT INTO email_validation(business_id, email, domain, status, source_url, details, checked_at)
                    VALUES (?, ?, ?, 'Extracted', ?, 'Edited manually (pending validation)', ?)
                    ON CONFLICT(email) DO NOTHING
                    """,
                    (biz_id, new_email, new_email.rsplit("@", 1)[1], exists["source_url"], now),
                )

        if any(k in fields for k in ("facebook_url", "linkedin_url", "instagram_url")):
            conn.execute(
                """
                UPDATE social_links SET
                    facebook_url = COALESCE(?, facebook_url),
                    linkedin_url = COALESCE(?, linkedin_url),
                    instagram_url = COALESCE(?, instagram_url),
                    updated_at = ?
                WHERE business_id = ?
                """,
                (fields.get("facebook_url"), fields.get("linkedin_url"), fields.get("instagram_url"), now, biz_id),
            )

        rec = _fetch_joined_business_by_id(conn, biz_id)
        if rec:
            conn.execute(
                "UPDATE business_records SET quality_score = ? WHERE id = ?",
                (compute_quality_score(rec), biz_id),
            )
        return True


def delete_business_records(ids: List[int]) -> int:
    if not ids:
        return 0
    placeholders = ",".join("?" for _ in ids)
    with get_conn() as conn:
        cur = conn.execute(f"DELETE FROM business_records WHERE id IN ({placeholders})", [int(i) for i in ids])
        return cur.rowcount


def retry_failed_urls(job_id: int) -> int:
    with get_conn() as conn:
        cur = conn.execute(
            """
            UPDATE submitted_urls
            SET queue_status = 'PENDING', retry_count = retry_count + 1, error_message = ''
            WHERE job_id = ? AND queue_status IN ('FAILED', 'SKIPPED')
            """,
            (job_id,),
        )
        if cur.rowcount > 0:
            conn.execute(
                "UPDATE processing_jobs SET status = 'PENDING', updated_at = ? WHERE id = ?",
                (utc_now_iso(), job_id),
            )
            _refresh_job_counters(conn, job_id)
        return cur.rowcount


def clear_pending_queue(job_id: Optional[int] = None) -> int:
    with get_conn() as conn:
        if job_id:
            cur = conn.execute(
                "DELETE FROM submitted_urls WHERE job_id = ? AND queue_status IN ('PENDING', 'PROCESSING')",
                (job_id,),
            )
            conn.execute(
                "UPDATE processing_jobs SET status = 'STOPPED', updated_at = ? WHERE id = ? AND status IN ('PENDING','RUNNING','PAUSED')",
                (utc_now_iso(), job_id),
            )
            _refresh_job_counters(conn, job_id)
            return cur.rowcount
        else:
            cur = conn.execute("DELETE FROM submitted_urls WHERE queue_status IN ('PENDING', 'PROCESSING')")
            conn.execute(
                "UPDATE processing_jobs SET status = 'STOPPED', updated_at = ? WHERE status IN ('PENDING','RUNNING','PAUSED')",
                (utc_now_iso(),),
            )
            return cur.rowcount


def get_dashboard_summary() -> Dict:
    with get_conn() as conn:
        biz_tot = conn.execute("SELECT COUNT(*) AS c FROM business_records").fetchone()["c"]
        biz_ok = conn.execute("SELECT COUNT(*) AS c FROM business_records WHERE extraction_status = 'SUCCESS'").fetchone()["c"]
        biz_part = conn.execute("SELECT COUNT(*) AS c FROM business_records WHERE extraction_status = 'PARTIAL'").fetchone()["c"]
        biz_rest = conn.execute("SELECT COUNT(*) AS c FROM business_records WHERE extraction_status = 'RESTRICTED_SOURCE'").fetchone()["c"]
        email_tot = conn.execute("SELECT COUNT(*) AS c FROM email_validation").fetchone()["c"]
        email_mx = conn.execute("SELECT COUNT(*) AS c FROM email_validation WHERE status = 'MX Available'").fetchone()["c"]
        phone_tot = conn.execute("SELECT COUNT(*) AS c FROM contact_information WHERE COALESCE(public_phone,'') != ''").fetchone()["c"]
        avg_q = conn.execute("SELECT COALESCE(AVG(quality_score), 0) AS q FROM business_records").fetchone()["q"]
        jobs_tot = conn.execute("SELECT COUNT(*) AS c FROM processing_jobs").fetchone()["c"]
        exports_tot = conn.execute("SELECT COUNT(*) AS c FROM export_history").fetchone()["c"]
        urls_pending = conn.execute("SELECT COUNT(*) AS c FROM submitted_urls WHERE queue_status IN ('PENDING','PROCESSING')").fetchone()["c"]

        source_rows = conn.execute(
            "SELECT source_type, COUNT(*) AS cnt FROM business_records GROUP BY source_type"
        ).fetchall()
        by_source = {r["source_type"]: r["cnt"] for r in source_rows}

        recent_jobs = [
            dict(r)
            for r in conn.execute("SELECT * FROM processing_jobs ORDER BY id DESC LIMIT 5").fetchall()
        ]
        recent_logs = [
            dict(r)
            for r in conn.execute("SELECT * FROM extraction_logs ORDER BY id DESC LIMIT 12").fetchall()
        ]

        db_size = os.path.getsize(_DB_PATH) if _DB_PATH and os.path.exists(_DB_PATH) else 0

        return {
            "total_businesses": biz_tot,
            "successful_businesses": biz_ok,
            "partial_businesses": biz_part,
            "restricted_sources": biz_rest,
            "total_emails": email_tot,
            "mx_available_emails": email_mx,
            "total_phones": phone_tot,
            "avg_quality_score": round(avg_q),
            "total_jobs": jobs_tot,
            "total_exports": exports_tot,
            "pending_urls": urls_pending,
            "by_source": by_source,
            "recent_jobs": recent_jobs,
            "recent_logs": recent_logs,
            "db_size_bytes": db_size,
        }


def get_active_job_status() -> Dict:
    with get_conn() as conn:
        active_id_str = get_control("active_job_id", "")
        row = None
        if active_id_str.isdigit():
            row = conn.execute("SELECT * FROM processing_jobs WHERE id = ?", (int(active_id_str),)).fetchone()
        if not row:
            row = conn.execute("SELECT * FROM processing_jobs ORDER BY id DESC LIMIT 1").fetchone()
        if not row:
            return {"has_job": False, "queue_state": "IDLE", "logs": []}

        job = dict(row)
        pending = conn.execute(
            "SELECT COUNT(*) AS c FROM submitted_urls WHERE job_id = ? AND queue_status IN ('PENDING','PROCESSING')",
            (job["id"],),
        ).fetchone()["c"]
        job["pending_urls"] = pending
        logs = [
            dict(r)
            for r in conn.execute(
                "SELECT * FROM extraction_logs WHERE job_id = ? ORDER BY id DESC LIMIT 60",
                (job["id"],),
            ).fetchall()
        ]
        return {
            "has_job": True,
            "job": job,
            "queue_state": get_control("queue_state", job["status"]),
            "logs": logs,
        }


def get_email_validations(status_filter: str = "ALL", search: str = "") -> Dict:
    where = ["1=1"]
    params: List = []
    if status_filter and status_filter != "ALL":
        where.append("ev.status = ?")
        params.append(status_filter)
    if search and search.strip():
        q = f"%{search.strip().lower()}%"
        where.append("(LOWER(ev.email) LIKE ? OR LOWER(ev.domain) LIKE ? OR LOWER(ev.source_url) LIKE ?)")
        params.extend([q, q, q])

    with get_conn() as conn:
        rows = conn.execute(
            f"""
            SELECT ev.*, COALESCE(b.business_name, '') AS business_name
            FROM email_validation ev
            LEFT JOIN business_records b ON b.id = ev.business_id
            WHERE {' AND '.join(where)}
            ORDER BY ev.id DESC
            LIMIT 500
            """,
            params,
        ).fetchall()
        counts_rows = conn.execute(
            "SELECT status, COUNT(*) AS cnt FROM email_validation GROUP BY status"
        ).fetchall()
        counts = {r["status"]: r["cnt"] for r in counts_rows}
        items = []
        for r in rows:
            d = dict(r)
            try:
                d["mx_records"] = json.loads(d.get("mx_records_json") or "[]")
            except Exception:
                d["mx_records"] = []
            items.append(d)
        return {
            "items": items,
            "counts": counts,
            "total": sum(counts.values()),
        }


def run_data_cleaning_audit(apply_normalization: bool = False) -> Dict:
    data = query_businesses(limit=5000, offset=0)
    records = data["records"]
    normalized_count = 0

    if apply_normalization and records:
        now = utc_now_iso()
        with get_conn() as conn:
            for r in records:
                rid = int(r["id"])
                orig_name = r.get("business_name") or ""
                orig_phone = r.get("phone_number") or ""
                orig_web = r.get("website") or ""
                orig_email = r.get("business_email") or ""

                new_name = normalize_company_name(orig_name)
                new_phone = normalize_phone_display(orig_phone)
                new_web = normalize_url(orig_web) if orig_web else ""
                new_email = normalize_email(orig_email)

                changed = (
                    new_name != orig_name
                    or new_phone != orig_phone
                    or new_web != orig_web
                    or new_email != orig_email
                )
                r["business_name"] = new_name
                r["phone_number"] = new_phone
                r["website"] = new_web
                r["business_email"] = new_email
                new_score = compute_quality_score(r)

                if changed or new_score != r.get("quality_score"):
                    normalized_count += 1
                    conn.execute(
                        "UPDATE business_records SET business_name=?, company_name=?, website=?, quality_score=?, updated_at=? WHERE id=?",
                        (new_name, new_name, new_web, new_score, now, rid),
                    )
                    conn.execute(
                        "UPDATE contact_information SET official_email=?, public_phone=?, updated_at=? WHERE business_id=?",
                        (new_email, new_phone, now, rid),
                    )

        add_log(None, "INFO", f"Data cleaning normalized & rescored {normalized_count} record(s).")

    summary = analyze_missing_and_invalid(records)
    dup_groups = detect_duplicate_groups(records)
    return {
        "summary": summary,
        "duplicate_groups": dup_groups,
        "normalized_count": normalized_count,
    }


def remove_exact_duplicate_records(keep_highest_quality: bool = True) -> int:
    """Remove duplicate rows within strict domain/email/phone groups (never merges similar names)."""
    data = query_businesses(limit=5000, offset=0)
    records = data["records"]
    rec_map = {int(r["id"]): r for r in records}
    groups = detect_duplicate_groups(records)
    to_delete = set()

    for g in groups:
        ids = [i for i in g["record_ids"] if i not in to_delete]
        if len(ids) < 2:
            continue
        if keep_highest_quality:
            ids.sort(key=lambda i: (rec_map[i].get("quality_score", 0), -i), reverse=True)
        for dup_id in ids[1:]:
            to_delete.add(dup_id)

    deleted = delete_business_records(list(to_delete))
    if deleted > 0:
        add_log(None, "INFO", f"Removed {deleted} exact duplicate business record(s) (strict domain/email/phone match).")
    return deleted


def get_filter_facets() -> Dict:
    with get_conn() as conn:
        countries = [
            r["country"]
            for r in conn.execute(
                "SELECT DISTINCT country FROM business_records WHERE TRIM(country) != '' ORDER BY country ASC"
            ).fetchall()
        ]
        industries = [
            r["industry"]
            for r in conn.execute(
                "SELECT DISTINCT industry FROM business_records WHERE TRIM(industry) != '' ORDER BY industry ASC"
            ).fetchall()
        ]
        return {"countries": countries, "industries": industries}


def record_export_history(filename: str, fmt: str, scope: str, record_count: int, col_count: int, size_bytes: int) -> None:
    with get_conn() as conn:
        conn.execute(
            "INSERT INTO export_history(filename, format, scope, record_count, column_count, file_size_bytes, created_at) "
            "VALUES (?,?,?,?,?,?,?)",
            (filename, fmt, scope, record_count, col_count, size_bytes, utc_now_iso()),
        )
    add_log(None, "SUCCESS", f"Exported {record_count} record(s) to {filename} ({fmt}).")


def get_history_bundle() -> Dict:
    with get_conn() as conn:
        jobs = [dict(r) for r in conn.execute("SELECT * FROM processing_jobs ORDER BY id DESC LIMIT 100").fetchall()]
        logs = [dict(r) for r in conn.execute("SELECT * FROM extraction_logs ORDER BY id DESC LIMIT 250").fetchall()]
        exports = [dict(r) for r in conn.execute("SELECT * FROM export_history ORDER BY id DESC LIMIT 100").fetchall()]
        return {"jobs": jobs, "logs": logs, "exports": exports}


def backup_database(dest_path: str) -> Dict:
    if not _DB_PATH or not os.path.exists(_DB_PATH):
        raise RuntimeError("Database file not found")
    os.makedirs(os.path.dirname(dest_path), exist_ok=True)
    with _DB_LOCK:
        src_conn = sqlite3.connect(_DB_PATH)
        dst_conn = sqlite3.connect(dest_path)
        try:
            src_conn.backup(dst_conn)
        finally:
            dst_conn.close()
            src_conn.close()
    return {"path": dest_path, "size_bytes": os.path.getsize(dest_path)}


def restore_database(src_path: str) -> Dict:
    if not os.path.exists(src_path):
        raise RuntimeError("Backup file not found")
    # Verify valid SQLite header and required table before replacing live DB
    check_conn = sqlite3.connect(src_path)
    try:
        tables = {
            r[0]
            for r in check_conn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()
        }
        if "business_records" not in tables or "processing_jobs" not in tables:
            raise ValueError("Selected file is not a valid B2B Data Collector Pro backup.")
    finally:
        check_conn.close()

    with _DB_LOCK:
        shutil.copy2(src_path, _DB_PATH)
        # Re-run schema ensure & recovery
        init_db(_DB_PATH)
    add_log(None, "INFO", "Restored local SQLite database from backup.")
    return {"restored": True}


def clear_all_data() -> None:
    with get_conn() as conn:
        for tbl in (
            "email_validation",
            "social_links",
            "contact_information",
            "business_records",
            "submitted_urls",
            "processing_jobs",
            "extraction_logs",
            "export_history",
            "app_control",
        ):
            conn.execute(f"DELETE FROM {tbl}")
