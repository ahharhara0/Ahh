"""Playwright-compatible Locator API backed by AutoBrowser WebView/Engine bridge."""


class Locator:
    def __init__(self, client, tab_id: str, selector: str, index: int = 0):
        self._client = client
        self._tab_id = tab_id
        self._selector = selector
        self._index = index

    @property
    def first(self) -> "Locator":
        return Locator(self._client, self._tab_id, self._selector, index=0)

    def nth(self, index: int) -> "Locator":
        return Locator(self._client, self._tab_id, self._selector, index=index)

    def click(self, timeout: int | None = None) -> None:
        self._client.click(self._tab_id, self._selector, self._index, timeout)

    def tap(self, timeout: int | None = None) -> None:
        """Dispatches a genuine Android MotionEvent touch tap (isTrusted=true)."""
        self._client.tap(self._tab_id, self._selector, self._index, timeout)

    def fill(self, value: str, timeout: int | None = None) -> None:
        self._client.fill(self._tab_id, self._selector, self._index, value, timeout)

    def clear(self, timeout: int | None = None) -> None:
        self._client.clear_input(self._tab_id, self._selector, self._index, timeout)

    def type(self, value: str, delay: int = 0, timeout: int | None = None) -> None:
        self._client.type_text(self._tab_id, self._selector, self._index, value, delay, timeout)

    def press(self, key: str, timeout: int | None = None) -> None:
        self._client.press_key(self._tab_id, self._selector, self._index, key, timeout)

    def hover(self, timeout: int | None = None) -> None:
        self._client.hover(self._tab_id, self._selector, self._index, timeout)

    def select_option(self, value: str, timeout: int | None = None) -> str:
        return self._client.select_option(self._tab_id, self._selector, self._index, value, timeout)

    def check(self, timeout: int | None = None) -> None:
        self._client.set_checked(self._tab_id, self._selector, self._index, True, timeout)

    def uncheck(self, timeout: int | None = None) -> None:
        self._client.set_checked(self._tab_id, self._selector, self._index, False, timeout)

    def text_content(self, timeout: int | None = None) -> str | None:
        return self._client.text_content(self._tab_id, self._selector, self._index, timeout)

    def inner_text(self, timeout: int | None = None) -> str | None:
        return self._client.inner_text(self._tab_id, self._selector, self._index, timeout)

    def get_attribute(self, name: str, timeout: int | None = None) -> str | None:
        return self._client.get_attribute(self._tab_id, self._selector, self._index, name, timeout)

    def count(self) -> int:
        return self._client.count(self._tab_id, self._selector)

    def is_visible(self) -> bool:
        return self._client.is_visible(self._tab_id, self._selector, self._index)

    def is_enabled(self) -> bool:
        return self._client.is_enabled(self._tab_id, self._selector, self._index)

    def all_text_contents(self) -> list[str]:
        return self._client.all_text_contents(self._tab_id, self._selector)

    def wait_for(self, state: str = "visible", timeout: int | None = None) -> bool:
        return self._client.wait_for_selector(self._tab_id, self._selector, state, timeout)

    def __repr__(self) -> str:
        return f"Locator(selector={self._selector!r}, index={self._index})"
