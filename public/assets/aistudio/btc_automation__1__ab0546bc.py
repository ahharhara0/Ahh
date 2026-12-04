# -*- coding: utf-8 -*-
"""
BTC Puzzle Server - High-Speed Multi-Tab Automation (Playwright + OS Mouse)
===========================================================================
Built against exact live selectors from https://aistudio.google.com
and the BTC Puzzle server React UI (App.tsx / ConfigureScreen.tsx).

Key Features:
    - Multi-worker concurrent state machine (--workers 2 by default): alternates
      between 2 active tabs while one boots or remixes, doubling throughput.
    - Real Windows OS mouse movement & hardware clicks (SendInput) with
      viewport calibration and anti-freeze mouse sweeps inside the Preview pane.
    - Handles already-running apps (#target-address-input disabled) without crashing
      by preserving the active tab and immediately Remixing a fresh copy.
    - Automatically clicks "Launch" on freshly remixed apps, dismisses Google
      cookie banners, and recovers frozen Previews via Reload.

Stop Controls:
    - Press Ctrl+C in terminal (or F9 if `keyboard` package is installed)
    - Or close the browser window
"""

import argparse
import ctypes
from ctypes import wintypes
from dataclasses import dataclass, field
import logging
import os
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
APP_NAME_HINT = "BTC Puzzle server"
TARGET_ADDRESS = "1PWo3JeB9jrGwfHDNpdGK54CRas7fsVzXU"

RANGE_START = 0x400000000000000000
RANGE_END = 0x7FFFFFFFFFFFFFFFFF
NUM_SUBRANGES = 1_000_000_000  # 1 billion

DEFAULT_WORKERS = 2            # 2 parallel tabs alternating seamlessly
WAIT_AFTER_START = 1.5         # brief confirm wait before opening duplicate tab
WAIT_BETWEEN_CYC = 0.5         # cooldown between state transitions
MAX_CYCLES = 0                 # 0 = infinite until user stops

UI_TIMEOUT_MS = 25_000         # standard UI element wait
PREVIEW_TIMEOUT_MS = 180_000   # preview / backend container boot timeout
PREVIEW_RELOAD_AFTER_S = 28.0  # click Reload if preview is stuck loading this long
REMIX_TIMEOUT_MS = 120_000     # remix copy creation timeout
LOGIN_TIMEOUT_MS = 300_000     # max wait for manual Google sign-in if needed

DEFAULT_BROWSER_PATHS = [
    r"C:\Program Files\BraveSoftware\Brave-Browser\Application\brave.exe",
    r"C:\Program Files (x86)\BraveSoftware\Brave-Browser\Application\brave.exe",
    os.path.expandvars(r"%LOCALAPPDATA%\BraveSoftware\Brave-Browser\Application\brave.exe"),
    r"C:\Program Files\Google\Chrome\Application\chrome.exe",
    r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe",
    os.path.expandvars(r"%LOCALAPPDATA%\Google\Chrome\Application\chrome.exe"),
    r"C:\Program Files\Microsoft\Edge\Application\msedge.exe",
    r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
]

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
)
log = logging.getLogger("btc")

_stop_event = threading.Event()
_rng = random.SystemRandom()
_seen_indices: set[int] = set()


# ============================================================
#  2B) REAL OS MOUSE CONTROLLER & ANTI-FREEZE KEEPALIVE
# ============================================================
class _MOUSEINPUT(ctypes.Structure):
    _fields_ = [
        ("dx", wintypes.LONG),
        ("dy", wintypes.LONG),
        ("mouseData", wintypes.DWORD),
        ("dwFlags", wintypes.DWORD),
        ("time", wintypes.DWORD),
        ("dwExtraInfo", ctypes.c_size_t),
    ]


class _INPUTunion(ctypes.Union):
    _fields_ = [("mi", _MOUSEINPUT)]


class _INPUT(ctypes.Structure):
    _anonymous_ = ("u",)
    _fields_ = [("type", wintypes.DWORD), ("u", _INPUTunion)]


