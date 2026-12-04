package com.example.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Syntax highlighter for Python + AutoBrowser Playwright-style symbols.
 */
class PythonSyntaxVisualTransformation(
    private val isDark: Boolean
) : VisualTransformation {

    private val keywordColor = if (isDark) Color(0xFFFF7B72) else Color(0xFFCF222E)
    private val builtinColor = if (isDark) Color(0xFF79C0FF) else Color(0xFF0550AE)
    private val apiSymbolColor = if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    private val stringColor = if (isDark) Color(0xFFA5D6FF) else Color(0xFF0A3069)
    private val commentColor = if (isDark) Color(0xFF8B949E) else Color(0xFF6E7781)
    private val numberColor = if (isDark) Color(0xFFD2A8FF) else Color(0xFF8250DF)

    private val tokenRegex = Regex(
        pattern = "(#[^\\n]*)|(\"\"\"[\\s\\S]*?\"\"\"|'''[\\s\\S]*?'''|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*')|\\b(def|class|return|if|elif|else|for|while|break|continue|pass|import|from|as|with|try|except|finally|raise|in|is|not|and|or|True|False|None|lambda|yield|async|await)\\b|\\b(page|browser|context|frame|locator|sync_playwright|secrets|chromium|webview|BrowserContext|FrameLocator|Page|Locator|AutomationError|ElementNotFoundError|TimeoutError|PlaywrightTimeoutError)\\b|\\b(print|len|range|enumerate|str|int|float|list|dict|set|bool|open|type|isinstance)\\b|\\b(\\d+(?:\\.\\d+)?)\\b"
    )

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val builder = AnnotatedString.Builder(raw)
        tokenRegex.findAll(raw).forEach { match ->
            val style = when {
                match.groups[1] != null -> SpanStyle(color = commentColor)
                match.groups[2] != null -> SpanStyle(color = stringColor)
                match.groups[3] != null -> SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold)
                match.groups[4] != null -> SpanStyle(color = apiSymbolColor, fontWeight = FontWeight.Medium)
                match.groups[5] != null -> SpanStyle(color = builtinColor)
                match.groups[6] != null -> SpanStyle(color = numberColor)
                else -> null
            }
            if (style != null) {
                builder.addStyle(style, match.range.first, match.range.last + 1)
            }
        }
        return TransformedText(builder.toAnnotatedString(), OffsetMapping.Identity)
    }
}

object PythonEditorTools {
    data class CompletionSnippet(
        val label: String,
        val insertText: String,
        val description: String
    )

    val completions: List<CompletionSnippet> = listOf(
        CompletionSnippet("playwright.sync_api", "from playwright.sync_api import sync_playwright, BrowserContext, FrameLocator, Page, TimeoutError as PlaywrightTimeoutError", "Import standard Playwright sync API"),
        CompletionSnippet("launch_persistent_context", "context = p.chromium.launch_persistent_context(user_data_dir=\"profile\")", "Reuse in-app persistent browser session"),
        CompletionSnippet("frame_locator", "frame = page.frame_locator(\"iframe\").first", "Target DOM inside same-origin iframe"),
        CompletionSnippet("browser.new_page", "tab2 = browser.new_page(\"https://\", active=True)", "Open and switch to a new automated tab"),
        CompletionSnippet("browser.active_page", "active = browser.active_page()", "Control the currently visible browser tab"),
        CompletionSnippet("bring_to_front", "page.bring_to_front()", "Focus this tab inside the app browser"),
        CompletionSnippet("page.goto", "page.goto(\"https://\", wait_until=\"domcontentloaded\")", "Navigate to URL and wait for load"),
        CompletionSnippet("page.title", "page.title()", "Return current page title"),
        CompletionSnippet("page.url", "page.url", "Current page URL string (also callable)"),
        CompletionSnippet("page.locator", "page.locator(\"button:has-text(\\\"OK\\\"):visible\").first", "CSS/Playwright selector locator"),
        CompletionSnippet("get_by_text", "page.get_by_text(\"text\")", "Find element by visible text"),
        CompletionSnippet("get_by_role", "page.get_by_role(\"button\", name=\"Submit\", exact=True)", "Find element by ARIA/HTML role"),
        CompletionSnippet("get_by_label", "page.get_by_label(\"Email\")", "Find input by associated label"),
        CompletionSnippet(".click()", ".click()", "DOM click on matched element"),
        CompletionSnippet(".tap()", ".tap()", "Real Android MotionEvent touch (isTrusted=true)"),
        CompletionSnippet(".fill()", ".fill(\"text\")", "Fill input value and trigger events"),
        CompletionSnippet(".input_value()", ".input_value()", "Read current value of input/textarea"),
        CompletionSnippet(".is_checked()", ".is_checked()", "Check whether checkbox/radio is checked"),
        CompletionSnippet(".clear()", ".clear()", "Clear input field value"),
        CompletionSnippet(".press()", ".press(\"Enter\")", "Dispatch keyboard key (Enter, Tab, Escape)"),
        CompletionSnippet(".hover()", ".hover()", "Trigger pointer/mouse hover on element"),
        CompletionSnippet(".select_option()", ".select_option(\"value\")", "Select <select> dropdown option"),
        CompletionSnippet(".check()", ".check()", "Check checkbox or radio button"),
        CompletionSnippet(".wait_for()", ".wait_for(state=\"visible\", timeout=10000)", "Wait for this locator to be visible/attached/hidden"),
        CompletionSnippet(".scroll_into_view", ".scroll_into_view_if_needed()", "Scroll element into viewport center"),
        CompletionSnippet(".text_content()", ".text_content()", "Extract raw textContent"),
        CompletionSnippet(".all_text_contents()", ".all_text_contents()", "List textContent of all matches"),
        CompletionSnippet("wait_for_selector", "page.wait_for_selector(\"selector\")", "Wait until selector becomes visible"),
        CompletionSnippet("wait_for_url", "page.wait_for_url(re.compile(r\".*/apps/.*\"))", "Wait until URL matches text or regex"),
        CompletionSnippet("wait_for_timeout", "page.wait_for_timeout(1000)", "Sleep safely with cancellation support"),
        CompletionSnippet("extract_links", "page.extract_links()", "Extract page hyperlinks"),
        CompletionSnippet("extract_tables", "page.extract_tables()", "Extract HTML <table> rows & cells"),
        CompletionSnippet("extract_forms", "page.extract_forms()", "Inspect forms and fields on the page"),
        CompletionSnippet("local_storage", "page.local_storage()", "Read window.localStorage key/value pairs"),
        CompletionSnippet("screenshot", "page.screenshot()", "Capture WebView PNG screenshot"),
        CompletionSnippet("secrets.get", "secrets.get(\"ALIAS\")", "Read encrypted secret from Keystore vault")
    )

