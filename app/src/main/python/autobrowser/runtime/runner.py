"""Thread-safe Chaquopy script runner with cooperative sleep, output caps, writable workspace, and tracebacks."""

import builtins
import json
import logging as _stdlib_logging
import os
import re
import signal
import sys
import threading
import time as _stdlib_time
import traceback as tb_module

from autobrowser.api.browser import (
    Browser,
    BrowserContext,
    SecretsAccessor,
    set_current_browser,
    sync_playwright,
)
from autobrowser.api.errors import (
    AutomationError,
    ElementNotFoundError,
    NavigationError,
    ScriptTimeoutError,
    SecurityBlockedError,
    TaskCancelledError,
    TimeoutError,
)
from autobrowser.api.locator import FrameLocator, Locator
from autobrowser.api.page import Page
from autobrowser.browser.bridge_client import BridgeClient

MAX_OUTPUT_LINES = 2500
MAX_OUTPUT_BYTES = 512_000


class _SafeTimeProxy:
    """Wraps stdlib time module so time.sleep() cooperates with pause/cancel/timeouts."""

    def __init__(self, kotlin_bridge, start_mono: float, timeout_ms: int):
        self._bridge = kotlin_bridge
        self._start_mono = start_mono
        self._timeout_ms = timeout_ms

    def sleep(self, seconds: float) -> None:
        remaining = max(0.0, float(seconds))
        while remaining > 0.0:
            if self._bridge.isCancelled():
                raise TaskCancelledError("Execution stopped during sleep.")
            self._bridge.waitIfPaused()
            if self._bridge.isCancelled():
                raise TaskCancelledError("Execution stopped during sleep.")
            elapsed_ms = (_stdlib_time.monotonic() - self._start_mono) * 1000.0
            if self._timeout_ms > 0 and elapsed_ms > self._timeout_ms:
                raise ScriptTimeoutError(f"Script exceeded maximum runtime limit ({self._timeout_ms} ms).")
            step = min(remaining, 0.1)
            _stdlib_time.sleep(step)
            remaining -= step

    def __getattr__(self, item):
        return getattr(_stdlib_time, item)


class _ThreadRoutedStream:
    encoding = "utf-8"

    def __init__(self, original_stream, level: str):
        self._original = original_stream
        self._level = level
        self._bridges: dict[int, object] = {}
        self._buffers: dict[int, str] = {}
        self._line_counts: dict[int, int] = {}
        self._byte_counts: dict[int, int] = {}
        self._truncated: set[int] = set()
        self._lock = threading.Lock()

    def isatty(self) -> bool:
        return False

    def writable(self) -> bool:
        return True

    def register(self, thread_id: int, bridge) -> None:
        with self._lock:
            self._bridges[thread_id] = bridge
            self._buffers[thread_id] = ""
            self._line_counts[thread_id] = 0
            self._byte_counts[thread_id] = 0
            self._truncated.discard(thread_id)

    def unregister(self, thread_id: int) -> None:
        with self._lock:
            buf = self._buffers.pop(thread_id, "")
            bridge = self._bridges.pop(thread_id, None)
            self._line_counts.pop(thread_id, None)
            self._byte_counts.pop(thread_id, None)
            truncated = thread_id in self._truncated
            self._truncated.discard(thread_id)
        if buf and bridge is not None and not truncated:
            bridge.onPythonOutput(self._level, buf)

    def _emit_line(self, tid: int, bridge, line: str) -> None:
        if tid in self._truncated:
            return
        lines = self._line_counts.get(tid, 0) + 1
        bytes_used = self._byte_counts.get(tid, 0) + len(line)
        if lines > MAX_OUTPUT_LINES or bytes_used > MAX_OUTPUT_BYTES:
            self._truncated.add(tid)
            bridge.onPythonOutput(
                "WARN",
                f"Output limit reached ({MAX_OUTPUT_LINES} lines / {MAX_OUTPUT_BYTES // 1024}KB). Further print output truncated.",
            )
            return
        self._line_counts[tid] = lines
        self._byte_counts[tid] = bytes_used
        bridge.onPythonOutput(self._level, line)

    def write(self, text: str) -> int:
        tid = threading.get_ident()
        with self._lock:
            bridge = self._bridges.get(tid)
            if bridge is None:
                return self._original.write(text)
            if tid in self._truncated:
                return len(text)
            buf = self._buffers.get(tid, "") + text
            while "\n" in buf:
                line, buf = buf.split("\n", 1)
                if line:
                    self._emit_line(tid, bridge, line)
            self._buffers[tid] = buf
            return len(text)

    def flush(self) -> None:
        tid = threading.get_ident()
        with self._lock:
            bridge = self._bridges.get(tid)
            buf = self._buffers.get(tid, "")
            if bridge is not None and buf:
                self._buffers[tid] = ""
                self._emit_line(tid, bridge, buf)
            elif bridge is None:
                self._original.flush()