class OSMouseController:
    """Moves and clicks the actual Windows OS cursor via SendInput and prevents freeze/idle."""

    INPUT_MOUSE = 0
    MOUSEEVENTF_MOVE = 0x0001
    MOUSEEVENTF_LEFTDOWN = 0x0002
    MOUSEEVENTF_LEFTUP = 0x0004
    MOUSEEVENTF_ABSOLUTE = 0x8000
    MOUSEEVENTF_VIRTUALDESK = 0x4000

    SM_XVIRTUALSCREEN = 76
    SM_YVIRTUALSCREEN = 77
    SM_CXVIRTUALSCREEN = 78
    SM_CYVIRTUALSCREEN = 79

    ES_CONTINUOUS = 0x80000000
    ES_SYSTEM_REQUIRED = 0x00000001
    ES_DISPLAY_REQUIRED = 0x00000002

    def __init__(self, enabled: bool = True):
        self.enabled = enabled and (sys.platform == "win32")
        self._last_activity = 0.0
        self._sweep_step = 0
        self._vp_cache: dict[int, tuple[float, float, float]] = {}
        if self.enabled:
            self._enable_dpi_awareness()

    @staticmethod
    def _enable_dpi_awareness():
        try:
            ctypes.windll.user32.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
        except Exception:
            try:
                ctypes.windll.user32.SetProcessDPIAware()
            except Exception:
                pass

    def set_system_awake(self, awake: bool = True):
        if sys.platform != "win32":
            return
        try:
            flags = (
                self.ES_CONTINUOUS | self.ES_SYSTEM_REQUIRED | self.ES_DISPLAY_REQUIRED
                if awake
                else self.ES_CONTINUOUS
            )
            ctypes.windll.kernel32.SetThreadExecutionState(flags)
        except Exception:
            pass

    def get_pos(self) -> tuple[int, int] | None:
        if not self.enabled:
            return None
        pt = wintypes.POINT()
        if ctypes.windll.user32.GetCursorPos(ctypes.byref(pt)):
            return pt.x, pt.y
        return None

    def _send_mouse(self, dx: int, dy: int, flags: int):
        inp = _INPUT(
            type=self.INPUT_MOUSE,
            mi=_MOUSEINPUT(dx=dx, dy=dy, mouseData=0, dwFlags=flags, time=0, dwExtraInfo=0),
        )
        ctypes.windll.user32.SendInput(1, ctypes.byref(inp), ctypes.sizeof(_INPUT))
        self._last_activity = time.monotonic()

    def _to_absolute(self, x: int, y: int) -> tuple[int, int]:
        u32 = ctypes.windll.user32
        vx = u32.GetSystemMetrics(self.SM_XVIRTUALSCREEN)
        vy = u32.GetSystemMetrics(self.SM_YVIRTUALSCREEN)
        vw = max(1, u32.GetSystemMetrics(self.SM_CXVIRTUALSCREEN))
        vh = max(1, u32.GetSystemMetrics(self.SM_CYVIRTUALSCREEN))
        nx = int(((x - vx) * 65535) / max(1, vw - 1))
        ny = int(((y - vy) * 65535) / max(1, vh - 1))
        return max(0, min(65535, nx)), max(0, min(65535, ny))

    def move_to(self, target_x: float, target_y: float, duration: float = 0.08, steps: int = 5):
        if not self.enabled:
            return False
        cur = self.get_pos()
        if cur is None:
            return False
        sx, sy = cur
        tx, ty = int(round(target_x)), int(round(target_y))
        flags = self.MOUSEEVENTF_MOVE | self.MOUSEEVENTF_ABSOLUTE | self.MOUSEEVENTF_VIRTUALDESK
        dt = max(0.004, duration / max(1, steps))
        for i in range(1, steps + 1):
            p = i / steps
            eased = 1.0 - (1.0 - p) ** 2
            cx = int(round(sx + (tx - sx) * eased))
            cy = int(round(sy + (ty - sy) * eased))
            ax, ay = self._to_absolute(cx, cy)
            self._send_mouse(ax, ay, flags)
            time.sleep(dt)
        return True

    def click_at(self, target_x: float, target_y: float):
        if not self.move_to(target_x, target_y):
            return False
        ax, ay = self._to_absolute(int(round(target_x)), int(round(target_y)))
        abs_move = self.MOUSEEVENTF_MOVE | self.MOUSEEVENTF_ABSOLUTE | self.MOUSEEVENTF_VIRTUALDESK
        self._send_mouse(ax, ay, abs_move)
        self._send_mouse(0, 0, self.MOUSEEVENTF_LEFTDOWN)
        time.sleep(0.02)
        self._send_mouse(0, 0, self.MOUSEEVENTF_LEFTUP)
        return True

    def jiggle_if_needed(self, interval_sec: float = 4.0):
        """Tiny relative OS mouse nudge so Windows and browser never go idle."""
        if not self.enabled:
            return
        if time.monotonic() - self._last_activity < interval_sec:
            return
        if self.get_pos() is None:
            return
        self._send_mouse(5, 0, self.MOUSEEVENTF_MOVE)
        time.sleep(0.02)
        self._send_mouse(-5, 0, self.MOUSEEVENTF_MOVE)

    def get_viewport_origin(self, page: Page) -> tuple[float, float, float] | None:
        """Compute physical screen (x, y) of page viewport (0, 0) plus devicePixelRatio."""
        if not self.enabled:
            return None
        try:
            metrics = page.evaluate(
                "() => ({ sx: window.screenX, sy: window.screenY, "
                "ow: window.outerWidth, oh: window.outerHeight, "
                "iw: window.innerWidth, ih: window.innerHeight, "
                "dpr: window.devicePixelRatio || 1 })"
            )
        except Exception:
            return None

        dpr = float(metrics["dpr"])
        cache_key = id(page)
        est_x = (metrics["sx"] + metrics["ow"] * 0.5) * dpr
        est_y = (metrics["sy"] + (metrics["oh"] - metrics["ih"]) + metrics["ih"] * 0.5) * dpr

        if cache_key not in self._vp_cache:
            try:
                page.evaluate(
                    "() => { window.__vpCal = null; "
                    "window.addEventListener('mousemove', e => { "
                    "window.__vpCal = { dx: e.screenX - e.clientX, dy: e.screenY - e.clientY }; "
                    "}, { once: true }); }"
                )
                self.move_to(est_x, est_y, duration=0.06, steps=4)
                page.wait_for_timeout(40)
                cal = page.evaluate("() => window.__vpCal")
                if cal:
                    self._vp_cache[cache_key] = (cal["dx"] * dpr, cal["dy"] * dpr, dpr)
            except Exception:
                pass

        if cache_key in self._vp_cache:
            return self._vp_cache[cache_key]

        side_border = max(0.0, (metrics["ow"] - metrics["iw"]) / 2.0)
        top_chrome = max(0.0, (metrics["oh"] - metrics["ih"]) - side_border)
        return ((metrics["sx"] + side_border) * dpr, (metrics["sy"] + top_chrome) * dpr, dpr)

    def nudge_in_preview(self, page: Page, interval_sec: float = 3.0):
        """
        Move the real OS mouse cursor inside the Preview pane area (`ms-applet-viewer`
        or `iframe[title="Preview"]`) to prevent the Preview view from freezing.
        """
        if not self.enabled or page.is_closed():
            return
        if time.monotonic() - self._last_activity < interval_sec:
            return

        origin = self.get_viewport_origin(page)
        if origin is None:
            self.jiggle_if_needed(interval_sec)
            return
        vp_x, vp_y, dpr = origin

        box = None
        try:
            loc = page.locator('ms-applet-viewer, iframe[title="Preview"]').first
            if loc.count() > 0:
                box = loc.bounding_box()
        except Exception:
            box = None

        if box and box["width"] > 40 and box["height"] > 40:
            cx = box["x"] + box["width"] * 0.5
            cy = box["y"] + box["height"] * 0.45
        else:
            # Fallback to right/center area where Preview pane sits
            try:
                vp = page.evaluate("() => ({ w: window.innerWidth, h: window.innerHeight })")
                cx = vp["w"] * 0.68
                cy = vp["h"] * 0.50
            except Exception:
                self.jiggle_if_needed(interval_sec)
                return

        offsets = [(-24, -14), (24, -14), (24, 14), (-24, 14)]
        ox, oy = offsets[self._sweep_step % len(offsets)]
        self._sweep_step += 1

        tx = vp_x + (cx + ox) * dpr
        ty = vp_y + (cy + oy) * dpr
        if not self.move_to(tx, ty, duration=0.08, steps=4):
            # Also dispatch a synthetic mousemove on page if OS cursor isn't interactive
            try:
                page.mouse.move(cx + ox, cy + oy)
            except Exception:
                pass


