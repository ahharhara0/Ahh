"""Host Python unit tests verifying autobrowser.api, playwright.sync_api, and runner behavior."""

import json
import os
import sys
import tempfile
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
        self.tabs: dict[str, str] = {"tab_1": "https://example.com/start"}
        self.input_values: dict[str, str] = {"#target-address-input": "1PWo3JeB9jrGwfHDNpdGK54CRas7fsVzXU"}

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

    def currentUrl(self, tab_id: str) -> str:
        return json.dumps({"ok": True, "value": self.tabs.get(tab_id, "about:blank")})

    def listPages(self) -> str:
        return json.dumps({"ok": True, "value": list(self.tabs.keys())})

    def goto(self, tab_id: str, url: str, timeout_ms: int) -> str:
        self.tabs[tab_id] = url
        self.calls.append(("goto", tab_id, url, timeout_ms))
        return json.dumps({"ok": True, "value": url})

    def click(self, tab_id: str, selector: str, index: int, timeout_ms: int) -> str:
        self.calls.append(("click", tab_id, selector, index, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def tap(self, tab_id: str, selector: str, index: int, timeout_ms: int) -> str:
        self.calls.append(("tap", tab_id, selector, index, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def fill(self, tab_id: str, selector: str, index: int, value: str, timeout_ms: int) -> str:
        self.input_values[selector] = value
        self.calls.append(("fill", tab_id, selector, index, value, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def selectOption(self, tab_id: str, selector: str, index: int, value: str, timeout_ms: int) -> str:
        self.calls.append(("selectOption", tab_id, selector, index, value, timeout_ms))
        return json.dumps({"ok": True, "value": value})

    def setChecked(self, tab_id: str, selector: str, index: int, checked: bool, timeout_ms: int) -> str:
        self.calls.append(("setChecked", tab_id, selector, index, checked, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def isChecked(self, tab_id: str, selector: str, index: int) -> str:
        self.calls.append(("isChecked", tab_id, selector, index))
        return json.dumps({"ok": True, "value": False})

    def inputValue(self, tab_id: str, selector: str, index: int, timeout_ms: int) -> str:
        self.calls.append(("inputValue", tab_id, selector, index, timeout_ms))
        return json.dumps({"ok": True, "value": self.input_values.get(selector, "")})

    def boundingBox(self, tab_id: str, selector: str, index: int) -> str:
        self.calls.append(("boundingBox", tab_id, selector, index))
        return json.dumps({"ok": True, "value": {"x": 10.0, "y": 20.0, "width": 120.0, "height": 40.0}})

    def scrollIntoView(self, tab_id: str, selector: str, index: int, timeout_ms: int) -> str:
        self.calls.append(("scrollIntoView", tab_id, selector, index, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def evaluate(self, tab_id: str, script: str) -> str:
        self.calls.append(("evaluate", tab_id, script))
        return json.dumps({"ok": True, "value": self.tabs.get(tab_id, "about:blank")})

    def evaluateOnElement(self, tab_id: str, selector: str, index: int, script: str, arg_json: str) -> str:
        self.calls.append(("evaluateOnElement", tab_id, selector, index, script, arg_json))
        return json.dumps({"ok": True, "value": True})

    def waitForSelectorIndex(self, tab_id: str, selector: str, index: int, state: str, timeout_ms: int) -> str:
        self.calls.append(("waitForSelectorIndex", tab_id, selector, index, state, timeout_ms))
        return json.dumps({"ok": True, "value": True})

    def waitForTimeout(self, ms: int) -> str:
        self.calls.append(("waitForTimeout", ms))
        return json.dumps({"ok": True, "value": True})

    def isVisible(self, tab_id: str, selector: str, index: int) -> str:
        self.calls.append(("isVisible", tab_id, selector, index))
        return json.dumps({"ok": True, "value": True})

    def isEnabled(self, tab_id: str, selector: str, index: int) -> str:
        self.calls.append(("isEnabled", tab_id, selector, index))
        return json.dumps({"ok": True, "value": True})

    def count(self, tab_id: str, selector: str) -> str:
        self.calls.append(("count", tab_id, selector))
        return json.dumps({"ok": True, "value": 1})

    def textContent(self, tab_id: str, selector: str, index: int, timeout_ms: int) -> str:
        self.calls.append(("textContent", tab_id, selector, index, timeout_ms))
        return json.dumps({"ok": True, "value": "Hello"})

    def newPage(self) -> str:
        self.tabs["tab_2"] = "about:blank"
        self.calls.append(("newPage",))
        return json.dumps({"ok": True, "value": "tab_2"})

    def newPageWithOptions(self, url: str, active: bool) -> str:
        self.tabs["tab_2"] = url or "about:blank"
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

    def mouseMove(self, tab_id: str, x: float, y: float) -> str:
        self.calls.append(("mouseMove", tab_id, x, y))
        return json.dumps({"ok": True, "value": True})

    def mouseClick(self, tab_id: str, x: float, y: float) -> str:
        self.calls.append(("mouseClick", tab_id, x, y))
        return json.dumps({"ok": True, "value": True})

    def getAttribute(self, tab_id: str, selector: str, index: int, name: str, timeout_ms: int) -> str:
        self.calls.append(("getAttribute", tab_id, selector, index, name, timeout_ms))
        val = "true" if name == "aria-checked" else None
        return json.dumps({"ok": True, "value": val})

    def screenshot(self, tab_id: str, path: str) -> str:
        self.calls.append(("screenshot", tab_id, path))
        return json.dumps({"ok": True, "value": path or "shot.png"})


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

    def test_missing_package_import_error_reports_friendly_hint_and_line(self):
        bridge = _MockBridge()
        code = "x = 1\nimport nonexistent_pkg_xyz\n"
        res = json.loads(run_user_script("t4", "bad_import.py", code, bridge, "tab_1", 10_000))
        self.assertEqual(res["status"], "FAILED")
        self.assertEqual(res["lineNumber"], 2)
        self.assertIn("nonexistent_pkg_xyz", res["message"])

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

    def test_playwright_sync_api_frames_chains_context_pages_url_and_writable_workspace(self):
        bridge = _MockBridge()
        code = (
            'import logging\n'
            'import re\n'
            'import signal\n'
            'import sys\n'
            'from pathlib import Path\n'
            'from playwright.sync_api import (\n'
            '    BrowserContext,\n'
            '    FrameLocator,\n'
            '    Page,\n'
            '    TimeoutError as PlaywrightTimeoutError,\n'
            '    sync_playwright,\n'
            ')\n'
            '\n'
            'base = Path(__file__).resolve().parent\n'
            'logs_dir = base / "logs"\n'
            'logs_dir.mkdir(parents=True, exist_ok=True)\n'
            'log_file = logs_dir / "run.log"\n'
            'handler = logging.StreamHandler(sys.stdout)\n'
            'signal.signal(signal.SIGINT, lambda *_: None)\n'
            '\n'
            'with sync_playwright() as p:\n'
            '    ctx: BrowserContext = p.chromium.launch_persistent_context(user_data_dir=str(base / "profile"))\n'
            '    p1: Page = ctx.pages[0]\n'
            '    seen: set[Page] = {p1}\n'
            '    assert Page(p1._client, p1.tab_id) in seen\n'
            '    p1.goto("https://aistudio.google.com/apps/abc123", wait_until="domcontentloaded", timeout=10000)\n'
            '    assert "accounts.google.com" not in p1.url\n'
            '    assert p1.url() == "https://aistudio.google.com/apps/abc123"\n'
            '    assert not p1.is_closed()\n'
            '    p1.wait_for_url(re.compile(r".*/apps/[a-zA-Z0-9_-]+"), timeout=5000)\n'
            '    frame: FrameLocator = p1.frame_locator(\'iframe[title="Preview"]\').first\n'
            '    btn = frame.get_by_role("group", name="Performance Profile").get_by_role("button", name="Ultra", exact=True)\n'
            '    btn.wait_for(state="visible", timeout=5000)\n'
            '    btn.evaluate("el => el.scrollIntoView()")\n'
            '    btn.click()\n'
            '    inp = frame.locator("#target-address-input")\n'
            '    inp.fill("1PWo3")\n'
            '    assert inp.input_value() == "1PWo3"\n'
            '    chk = frame.locator("#authorization-checkbox")\n'
            '    if not chk.is_checked():\n'
            '        chk.check()\n'
            '    box = btn.bounding_box()\n'
            '    assert box["width"] == 120.0\n'
            '    btn.scroll_into_view_if_needed()\n'
            '    p1.mouse.move(box["x"], box["y"])\n'
            '    p2 = ctx.new_page()\n'
            '    assert p2 not in seen\n'
            '    log_file.write_text("ok", encoding="utf-8")\n'
            '    print("PLAYWRIGHT_OK", len(ctx.pages))\n'
        )

        result_holder = {}
        with tempfile.TemporaryDirectory() as tmp_dir:
            def _worker():
                result_holder["res"] = json.loads(
                    run_user_script("t6", "btc_test.py", code, bridge, "tab_1", 0, tmp_dir)
                )

            t = threading.Thread(target=_worker)
            t.start()
            t.join()

            res = result_holder["res"]
            self.assertEqual(res["status"], "COMPLETED", msg=res)
            self.assertTrue(os.path.exists(os.path.join(tmp_dir, "logs", "run.log")))
            self.assertIn(("OUTPUT", "PLAYWRIGHT_OK 2"), bridge.logs)

            frame_clicks = [c for c in bridge.calls if c[0] == "click"]
            self.assertEqual(len(frame_clicks), 1)
            encoded_sel = frame_clicks[0][2]
            self.assertTrue(encoded_sel.startswith("__ab_frame__:"))
            frame_payload = json.loads(encoded_sel[13:])
            self.assertEqual(frame_payload["frames"], ['iframe[title="Preview"]'])
            self.assertTrue(frame_payload["target"].startswith("__ab_chain__:"))
            chain_steps = json.loads(frame_payload["target"][13:])
            self.assertEqual(len(chain_steps), 2)
            self.assertIn('"exact": true', chain_steps[1])

    def test_embedded_btc_automation_android_script_runs_end_to_end(self):
        kt_path = os.path.abspath("app/src/main/java/com/example/editor/PythonEditorSupport.kt")
        with open(kt_path, "r", encoding="utf-8") as fh:
            kt_src = fh.read()
        marker = 'val BTC_AUTOMATION_ANDROID_SCRIPT = """'
        start = kt_src.index(marker) + len(marker)
        end = kt_src.index('""".trimIndent()', start)
        btc_code = kt_src[start:end]

        # Run a 1-cycle automation run with --workers 2 and --max-cycles 1
        btc_run_code = (
            btc_code.replace('MAX_CYCLES = 0', 'MAX_CYCLES = 1')
            + '\n# Verified execution complete\n'
        )
        bridge = _MockBridge()
        # Simulate pre-opened AI Studio app URL on tab_1
        bridge.tabs["tab_1"] = "https://aistudio.google.com/apps/fdb3363b-68ae-476b-a041-965fbadc1887"
        with tempfile.TemporaryDirectory() as tmp_dir:
            res = json.loads(
                run_user_script("t7", "btc_automation_android.py", btc_run_code, bridge, "tab_1", 10_000, tmp_dir)
            )
            self.assertEqual(res["status"], "COMPLETED", msg=res)
            self.assertTrue(os.path.exists(os.path.join(tmp_dir, "logs", "subranges.log")))
            output_lines = [m for lvl, m in bridge.logs if lvl == "OUTPUT"]
            self.assertTrue(any("Verification RUNNING [OK]" in line for line in output_lines), msg=output_lines)
            self.assertTrue(any("Verification cycles started: 1" in line for line in output_lines), msg=output_lines)

    def test_persistent_logging_without_force_and_hard_timeout_cannot_be_swallowed(self):
        import logging

        # Simulate stale root logger from an earlier run in a persistent interpreter
        logging.basicConfig(level=logging.INFO, stream=sys.stdout)

        script_no_force = (
            'import logging, sys\n'
            'logging.basicConfig(level=logging.INFO, handlers=[logging.StreamHandler(sys.stdout)])\n'
            'logging.getLogger("demo").info("LOG_LINE_VISIBLE")\n'
        )
        bridge1 = _MockBridge()
        res1 = json.loads(run_user_script("t8a", "log1.py", script_no_force, bridge1, "tab_1", 5_000))
        self.assertEqual(res1["status"], "COMPLETED")
        self.assertTrue(any("LOG_LINE_VISIBLE" in msg for lvl, msg in bridge1.logs if lvl == "OUTPUT"), msg=bridge1.logs)

        bridge2 = _MockBridge()
        res2 = json.loads(run_user_script("t8b", "log2.py", script_no_force, bridge2, "tab_1", 5_000))
        self.assertEqual(res2["status"], "COMPLETED")
        self.assertTrue(any("LOG_LINE_VISIBLE" in msg for lvl, msg in bridge2.logs if lvl == "OUTPUT"), msg=bridge2.logs)

        swallow_timeout_script = (
            'import time\n'
            'while True:\n'
            '    try:\n'
            '        time.sleep(0.05)\n'
            '    except Exception:\n'
            '        pass\n'
        )
        bridge3 = _MockBridge()
        res3 = json.loads(run_user_script("t8c", "timeout_loop.py", swallow_timeout_script, bridge3, "tab_1", 200))
        self.assertEqual(res3["status"], "FAILED", msg=res3)
        self.assertIn("TimeoutError", res3["message"])

    def test_original_btc_automation_script_executes_and_respects_runtime_limit(self):
        orig_path = os.path.abspath("public/assets/aistudio/btc_automation__1__ab0546bc.py")
        if not os.path.exists(orig_path):
            self.skipTest("Attached user script asset not present")
        with open(orig_path, "r", encoding="utf-8") as fh:
            raw = fh.read()
        bridge = _MockBridge()
        with tempfile.TemporaryDirectory() as tmp_dir:
            res = json.loads(
                run_user_script("t9", "btc_raw.py", raw, bridge, "tab_1", 600, tmp_dir)
            )
            self.assertEqual(res["status"], "FAILED", msg=res)
            self.assertIn("TimeoutError", res["message"])
            output_lines = [m for lvl, m in bridge.logs if lvl == "OUTPUT"]
            self.assertTrue(any("Verification RUNNING [OK]" in line for line in output_lines), msg=output_lines)


if __name__ == "__main__":
    unittest.main()
