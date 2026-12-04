"""Drop-in playwright.sync_api compatibility module backed by AutoBrowser's WebView engine."""

from autobrowser.api.browser import Browser, BrowserContext, sync_playwright
from autobrowser.api.errors import AutomationError as Error, TimeoutError
from autobrowser.api.locator import FrameLocator, Locator
from autobrowser.api.page import Mouse, Page

__all__ = [
    "Browser",
    "BrowserContext",
    "Page",
    "Locator",
    "FrameLocator",
    "Mouse",
    "TimeoutError",
    "Error",
    "sync_playwright",
]