os_mouse = OSMouseController(enabled=True)


class StopRequested(Exception):
    """Raised when user requests graceful stop."""


def request_stop(reason: str = "User requested stop"):
    """Signal the automation loop to stop safely."""
    if not _stop_event.is_set():
        _stop_event.set()
        log.warning(">>> STOP requested (%s). Halting safely...", reason)


def check_stop():
    """Raise StopRequested if stop was requested."""
    if _stop_event.is_set():
        raise StopRequested("Stopped by user.")


def sleep_interruptible(seconds: float, step: float = 0.25, page: Page | None = None):
    """Sleep in short intervals, pump Playwright events, and keep Preview/OS mouse active."""
    end = time.monotonic() + seconds
    while True:
        check_stop()
        if page is not None and not page.is_closed():
            os_mouse.nudge_in_preview(page)
        else:
            os_mouse.jiggle_if_needed()
        remaining = end - time.monotonic()
        if remaining <= 0:
            return
        chunk = min(step, remaining)
        if page is not None and not page.is_closed():
            page.wait_for_timeout(int(chunk * 1000))
        else:
            time.sleep(chunk)


def dom_click(locator):
    """Fast, exact Playwright DOM click for all standard steps."""
    check_stop()
    try:
        locator.evaluate("el => el.scrollIntoView({block: 'center', inline: 'nearest'})")
    except Exception:
        locator.scroll_into_view_if_needed()
    locator.click()


