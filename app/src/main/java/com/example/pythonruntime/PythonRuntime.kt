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
    fun newPageWithOptions(url: String, active: Boolean): String
    fun activePage(): String
    fun switchToPage(tabId: String): String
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
    fun evaluateOnElement(tabId: String, selector: String, index: Int, script: String, argJson: String): String
    fun waitForSelector(tabId: String, selector: String, state: String, timeoutMs: Long): String
    fun waitForSelectorIndex(tabId: String, selector: String, index: Int, state: String, timeoutMs: Long): String
    fun waitForNavigation(tabId: String, timeoutMs: Long): String
    fun waitForUrl(tabId: String, pattern: String, timeoutMs: Long): String
    fun waitForLoadState(tabId: String, timeoutMs: Long): String
    fun waitForTimeout(ms: Long): String
    fun click(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun tap(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun fill(tabId: String, selector: String, index: Int, value: String, timeoutMs: Long): String
    fun clearInput(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun typeText(tabId: String, selector: String, index: Int, value: String, delayMs: Long, timeoutMs: Long): String
    fun pressKey(tabId: String, selector: String, index: Int, key: String, timeoutMs: Long): String
    fun hover(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun selectOption(tabId: String, selector: String, index: Int, value: String, timeoutMs: Long): String
    fun setChecked(tabId: String, selector: String, index: Int, checked: Boolean, timeoutMs: Long): String
    fun isChecked(tabId: String, selector: String, index: Int): String
    fun inputValue(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun boundingBox(tabId: String, selector: String, index: Int): String
    fun scrollIntoView(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun textContent(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun innerText(tabId: String, selector: String, index: Int, timeoutMs: Long): String
    fun getAttribute(tabId: String, selector: String, index: Int, name: String, timeoutMs: Long): String
    fun count(tabId: String, selector: String): String
    fun isVisible(tabId: String, selector: String, index: Int): String
    fun isEnabled(tabId: String, selector: String, index: Int): String
    fun allTextContents(tabId: String, selector: String): String
    fun extractLinks(tabId: String): String
    fun extractImages(tabId: String): String
    fun extractTables(tabId: String): String
    fun extractForms(tabId: String): String
    fun inspectPageElements(tabId: String): String
    fun getLocalStorage(tabId: String): String
    fun setLocalStorage(tabId: String, key: String, value: String): String
    fun scrollBy(tabId: String, x: Int, y: Int): String
    fun mouseMove(tabId: String, x: Double, y: Double): String
    fun mouseClick(tabId: String, x: Double, y: Double): String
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
