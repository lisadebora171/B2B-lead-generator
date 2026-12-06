"""Pydantic data models with provenance tracking for B2B Data Collector Pro."""

from __future__ import annotations

from datetime import datetime, timezone
from typing import Dict, List, Optional
from pydantic import BaseModel, Field


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


class FieldProvenance(BaseModel):
    source_url: str
    extraction_timestamp: str = Field(default_factory=utc_now_iso)
    extraction_method: str = "html_parse"
    verification_status: str = "Extracted"


class ClassifiedUrl(BaseModel):
    raw_url: str
    normalized_url: str = ""
    domain: str = ""
    source_type: str = "INVALID"
    adapter_name: str = "none"
    is_valid: bool = False
    is_duplicate: bool = False
    error_reason: str = ""


class ContactData(BaseModel):
    official_email: str = ""
    general_email: str = ""
    all_emails: List[str] = Field(default_factory=list)
    public_phone: str = ""
    international_phone: str = ""
    all_phones: List[str] = Field(default_factory=list)
    contact_page_url: str = ""
    contact_form_url: str = ""


class SocialData(BaseModel):
    facebook_url: str = ""
    linkedin_url: str = ""
    instagram_url: str = ""
    twitter_url: str = ""
    youtube_url: str = ""


class DecisionMaker(BaseModel):
    first_name: str = ""
    last_name: str = ""
    job_title: str = ""
    professional_position: str = ""
    company_association: str = ""
    profile_url: str = ""


class BusinessExtraction(BaseModel):
    source_url: str
    normalized_url: str = ""
    source_type: str = "WEBSITE"
    adapter_used: str = ""
    extraction_status: str = "FAILED"  # SUCCESS, PARTIAL, RESTRICTED_SOURCE, UNSUPPORTED, FAILED
    status_message: str = ""
    http_status: int = 0
    pages_inspected: int = 0

    # Business Info
    business_name: str = ""
    company_name: str = ""
    business_category: str = ""
    industry: str = ""
    business_description: str = ""
    company_overview: str = ""
    headquarters: str = ""
    country: str = ""
    state: str = ""
    city: str = ""
    full_address: str = ""
    postal_code: str = ""
    website: str = ""
    google_maps_url: str = ""
    latitude: Optional[float] = None
    longitude: Optional[float] = None
    rating: Optional[float] = None

    contact: ContactData = Field(default_factory=ContactData)
    social: SocialData = Field(default_factory=SocialData)
    decision_maker: DecisionMaker = Field(default_factory=DecisionMaker)

    email_status: str = "Unknown"
    quality_score: int = 0
    extraction_timestamp: str = Field(default_factory=utc_now_iso)
    provenance: Dict[str, FieldProvenance] = Field(default_factory=dict)


class EmailValidationOutcome(BaseModel):
    email: str
    normalized_email: str
    domain: str = ""
    is_business_domain: bool = False
    status: str = "Unknown"  # Extracted, Syntax Valid, Domain Valid, MX Available, Unknown, Invalid
    syntax_valid: bool = False
    domain_valid: bool = False
    mx_available: bool = False
    mx_records: List[str] = Field(default_factory=list)
    details: str = ""
    checked_at: str = Field(default_factory=utc_now_iso)
