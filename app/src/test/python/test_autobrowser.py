"""Host Python unit tests verifying autobrowser.api and autobrowser.runtime.runner behavior."""

import json
import os
import sys
import threading
import unittest

sys.path.insert(0, os.path.abspath("app/src/main/python"))

from autobrowser.runtime.runner import MAX_OUTPUT_LINES, run_user_script


class _MockBridge:
    def __init__(self, cancel_after_checks: int | None = None):
        self.cancelled = False
        self.checks = 0
        self.cancel_after_checks = cancel_after_checks
        self.logs: list[tuple[str, str]] = []
        self.errors: list[tuple[int, str]] = []
        self.calls: list[tuple] = []

    def isCancelled(self) -> bool:
        self.checks += 1
        if self.cancel_after_checks is not None and self.checks >= self.cancel_after_checks:
            self.cancelled = True
        return self.cancelled

    def waitIfPaused(self) -> None:
        return None

    def onPythonOutput(self, level: str, message: str) -> None:
        self.logs.append((level, message))

    def onPythonError(self, line: int, message: str, traceback: str) -> None:
        self.errors.append((line, message))

    def goto(self, tab_id: str, url: str, timeout_ms: int) -> str:
        self.calls.append(("goto", tab_id, url, timeout_ms))
        return json.dumps({"ok": True, "value": url})

    def click(self, tab_id: str, selector: str, index: int, timeout_ms: int) -> str:
        self.calls.append(("click", tab_id, selector, index, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def tap(self, tab_id: str, selector: str, index: int, timeout_ms: int) -> str:
        self.calls.append(("tap", tab_id, selector, index, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def fill(self, tab_id: str, selector: str, index: int, value: str, timeout_ms: int) -> str:
        self.calls.append(("fill", tab_id, selector, index, value, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def selectOption(self, tab_id: str, selector: str, index: int, value: str, timeout_ms: int) -> str:
        self.calls.append(("selectOption", tab_id, selector, index, value, timeout_ms))
        return json.dumps({"ok": True, "value": value})

    def setChecked(self, tab_id: str, selector: str, index: int, checked: bool, timeout_ms: int) -> str:
        self.calls.append(("setChecked", tab_id, selector, index, checked, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def textContent(self, tab_id: str, selector: str, index: int, timeout_ms: int) -> str:
        self.calls.append(("textContent", tab_id, selector, index, timeout_ms))
        return json.dumps({"ok": True, "value": "Hello"})

    def newPage(self) -> str:
        self.calls.append(("newPage",))
        return json.dumps({"ok": True, "value": "tab_2"})

    def newPageWithOptions(self, url: str, active: bool) -> str:
        self.calls.append(("newPageWithOptions", url, active))
        return json.dumps({"ok": True, "value": "tab_2"})

    def activePage(self) -> str:
        self.calls.append(("activePage",))
        return json.dumps({"ok": True, "value": "tab_1"})

    def switchToPage(self, tab_id: str) -> str:
        self.calls.append(("switchToPage", tab_id))
        return json.dumps({"ok": True, "value": True})

    def pressKey(self, tab_id: str, selector: str, index: int, key: str, timeout_ms: int) -> str:
        self.calls.append(("pressKey", tab_id, selector, index, key, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def hover(self, tab_id: str, selector: str, index: int, timeout_ms: int) -> str:
        self.calls.append(("hover", tab_id, selector, index, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def clearInput(self, tab_id: str, selector: str, index: int, timeout_ms: int) -> str:
        self.calls.append(("clearInput", tab_id, selector, index, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def waitForUrl(self, tab_id: str, pattern: str, timeout_ms: int) -> str:
        self.calls.append(("waitForUrl", tab_id, pattern, timeout_ms))
        return json.dumps({"ok": True, "value": "https://example.com/dashboard"})

    def extractTables(self, tab_id: str) -> str:
        self.calls.append(("extractTables", tab_id))
        return json.dumps({"ok": True, "value": [[["ColA", "ColB"], ["1", "2"]]]})

    def getLocalStorage(self, tab_id: str) -> str:
        self.calls.append(("getLocalStorage", tab_id))
        return json.dumps({"ok": True, "value": {"theme": "dark"}})

    def sleepMs(self, ms: int) -> None:
        self.calls.append(("sleepMs", ms))


class AutoBrowserPythonTests(unittest.TestCase):
    def test_semantic_locators_tap_select_and_check(self):
        bridge = _MockBridge()
        code = (
            'page.goto("https://example.com")\n'
            'page.get_by_text("Continue", exact=True).tap()\n'
            'page.get_by_role("button", name="Submit").click()\n'
            'page.get_by_label("Country").select_option("SA")\n'
            'page.locator("input#agree").check()\n'
            'print(page.locator("h1").text_content())\n'
        )
        res = json.loads(run_user_script("t1", "test.py", code, bridge, "tab_1", 10_000))
        self.assertEqual(res["status"], "COMPLETED")
        op_names = [c[0] for c in bridge.calls]
        self.assertEqual(op_names, ["goto", "tap", "click", "selectOption", "setChecked", "textContent"])
        self.assertTrue(bridge.calls[1][2].startswith("__ab_text__:"))
        self.assertTrue(bridge.calls[2][2].startswith("__ab_role__:"))
        self.assertTrue(bridge.calls[3][2].startswith("__ab_label__:"))
        self.assertIn(("OUTPUT", "Hello"), bridge.logs)

    def test_cooperative_time_sleep_cancels_promptly(self):
        bridge = _MockBridge(cancel_after_checks=3)
        code = "import time\ntime.sleep(5)\n"
        res = json.loads(run_user_script("t2", "cancel.py", code, bridge, "tab_1", 10_000))
        self.assertEqual(res["status"], "CANCELLED")

    def test_output_line_limit_truncates_safely(self):
        bridge = _MockBridge()
        code = f"for i in range({MAX_OUTPUT_LINES + 50}):\n    print(i)\n"
        res = json.loads(run_user_script("t3", "flood.py", code, bridge, "tab_1", 10_000))
        self.assertEqual(res["status"], "COMPLETED")
        warn_msgs = [msg for lvl, msg in bridge.logs if lvl == "WARN"]
        self.assertTrue(any("Output limit reached" in m for m in warn_msgs))

    def test_playwright_import_error_reports_friendly_hint_and_line(self):
        bridge = _MockBridge()
        code = "x = 1\nimport playwright\n"
        res = json.loads(run_user_script("t4", "bad_import.py", code, bridge, "tab_1", 10_000))
        self.assertEqual(res["status"], "FAILED")
        self.assertEqual(res["lineNumber"], 2)
        self.assertIn("sync_playwright", res["message"])

    def test_full_browser_multi_tab_keyboard_hover_tables_and_local_storage(self):
        bridge = _MockBridge()
        code = (
            'active = browser.active_page()\n'
            'tab2 = browser.new_page("https://example.com/login", active=True)\n'
            'tab2.locator("input#email").clear()\n'
            'tab2.locator("input#email").fill("user@example.com")\n'
            'tab2.locator("input#email").press("Enter")\n'
            'tab2.locator(".menu").hover()\n'
            'url = tab2.wait_for_url("dashboard")\n'
            'tables = tab2.extract_tables()\n'
            'ls = tab2.local_storage()\n'
            'active.bring_to_front()\n'
            'print(url, tables[0][1][0], ls["theme"])\n'
        )
        res = json.loads(run_user_script("t5", "full_browser.py", code, bridge, "tab_1", 10_000))
        self.assertEqual(res["status"], "COMPLETED")
        op_names = [c[0] for c in bridge.calls]
        self.assertEqual(
            op_names,
            [
                "activePage",
                "newPageWithOptions",
                "clearInput",
                "fill",
                "pressKey",
                "hover",
                "waitForUrl",
                "extractTables",
                "getLocalStorage",
                "switchToPage",
            ],
        )
        self.assertIn(("OUTPUT", "https://example.com/dashboard 1 dark"), bridge.logs)


if __name__ == "__main__":
    unittest.main()
