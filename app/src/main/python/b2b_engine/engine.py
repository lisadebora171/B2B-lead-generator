"""
Direct Kotlin-to-Python bridge facade invoked through Chaquopy.
All methods accept primitive/JSON parameters and return UTF-8 JSON strings.
No permanent local HTTP server is required.
"""

from __future__ import annotations

import json
import sys
from typing import Optional

from . import database as db
from .adapters import get_adapter
from .email_validator import validate_email
from .exporter import ALL_COLUMNS, export_records_to_file
from .url_classifier import (
    MAX_URLS_PER_JOB,
    analyze_url_list,
    parse_bulk_text,
    parse_csv_content,
)


def _ok(data) -> str:
    return json.dumps({"ok": True, "data": data}, ensure_ascii=False)


def _err(message: str) -> str:
    return json.dumps({"ok": False, "error": str(message)}, ensure_ascii=False)


def initialize(db_path: str) -> str:
    try:
        db.init_db(db_path)
        return _ok({
            "python_version": sys.version.split()[0],
            "db_path": db_path,
            "max_urls": MAX_URLS_PER_JOB,
        })
    except Exception as exc:
        return _err(exc)


def parse_and_classify_text(raw_text: str, max_limit: int = MAX_URLS_PER_JOB, deduplicate: bool = False) -> str:
    try:
        cap = max(1, min(int(max_limit), MAX_URLS_PER_JOB))
        tokens, truncated = parse_bulk_text(raw_text, max_limit=cap)
        result = analyze_url_list(tokens, deduplicate=deduplicate)
        result["truncated"] = truncated
        result["max_limit"] = cap
        return _ok(result)
    except Exception as exc:
        return _err(exc)


def parse_and_classify_csv(csv_text: str, max_limit: int = MAX_URLS_PER_JOB, deduplicate: bool = False) -> str:
    try:
        cap = max(1, min(int(max_limit), MAX_URLS_PER_JOB))
        tokens, truncated = parse_csv_content(csv_text, max_limit=cap)
        result = analyze_url_list(tokens, deduplicate=deduplicate)
        result["truncated"] = truncated
        result["max_limit"] = cap
        return _ok(result)
    except Exception as exc:
        return _err(exc)


def analyze_urls_json(urls_json: str, deduplicate: bool = False) -> str:
    try:
        urls = json.loads(urls_json or "[]")
        result = analyze_url_list([str(u) for u in urls][:MAX_URLS_PER_JOB], deduplicate=deduplicate)
        result["truncated"] = len(urls) > MAX_URLS_PER_JOB
        return _ok(result)
    except Exception as exc:
        return _err(exc)


def create_collection_job(job_name: str, items_json: str, concurrency: int = 3) -> str:
    try:
        items = json.loads(items_json or "[]")
        job_id = db.create_job_with_urls(job_name, items, concurrency=max(1, min(int(concurrency), 6)))
        return _ok({"job_id": job_id})
    except Exception as exc:
        return _err(exc)


def set_queue_state(state: str, job_id: int = -1) -> str:
    try:
        db.set_control("queue_state", state)
        if job_id > 0:
            db.update_job_status(job_id, state)
        return _ok({"state": state})
    except Exception as exc:
        return _err(exc)


def get_queue_state() -> str:
    try:
        return _ok({"state": db.get_control("queue_state", "IDLE")})
    except Exception as exc:
        return _err(exc)