def os_click_in_preview_launch(page: Page, launch_btn):
    """
    Move the real Windows OS mouse cursor to the center of the Preview pane,
    then onto the Launch button and click it with real OS SendInput (with DOM backup).
    """
    check_stop()
    try:
        launch_btn.evaluate("el => el.scrollIntoView({block: 'center', inline: 'nearest'})")
    except Exception:
        launch_btn.scroll_into_view_if_needed()

    if os_mouse.enabled:
        # First sweep the OS mouse into the Preview center to wake the view
        os_mouse.nudge_in_preview(page, interval_sec=0.0)
        try:
            origin = os_mouse.get_viewport_origin(page)
            box = launch_btn.bounding_box()
            if origin is not None and box is not None and box["width"] > 0 and box["height"] > 0:
                vp_x, vp_y, dpr = origin
                tx = vp_x + (box["x"] + box["width"] / 2.0) * dpr
                ty = vp_y + (box["y"] + box["height"] / 2.0) * dpr
                os_mouse.click_at(tx, ty)
                page.wait_for_timeout(300)
                if not launch_btn.is_visible() or not launch_btn.is_enabled():
                    return
                log.debug("OS click on Launch did not hide/disable button; firing DOM click backup.")
        except Exception as exc:
            log.debug("OS Launch click fallback: %s", exc)

    launch_btn.click()


def dismiss_cookie_banner(page: Page):
    """Dismiss the bottom Google AI Studio cookie banner so it never blocks bottom buttons."""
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
    """Click input, fill, and ensure async React state does not revert."""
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
        raise RuntimeError(
            f"{label} remained '{locator.input_value()}' instead of '{value}'"
        )


# ============================================================
#  3) RANGE MATH
# ============================================================
def validate_range_config():
    """Validate scalar range bounds and sub-range count."""
    if RANGE_START > RANGE_END:
        raise ValueError("RANGE_START must be <= RANGE_END")
    total = RANGE_END - RANGE_START + 1
    if NUM_SUBRANGES < 1 or NUM_SUBRANGES > total:
        raise ValueError("NUM_SUBRANGES must be between 1 and total range size")


def get_random_subrange() -> tuple[str, str, int]:
    """
    Split [RANGE_START, RANGE_END] into NUM_SUBRANGES buckets and pick one
    uniformly at random without repeating in the current session.
    """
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
    """Persist tested sub-range and app URL for tracking."""
    with _subrange_log.open("a", encoding="utf-8") as fh:
        fh.write(
            f"{datetime.now():%Y-%m-%d %H:%M:%S} | {tag} | cycle={cycle} | idx={idx} "
            f"| {start_hex}:{end_hex} | {app_url}\n"
        )


# ============================================================
#  4) URL & BROWSER HELPERS
# ============================================================
def find_browser_executable(explicit_path: str | None = None) -> str | None:
    """Return first available Chromium-based browser executable path."""
    if explicit_path:
        if os.path.exists(explicit_path):
            return explicit_path
        raise FileNotFoundError(f"Browser executable not found: {explicit_path}")

    for candidate in DEFAULT_BROWSER_PATHS:
        if os.path.exists(candidate):
            return candidate
    return None


def normalize_app_url(url: str, fullscreen: bool = False) -> str:
    """Normalize an AI Studio /apps/<id> URL with preview/assistant/fullscreen flags."""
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
    """Extract UUID/ID from /apps/<id>..."""
    match = re.search(r"/apps/([a-zA-Z0-9_-]+)", urlsplit(url).path)
    return match.group(1) if match else None


def wait_for_aistudio_login(page: Page):
    """If redirected to Google Sign-In, wait until user completes login manually."""
    if "accounts.google.com" not in page.url:
        return
    log.warning("Google Sign-In page detected. Please sign in manually in the browser window...")
    deadline = time.monotonic() + (LOGIN_TIMEOUT_MS / 1000.0)
    while time.monotonic() < deadline:
        check_stop()
        os_mouse.jiggle_if_needed()
        if "accounts.google.com" not in page.url and extract_app_id(page.url) or "/apps" in page.url:
            if "accounts.google.com" not in page.url:
                log.info("Login detected. Continuing...")
                return
        page.wait_for_timeout(1000)
    raise TimeoutError("Timed out waiting for manual Google Sign-In.")