_stdout_router = _ThreadRoutedStream(sys.stdout, "OUTPUT")
_stderr_router = _ThreadRoutedStream(sys.stderr, "ERROR")
_streams_installed = False
_streams_lock = threading.Lock()

_orig_signal_fn = signal.signal
_signal_patch_lock = threading.Lock()
_signal_patched = False


def _ensure_streams_installed():
    global _streams_installed
    with _streams_lock:
        if not _streams_installed:
            sys.stdout = _stdout_router
            sys.stderr = _stderr_router
            _streams_installed = True


def _ensure_safe_signal():
    global _signal_patched
    with _signal_patch_lock:
        if not _signal_patched:
            def _safe_signal(sig, handler):
                if threading.current_thread() is not threading.main_thread():
                    return signal.SIG_DFL
                return _orig_signal_fn(sig, handler)

            signal.signal = _safe_signal
            _signal_patched = True


def _non_interactive_input(prompt: str = "") -> str:
    if prompt:
        sys.stdout.write(str(prompt))
        sys.stdout.flush()
    raise EOFError("Interactive terminal stdin is unavailable in AutoBrowser Pro.")


def _extract_user_line(exc_tb, script_name: str) -> int | None:
    line_no = None
    for frame in tb_module.extract_tb(exc_tb):
        if frame.filename == script_name:
            line_no = frame.lineno
    return line_no


