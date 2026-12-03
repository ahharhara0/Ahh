package com.example.pythonruntime

import kotlinx.coroutines.flow.StateFlow

data class PythonExecutionResult(
    val status: String, // COMPLETED, FAILED, CANCELLED
    val message: String,
    val lineNumber: Int? = null,
    val traceback: String? = null
)

interface PythonBridgeCallback {
    fun isCancelled(): Boolean
    fun waitIfPaused()
    fun onPythonOutput(level: String, message: String)
    fun onPythonError(lineNumber: Int, message: String, traceback: String)
    fun newPage(): String
    fun listPages(): String
    fun closePage(tabId: String): String
    fun goto(tabId: String, url: String, timeoutMs: Long): String
    fun currentUrl(tabId: String): String
    fun title(tabId: String): String
    fun content(tabId: String): String
    fun reload(tabId: String, timeoutMs: Long): String
    fun goBack(tabId: String): String
    fun goForward(tabId: String): String
    fun screenshot(tabId: String, path: String): String
    fun evaluate(tabId: String, script: String): String
    fun waitForSelector(tabId: String, selector: String, state: String, timeoutMs: Long): String
    fun waitForNavigation(tabId: String, timeoutMs: Long): String
    fun waitForTimeout(ms: Long): String
    fun click(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun tap(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun fill(tabId: String, selector: String, index: Int, value: String, timeoutMs: Long): String
    fun typeText(tabId: String, selector: String, index: Int, value: String, delayMs: Long, timeoutMs: Long): String
    fun selectOption(tabId: String, selector: String, index: Int, value: String, timeoutMs: Long): String
    fun setChecked(tabId: String, selector: String, index: Int, checked: Boolean, timeoutMs: Long): String
    fun textContent(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun innerText(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun getAttribute(tabId: String, selector: String, index: Int, name: String, timeoutMs: Long): String
    fun count(tabId: String, selector: String): String
    fun isVisible(tabId: String, selector: String, index: Int): String
    fun isEnabled(tabId: String, selector: String, index: Int): String
    fun allTextContents(tabId: String, selector: String): String
    fun extractLinks(tabId: String): String
    fun extractImages(tabId: String): String
    fun scrollBy(tabId: String, x: Int, y: Int): String
    fun getSecret(alias: String): String
}

interface PythonRuntime {
    val isInitialized: StateFlow<Boolean>
    val pythonVersion: String
    fun ensureStarted()
    suspend fun executeScript(
        taskId: String,
        scriptName: String,
        code: String,
        bridge: PythonBridgeCallback,
        defaultTabId: String,
        scriptTimeoutMs: Long
    ): PythonExecutionResult
}