    fun formatPythonCode(source: String): String {
        val lines = source.replace("\r\n", "\n").replace("\t", "    ").split("\n")
        val cleaned = mutableListOf<String>()
        var blankRun = 0
        for (line in lines) {
            val trimmedEnd = line.trimEnd()
            if (trimmedEnd.isEmpty()) {
                blankRun++
                if (blankRun <= 2) cleaned.add("")
            } else {
                blankRun = 0
                cleaned.add(trimmedEnd)
            }
        }
        return cleaned.joinToString("\n").trimEnd() + "\n"
    }

    fun findMatchIndices(source: String, query: String): List<Int> {
        if (query.isBlank()) return emptyList()
        val matches = mutableListOf<Int>()
        var index = source.indexOf(query, ignoreCase = true)
        while (index >= 0) {
            matches.add(index)
            index = source.indexOf(query, startIndex = index + query.length, ignoreCase = true)
        }
        return matches
    }

    fun replaceFirst(source: String, query: String, replacement: String, startFrom: Int = 0): String {
        if (query.isEmpty()) return source
        val idx = source.indexOf(query, startIndex = startFrom.coerceIn(0, source.length), ignoreCase = true)
            .takeIf { it >= 0 }
            ?: source.indexOf(query, ignoreCase = true)
        if (idx < 0) return source
        return source.substring(0, idx) + replacement + source.substring(idx + query.length)
    }

    fun replaceAll(source: String, query: String, replacement: String): String {
        if (query.isEmpty()) return source
        return source.replace(query, replacement, ignoreCase = true)
    }

    private val inspectorJson = Json { ignoreUnknownKeys = true }

