"""Playwright-compatible Browser, BrowserContext, and sync_playwright compatibility entrypoint."""

import threading
from autobrowser.api.errors import AutomationError
from autobrowser.api.page import Page

_active_context = threading.local()


class BrowserContext:
    def __init__(self, browser: "Browser"):
        self._browser = browser

    @property
    def pages(self) -> list[Page]:
        return self._browser.pages()

    def new_page(self, url: str | None = None, active: bool = False) -> Page:
        return self._browser.new_page(url=url, active=active)

    def close(self) -> None:
        self._browser.close()


class Browser:
    def __init__(self, client, default_tab_id: str):
        self._client = client
        self._default_tab_id = default_tab_id
        self._created_pages: list[Page] = []

    def default_page(self) -> Page:
        return Page(self._client, self._default_tab_id)

    def active_page(self) -> Page:
        tab_id = self._client.active_page()
        return Page(self._client, tab_id)

    def switch_to(self, tab_id: str) -> Page:
        self._client.switch_to_page(tab_id)
        return Page(self._client, tab_id)

    def new_page(self, url: str | None = None, active: bool = False) -> Page:
        tab_id = self._client.new_page(url=url, active=active)
        page = Page(self._client, tab_id)
        self._created_pages.append(page)
        return page

    def pages(self) -> list[Page]:
        tab_ids = self._client.list_pages()
        return [Page(self._client, tid) for tid in tab_ids]

    @property
    def contexts(self) -> list[BrowserContext]:
        return [BrowserContext(self)]

    def new_context(self, **kwargs) -> BrowserContext:
        return BrowserContext(self)

    def close(self) -> None:
        for p in list(self._created_pages):
            try:
                p.close()
            except Exception:
                pass
        self._created_pages.clear()


class _BrowserTypeLauncher:
    def __init__(self, browser_provider):
        self._browser_provider = browser_provider

    def launch(self, **kwargs) -> Browser:
        return self._browser_provider()

    def launch_persistent_context(self, user_data_dir=None, **kwargs) -> BrowserContext:
        return BrowserContext(self._browser_provider())

    def connect_over_cdp(self, endpoint_url: str, **kwargs) -> Browser:
        raise AutomationError(
            "Desktop CDP attachment is unavailable on standalone Android. "
            "Run without --cdp to automate AutoBrowser's persistent WebView session directly."
        )


class _PlaywrightSession:
    def __init__(self, browser: Browser):
        self._browser = browser
        self.chromium = _BrowserTypeLauncher(lambda: self._browser)
        self.webview = _BrowserTypeLauncher(lambda: self._browser)

    def __enter__(self) -> "_PlaywrightSession":
        return self

    def __exit__(self, exc_type, exc_val, exc_tb) -> None:
        # Leave default tab intact unless user explicitly closed extra pages
        return None


class SecretsAccessor:
    def __init__(self, client):
        self._client = client

    def get(self, alias: str) -> str | None:
        return self._client.get_secret(alias)


def set_current_browser(browser: Browser | None) -> None:
    _active_context.browser = browser


def sync_playwright() -> _PlaywrightSession:
    browser = getattr(_active_context, "browser", None)
    if browser is None:
        raise RuntimeError(
            "sync_playwright() must be called inside an active AutoBrowser Pro task execution."
        )
    return _PlaywrightSession(browser)
