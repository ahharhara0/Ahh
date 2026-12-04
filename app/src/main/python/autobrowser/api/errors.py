"""Typed automation and runtime exceptions for AutoBrowser Pro."""


class AutomationError(Exception):
    """Base error for browser automation operations."""


class ElementNotFoundError(AutomationError):
    """Raised when a selector matches no element within timeout."""


class TimeoutError(AutomationError):
    """Raised when an operation exceeds its configured timeout."""


class NavigationError(AutomationError):
    """Raised when page navigation fails or is blocked."""


class SecurityBlockedError(AutomationError):
    """Raised when a security policy blocks an unsafe operation or URL."""


class TaskCancelledError(BaseException):
    """Raised when the user or system cancels or stops the running task."""


class ScriptTimeoutError(BaseException):
    """Raised when the overall script execution exceeds its hard runtime limit."""