# ============================================================
#  5) NON-BLOCKING WORKER ACTIONS & STATE MACHINE
# ============================================================
@dataclass
class WorkerSlot:
    """Represents one concurrent browser tab lineage (Tab A or Tab B)."""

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
    """Open My Apps -> first app (BTC Puzzle server) in one fast pass."""
    page = w.page
    page.bring_to_front()

    if app_url_override:
        target = normalize_app_url(app_url_override, fullscreen=False)
        log.info("[%s] Opening direct app URL: %s", w.tag, target)
        page.goto(target, wait_until="domcontentloaded", timeout=UI_TIMEOUT_MS)
        wait_for_aistudio_login(page)
        w.app_url = page.url
        return page.url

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

    # Single fast wait for any app card (preferring APP_NAME_HINT if visible immediately)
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
    """
    Non-blocking check: keeps OS mouse moving in Preview center, clicks Launch
    using real OS mouse after Remix, handles Reload/Fullscreen, and checks UI readiness.
    """
    page = w.page
    page.bring_to_front()
    dismiss_cookie_banner(page)
    os_mouse.nudge_in_preview(page, interval_sec=2.0)

    elapsed = time.monotonic() - w.state_entered_at
    if elapsed > (PREVIEW_TIMEOUT_MS / 1000.0):
        raise TimeoutError(f"[{w.tag}] Preview did not become ready within {PREVIEW_TIMEOUT_MS // 1000}s.")

    # 1) Move OS mouse into Preview center and click Launch button on remixed app
    launch_btn = page.locator("button.launch-button:visible").first
    if launch_btn.count() > 0 and launch_btn.is_visible() and launch_btn.is_enabled():
        if time.monotonic() - w.last_launch_click_at > 20.0:
            log.info("[%s] Moving OS mouse to Preview center and clicking Launch...", w.tag)
            os_click_in_preview_launch(page, launch_btn)
            w.last_launch_click_at = time.monotonic()
            return False

    # 2) Ensure Preview mode radio is active
    preview_radio = page.locator('button[data-test-id="preview-mode-btn"]').first
    if preview_radio.count() > 0 and preview_radio.is_visible() and preview_radio.is_enabled():
        if preview_radio.get_attribute("aria-checked") != "true":
            dom_click(preview_radio)

    # 3) Check if preview iframe is attached
    iframe_loc = page.locator(PREVIEW_IFRAME_SELECTOR).first
    if iframe_loc.count() == 0:
        # If stuck on "Loading your app" for too long, click Reload once
        if elapsed > PREVIEW_RELOAD_AFTER_S and not w.reloaded_once:
            reload_btn = page.locator('button[aria-label="Reload the app"]:visible').first
            if reload_btn.count() > 0 and reload_btn.is_visible() and reload_btn.is_enabled():
                log.warning("[%s] Preview stuck loading >%.0fs; clicking Reload...", w.tag, elapsed)
                dom_click(reload_btn)
                w.reloaded_once = True
        return False

    # 4) Enter Full screen once Full screen button is enabled
    if "fullscreenApplet=true" not in page.url:
        full_btn = page.locator('button[aria-label="Full screen"]:visible').first
        if full_btn.count() > 0 and full_btn.is_visible() and full_btn.is_enabled():
            dom_click(full_btn)
            os_mouse._vp_cache.pop(id(page), None)
            log.info("[%s] Entered Full screen preview [OK]", w.tag)

    # 5) Check if React app inside Preview iframe has mounted navigation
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
    """
    Open Configure/Target screen, fill Target + sub-range + Strategy + Ultra + Checkbox,
    and click Start Server Verification.
    Returns:
      "STARTED"         if verification started cleanly,
      "ALREADY_RUNNING" if app already has an active scan (#target-address-input disabled).
    """
    page = w.page
    page.bring_to_front()
    dismiss_cookie_banner(page)
    frame = page.frame_locator(PREVIEW_IFRAME_SELECTOR).first

    # Open Configure (desktop >= 768px) or Target (mobile < 768px)
    desktop_btn = frame.locator(
        'nav[aria-label="Primary navigation"] button:has-text("Configure")'
    ).first
    mobile_btn = frame.locator(
        'nav[aria-label="Mobile bottom navigation"] button:has-text("Target")'
    ).first
    heading = frame.locator('h1:has-text("Target & Server Parameters")').first

    if desktop_btn.is_visible():
        dom_click(desktop_btn)
    else:
        mobile_btn.wait_for(state="visible", timeout=UI_TIMEOUT_MS)
        dom_click(mobile_btn)
    heading.wait_for(state="visible", timeout=UI_TIMEOUT_MS)

    target_input = frame.locator("#target-address-input")
    target_input.wait_for(state="visible", timeout=UI_TIMEOUT_MS)

    # If a server scan is ALREADY running in this tab, don't crash or overwrite — preserve tab & Remix!
    if not target_input.is_enabled():
        log.info(
            "[%s] Scan already running in this tab (#target-address-input disabled); "
            "preserving tab and proceeding straight to Remix.",
            w.tag,
        )
        return "ALREADY_RUNNING"

    # 1) Target Legacy P2PKH Address
    log.info("[%s] Cycle %d | Filling Target: %s", w.tag, cycle_num, TARGET_ADDRESS)
    fill_verified(target_input, TARGET_ADDRESS, page, f"{w.tag}_target_addr")

    # 2) Random sub-range
    start_hex, end_hex, idx = get_random_subrange()
    log.info("[%s] Cycle %d | Sub-range #%d: %s -> %s", w.tag, cycle_num, idx, start_hex, end_hex)
    record_subrange(w.tag, cycle_num, idx, start_hex, end_hex, page.url)

    fill_verified(frame.locator("#start-hex-input"), start_hex, page, f"{w.tag}_start_hex")
    fill_verified(frame.locator("#end-hex-input"), end_hex, page, f"{w.tag}_end_hex")

    # 3) Search Strategy -> Random (Parallel Bursts)
    search_random_btn = frame.locator(
        '[role="group"][aria-label="Search Strategy"] button:has-text("Random (Parallel Bursts)")'
    ).first
    dom_click(search_random_btn)

    # 4) Performance Profile -> Ultra (exact match)
    perf_ultra_btn = (
        frame.get_by_role("group", name="Performance Profile")
        .get_by_role("button", name="Ultra", exact=True)
    )
    dom_click(perf_ultra_btn)

    # 5) Authorization checkbox
    auth_checkbox = frame.locator("#authorization-checkbox")
    if not auth_checkbox.is_checked():
        auth_checkbox.check()

    # 6) Start Server Verification
    submit_btn = frame.locator('[data-testid="configure-submit-button"]')
    submit_btn.evaluate("el => el.scrollIntoView({block: 'center', inline: 'nearest'})")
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
        dom_click(submit_btn)
        try:
            running_indicator.wait_for(state="attached", timeout=6_000)
            log.info("[%s] Cycle %d | Verification RUNNING [OK]", w.tag, cycle_num)
            return "STARTED"
        except PlaywrightTimeoutError:
            if attempt == 0 and submit_btn.is_visible() and submit_btn.is_enabled():
                dismiss_cookie_banner(page)
                submit_btn.evaluate("el => el.scrollIntoView({block: 'center', inline: 'nearest'})")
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
    """
    Keep current running tab open, open a duplicate tab (or reuse initial blank tab),
    click Remix -> 'Remix app' via DOM click, and switch WorkerSlot into WAIT_REMIX state.
    """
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

    # Keep remixed app name short so repeated "Remix Remix ..." never hits length limits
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

    # Verify Remix actually started (button disabled / 'Remixing...' / dialog hidden); retry once if needed
    new_page.wait_for_timeout(800)
    try:
        if dialog.is_visible() and confirm_btn.is_visible() and confirm_btn.is_enabled():
            log.debug("[%s] Remix dialog still idle; clicking 'Remix app' again...", w.tag)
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
    """Non-blocking poll checking if THIS worker's Remix produced a new /apps/<id> URL."""
    os_mouse.nudge_in_preview(w.page, interval_sec=3.0)

    if time.monotonic() - w.state_entered_at > (REMIX_TIMEOUT_MS / 1000.0):
        try:
            w.page.screenshot(path=str(LOGS_DIR / f"err_{w.tag}_remix.png"))
        except Exception:
            pass
        raise TimeoutError(f"[{w.tag}] Remix did not produce a new app URL within {REMIX_TIMEOUT_MS // 1000}s.")

    target_page: Page | None = None
    found_id: str | None = None

    # Check this worker's own tab first (Case B: same-tab navigation)
    cur_id = extract_app_id(w.page.url)
    if not cur_id or cur_id == w.old_app_id:
        try:
            cur_id = extract_app_id(w.page.evaluate("() => window.location.href"))
        except Exception:
            pass
    if cur_id and cur_id != w.old_app_id and cur_id not in claimed_app_ids:
        target_page = w.page
        found_id = cur_id

    # Otherwise check only unclaimed tabs opened after this worker clicked Remix (Case A)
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