    /**
     * Converts raw evaluateJavascript output from JsDomScripts.inspectInteractiveElements()
     * into a ready-to-run Python automation script targeting the active browser tab.
     */
    fun generateAutomationScriptFromInspection(rawEvalResult: String): String {
        val cleaned = runCatching {
            val trimmed = rawEvalResult.trim()
            if (trimmed.startsWith("\"")) {
                inspectorJson.parseToJsonElement(trimmed).jsonPrimitive.contentOrNull ?: trimmed
            } else {
                trimmed
            }
        }.getOrDefault(rawEvalResult)

        val root = runCatching { inspectorJson.parseToJsonElement(cleaned).jsonObject }.getOrNull()
        val valueObj = root?.get("value")?.jsonObject ?: root
        val pageUrl = valueObj?.get("url")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "https://example.com"
        val pageTitle = valueObj?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty()
        val elements = valueObj?.get("elements")?.jsonArray.orEmpty()

        return buildString {
            appendLine("# Auto-generated from active browser page")
            if (pageTitle.isNotBlank()) {
                appendLine("# Page: $pageTitle")
            }
            appendLine("# Uses your active in-app logged-in WebView session/cookies")
            appendLine("active = browser.active_page()")
            appendLine("print(\"Current URL:\", active.url())")
            appendLine("print(\"Title:\", active.title())")
            appendLine("# active.goto(\"${escapePy(pageUrl)}\")  # Uncomment to reload/navigate")
            appendLine()

            val inputs = elements.filter {
                val tag = it.jsonObject["tag"]?.jsonPrimitive?.contentOrNull.orEmpty()
                tag == "input" || tag == "textarea" || tag == "select"
            }
            val clickables = elements.filter {
                val tag = it.jsonObject["tag"]?.jsonPrimitive?.contentOrNull.orEmpty()
                tag == "button" || tag == "a"
            }

            if (inputs.isNotEmpty()) {
                appendLine("# Detected Form Controls:")
                inputs.take(6).forEach { el ->
                    val obj = el.jsonObject
                    val selector = obj["selector"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                    val tag = obj["tag"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val hint = obj["placeholder"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: obj["ariaLabel"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: type.ifBlank { tag }
                    when {
                        tag == "select" -> appendLine("# active.locator(\"${escapePy(selector)}\").first.select_option(\"VALUE\")  # $hint")
                        type == "checkbox" || type == "radio" -> appendLine("# active.locator(\"${escapePy(selector)}\").first.check()  # $hint")
                        type == "submit" || type == "button" -> appendLine("# active.locator(\"${escapePy(selector)}\").first.click()  # $hint")
                        type == "password" -> appendLine("# active.locator(\"${escapePy(selector)}\").first.fill(secrets.get(\"MY_PASSWORD\") or \"\")  # $hint")
                        else -> appendLine("# active.locator(\"${escapePy(selector)}\").first.fill(\"TEXT\")  # $hint")
                    }
                }
                appendLine()
            }

            if (clickables.isNotEmpty()) {
                appendLine("# Detected Buttons & Links:")
                clickables.take(6).forEach { el ->
                    val obj = el.jsonObject
                    val selector = obj["selector"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                    val text = obj["text"]?.jsonPrimitive?.contentOrNull?.replace("\n", " ").orEmpty()
                    appendLine("# active.locator(\"${escapePy(selector)}\").first.click()  # $text")
                }
                appendLine()
            }

            appendLine("# Quick data extraction:")
            appendLine("links = active.extract_links()")
            appendLine("print(f\"Found {len(links)} links\")")
        }
    }

    private fun escapePy(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
}

data class ApiDocEntry(
    val category: String,
    val signature: String,
    val summary: String,
    val example: String
)

data class ExampleScriptEntry(
    val title: String,
    val description: String,
    val code: String
)

object ApiDocumentationCatalog {
    val apiDocs = listOf(
        ApiDocEntry("Playwright", "from playwright.sync_api import sync_playwright, BrowserContext, FrameLocator, Page", "Drop-in Playwright sync API backed by AutoBrowser WebView (no PC or ADB required).", "with sync_playwright() as p:\n    ctx = p.chromium.launch_persistent_context()\n    page = ctx.pages[0]"),
        ApiDocEntry("Browser", "browser.active_page() / browser.new_page(url=None, active=False) / context.pages", "Controls active tab, opens new logged-in tabs, or switches tabs inside the app.", "active = browser.active_page()\ntab2 = browser.new_page(\"https://example.com\", active=True)"),
        ApiDocEntry("Page", "page.goto(url, wait_until=None, timeout=None)", "Opens HTTPS URL in target WebView tab and waits for page load.", "page.goto(\"https://example.com\", wait_until=\"domcontentloaded\")"),
        ApiDocEntry("Page", "page.bring_to_front() / page.wait_for_url(regex_or_str) / page.is_closed()", "Focuses tab, waits for URL regex/substring, or checks if tab closed.", "page.wait_for_url(re.compile(r\".*/apps/.*\"))"),
        ApiDocEntry("Page", "page.frame_locator(selector) / page.title() / page.url / page.mouse", "Targets same-origin iframes, reads url as property or method, and dispatches mouse events.", "frame = page.frame_locator(\"iframe\").first"),
        ApiDocEntry("Page", "page.extract_tables() / page.extract_forms() / page.local_storage()", "Extracts HTML tables, form fields, or localStorage key/value pairs.", "tables = page.extract_tables()"),
        ApiDocEntry("Locator", "locator.locator(...) / get_by_role(role, name=None, exact=False) / :has-text() / :visible", "Supports chained locators, exact role matching, :has-text(\"...\"), and :visible filters.", "page.get_by_role(\"group\", name=\"Profile\").get_by_role(\"button\", name=\"Ultra\", exact=True).click()"),
        ApiDocEntry("Locator", "locator.input_value() / is_checked() / bounding_box() / scroll_into_view_if_needed()", "Reads form values, checkbox states, element bounds, and scrolls into view.", "val = page.locator(\"#target\").input_value()"),
        ApiDocEntry("Locator", "locator.click() vs locator.tap() / evaluate(js_fn, arg=None)", "click() triggers DOM click; tap() dispatches Android MotionEvent (isTrusted=true).", "page.locator(\"button\").evaluate(\"el => el.scrollIntoView()\")"),
        ApiDocEntry("Locator", "locator.fill(value) / clear() / press(key) / hover() / wait_for(state, timeout)", "Controls text fields, dispatches Enter/Tab/Escape keyboard events, and waits on locators.", "page.locator(\"input[name='q']\").fill(\"test\")"),
        ApiDocEntry("Security", "secrets.get(alias)", "Prompts/checks capability permission and reads hardware-encrypted secret.", "pwd = secrets.get(\"MY_PASSWORD\")"),
        ApiDocEntry("Limitations", "WebView Platform Notes", "Both same-origin and cross-origin <iframe> elements (such as Preview frames) are bridged via WebView frame bus; Windows-only ctypes.windll OS mouse skips safely on Android; Path(__file__).parent maps to writable app workspace.", "frame = page.frame_locator('iframe[title=\"Preview\"]').first\nframe.locator('#target-address-input').fill('...')")
    )

    val examples = listOf(
        ExampleScriptEntry(
            title = "1. Extract Page Heading & Links",
            description = "Navigates to example.com, prints title, h1 text, and all extracted links.",
            code = """
                page.goto("https://example.com")
                print("Title:", page.title())
                print("Heading:", page.locator("h1").text_content())
                for link in page.extract_links():
                    print(link["text"], "->", link["href"])
            """.trimIndent()
        ),
        ExampleScriptEntry(
            title = "2. Semantic Locators & Search Form",
            description = "Uses get_by_role / CSS fill, presses Enter, waits for URL, and prints result.",
            code = """
                page.goto("https://duckduckgo.com")
                page.wait_for_selector("input[name='q']")
                search = page.locator("input[name='q']")
                search.fill("Android WebView automation")
                search.press("Enter")
                page.wait_for_timeout(1500)
                print("Navigated to:", page.url())
            """.trimIndent()
        ),
        ExampleScriptEntry(
            title = "3. Multi-Element Scraping & Screenshot",
            description = "Counts elements, iterates nth() locators, scrolls, and saves a screenshot.",
            code = """
                page.goto("https://news.ycombinator.com")
                page.wait_for_selector(".titleline > a")
                total = page.locator(".titleline > a").count()
                print("Total stories:", total)
                for i in range(min(3, total)):
                    title = page.locator(".titleline > a").nth(i).text_content()
                    print(f"[{i+1}] {title}")
                page.scroll_by(0, 600)
                shot = page.screenshot()
                print("Saved screenshot:", shot)
            """.trimIndent()
        ),
        ExampleScriptEntry(
            title = "4. Playwright sync_api Multi-Tab & Persistent Context",
            description = "Runs standard Playwright sync_api code across persistent in-app tabs with :has-text() and :visible filters.",
            code = """
                from playwright.sync_api import sync_playwright

                with sync_playwright() as p:
                    context = p.chromium.launch_persistent_context(user_data_dir="profile")
                    tab1 = context.pages[0] if context.pages else context.new_page()
                    tab1.goto("https://example.com", wait_until="domcontentloaded")
                    print("Tab 1 URL:", tab1.url, "| Title:", tab1.title())
                    tab2 = context.new_page()
                    tab2.goto("https://iana.org")
                    print("Open tabs:", len(context.pages))
                    tab1.bring_to_front()
            """.trimIndent()
        ),
        ExampleScriptEntry(
            title = "5. BTC Puzzle Multi-Tab Automation (Android)",
            description = "Full multi-tab state machine adapted for AutoBrowser Pro WebView (tap/mouse keepalive, frame_locator, remix loop, sub-range logging).",
            code = BTC_AUTOMATION_ANDROID_SCRIPT
        )
    )
}

val BTC_AUTOMATION_ANDROID_SCRIPT = """# -*- coding: utf-8 -*-
'''
BTC Puzzle Server - Multi-Tab Automation (AutoBrowser Pro Android WebView)
==========================================================================
Adapted from Playwright + SendInput script to run natively inside AutoBrowser Pro
with persistent WebView tabs, Android MotionEvent tap(), and writable workspace logs.
'''

import argparse
from dataclasses import dataclass, field
import logging
import random
import re
import signal
import sys
import threading
import time
from datetime import datetime
from pathlib import Path
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit

from playwright.sync_api import (
    BrowserContext,
    FrameLocator,
    Page,
    TimeoutError as PlaywrightTimeoutError,
    sync_playwright,
)

# ============================================================
#  1) CONFIG
# ============================================================
BASE_DIR = Path(__file__).resolve().parent
LOGS_DIR = BASE_DIR / "logs"
PROFILE_DIR = BASE_DIR / "playwright_profile"

MYAPPS_URL = "https://aistudio.google.com/apps"
APP_URL_OVERRIDE = None        # Optional: put direct /apps/<id> URL here
APP_NAME_HINT = "BTC Puzzle server"
TARGET_ADDRESS = "1PWo3JeB9jrGwfHDNpdGK54CRas7fsVzXU"

RANGE_START = 0x400000000000000000
RANGE_END = 0x7FFFFFFFFFFFFFFFFF
NUM_SUBRANGES = 1_000_000_000

DEFAULT_WORKERS = 2            # 2 parallel WebView tabs alternating
WAIT_AFTER_START = 1.5
MAX_CYCLES = 0                 # 0 = infinite until Stop button pressed
PRESERVE_TABS_ON_EXIT = True

UI_TIMEOUT_MS = 25_000
PREVIEW_TIMEOUT_MS = 180_000
PREVIEW_RELOAD_AFTER_S = 28.0
REMIX_TIMEOUT_MS = 120_000
LOGIN_TIMEOUT_MS = 300_000

PREVIEW_IFRAME_SELECTOR = 'iframe[title="Preview"], ms-applet-viewer iframe'

# ============================================================
#  2) LOGGING & STOP CONTROLS
# ============================================================
LOGS_DIR.mkdir(parents=True, exist_ok=True)
_log_file = LOGS_DIR / f"run_{datetime.now():%Y%m%d_%H%M%S}.log"
_subrange_log = LOGS_DIR / "subranges.log"

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s | %(levelname)-7s | %(message)s",
    handlers=[
        logging.FileHandler(_log_file, encoding="utf-8"),
        logging.StreamHandler(sys.stdout),
    ],
    force=True,
)
log = logging.getLogger("btc")

_stop_event = threading.Event()
_rng = random.SystemRandom()
_seen_indices: set[int] = set()


class OSMouseController:
    '''Android WebView input + anti-freeze keepalive controller.'''

    def __init__(self, enabled: bool = True):
        self.enabled = enabled
        self._last_activity = 0.0
        self._sweep_step = 0

    def set_system_awake(self, awake: bool = True):
        return None

    def jiggle_if_needed(self, interval_sec: float = 4.0):
        self._last_activity = time.monotonic()

    def nudge_in_preview(self, page: Page, interval_sec: float = 3.0):
        if not self.enabled or page.is_closed():
            return
        if time.monotonic() - self._last_activity < interval_sec:
            return
        self._last_activity = time.monotonic()
        cx, cy = 220.0, 280.0
        try:
            loc = page.locator('ms-applet-viewer, iframe[title="Preview"]').first
            if loc.count() > 0:
                box = loc.bounding_box()
                if box and box["width"] > 40 and box["height"] > 40:
                    cx = box["x"] + box["width"] * 0.5
                    cy = box["y"] + box["height"] * 0.45
        except Exception:
            pass
        offsets = [(-18, -10), (18, -10), (18, 10), (-18, 10)]
        ox, oy = offsets[self._sweep_step % len(offsets)]
        self._sweep_step += 1
        try:
            page.mouse.move(cx + ox, cy + oy)
        except Exception:
            pass


os_mouse = OSMouseController(enabled=True)


class StopRequested(Exception):
    pass


def request_stop(reason: str = "User requested stop"):
    if not _stop_event.is_set():
        _stop_event.set()
        log.warning(">>> STOP requested (%s). Halting safely...", reason)


def check_stop():
    if _stop_event.is_set():
        raise StopRequested("Stopped by user.")


def dom_click(locator):
    check_stop()
    locator.scroll_into_view_if_needed()
    locator.click()


def os_click_in_preview_launch(page: Page, launch_btn):
    check_stop()
    launch_btn.scroll_into_view_if_needed()
    os_mouse.nudge_in_preview(page, interval_sec=0.0)
    try:
        # Genuine Android MotionEvent tap (isTrusted=true)
        launch_btn.tap()
        page.wait_for_timeout(300)
        if not launch_btn.is_visible() or not launch_btn.is_enabled():
            return
    except Exception as exc:
        log.debug("Touch tap Launch fallback to DOM click: %s", exc)
    launch_btn.click()


def dismiss_cookie_banner(page: Page):
    try:
        cookie_btn = page.locator(
            'button:has-text("OK, got it"):visible, '
            '.glue-cookie-notification-bar button:visible'
        ).first
        if cookie_btn.count() > 0 and cookie_btn.is_visible():
            cookie_btn.click()
            page.wait_for_timeout(100)
    except Exception:
        pass


def fill_verified(locator, value: str, page: Page, label: str):
    for _ in range(2):
        locator.click()
        locator.fill("")
        locator.fill(value)
        page.wait_for_timeout(80)
        if locator.input_value().strip().lower() == value.strip().lower():
            return
        log.warning("  %s value reverted (%s); re-applying...", label, locator.input_value())
        page.wait_for_timeout(200)
    if locator.input_value().strip().lower() != value.strip().lower():
        raise RuntimeError(f"{label} remained '{locator.input_value()}' instead of '{value}'")


# ============================================================
#  3) RANGE MATH
# ============================================================
def validate_range_config():
    if RANGE_START > RANGE_END:
        raise ValueError("RANGE_START must be <= RANGE_END")
    total = RANGE_END - RANGE_START + 1
    if NUM_SUBRANGES < 1 or NUM_SUBRANGES > total:
        raise ValueError("NUM_SUBRANGES must be between 1 and total range size")


def get_random_subrange() -> tuple[str, str, int]:
    total = RANGE_END - RANGE_START + 1
    step = total // NUM_SUBRANGES
    idx = _rng.randint(0, NUM_SUBRANGES - 1)
    for _ in range(32):
        if idx not in _seen_indices:
            break
        idx = _rng.randint(0, NUM_SUBRANGES - 1)
    _seen_indices.add(idx)
    sub_start = RANGE_START + idx * step
    sub_end = RANGE_END if idx == NUM_SUBRANGES - 1 else (sub_start + step - 1)
    return f"{sub_start:x}", f"{sub_end:x}", idx


def record_subrange(tag: str, cycle: int, idx: int, start_hex: str, end_hex: str, app_url: str):
    with _subrange_log.open("a", encoding="utf-8") as fh:
        fh.write(
            f"{datetime.now():%Y-%m-%d %H:%M:%S} | {tag} | cycle={cycle} | idx={idx} "
            f"| {start_hex}:{end_hex} | {app_url}\n"
        )


# ============================================================
#  4) URL & AUTH HELPERS
# ============================================================
def normalize_app_url(url: str, fullscreen: bool = False) -> str:
    parts = urlsplit(url)
    params = dict(parse_qsl(parts.query, keep_blank_values=True))
    params["showPreview"] = "true"
    params.setdefault("showAssistant", "true")
    if fullscreen:
        params["fullscreenApplet"] = "true"
    else:
        params.pop("fullscreenApplet", None)
    return urlunsplit((parts.scheme, parts.netloc, parts.path, urlencode(params), parts.fragment))


def extract_app_id(url: str) -> str | None:
    match = re.search(r"/apps/([a-zA-Z0-9_-]+)", urlsplit(url).path)
    return match.group(1) if match else None


def wait_for_aistudio_login(page: Page):
    if "accounts.google.com" not in page.url:
        return
    log.warning("Google Sign-In detected. Complete sign-in in the WebView tab...")
    deadline = time.monotonic() + (LOGIN_TIMEOUT_MS / 1000.0)
    while time.monotonic() < deadline:
        check_stop()
        if "accounts.google.com" not in page.url and (extract_app_id(page.url) or "/apps" in page.url):
            log.info("Session active. Continuing...")
            return
        page.wait_for_timeout(1000)
    raise TimeoutError("Timed out waiting for sign-in.")


# ============================================================
#  5) MULTI-WORKER STATE MACHINE
# ============================================================
@dataclass
class WorkerSlot:
    slot_id: int
    page: Page
    state: str = "NEED_OPEN"
    state_entered_at: float = field(default_factory=time.monotonic)
    app_url: str | None = None
    old_app_id: str | None = None
    pages_before_remix: set[Page] = field(default_factory=set)
    reloaded_once: bool = False
    last_launch_click_at: float = 0.0
    wait_until_ts: float = 0.0

    @property
    def tag(self) -> str:
        return f"W{self.slot_id}"

    def set_state(self, new_state: str):
        self.state = new_state
        self.state_entered_at = time.monotonic()
        if new_state == "WAIT_PREVIEW":
            self.reloaded_once = False
            self.last_launch_click_at = 0.0


def open_first_app(w: WorkerSlot, apps_url: str, app_url_override: str | None) -> str:
    page = w.page
    page.bring_to_front()

    if app_url_override:
        target = normalize_app_url(app_url_override, fullscreen=False)
        log.info("[%s] Opening direct app URL: %s", w.tag, target)
        page.goto(target, wait_until="domcontentloaded", timeout=UI_TIMEOUT_MS)
        wait_for_aistudio_login(page)
        w.app_url = page.url
        return page.url

    current_id = extract_app_id(page.url)
    if current_id and "aistudio.google.com" in page.url:
        w.app_url = page.url
        log.info("[%s] Using open app tab: %s", w.tag, w.app_url)
        return w.app_url

    log.info("[%s] Opening %s ...", w.tag, apps_url)
    page.goto(apps_url, wait_until="domcontentloaded", timeout=UI_TIMEOUT_MS)
    wait_for_aistudio_login(page)

    if "/apps" not in page.url:
        my_apps_link = page.locator('a[href="/apps?source=user"]:visible').first
        my_apps_link.wait_for(state="visible", timeout=UI_TIMEOUT_MS)
        dom_click(my_apps_link)

    my_apps_tab = page.locator('button[role="tab"][data-tab="my-apps"]').first
    try:
        my_apps_tab.wait_for(state="visible", timeout=4_000)
        if my_apps_tab.get_attribute("aria-selected") != "true":
            dom_click(my_apps_tab)
    except PlaywrightTimeoutError:
        pass

    any_card = page.locator("a.recent-app-card-link").first
    any_card.wait_for(state="visible", timeout=UI_TIMEOUT_MS)

    preferred = page.locator(f'a.recent-app-card-link:has-text("{APP_NAME_HINT}")').first
    target_card = preferred if preferred.count() > 0 and preferred.is_visible() else any_card

    log.info("[%s] Opening first app card...", w.tag)
    dom_click(target_card)
    page.wait_for_url(re.compile(r".*/apps/[a-zA-Z0-9_-]+"), timeout=UI_TIMEOUT_MS)
    w.app_url = page.url
    log.info("[%s] Opened app URL: %s", w.tag, w.app_url)
    return w.app_url


def poll_preview_ready(w: WorkerSlot) -> bool:
    page = w.page
    page.bring_to_front()
    dismiss_cookie_banner(page)
    os_mouse.nudge_in_preview(page, interval_sec=2.0)

    elapsed = time.monotonic() - w.state_entered_at
    if elapsed > (PREVIEW_TIMEOUT_MS / 1000.0):
        raise TimeoutError(f"[{w.tag}] Preview did not become ready within {PREVIEW_TIMEOUT_MS // 1000}s.")

    launch_btn = page.locator("button.launch-button:visible").first
    if launch_btn.count() > 0 and launch_btn.is_visible() and launch_btn.is_enabled():
        if time.monotonic() - w.last_launch_click_at > 20.0:
            log.info("[%s] Tapping Launch on remixed app...", w.tag)
            os_click_in_preview_launch(page, launch_btn)
            w.last_launch_click_at = time.monotonic()
            return False

    preview_radio = page.locator('button[data-test-id="preview-mode-btn"]').first
    if preview_radio.count() > 0 and preview_radio.is_visible() and preview_radio.is_enabled():
        if preview_radio.get_attribute("aria-checked") != "true":
            dom_click(preview_radio)

    iframe_loc = page.locator(PREVIEW_IFRAME_SELECTOR).first
    if iframe_loc.count() == 0:
        if elapsed > PREVIEW_RELOAD_AFTER_S and not w.reloaded_once:
            reload_btn = page.locator('button[aria-label="Reload the app"]:visible').first
            if reload_btn.count() > 0 and reload_btn.is_visible() and reload_btn.is_enabled():
                log.warning("[%s] Preview stuck loading >%.0fs; clicking Reload...", w.tag, elapsed)
                dom_click(reload_btn)
                w.reloaded_once = True
        return False

    if "fullscreenApplet=true" not in page.url:
        full_btn = page.locator('button[aria-label="Full screen"]:visible').first
        if full_btn.count() > 0 and full_btn.is_visible() and full_btn.is_enabled():
            dom_click(full_btn)
            log.info("[%s] Entered Full screen preview [OK]", w.tag)

    frame = page.frame_locator(PREVIEW_IFRAME_SELECTOR).first
    nav_ready = frame.locator(
        'nav[aria-label="Primary navigation"] button:has-text("Configure"):visible, '
        'nav[aria-label="Mobile bottom navigation"] button:has-text("Target"):visible'
    ).first
    try:
        if nav_ready.is_visible():
            log.info("[%s] Preview UI ready [OK]", w.tag)
            return True
    except Exception:
        pass
    return False


def configure_and_start_cycle(w: WorkerSlot, cycle_num: int) -> str:
    page = w.page
    page.bring_to_front()
    dismiss_cookie_banner(page)
    frame = page.frame_locator(PREVIEW_IFRAME_SELECTOR).first

    desktop_btn = frame.locator('nav[aria-label="Primary navigation"] button:has-text("Configure")').first
    mobile_btn = frame.locator('nav[aria-label="Mobile bottom navigation"] button:has-text("Target")').first
    heading = frame.locator('h1:has-text("Target & Server Parameters")').first

    if desktop_btn.is_visible():
        dom_click(desktop_btn)
    else:
        mobile_btn.wait_for(state="visible", timeout=UI_TIMEOUT_MS)
        dom_click(mobile_btn)
    heading.wait_for(state="visible", timeout=UI_TIMEOUT_MS)

    target_input = frame.locator("#target-address-input")
    target_input.wait_for(state="visible", timeout=UI_TIMEOUT_MS)

    if not target_input.is_enabled():
        log.info("[%s] Scan already running (#target-address-input disabled); Remixing fresh copy.", w.tag)
        return "ALREADY_RUNNING"

    log.info("[%s] Cycle %d | Filling Target: %s", w.tag, cycle_num, TARGET_ADDRESS)
    fill_verified(target_input, TARGET_ADDRESS, page, f"{w.tag}_target_addr")

    start_hex, end_hex, idx = get_random_subrange()
    log.info("[%s] Cycle %d | Sub-range #%d: %s -> %s", w.tag, cycle_num, idx, start_hex, end_hex)
    record_subrange(w.tag, cycle_num, idx, start_hex, end_hex, page.url)

    fill_verified(frame.locator("#start-hex-input"), start_hex, page, f"{w.tag}_start_hex")
    fill_verified(frame.locator("#end-hex-input"), end_hex, page, f"{w.tag}_end_hex")

    search_random_btn = frame.locator(
        '[role="group"][aria-label="Search Strategy"] button:has-text("Random (Parallel Bursts)")'
    ).first
    dom_click(search_random_btn)

    perf_ultra_btn = (
        frame.get_by_role("group", name="Performance Profile")
        .get_by_role("button", name="Ultra", exact=True)
    )
    dom_click(perf_ultra_btn)

    auth_checkbox = frame.locator("#authorization-checkbox")
    if not auth_checkbox.is_checked():
        auth_checkbox.check()

    submit_btn = frame.locator('[data-testid="configure-submit-button"]')
    submit_btn.scroll_into_view_if_needed()
    dismiss_cookie_banner(page)

    deadline = time.monotonic() + 8.0
    while not submit_btn.is_enabled():
        check_stop()
        if time.monotonic() >= deadline:
            raise RuntimeError("Start Server Verification button remained disabled.")
        page.wait_for_timeout(100)

    running_indicator = frame.locator(
        'button:has-text("Pause Scan"), '
        '[data-testid="configure-submit-button"]:has-text("Apply Live Changes"), '
        '#target-address-input[disabled]'
    ).first

    log.info("[%s] Cycle %d | Clicking Start Server Verification...", w.tag, cycle_num)
    for attempt in range(2):
        if attempt == 0:
            dom_click(submit_btn)
        else:
            os_mouse.nudge_in_preview(page, interval_sec=0.0)
            submit_btn.tap()
        try:
            running_indicator.wait_for(state="attached", timeout=6_000)
            log.info("[%s] Cycle %d | Verification RUNNING [OK]", w.tag, cycle_num)
            return "STARTED"
        except PlaywrightTimeoutError:
            if attempt == 0 and submit_btn.is_visible() and submit_btn.is_enabled():
                dismiss_cookie_banner(page)
                submit_btn.scroll_into_view_if_needed()
            else:
                log.warning("[%s] Cycle %d | Clicked Start; running indicator slow to appear.", w.tag, cycle_num)
    return "STARTED"


def begin_duplicate_and_remix(
    w: WorkerSlot,
    context: BrowserContext,
    claimed_pages: set[Page],
    source_url: str | None = None,
    reuse_current_blank: bool = False,
):
    base_url = source_url or w.app_url or w.page.url
    clean_url = normalize_app_url(base_url, fullscreen=False)
    w.old_app_id = extract_app_id(clean_url)

    if reuse_current_blank and not w.page.is_closed() and w.page.url in ("about:blank", ""):
        new_page = w.page
    else:
        log.info("[%s] Opening duplicate tab (keeping previous tab running)...", w.tag)
        new_page = context.new_page()

    claimed_pages.add(new_page)
    new_page.bring_to_front()
    new_page.goto(clean_url, wait_until="domcontentloaded", timeout=45_000)
    dismiss_cookie_banner(new_page)

    remix_btn = new_page.locator('button[data-test-id="applet-copy-button"]').first
    remix_btn.wait_for(state="visible", timeout=35_000)

    dialog = new_page.locator("#edit-applet-dialog")
    dom_click(remix_btn)
    dialog.wait_for(state="visible", timeout=UI_TIMEOUT_MS)

    name_input = dialog.locator("#name-input")
    try:
        if name_input.count() > 0 and len(name_input.input_value()) > 45:
            name_input.fill(APP_NAME_HINT)
    except Exception:
        pass

    confirm_btn = dialog.get_by_role("button", name="Remix app")
    confirm_btn.wait_for(state="visible", timeout=UI_TIMEOUT_MS)

    w.pages_before_remix = set(context.pages)
    log.info("[%s] Clicking 'Remix app'...", w.tag)
    dom_click(confirm_btn)

    new_page.wait_for_timeout(800)
    try:
        if dialog.is_visible() and confirm_btn.is_visible() and confirm_btn.is_enabled():
            confirm_btn.click()
    except Exception:
        pass

    w.page = new_page
    w.set_state("WAIT_REMIX")


def poll_remix_complete(
    w: WorkerSlot,
    context: BrowserContext,
    claimed_pages: set[Page],
    claimed_app_ids: set[str],
) -> bool:
    os_mouse.nudge_in_preview(w.page, interval_sec=3.0)

    if time.monotonic() - w.state_entered_at > (REMIX_TIMEOUT_MS / 1000.0):
        try:
            w.page.screenshot(path=str(LOGS_DIR / f"err_{w.tag}_remix.png"))
        except Exception:
            pass
        raise TimeoutError(f"[{w.tag}] Remix did not produce a new app URL within {REMIX_TIMEOUT_MS // 1000}s.")

    target_page: Page | None = None
    found_id: str | None = None

    cur_id = extract_app_id(w.page.url)
    if cur_id and cur_id != w.old_app_id and cur_id not in claimed_app_ids:
        target_page = w.page
        found_id = cur_id

    if target_page is None:
        for p in context.pages:
            if p not in w.pages_before_remix and p not in claimed_pages:
                new_id = extract_app_id(p.url)
                if new_id and new_id != w.old_app_id and new_id not in claimed_app_ids:
                    target_page = p
                    found_id = new_id
                    break

    if target_page is None or found_id is None:
        return False

    claimed_pages.add(target_page)
    claimed_app_ids.add(found_id)
    target_page.bring_to_front()
    try:
        target_page.locator("#edit-applet-dialog").wait_for(state="hidden", timeout=5_000)
    except PlaywrightTimeoutError:
        pass

    w.page = target_page
    w.app_url = target_page.url
    log.info("[%s] New remixed app ready at URL: %s", w.tag, w.app_url)
    return True


def run_automation(args):
    validate_range_config()
    if args.no_os_mouse:
        os_mouse.enabled = False

    num_workers = max(1, min(4, args.workers))
    max_cycles = args.max_cycles if args.max_cycles > 0 else MAX_CYCLES

    log.info("[START] BTC Puzzle Automation (AutoBrowser WebView | workers=%d)", num_workers)
    log.info("   Apps URL   : %s", args.apps_url)
    log.info("   Range      : %x -> %x", RANGE_START, RANGE_END)
    log.info("   Sub-ranges : %d", NUM_SUBRANGES)
    log.info("   Target     : %s", TARGET_ADDRESS)
    log.info("   Log file   : %s", _log_file)

    signal.signal(signal.SIGINT, lambda *_: request_stop("Ctrl+C"))

    with sync_playwright() as p:
        context: BrowserContext | None = None
        try:
            PROFILE_DIR.mkdir(parents=True, exist_ok=True)
            context = p.chromium.launch_persistent_context(user_data_dir=str(PROFILE_DIR))

            first_page = context.pages[0] if context.pages else context.new_page()
            workers: list[WorkerSlot] = [WorkerSlot(slot_id=1, page=first_page)]
            for idx in range(2, num_workers + 1):
                workers.append(WorkerSlot(slot_id=idx, page=context.new_page(), state="WAIT_BASE_URL"))

            claimed_pages: set[Page] = {w.page for w in workers}
            claimed_app_ids: set[str] = set()
            base_app_url: str | None = args.app_url or APP_URL_OVERRIDE
            started_cycles = 0

            while not _stop_event.is_set():
                if all(w.state == "DONE" for w in workers):
                    break

                progressed = False
                for w in workers:
                    check_stop()
                    if w.state == "DONE":
                        continue
                    if max_cycles and started_cycles >= max_cycles:
                        w.set_state("DONE")
                        continue

                    try:
                        if w.state == "NEED_OPEN":
                            url = open_first_app(w, args.apps_url, base_app_url)
                            opened_id = extract_app_id(url)
                            if opened_id:
                                claimed_app_ids.add(opened_id)
                            if base_app_url is None:
                                base_app_url = url
                            w.set_state("WAIT_PREVIEW")
                            progressed = True

                        elif w.state == "WAIT_BASE_URL":
                            if base_app_url is not None:
                                begin_duplicate_and_remix(
                                    w,
                                    context,
                                    claimed_pages,
                                    source_url=base_app_url,
                                    reuse_current_blank=True,
                                )
                                progressed = True

                        elif w.state == "WAIT_PREVIEW":
                            if poll_preview_ready(w):
                                w.set_state("READY_TO_RUN")
                                progressed = True

                        elif w.state == "READY_TO_RUN":
                            if max_cycles and started_cycles >= max_cycles:
                                w.set_state("DONE")
                                continue
                            outcome = configure_and_start_cycle(w, started_cycles + 1)
                            if outcome == "STARTED":
                                started_cycles += 1
                                if max_cycles and started_cycles >= max_cycles:
                                    w.set_state("DONE")
                                    continue
                                w.wait_until_ts = time.monotonic() + WAIT_AFTER_START
                                w.set_state("WAIT_AFTER_START")
                            else:
                                begin_duplicate_and_remix(w, context, claimed_pages)
                            progressed = True

                        elif w.state == "WAIT_AFTER_START":
                            if max_cycles and started_cycles >= max_cycles:
                                w.set_state("DONE")
                                continue
                            if time.monotonic() >= w.wait_until_ts:
                                begin_duplicate_and_remix(w, context, claimed_pages)
                                progressed = True

                        elif w.state == "WAIT_REMIX":
                            if poll_remix_complete(w, context, claimed_pages, claimed_app_ids):
                                w.set_state("WAIT_PREVIEW")
                                progressed = True

                    except StopRequested:
                        raise
                    except Exception as exc:
                        log.exception("[%s] Error in state %s: %s", w.tag, w.state, exc)
                        try:
                            snap = LOGS_DIR / f"err_{w.tag}_state_{w.state}.png"
                            if not w.page.is_closed():
                                w.page.screenshot(path=str(snap))
                        except Exception:
                            pass
                        w.page = context.new_page()
                        claimed_pages.add(w.page)
                        w.app_url = None
                        if base_app_url is not None and w.slot_id > 1:
                            w.set_state("WAIT_BASE_URL")
                        else:
                            w.set_state("NEED_OPEN")

                active_pages = [w.page for w in workers if w.state != "DONE" and not w.page.is_closed()]
                if active_pages:
                    active_pages[0].wait_for_timeout(120 if progressed else 450)
                else:
                    time.sleep(0.25)

            log.info("[DONE] Verification cycles started: %d (running tabs preserved).", started_cycles)

        except StopRequested:
            log.info("Automation stopped cleanly by user.")
        finally:
            if context is not None and args.close_tabs_on_exit:
                try:
                    context.close()
                except Exception:
                    pass


def run_check(args):
    validate_range_config()
    s, e, idx = get_random_subrange()
    norm = normalize_app_url(
        "https://aistudio.google.com/apps/fdb3363b-68ae-476b-a041-965fbadc1887?fullscreenApplet=true",
        fullscreen=False,
    )
    log.info("[CHECK] Range math OK | sample #%d: %s -> %s", idx, s, e)
    log.info("[CHECK] Normalized remix URL: %s", norm)
    log.info("[CHECK] Workers: %d | Logs: %s", args.workers, LOGS_DIR)


def main():
    parser = argparse.ArgumentParser(description="BTC Puzzle Server - AutoBrowser Pro")
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--workers", type=int, default=DEFAULT_WORKERS)
    parser.add_argument("--apps-url", type=str, default=MYAPPS_URL)
    parser.add_argument("--app-url", type=str, default=None)
    parser.add_argument("--max-cycles", type=int, default=0)
    parser.add_argument("--no-os-mouse", action="store_true")
    parser.add_argument("--close-tabs-on-exit", action="store_true")
    args = parser.parse_args()

    if args.check:
        run_check(args)
        return
    run_automation(args)


if __name__ == "__main__":
    main()
""".trimIndent()
