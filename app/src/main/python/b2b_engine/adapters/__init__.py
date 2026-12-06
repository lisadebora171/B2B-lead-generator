"""Modular source adapter registry for B2B Data Collector Pro."""

from .base import BaseAdapter
from .website_adapter import WebsiteAdapter
from .directory_adapter import DirectoryAdapter
from .platform_adapters import FacebookAdapter, LinkedInAdapter, GoogleMapsAdapter

_ADAPTERS = {
    "WEBSITE": WebsiteAdapter(),
    "CONTACT_PAGE": WebsiteAdapter(),
    "ABOUT_PAGE": WebsiteAdapter(),
    "DIRECTORY": DirectoryAdapter(),
    "FACEBOOK_PAGE": FacebookAdapter(),
    "FACEBOOK_PROFILE": FacebookAdapter(),
    "LINKEDIN_COMPANY": LinkedInAdapter(),
    "LINKEDIN_PROFILE": LinkedInAdapter(),
    "GOOGLE_MAPS": GoogleMapsAdapter(),
    "GOOGLE_MAPS_SHORT": GoogleMapsAdapter(),
}


def get_adapter(source_type: str) -> BaseAdapter:
    return _ADAPTERS.get(source_type, WebsiteAdapter())


__all__ = [
    "BaseAdapter",
    "WebsiteAdapter",
    "DirectoryAdapter",
    "FacebookAdapter",
    "LinkedInAdapter",
    "GoogleMapsAdapter",
    "get_adapter",
]