# ============================================================
#  6) MAIN MULTI-WORKER ORCHESTRATION
# ============================================================
def attach_optional_f9_hotkey():
    """Register F9 graceful stop if `keyboard` package is installed (optional)."""
    try:
        import keyboard  # type: ignore

        keyboard.add_hotkey("f9", lambda: request_stop("F9"))
        return keyboard
    except Exception:
        return None


def run_automation(args):
    """Launch or attach to browser and run multi-worker verification + remix loop."""
    validate_range_config()

    if args.headless or args.no_os_mouse:
        os_mouse.enabled = False
    else:
        os_mouse.set_system_awake(True)

    num_workers = max(1, min(4, args.workers))
    max_cycles = args.max_cycles if args.max_cycles > 0 else MAX_CYCLES

    log.info(
        "[START] BTC Puzzle Automation (Playwright | workers=%d | OS Mouse=%s)",
        num_workers,
        os_mouse.enabled,
    )
    log.info("   Apps URL   : %s", args.apps_url)
    log.info("   Range      : %x -> %x", RANGE_START, RANGE_END)
    log.info("   Sub-ranges : %d", NUM_SUBRANGES)
    log.info("   Target     : %s", TARGET_ADDRESS)
    log.info("   Log file   : %s", _log_file)

    kb = attach_optional_f9_hotkey()
    signal.signal(signal.SIGINT, lambda *_: request_stop("Ctrl+C"))

    with sync_playwright() as p:
        context: BrowserContext | None = None
        browser_to_close = None

        try:
            if args.cdp:
                log.info("Connecting to existing browser via CDP: %s", args.cdp)
                try:
                    browser_to_close = p.chromium.connect_over_cdp(args.cdp)
                except Exception as exc:
                    log.error("Could not connect to CDP at %s (%s).", args.cdp, exc)
                    log.error(
                        "Run without --cdp (`python btc_automation.py`), or launch Brave with "
                        "--remote-debugging-port=9222 first."
                    )
                    return
                context = (
                    browser_to_close.contexts[0]
                    if browser_to_close.contexts
                    else browser_to_close.new_context()
                )
            else:
                exe = find_browser_executable(args.browser)
                log.info("Launching browser: %s", exe or "Playwright default Chromium")
                profile_dir = Path(args.profile_dir) if args.profile_dir else PROFILE_DIR
                profile_dir.mkdir(parents=True, exist_ok=True)
                launch_kwargs = {
                    "user_data_dir": str(profile_dir),
                    "headless": args.headless,
                    "viewport": None,
                    "ignore_default_args": ["--enable-automation"],
                    "args": [
                        "--start-maximized",
                        "--disable-blink-features=AutomationControlled",
                        "--disable-renderer-backgrounding",
                        "--disable-background-timer-throttling",
                        "--disable-backgrounding-occluded-windows",
                    ],
                }
                if exe:
                    launch_kwargs["executable_path"] = exe
                context = p.chromium.launch_persistent_context(**launch_kwargs)

            first_page = context.pages[0] if context.pages else context.new_page()
            workers: list[WorkerSlot] = [WorkerSlot(slot_id=1, page=first_page)]
            for idx in range(2, num_workers + 1):
                workers.append(WorkerSlot(slot_id=idx, page=context.new_page(), state="WAIT_BASE_URL"))

            claimed_pages: set[Page] = {w.page for w in workers}
            claimed_app_ids: set[str] = set()
            base_app_url: str | None = args.app_url
            started_cycles = 0

            while not _stop_event.is_set():
                if all(w.state == "DONE" for w in workers):
                    break

                progressed = False
                for w in workers:
                    check_stop()
                    if w.state == "DONE":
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
                            # Secondary workers wait until W1 finds the base app URL, then immediately Remix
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
                                # Already running app -> skip straight to Remixing a fresh copy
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
                    except Exception as exc:  # noqa: BLE001
                        if "Target page, context or browser has been closed" in str(exc):
                            log.warning("Browser window closed by user; stopping automation.")
                            request_stop("Browser closed")
                            break
                        log.exception("[%s] Error in state %s: %s", w.tag, w.state, exc)
                        try:
                            snap = LOGS_DIR / f"err_{w.tag}_state_{w.state}.png"
                            if not w.page.is_closed():
                                w.page.screenshot(path=str(snap))
                                log.info("[%s] Saved error screenshot -> %s", w.tag, snap)
                        except Exception:
                            pass
                        # Recover cleanly on a fresh tab without closing any running verification tabs
                        try:
                            w.page = context.new_page()
                        except Exception:
                            log.warning("Browser context closed; exiting loop.")
                            request_stop("Browser closed")
                            break
                        claimed_pages.add(w.page)
                        w.app_url = None
                        if base_app_url is not None and w.slot_id > 1:
                            w.set_state("WAIT_BASE_URL")
                        else:
                            w.set_state("NEED_OPEN")

                # Pump browser events & nudge mouse in active tab when waiting
                active_pages = [w.page for w in workers if w.state != "DONE" and not w.page.is_closed()]
                if active_pages:
                    pause_ms = 120 if progressed else 450
                    active_pages[0].wait_for_timeout(pause_ms)
                else:
                    time.sleep(0.25)

            log.info("[DONE] Verification cycles started: %d (all running tabs preserved).", started_cycles)
            if not args.headless and not args.cdp and not args.no_pause and started_cycles > 0:
                log.info("Press Enter in this terminal to close the browser, or Ctrl+C.")
                try:
                    input()
                except (EOFError, KeyboardInterrupt):
                    pass

        except StopRequested:
            log.info("Automation stopped cleanly by user.")
        except KeyboardInterrupt:
            log.warning("Interrupted by user (Ctrl+C).")
        finally:
            os_mouse.set_system_awake(False)
            if kb is not None:
                try:
                    kb.unhook_all_hotkeys()
                except Exception:
                    pass
            if browser_to_close is not None:
                try:
                    browser_to_close.close()
                except Exception:
                    pass
            elif context is not None and not args.cdp:
                try:
                    context.close()
                except Exception:
                    pass


