"""Bridge client translating Python automation calls into Kotlin AutomationBridge invocations."""

import json
from autobrowser.api.errors import (
    AutomationError,
    ElementNotFoundError,
    NavigationError,
    SecurityBlockedError,
    TaskCancelledError,
    TimeoutError,
)


class BridgeClient:
    def __init__(self, kotlin_bridge):
        self._bridge = kotlin_bridge

    def check_control(self):
        if self._bridge.isCancelled():
            raise TaskCancelledError("Task was cancelled or stopped.")
        self._bridge.waitIfPaused()
        if self._bridge.isCancelled():
            raise TaskCancelledError("Task was cancelled or stopped.")

    def _unwrap(self, raw_json: str):
        self.check_control()
        data = json.loads(raw_json)
        if data.get("ok", False):
            return data.get("value")

        err_type = data.get("errorType", "AutomationError")
        msg = data.get("message", "Unknown automation error")
        if err_type == "Cancelled":
            raise TaskCancelledError(msg)
        if err_type == "Timeout":
            raise TimeoutError(msg)
        if err_type == "ElementNotFound":
            raise ElementNotFoundError(msg)
        if err_type == "Navigation":
            raise NavigationError(msg)
        if err_type == "Security":
            raise SecurityBlockedError(msg)
        raise AutomationError(msg)

    def new_page(self, url: str | None = None, active: bool = False) -> str:
        self.check_control()
        if (url is not None or active) and hasattr(self._bridge, "newPageWithOptions"):
            return self._unwrap(self._bridge.newPageWithOptions(url or "", bool(active)))
        return self._unwrap(self._bridge.newPage())

    def active_page(self) -> str:
        self.check_control()
        return self._unwrap(self._bridge.activePage())

    def switch_to_page(self, tab_id: str) -> bool:
        self.check_control()
        return bool(self._unwrap(self._bridge.switchToPage(tab_id)))

    def list_pages(self) -> list:
        self.check_control()
        return self._unwrap(self._bridge.listPages())

    def close_page(self, tab_id: str) -> None:
        self.check_control()
        self._unwrap(self._bridge.closePage(tab_id))

    def goto(self, tab_id: str, url: str, timeout_ms: int | None = None) -> str:
        self.check_control()
        return self._unwrap(self._bridge.goto(tab_id, url, int(timeout_ms or -1)))

    def url(self, tab_id: str) -> str:
        self.check_control()
        return self._unwrap(self._bridge.currentUrl(tab_id))

    def title(self, tab_id: str) -> str:
        self.check_control()
        return self._unwrap(self._bridge.title(tab_id))

    def content(self, tab_id: str) -> str:
        self.check_control()
        return self._unwrap(self._bridge.content(tab_id))

    def reload(self, tab_id: str, timeout_ms: int | None = None) -> None:
        self.check_control()
        self._unwrap(self._bridge.reload(tab_id, int(timeout_ms or -1)))

    def go_back(self, tab_id: str) -> bool:
        self.check_control()
        return bool(self._unwrap(self._bridge.goBack(tab_id)))

    def go_forward(self, tab_id: str) -> bool:
        self.check_control()
        return bool(self._unwrap(self._bridge.goForward(tab_id)))

    def screenshot(self, tab_id: str, path: str | None = None) -> str:
        self.check_control()
        return self._unwrap(self._bridge.screenshot(tab_id, path or ""))

    def evaluate(self, tab_id: str, script: str):
        self.check_control()
        return self._unwrap(self._bridge.evaluate(tab_id, script))

    def evaluate_on_element(self, tab_id: str, selector: str, index: int, script: str, arg=None):
        self.check_control()
        if hasattr(self._bridge, "evaluateOnElement"):
            return self._unwrap(
                self._bridge.evaluateOnElement(tab_id, selector, int(index), script, json.dumps(arg))
            )
        return self._unwrap(self._bridge.evaluate(tab_id, script))

    def wait_for_selector(
        self,
        tab_id: str,
        selector: str,
        state: str = "visible",
        timeout_ms: int | None = None,
        index: int = 0,
    ) -> bool:
        self.check_control()
        if hasattr(self._bridge, "waitForSelectorIndex"):
            return bool(
                self._unwrap(
                    self._bridge.waitForSelectorIndex(
                        tab_id, selector, int(index), state, int(timeout_ms or -1)
                    )
                )
            )
        return bool(
            self._unwrap(
                self._bridge.waitForSelector(tab_id, selector, state, int(timeout_ms or -1))
            )
        )

    def wait_for_navigation(self, tab_id: str, timeout_ms: int | None = None) -> str:
        self.check_control()
        return self._unwrap(self._bridge.waitForNavigation(tab_id, int(timeout_ms or -1)))

    def wait_for_url(self, tab_id: str, pattern, timeout_ms: int | None = None) -> str:
        self.check_control()
        pat_str = pattern.pattern if hasattr(pattern, "pattern") else str(pattern)
        return self._unwrap(self._bridge.waitForUrl(tab_id, pat_str, int(timeout_ms or -1)))

    def wait_for_load_state(self, tab_id: str, timeout_ms: int | None = None) -> str:
        self.check_control()
        return self._unwrap(self._bridge.waitForLoadState(tab_id, int(timeout_ms or -1)))

    def wait_for_timeout(self, ms: int) -> None:
        self.check_control()
        self._unwrap(self._bridge.waitForTimeout(int(ms)))

    def click(self, tab_id: str, selector: str, index: int = 0, timeout_ms: int | None = None) -> None:
        self.check_control()
        self._unwrap(self._bridge.click(tab_id, selector, int(index), int(timeout_ms or -1)))

    def tap(self, tab_id: str, selector: str, index: int = 0, timeout_ms: int | None = None) -> None:
        self.check_control()
        self._unwrap(self._bridge.tap(tab_id, selector, int(index), int(timeout_ms or -1)))

    def fill(
        self, tab_id: str, selector: str, index: int, value: str, timeout_ms: int | None = None
    ) -> None:
        self.check_control()
        self._unwrap(
            self._bridge.fill(tab_id, selector, int(index), str(value), int(timeout_ms or -1))
        )

    def clear_input(
        self, tab_id: str, selector: str, index: int = 0, timeout_ms: int | None = None
    ) -> None:
        self.check_control()
        self._unwrap(
            self._bridge.clearInput(tab_id, selector, int(index), int(timeout_ms or -1))
        )

    def type_text(
        self,
        tab_id: str,
        selector: str,
        index: int,
        value: str,
        delay_ms: int = 0,
        timeout_ms: int | None = None,
    ) -> None:
        self.check_control()
        self._unwrap(
            self._bridge.typeText(
                tab_id, selector, int(index), str(value), int(delay_ms), int(timeout_ms or -1)
            )
        )

    def press_key(
        self, tab_id: str, selector: str, index: int, key: str, timeout_ms: int | None = None
    ) -> None:
        self.check_control()
        self._unwrap(
            self._bridge.pressKey(tab_id, selector, int(index), str(key), int(timeout_ms or -1))
        )

    def hover(
        self, tab_id: str, selector: str, index: int = 0, timeout_ms: int | None = None
    ) -> None:
        self.check_control()
        self._unwrap(self._bridge.hover(tab_id, selector, int(index), int(timeout_ms or -1)))

    def select_option(
        self, tab_id: str, selector: str, index: int, value: str, timeout_ms: int | None = None
    ) -> str:
        self.check_control()
        return str(
            self._unwrap(
                self._bridge.selectOption(
                    tab_id, selector, int(index), str(value), int(timeout_ms or -1)
                )
            )
        )

    def set_checked(
        self, tab_id: str, selector: str, index: int, checked: bool, timeout_ms: int | None = None
    ) -> None:
        self.check_control()
        self._unwrap(
            self._bridge.setChecked(
                tab_id, selector, int(index), bool(checked), int(timeout_ms or -1)
            )
        )

    def is_checked(self, tab_id: str, selector: str, index: int = 0) -> bool:
        self.check_control()
        return bool(self._unwrap(self._bridge.isChecked(tab_id, selector, int(index))))

    def input_value(self, tab_id: str, selector: str, index: int = 0, timeout_ms: int | None = None) -> str:
        self.check_control()
        val = self._unwrap(self._bridge.inputValue(tab_id, selector, int(index), int(timeout_ms or -1)))
        return "" if val is None else str(val)

    def bounding_box(self, tab_id: str, selector: str, index: int = 0) -> dict | None:
        self.check_control()
        val = self._unwrap(self._bridge.boundingBox(tab_id, selector, int(index)))
        return dict(val) if isinstance(val, dict) else val

    def scroll_into_view(
        self, tab_id: str, selector: str, index: int = 0, timeout_ms: int | None = None
    ) -> None:
        self.check_control()
        self._unwrap(self._bridge.scrollIntoView(tab_id, selector, int(index), int(timeout_ms or -1)))

    def text_content(self, tab_id: str, selector: str, index: int = 0, timeout_ms: int | None = None):
        self.check_control()
        return self._unwrap(
            self._bridge.textContent(tab_id, selector, int(index), int(timeout_ms or -1))
        )

    def inner_text(self, tab_id: str, selector: str, index: int = 0, timeout_ms: int | None = None):
        self.check_control()
        return self._unwrap(
            self._bridge.innerText(tab_id, selector, int(index), int(timeout_ms or -1))
        )

    def get_attribute(
        self, tab_id: str, selector: str, index: int, name: str, timeout_ms: int | None = None
    ):
        self.check_control()
        return self._unwrap(
            self._bridge.getAttribute(tab_id, selector, int(index), name, int(timeout_ms or -1))
        )

    def count(self, tab_id: str, selector: str) -> int:
        self.check_control()
        return int(self._unwrap(self._bridge.count(tab_id, selector)))

    def is_visible(self, tab_id: str, selector: str, index: int = 0) -> bool:
        self.check_control()
        return bool(self._unwrap(self._bridge.isVisible(tab_id, selector, int(index))))

    def is_enabled(self, tab_id: str, selector: str, index: int = 0) -> bool:
        self.check_control()
        return bool(self._unwrap(self._bridge.isEnabled(tab_id, selector, int(index))))

    def all_text_contents(self, tab_id: str, selector: str) -> list:
        self.check_control()
        return list(self._unwrap(self._bridge.allTextContents(tab_id, selector)))

    def extract_links(self, tab_id: str) -> list:
        self.check_control()
        return list(self._unwrap(self._bridge.extractLinks(tab_id)))

    def extract_images(self, tab_id: str) -> list:
        self.check_control()
        return list(self._unwrap(self._bridge.extractImages(tab_id)))

    def extract_tables(self, tab_id: str) -> list:
        self.check_control()
        return list(self._unwrap(self._bridge.extractTables(tab_id)))

    def extract_forms(self, tab_id: str) -> list:
        self.check_control()
        return list(self._unwrap(self._bridge.extractForms(tab_id)))

    def inspect_elements(self, tab_id: str) -> dict:
        self.check_control()
        return dict(self._unwrap(self._bridge.inspectPageElements(tab_id)))

    def get_local_storage(self, tab_id: str) -> dict:
        self.check_control()
        return dict(self._unwrap(self._bridge.getLocalStorage(tab_id)))

    def set_local_storage(self, tab_id: str, key: str, value: str) -> bool:
        self.check_control()
        return bool(self._unwrap(self._bridge.setLocalStorage(tab_id, str(key), str(value))))

    def scroll_by(self, tab_id: str, x: int = 0, y: int = 500) -> None:
        self.check_control()
        self._unwrap(self._bridge.scrollBy(tab_id, int(x), int(y)))

    def mouse_move(self, tab_id: str, x: float, y: float) -> None:
        self.check_control()
        self._unwrap(self._bridge.mouseMove(tab_id, float(x), float(y)))

    def mouse_click(self, tab_id: str, x: float, y: float) -> None:
        self.check_control()
        self._unwrap(self._bridge.mouseClick(tab_id, float(x), float(y)))

    def get_secret(self, alias: str) -> str | None:
        self.check_control()
        return self._unwrap(self._bridge.getSecret(alias))