def process_next_url(
    job_id: int,
    timeout_sec: float = 15.0,
    retries: int = 1,
    auto_validate_email: bool = True,
) -> str:
    """
    Claims one PENDING URL from SQLite, routes it to its modular adapter,
    optionally validates discovered official email, and saves results atomically.
    Safe to call concurrently from Kotlin Coroutines / WorkManager worker pool.
    """
    try:
        state = db.get_control("queue_state", "RUNNING")
        if state in ("PAUSED", "STOPPED"):
            return _ok({"processed": False, "reason": state})

        row = db.claim_next_pending_url(int(job_id))
        if not row:
            return _ok({"processed": False, "reason": "EMPTY"})

        url = row["normalized_url"]
        source_type = row["source_type"]
        adapter = get_adapter(source_type)

        extraction = adapter.extract(
            url=url,
            source_type=source_type,
            timeout_sec=float(timeout_sec),
            retries=int(retries),
        )

        # Optionally run live DNS/MX email validation right after extraction
        if auto_validate_email and extraction.contact.official_email:
            outcome = validate_email(extraction.contact.official_email, check_dns=True, timeout_sec=4.0)
            extraction.email_status = outcome.status
            biz_id = db.save_extraction_result(int(job_id), int(row["id"]), extraction)
            db.save_email_validation(outcome)
        else:
            biz_id = db.save_extraction_result(int(job_id), int(row["id"]), extraction)

        return _ok({
            "processed": True,
            "url": url,
            "source_type": source_type,
            "status": extraction.extraction_status,
            "business_id": biz_id,
            "message": extraction.status_message,
        })
    except Exception as exc:
        return _err(exc)


def finalize_job_if_done(job_id: int) -> str:
    try:
        info = db.get_active_job_status()
        if info.get("has_job") and info["job"]["id"] == int(job_id):
            pending = info["job"].get("pending_urls", 0)
            state = db.get_control("queue_state", "RUNNING")
            if pending == 0 and state == "RUNNING":
                db.update_job_status(int(job_id), "COMPLETED")
                db.set_control("queue_state", "COMPLETED")
                db.add_log(int(job_id), "SUCCESS", "Collection job completed.")
                return _ok({"status": "COMPLETED"})
        return _ok({"status": db.get_control("queue_state", "IDLE")})
    except Exception as exc:
        return _err(exc)


def retry_failed_for_job(job_id: int) -> str:
    try:
        count = db.retry_failed_urls(int(job_id))
        if count > 0:
            db.set_control("queue_state", "RUNNING")
            db.add_log(int(job_id), "INFO", f"Re-queued {count} failed URL(s) for retry.")
        return _ok({"requeued": count})
    except Exception as exc:
        return _err(exc)


def clear_queue(job_id: int = -1) -> str:
    try:
        removed = db.clear_pending_queue(job_id if job_id > 0 else None)
        db.set_control("queue_state", "IDLE")
        return _ok({"removed": removed})
    except Exception as exc:
        return _err(exc)


def get_dashboard() -> str:
    try:
        return _ok(db.get_dashboard_summary())
    except Exception as exc:
        return _err(exc)


def get_extraction_status() -> str:
    try:
        return _ok(db.get_active_job_status())
    except Exception as exc:
        return _err(exc)


def get_businesses(filters_json: str = "{}") -> str:
    try:
        f = json.loads(filters_json or "{}")
        res = db.query_businesses(
            search=f.get("search", ""),
            source_filter=f.get("source_filter", "ALL"),
            status_filter=f.get("status_filter", "ALL"),
            email_status_filter=f.get("email_status_filter", "ALL"),
            country_filter=f.get("country_filter", ""),
            industry_filter=f.get("industry_filter", ""),
            only_with_email=bool(f.get("only_with_email", False)),
            only_with_phone=bool(f.get("only_with_phone", False)),
            only_validated=bool(f.get("only_validated", False)),
            selected_ids=f.get("selected_ids"),
            sort_by=f.get("sort_by", "id"),
            sort_dir=f.get("sort_dir", "DESC"),
            limit=int(f.get("limit", 250)),
            offset=int(f.get("offset", 0)),
        )
        res["facets"] = db.get_filter_facets()
        return _ok(res)
    except Exception as exc:
        return _err(exc)


def update_business(biz_id: int, fields_json: str) -> str:
    try:
        fields = json.loads(fields_json or "{}")
        updated = db.update_business_record(int(biz_id), fields)
        return _ok({"updated": updated})
    except Exception as exc:
        return _err(exc)


def delete_businesses(ids_json: str) -> str:
    try:
        ids = json.loads(ids_json or "[]")
        deleted = db.delete_business_records([int(i) for i in ids])
        return _ok({"deleted": deleted})
    except Exception as exc:
        return _err(exc)