def run_check(args):
    """Validate configuration, range math, URL normalization, and browser availability."""
    validate_range_config()
    s, e, idx = get_random_subrange()
    exe = find_browser_executable(args.browser)
    norm = normalize_app_url(
        "https://aistudio.google.com/apps/fdb3363b-68ae-476b-a041-965fbadc1887?fullscreenApplet=true",
        fullscreen=False,
    )
    log.info("[CHECK] Range math OK | sample #%d: %s -> %s", idx, s, e)
    log.info("[CHECK] Normalized remix URL: %s", norm)
    log.info("[CHECK] Detected browser executable: %s", exe or "Playwright default Chromium")
    log.info("[CHECK] Default workers: %d | OS Mouse supported: %s", args.workers, os_mouse.enabled)
    log.info("[CHECK] Profile dir: %s", PROFILE_DIR)


def main():
    parser = argparse.ArgumentParser(
        description="BTC Puzzle Server - Multi-Tab AI Studio Verification (Playwright + OS Mouse)"
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="Validate range math, URL helpers, and browser executable without launching.",
    )
    parser.add_argument(
        "--workers",
        type=int,
        default=DEFAULT_WORKERS,
        help=f"Number of parallel browser tabs alternating simultaneously (default: {DEFAULT_WORKERS}).",
    )
    parser.add_argument(
        "--cdp",
        type=str,
        default=None,
        help="Attach to an already running browser via CDP URL (e.g. http://127.0.0.1:9222).",
    )
    parser.add_argument(
        "--browser",
        type=str,
        default=None,
        help="Path to Chromium-based browser executable (Chrome/Brave/Edge).",
    )
    parser.add_argument(
        "--apps-url",
        type=str,
        default=MYAPPS_URL,
        help=f"AI Studio My Apps URL (default: {MYAPPS_URL}).",
    )
    parser.add_argument(
        "--app-url",
        type=str,
        default=None,
        help="Optional direct app URL to start from instead of navigating My Apps.",
    )
    parser.add_argument(
        "--max-cycles",
        type=int,
        default=0,
        help="Maximum number of verification cycles to start (0 = infinite).",
    )
    parser.add_argument(
        "--headless",
        action="store_true",
        help="Run browser in headless mode (only if session already authenticated).",
    )
    parser.add_argument(
        "--no-pause",
        action="store_true",
        help="Exit immediately after completion without waiting for Enter.",
    )
    parser.add_argument(
        "--no-os-mouse",
        action="store_true",
        help="Disable physical Windows OS mouse movement and use DOM clicks only.",
    )
    parser.add_argument(
        "--profile-dir",
        type=str,
        default=None,
        help="Optional custom browser profile directory.",
    )
    args = parser.parse_args()

    if args.check:
        run_check(args)
        return

    run_automation(args)


if __name__ == "__main__":
    main()
