"""Multi-format Export Engine supporting XLSX (OpenPyXL), CSV, TXT, and JSON."""

from __future__ import annotations

import csv
import json
import os
from typing import Dict, List, Tuple

from openpyxl import Workbook
from openpyxl.styles import Alignment, Border, Font, PatternFill, Side
from openpyxl.utils import get_column_letter

ALL_COLUMNS: List[Tuple[str, str]] = [
    ("business_name", "Business Name"),
    ("first_name", "First Name"),
    ("last_name", "Last Name"),
    ("job_title", "Job Title"),
    ("business_email", "Business Email"),
    ("phone_number", "Phone Number"),
    ("website", "Website"),
    ("business_category", "Business Category"),
    ("industry", "Industry"),
    ("full_address", "Full Address"),
    ("city", "City"),
    ("state", "State"),
    ("country", "Country"),
    ("facebook_url", "Facebook URL"),
    ("linkedin_url", "LinkedIn URL"),
    ("instagram_url", "Instagram URL"),
    ("google_maps_url", "Google Maps URL"),
    ("source_url", "Source URL"),
    ("email_status", "Email Status"),
    ("extraction_status", "Extraction Status"),
]

COLUMN_LABELS = dict(ALL_COLUMNS)


def _display_val(rec: Dict, key: str) -> str:
    val = rec.get(key)
    if val is None:
        return "N/A"
    s = str(val).strip()
    return s if s else "N/A"


def _resolve_columns(selected_keys: List[str] | None) -> List[Tuple[str, str]]:
    if not selected_keys:
        return ALL_COLUMNS
    valid = [(k, COLUMN_LABELS[k]) for k in selected_keys if k in COLUMN_LABELS]
    return valid if valid else ALL_COLUMNS


def export_records_to_file(
    records: List[Dict],
    file_path: str,
    fmt: str,
    selected_columns: List[str] | None = None,
) -> Dict:
    """Write records to a local staging file ready to copy to a SAF Document Uri."""
    fmt_low = (fmt or "xlsx").strip().lower()
    cols = _resolve_columns(selected_columns)
    os.makedirs(os.path.dirname(file_path), exist_ok=True)

    if fmt_low == "xlsx":
        _write_xlsx(records, file_path, cols)
    elif fmt_low == "csv":
        _write_csv(records, file_path, cols)
    elif fmt_low == "txt":
        _write_txt(records, file_path, cols)
    elif fmt_low == "json":
        _write_json(records, file_path, cols)
    else:
        raise ValueError(f"Unsupported export format: {fmt}")

    size_bytes = os.path.getsize(file_path) if os.path.exists(file_path) else 0
    return {
        "file_path": file_path,
        "format": fmt_low.upper(),
        "record_count": len(records),
        "column_count": len(cols),
        "file_size_bytes": size_bytes,
    }


def _write_xlsx(records: List[Dict], file_path: str, cols: List[Tuple[str, str]]) -> None:
    wb = Workbook()
    ws = wb.active
    ws.title = "B2B Collected Data"

    header_fill = PatternFill(start_color="0F172A", end_color="0F172A", fill_type="solid")
    header_font = Font(name="Calibri", size=11, bold=True, color="FFFFFF")
    zebra_fill = PatternFill(start_color="F1F5F9", end_color="F1F5F9", fill_type="solid")
    body_font = Font(name="Calibri", size=10, color="0F172A")
    thin_side = Side(style="thin", color="CBD5E1")
    border = Border(left=thin_side, right=thin_side, top=thin_side, bottom=thin_side)

    # Header row
    for c_idx, (_, label) in enumerate(cols, start=1):
        cell = ws.cell(row=1, column=c_idx, value=label)
        cell.fill = header_fill
        cell.font = header_font
        cell.alignment = Alignment(horizontal="left", vertical="center", wrap_text=False)
        cell.border = border
    ws.row_dimensions[1].height = 26

    col_widths = [len(label) + 4 for _, label in cols]

    # Data rows
    for r_idx, rec in enumerate(records, start=2):
        is_zebra = (r_idx % 2 == 1)
        for c_idx, (key, _) in enumerate(cols, start=1):
            val = _display_val(rec, key)
            cell = ws.cell(row=r_idx, column=c_idx, value=val)
            cell.font = body_font
            cell.alignment = Alignment(horizontal="left", vertical="center")
            cell.border = border
            if is_zebra:
                cell.fill = zebra_fill
            col_widths[c_idx - 1] = min(48, max(col_widths[c_idx - 1], len(val) + 3))

    for c_idx, width in enumerate(col_widths, start=1):
        ws.column_dimensions[get_column_letter(c_idx)].width = max(14, width)

    ws.freeze_panes = "B2"
    if cols:
        last_col = get_column_letter(len(cols))
        ws.auto_filter.ref = f"A1:{last_col}{max(1, len(records) + 1)}"

    wb.save(file_path)


def _write_csv(records: List[Dict], file_path: str, cols: List[Tuple[str, str]]) -> None:
    with open(file_path, "w", encoding="utf-8-sig", newline="") as f:
        writer = csv.writer(f)
        writer.writerow([label for _, label in cols])
        for rec in records:
            writer.writerow([_display_val(rec, key) for key, _ in cols])


def _write_txt(records: List[Dict], file_path: str, cols: List[Tuple[str, str]]) -> None:
    with open(file_path, "w", encoding="utf-8") as f:
        f.write("B2B DATA COLLECTOR PRO — EXPORT REPORT\n")
        f.write(f"Total Records: {len(records)}\n")
        f.write("=" * 64 + "\n\n")
        for idx, rec in enumerate(records, start=1):
            f.write(f"[{idx}] {_display_val(rec, 'business_name')}\n")
            for key, label in cols:
                if key == "business_name":
                    continue
                f.write(f"  {label}: {_display_val(rec, key)}\n")
            f.write("-" * 48 + "\n")


def _write_json(records: List[Dict], file_path: str, cols: List[Tuple[str, str]]) -> None:
    payload = {
        "application": "B2B Data Collector Pro",
        "record_count": len(records),
        "columns": [label for _, label in cols],
        "records": [
            {
                key: _display_val(rec, key)
                for key, _ in cols
            }
            | {
                "quality_score": rec.get("quality_score", 0),
                "extraction_timestamp": rec.get("extraction_timestamp", ""),
                "provenance": rec.get("provenance_json", {}),
            }
            for rec in records
        ],
    }
    with open(file_path, "w", encoding="utf-8") as f:
        json.dump(payload, f, indent=2, ensure_ascii=False)