def get_emails(status_filter: str = "ALL", search: str = "") -> str:
    try:
        return _ok(db.get_email_validations(status_filter=status_filter, search=search))
    except Exception as exc:
        return _err(exc)


def validate_single_email(email: str, check_dns: bool = True) -> str:
    try:
        outcome = validate_email(email, check_dns=check_dns, timeout_sec=4.0)
        if outcome.normalized_email:
            db.save_email_validation(outcome)
        return _ok(outcome.dict())
    except Exception as exc:
        return _err(exc)


def validate_emails_batch(only_pending: bool = True, check_dns: bool = True, max_count: int = 100) -> str:
    try:
        data = db.get_email_validations(status_filter="ALL")
        items = data["items"]
        if only_pending:
            items = [it for it in items if it.get("status") in ("Extracted", "Unknown")]
        targets = items[: int(max_count)]
        checked = 0
        mx_ok = 0
        for it in targets:
            outcome = validate_email(it["email"], check_dns=check_dns, timeout_sec=3.5)
            db.save_email_validation(outcome)
            checked += 1
            if outcome.mx_available:
                mx_ok += 1
        db.add_log(None, "INFO", f"Validated {checked} email(s) ({mx_ok} MX Available).")
        return _ok({"checked": checked, "mx_available": mx_ok})
    except Exception as exc:
        return _err(exc)


def get_cleaning_report(apply_normalization: bool = False) -> str:
    try:
        return _ok(db.run_data_cleaning_audit(apply_normalization=apply_normalization))
    except Exception as exc:
        return _err(exc)


def deduplicate_businesses() -> str:
    try:
        deleted = db.remove_exact_duplicate_records(keep_highest_quality=True)
        return _ok({"deleted": deleted})
    except Exception as exc:
        return _err(exc)


def get_export_columns() -> str:
    return _ok([{"key": k, "label": lbl} for k, lbl in ALL_COLUMNS])


def generate_export(
    output_path: str,
    fmt: str,
    scope: str,
    columns_json: str = "[]",
    scope_value: str = "",
    selected_ids_json: str = "[]",
    display_filename: str = "",
) -> str:
    try:
        cols = json.loads(columns_json or "[]")
        sel_ids = json.loads(selected_ids_json or "[]")

        kwargs = {"limit": 5000, "offset": 0}
        if scope == "SELECTED":
            kwargs["selected_ids"] = [int(i) for i in sel_ids]
        elif scope == "BY_SOURCE":
            kwargs["source_filter"] = scope_value or "ALL"
        elif scope == "BY_COUNTRY":
            kwargs["country_filter"] = scope_value
        elif scope == "BY_INDUSTRY":
            kwargs["industry_filter"] = scope_value
        elif scope == "WITH_EMAIL":
            kwargs["only_with_email"] = True
        elif scope == "WITH_PHONE":
            kwargs["only_with_phone"] = True
        elif scope == "VALIDATED_ONLY":
            kwargs["only_validated"] = True

        records = db.query_businesses(**kwargs)["records"]
        info = export_records_to_file(records, output_path, fmt, selected_columns=cols)
        db.record_export_history(
            filename=display_filename or f"B2B_Collected_Data.{fmt.lower()}",
            fmt=info["format"],
            scope=scope,
            record_count=info["record_count"],
            col_count=info["column_count"],
            size_bytes=info["file_size_bytes"],
        )
        return _ok(info)
    except Exception as exc:
        return _err(exc)


def get_history() -> str:
    try:
        return _ok(db.get_history_bundle())
    except Exception as exc:
        return _err(exc)


def backup_db(dest_path: str) -> str:
    try:
        return _ok(db.backup_database(dest_path))
    except Exception as exc:
        return _err(exc)


def restore_db(src_path: str) -> str:
    try:
        return _ok(db.restore_database(src_path))
    except Exception as exc:
        return _err(exc)


def reset_all_data() -> str:
    try:
        db.clear_all_data()
        return _ok({"cleared": True})
    except Exception as exc:
        return _err(exc)
