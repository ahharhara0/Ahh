"""Playwright-compatible Page API backed by AutoBrowser WebView/Engine bridge."""

from autobrowser.api.locator import FrameLocator, Locator, _encode_label, _encode_role, _encode_text


class _CallableStr(str):
    """String subclass that also works if called as a method page.url()."""

    def __call__(self) -> str:
        return str(self)


class Mouse:
    def __init__(self, client, tab_id: str):
        self._client = client
        self._tab_id = tab_id

    def move(self, x: float, y: float) -> None:
        self._client.mouse_move(self._tab_id, x, y)

    def click(self, x: float, y: float) -> None:
        self._client.mouse_click(self._tab_id, x, y)


class Page:
    def __init__(self, client, tab_id: str):
        self._client = client
        self._tab_id = tab_id
        self._mouse = Mouse(client, tab_id)

    @property
    def tab_id(self) -> str:
        return self._tab_id

    @property
    def url(self) -> _CallableStr:
        return _CallableStr(self._client.url(self._tab_id) or "")

    @property
    def mouse(self) -> Mouse:
        return self._mouse

    def is_closed(self) -> bool:
        try:
            return self._tab_id not in self._client.list_pages()
        except Exception:
            return True

    def goto(self, url: str, wait_until: str | None = None, timeout: int | None = None) -> str:
        return self._client.goto(self._tab_id, url, timeout)

    def title(self) -> str:
        return self._client.title(self._tab_id)

    def content(self) -> str:
        return self._client.content(self._tab_id)

    def reload(self, timeout: int | None = None) -> None:
        self._client.reload(self._tab_id, timeout)

    def go_back(self) -> bool:
        return self._client.go_back(self._tab_id)

    def go_forward(self) -> bool:
        return self._client.go_forward(self._tab_id)

    def screenshot(self, path: str | None = None) -> str:
        return self._client.screenshot(self._tab_id, path)

    def evaluate(self, script: str):
        return self._client.evaluate(self._tab_id, script)

    def wait_for_selector(
        self, selector: str, state: str = "visible", timeout: int | None = None
    ) -> Locator:
        self._client.wait_for_selector(self._tab_id, selector, state, timeout)
        return self.locator(selector)

    def bring_to_front(self) -> None:
        self._client.switch_to_page(self._tab_id)

    def press(self, key: str, timeout: int | None = None) -> None:
        self._client.press_key(self._tab_id, "", 0, key, timeout)

    def wait_for_navigation(self, timeout: int | None = None) -> str:
        return self._client.wait_for_navigation(self._tab_id, timeout)

    def wait_for_url(self, pattern, timeout: int | None = None) -> str:
        return self._client.wait_for_url(self._tab_id, pattern, timeout)

    def wait_for_load_state(self, state: str = "load", timeout: int | None = None) -> str:
        return self._client.wait_for_load_state(self._tab_id, timeout)

    def wait_for_timeout(self, milliseconds: int) -> None:
        self._client.wait_for_timeout(milliseconds)

    def locator(self, selector: str) -> Locator:
        return Locator(self._client, self._tab_id, selector)

    def frame_locator(self, selector: str) -> FrameLocator:
        return FrameLocator(self._client, self._tab_id, [selector])

    def get_by_text(self, text: str, exact: bool = False) -> Locator:
        return Locator(self._client, self._tab_id, _encode_text(text, exact=exact))

    def get_by_role(self, role: str, name: str | None = None, exact: bool = False) -> Locator:
        return Locator(self._client, self._tab_id, _encode_role(role, name=name, exact=exact))

    def get_by_label(self, text: str, exact: bool = False) -> Locator:
        return Locator(self._client, self._tab_id, _encode_label(text, exact=exact))

    def extract_links(self) -> list[dict]:
        return self._client.extract_links(self._tab_id)

    def extract_images(self) -> list[dict]:
        return self._client.extract_images(self._tab_id)

    def extract_tables(self) -> list[list[list[str]]]:
        return self._client.extract_tables(self._tab_id)

    def extract_forms(self) -> list[dict]:
        return self._client.extract_forms(self._tab_id)

    def inspect_elements(self) -> dict:
        return self._client.inspect_elements(self._tab_id)

    def local_storage(self) -> dict:
        return self._client.get_local_storage(self._tab_id)

    def set_local_storage(self, key: str, value: str) -> bool:
        return self._client.set_local_storage(self._tab_id, key, value)

    def scroll_by(self, x: int = 0, y: int = 500) -> None:
        self._client.scroll_by(self._tab_id, x, y)

    def scroll_to_bottom(self) -> None:
        self._client.evaluate(self._tab_id, "window.scrollTo(0, document.body.scrollHeight)")

    def close(self) -> None:
        self._client.close_page(self._tab_id)

    def __eq__(self, other) -> bool:
        return isinstance(other, Page) and self._tab_id == other._tab_id

    def __hash__(self) -> int:
        return hash(self._tab_id)

    def __repr__(self) -> str:
        return f"Page(tab_id={self._tab_id!r})"