def run_user_script(
    task_id: str,
    script_name: str,
    code: str,
    kotlin_bridge,
    default_tab_id: str,
    script_timeout_ms: int = 0,
    workspace_dir: str | None = None,
) -> str:
    """Executes user Python code on a background thread and returns JSON status.

    Note: Cooperative cancellation checks occur on Python line traces (sys.settrace),
    wrapped time.sleep(), and every bridge call. A blocked C-extension call cannot be
    preempted mid-syscall on CPython.
    """
    _ensure_streams_installed()
    _ensure_safe_signal()
    tid = threading.get_ident()
    _stdout_router.register(tid, kotlin_bridge)
    _stderr_router.register(tid, kotlin_bridge)

    client = BridgeClient(kotlin_bridge)
    browser = Browser(client, default_tab_id)
    page = browser.default_page()
    secrets = SecretsAccessor(client)
    set_current_browser(browser)

    prev_cwd: str | None = None
    script_file_path = script_name
    if workspace_dir:
        os.makedirs(workspace_dir, exist_ok=True)
        safe_base = os.path.basename(script_name) or "script.py"
        if not safe_base.endswith(".py"):
            safe_base += ".py"
        script_file_path = os.path.join(workspace_dir, safe_base)
        try:
            prev_cwd = os.getcwd()
            os.chdir(workspace_dir)
        except Exception:
            prev_cwd = None

    prev_argv = list(sys.argv)
    sys.argv = [script_file_path]

    start_mono = _stdlib_time.monotonic()
    safe_time = _SafeTimeProxy(kotlin_bridge, start_mono, script_timeout_ms)

    def _trace_hook(frame, event, arg):
        if event == "line" and frame.f_code.co_filename == script_name:
            if kotlin_bridge.isCancelled():
                raise TaskCancelledError("Execution stopped by user.")
            kotlin_bridge.waitIfPaused()
            if kotlin_bridge.isCancelled():
                raise TaskCancelledError("Execution stopped by user.")
            elapsed_ms = (_stdlib_time.monotonic() - start_mono) * 1000.0
            if script_timeout_ms > 0 and elapsed_ms > script_timeout_ms:
                raise ScriptTimeoutError(f"Script exceeded maximum runtime limit ({script_timeout_ms} ms).")
        return _trace_hook

    namespace = {
        "__name__": "__main__",
        "__file__": script_file_path,
        "browser": browser,
        "page": page,
        "secrets": secrets,
        "Browser": Browser,
        "BrowserContext": BrowserContext,
        "Page": Page,
        "Locator": Locator,
        "FrameLocator": FrameLocator,
        "sync_playwright": sync_playwright,
        "AutomationError": AutomationError,
        "ElementNotFoundError": ElementNotFoundError,
        "TimeoutError": TimeoutError,
        "NavigationError": NavigationError,
        "SecurityBlockedError": SecurityBlockedError,
        "time": safe_time,
        "json": json,
        "re": re,
        "input": _non_interactive_input,
    }

    root_logger = _stdlib_logging.getLogger()
    saved_root_handlers = list(root_logger.handlers)
    saved_root_level = root_logger.level
    root_logger.handlers.clear()

    previous_trace = sys.gettrace()
    try:
        compiled = compile(code, script_name, "exec")
        sys.settrace(_trace_hook)
        exec(compiled, namespace, namespace)
        for h in list(root_logger.handlers):
            try:
                h.flush()
            except Exception:
                pass
        _stdout_router.flush()
        _stderr_router.flush()
        return json.dumps({"status": "COMPLETED", "message": "Script completed successfully."})
    except (TaskCancelledError, ScriptTimeoutError) as stop_err:
        for h in list(root_logger.handlers):
            try:
                h.flush()
            except Exception:
                pass
        _stdout_router.flush()
        if isinstance(stop_err, ScriptTimeoutError):
            tb_str = tb_module.format_exc()
            line_no = _extract_user_line(stop_err.__traceback__, script_name)
            msg = f"TimeoutError: {stop_err}"
            kotlin_bridge.onPythonError(line_no or -1, msg, tb_str)
            return json.dumps(
                {"status": "FAILED", "message": msg, "lineNumber": line_no, "traceback": tb_str}
            )
        return json.dumps({"status": "CANCELLED", "message": str(stop_err)})
    except (ImportError, ModuleNotFoundError) as imp_err:
        _stdout_router.flush()
        tb_str = tb_module.format_exc()
        line_no = _extract_user_line(imp_err.__traceback__, script_name)
        mod_name = getattr(imp_err, "name", None) or str(imp_err)
        hint = f"Package '{mod_name}' is not installed or lacks a compatible Android ABI build in Chaquopy."
        msg = f"ImportError: {imp_err}. {hint}"
        kotlin_bridge.onPythonError(line_no or -1, msg, tb_str)
        return json.dumps(
            {"status": "FAILED", "message": msg, "lineNumber": line_no, "traceback": tb_str}
        )
    except SyntaxError as syn_err:
        _stdout_router.flush()
        tb_str = tb_module.format_exc()
        line_no = syn_err.lineno
        msg = f"SyntaxError at line {line_no}: {syn_err.msg}"
        kotlin_bridge.onPythonError(line_no or -1, msg, tb_str)
        return json.dumps(
            {"status": "FAILED", "message": msg, "lineNumber": line_no, "traceback": tb_str}
        )
    except BaseException as exc:
        _stdout_router.flush()
        tb_str = tb_module.format_exc()
        line_no = _extract_user_line(exc.__traceback__, script_name)
        msg = f"{type(exc).__name__}: {exc}"
        kotlin_bridge.onPythonError(line_no or -1, msg, tb_str)
        return json.dumps(
            {"status": "FAILED", "message": msg, "lineNumber": line_no, "traceback": tb_str}
        )
    finally:
        sys.settrace(previous_trace)
        for h in list(root_logger.handlers):
            try:
                h.flush()
                h.close()
            except Exception:
                pass
        root_logger.handlers[:] = saved_root_handlers
        root_logger.setLevel(saved_root_level)
        sys.argv = prev_argv
        if prev_cwd is not None:
            try:
                os.chdir(prev_cwd)
            except Exception:
                pass
        set_current_browser(None)
        _stdout_router.unregister(tid)
        _stderr_router.unregister(tid)
