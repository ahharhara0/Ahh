"""Playwright-compatible Locator and FrameLocator APIs backed by AutoBrowser WebView/Engine bridge."""

import json


def _encode_role(role: str, name: str | None = None, exact: bool = False) -> str:
    return f"__ab_role__:{json.dumps({'role': role, 'name': name, 'exact': bool(exact)})}"


def _encode_text(text: str, exact: bool = False) -> str:
    return f"__ab_text__:{json.dumps({'text': text, 'exact': bool(exact)})}"


def _encode_label(text: str, exact: bool = False) -> str:
    return f"__ab_label__:{json.dumps({'label': text, 'exact': bool(exact)})}"


def _chain_raw_selectors(parent_raw: str, child_raw: str) -> str:
    if parent_raw.startswith("__ab_chain__:"):
        steps = json.loads(parent_raw[13:])
    else:
        steps = [parent_raw]
    if child_raw.startswith("__ab_chain__:"):
        steps.extend(json.loads(child_raw[13:]))
    else:
        steps.append(child_raw)
    return f"__ab_chain__:{json.dumps(steps)}"


def _wrap_frames(frame_selectors: list[str], target_raw: str) -> str:
    if not frame_selectors:
        return target_raw
    return f"__ab_frame__:{json.dumps({'frames': frame_selectors, 'target': target_raw})}"


class Locator:
    def __init__(
        self,
        client,
        tab_id: str,
        selector: str,
        index: int = 0,
        frame_selectors: list[str] | None = None,
    ):
        self._client = client
        self._tab_id = tab_id
        self._raw_selector = selector
        self._frame_selectors = list(frame_selectors or [])
        self._selector = _wrap_frames(self._frame_selectors, self._raw_selector)
        self._index = index

    @property
    def first(self) -> "Locator":
        return Locator(
            self._client,
            self._tab_id,
            self._raw_selector,
            index=0,
            frame_selectors=self._frame_selectors,
        )

    def nth(self, index: int) -> "Locator":
        return Locator(
            self._client,
            self._tab_id,
            self._raw_selector,
            index=index,
            frame_selectors=self._frame_selectors,
        )

    def locator(self, selector: str) -> "Locator":
        chained = _chain_raw_selectors(self._raw_selector, selector)
        return Locator(
            self._client,
            self._tab_id,
            chained,
            index=0,
            frame_selectors=self._frame_selectors,
        )

    def get_by_text(self, text: str, exact: bool = False) -> "Locator":
        return self.locator(_encode_text(text, exact=exact))

    def get_by_role(self, role: str, name: str | None = None, exact: bool = False) -> "Locator":
        return self.locator(_encode_role(role, name=name, exact=exact))

    def get_by_label(self, text: str, exact: bool = False) -> "Locator":
        return self.locator(_encode_label(text, exact=exact))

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

    def is_checked(self) -> bool:
        return self._client.is_checked(self._tab_id, self._selector, self._index)

    def input_value(self, timeout: int | None = None) -> str:
        return self._client.input_value(self._tab_id, self._selector, self._index, timeout)

    def bounding_box(self) -> dict | None:
        return self._client.bounding_box(self._tab_id, self._selector, self._index)

    def scroll_into_view_if_needed(self, timeout: int | None = None) -> None:
        self._client.scroll_into_view(self._tab_id, self._selector, self._index, timeout)

    def evaluate(self, expression: str, arg=None):
        return self._client.evaluate_on_element(
            self._tab_id, self._selector, self._index, expression, arg
        )

    def text_content(self, timeout: int | None = None) -> str | None:
        return self._client.text_content(self._tab_id, self._selector, self._index, timeout)

    def inner_text(self, timeout: int | None = None) -> str | None:
        return self._client.inner_text(self._tab_id, self._selector, self._index, timeout)

    def get_attribute(self, name: str, timeout: int | None = None) -> str | None:
        return self._client.get_attribute(self._tab_id, self._selector, self._index, name, timeout)

    def count(self) -> int:
        return self._client.count(self._tab_id, self._selector)

    def is_visible(self, timeout: int | None = None) -> bool:
        return self._client.is_visible(self._tab_id, self._selector, self._index)

    def is_enabled(self, timeout: int | None = None) -> bool:
        return self._client.is_enabled(self._tab_id, self._selector, self._index)

    def all_text_contents(self) -> list[str]:
        return self._client.all_text_contents(self._tab_id, self._selector)

    def wait_for(self, state: str = "visible", timeout: int | None = None) -> bool:
        return self._client.wait_for_selector(
            self._tab_id, self._selector, state, timeout, index=self._index
        )

    def __repr__(self) -> str:
        return f"Locator(selector={self._selector!r}, index={self._index})"


class FrameLocator:
    def __init__(self, client, tab_id: str, frame_selectors: list[str]):
        self._client = client
        self._tab_id = tab_id
        self._frame_selectors = list(frame_selectors)

    @property
    def first(self) -> "FrameLocator":
        return self

    def nth(self, index: int) -> "FrameLocator":
        return self

    def frame_locator(self, selector: str) -> "FrameLocator":
        return FrameLocator(self._client, self._tab_id, self._frame_selectors + [selector])

    def locator(self, selector: str) -> Locator:
        return Locator(
            self._client,
            self._tab_id,
            selector,
            index=0,
            frame_selectors=self._frame_selectors,
        )

    def get_by_text(self, text: str, exact: bool = False) -> Locator:
        return self.locator(_encode_text(text, exact=exact))

    def get_by_role(self, role: str, name: str | None = None, exact: bool = False) -> Locator:
        return self.locator(_encode_role(role, name=name, exact=exact))

    def get_by_label(self, text: str, exact: bool = False) -> Locator:
        return self.locator(_encode_label(text, exact=exact))

    def __repr__(self) -> str:
        return f"FrameLocator(frames={self._frame_selectors!r})"
