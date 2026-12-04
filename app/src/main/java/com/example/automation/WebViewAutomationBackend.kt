package com.example.automation

import com.example.browser.TabManager
import com.example.pythonruntime.PythonBridgeCallback
import com.example.security.BridgeSecurityGuard
import com.example.security.ScriptCapability
import com.example.security.ScriptPermissions
import com.example.security.UrlSecurityPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/**
 * Native Android WebView implementation of AutomationBackend.
 * Executes Python Playwright-style API commands asynchronously on locked tab WebViews,
 * enforcing capability-based permissions and domain allowlists.
 */
class WebViewAutomationBackend(
    private val tabManager: TabManager
) : AutomationBackend {

    override val type: BackendType = BackendType.WEBVIEW
    override val displayName: String = "Android WebView Engine"

    override fun checkAvailability(): BackendAvailability = BackendAvailability.Available

    override fun createBridge(
        taskId: String,
        scriptName: String,
        defaultTabId: String,
        sessionId: String,
        defaultCommandTimeoutMs: Long,
        permissions: ScriptPermissions,
        isCancelledFn: () -> Boolean,
        waitIfPausedFn: () -> Unit,
        onLogFn: (level: String, message: String, lineNumber: Int?, traceback: String?) -> Unit,
        onRequestCapabilityFn: (capability: ScriptCapability, detail: String) -> Boolean,
        onSecretLookupFn: (alias: String) -> String?
    ): PythonBridgeCallback {
        return object : PythonBridgeCallback {
            private var currentPermissions = permissions

            private fun okJson(value: Any?): String {
                val obj = JSONObject()
                obj.put("ok", true)
                obj.put("value", value ?: JSONObject.NULL)
                return obj.toString()
            }

            private fun errJson(errorType: String, message: String): String {
                val obj = JSONObject()
                obj.put("ok", false)
                obj.put("errorType", errorType)
                obj.put("message", message)
                return obj.toString()
            }

            private fun unwrapEvalResult(rawEvalResult: String): String {
                val cleaned = runCatching {
                    val parsed = org.json.JSONTokener(rawEvalResult).nextValue()
                    when (parsed) {
                        is String -> parsed
                        is JSONObject -> parsed.toString()
                        else -> rawEvalResult
                    }
                }.getOrDefault(rawEvalResult)
                return if (cleaned.startsWith("{")) cleaned else okJson(cleaned)
            }

            private fun resolveTimeout(timeoutMs: Long): Long =
                if (timeoutMs > 0) timeoutMs else defaultCommandTimeoutMs

            private fun runTabCommand(tabId: String, block: suspend (com.example.browser.WebViewTabController) -> String): String {
                if (isCancelledFn()) return errJson("Cancelled", "Task stopped.")
                waitIfPausedFn()
                if (isCancelledFn()) return errJson("Cancelled", "Task stopped.")
                return runBlocking {
                    runCatching {
                        tabManager.withTabLock(tabId, taskId) { controller ->
                            block(controller)
                        }
                    }.getOrElse { err ->
                        when (err) {
                            is kotlinx.coroutines.TimeoutCancellationException ->
                                errJson("Timeout", err.message ?: "Operation timed out")
                            is SecurityException ->
                                errJson("Security", err.message ?: "Security restriction")
                            else ->
                                errJson("AutomationError", err.message ?: err.javaClass.simpleName)
                        }
                    }
                }
            }

            private suspend fun waitForDomCondition(
                controller: com.example.browser.WebViewTabController,
                selector: String,
                index: Int,
                requireVisible: Boolean,
                requireHidden: Boolean,
                timeoutMs: Long
            ): Boolean {
                withTimeout(timeoutMs) {
                    while (true) {
                        if (isCancelledFn()) throw kotlinx.coroutines.CancellationException("Stopped")
                        val raw = unwrapEvalResult(controller.evaluateJs(JsDomScripts.queryState(selector, index)))
                        val json = JSONObject(raw)
                        if (json.has("error")) {
                            throw IllegalArgumentException(json.optString("error"))
                        }
                        val found = json.optBoolean("found", false)
                        val visible = json.optBoolean("visible", false)
                        if (requireHidden) {
                            if (!found || !visible) return@withTimeout true
                        } else {
                            if (found && (!requireVisible || visible)) return@withTimeout true
                        }
                        delay(120)
                    }
                }
                return false
            }

            override fun isCancelled(): Boolean = isCancelledFn()
            override fun waitIfPaused() = waitIfPausedFn()

            override fun onPythonOutput(level: String, message: String) {
                onLogFn(level, message, null, null)
            }

            override fun onPythonError(lineNumber: Int, message: String, traceback: String) {
                onLogFn("ERROR", message, lineNumber.takeIf { it > 0 }, traceback)
            }

            override fun newPage(): String = newPageWithOptions("", false)

            override fun newPageWithOptions(url: String, active: Boolean): String {
                val trimmed = url.trim()
                val targetUrl = if (trimmed.isNotEmpty() && trimmed != "about:blank") {
                    when (val decision = UrlSecurityPolicy.evaluateNavigation(trimmed, tabManager.httpsOnlyEnabled)) {
                        is UrlSecurityPolicy.UrlDecision.Allowed -> decision.normalizedUrl
                        is UrlSecurityPolicy.UrlDecision.RequiresConfirmation ->
                            return errJson("Security", decision.reason)
                        is UrlSecurityPolicy.UrlDecision.Blocked ->
                            return errJson("Security", decision.reason)
                    }.also { normalized ->
                        val domainCheck = BridgeSecurityGuard.isDomainAllowed(normalized, currentPermissions)
                        if (domainCheck.isFailure) {
                            return errJson("Security", domainCheck.exceptionOrNull()?.message ?: "Domain denied")
                        }
                    }
                } else {
                    "about:blank"
                }

                return runBlocking {
                    runCatching {
                        val isIsolatedSession = sessionId.startsWith("iso_")
                        val tab = tabManager.createTab(
                            initialUrl = "about:blank",
                            isPrivate = isIsolatedSession,
                            sessionId = sessionId,
                            isTaskOwned = true,
                            switchToTab = active
                        )
                        if (targetUrl != "about:blank") {
                            tabManager.withTabLock(tab.id, taskId) { controller ->
                                controller.loadUrlAndWait(targetUrl, defaultCommandTimeoutMs)
                            }
                        }
                        okJson(tab.id)
                    }.getOrElse { err ->
                        errJson("AutomationError", err.message ?: "Cannot create new page")
                    }
                }
            }

            override fun activePage(): String {
                val current = tabManager.activeTabId.value ?: defaultTabId
                return okJson(current)
            }

            override fun switchToPage(tabId: String): String {
                val exists = tabManager.tabs.value.any { it.id == tabId }
                if (!exists) return errJson("AutomationError", "Tab not found: $tabId")
                tabManager.switchTab(tabId)
                return okJson(true)
            }

            override fun listPages(): String {
                val arr = JSONArray(tabManager.tabs.value.map { it.id })
                return okJson(arr)
            }

            override fun closePage(tabId: String): String {
                val target = tabManager.tabs.value.firstOrNull { it.id == tabId }
                    ?: return errJson("AutomationError", "Tab not found")
                if (!target.isTaskOwned) {
                    return errJson("Security", "Scripts cannot close user-owned tabs.")
                }
                if (tabManager.tabs.value.size <= 1) {
                    return errJson("AutomationError", "Cannot close the last remaining browser tab.")
                }
                tabManager.closeTab(tabId)
                return okJson(true)
            }

            override fun goto(tabId: String, url: String, timeoutMs: Long): String {
                val decision = UrlSecurityPolicy.evaluateNavigation(url, tabManager.httpsOnlyEnabled)
                val targetUrl = when (decision) {
                    is UrlSecurityPolicy.UrlDecision.Allowed -> decision.normalizedUrl
                    is UrlSecurityPolicy.UrlDecision.RequiresConfirmation ->
                        return errJson("Security", decision.reason)
                    is UrlSecurityPolicy.UrlDecision.Blocked ->
                        return errJson("Security", decision.reason)
                }
                val domainCheck = BridgeSecurityGuard.isDomainAllowed(targetUrl, currentPermissions)
                if (domainCheck.isFailure) {
                    return errJson("Security", domainCheck.exceptionOrNull()?.message ?: "Domain denied")
                }
                return runTabCommand(tabId) { controller ->
                    val finalUrl = controller.loadUrlAndWait(targetUrl, resolveTimeout(timeoutMs))
                    okJson(finalUrl)
                }
            }

            override fun currentUrl(tabId: String): String = runTabCommand(tabId) { controller ->
                okJson(controller.getCurrentUrl())
            }

            override fun title(tabId: String): String = runTabCommand(tabId) { controller ->
                okJson(controller.getCurrentTitle())
            }

            override fun content(tabId: String): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.pageContent()))
            }

            override fun reload(tabId: String, timeoutMs: Long): String = runTabCommand(tabId) { controller ->
                controller.reload()
                delay(400)
                okJson(true)
            }

            override fun goBack(tabId: String): String = runTabCommand(tabId) { controller ->
                okJson(controller.goBack())
            }

            override fun goForward(tabId: String): String = runTabCommand(tabId) { controller ->
                okJson(controller.goForward())
            }

            override fun screenshot(tabId: String, path: String): String = runTabCommand(tabId) { controller ->
                val savedPath = controller.captureScreenshot(path.takeIf { it.isNotBlank() })
                onLogFn("INFO", "Screenshot saved: $savedPath", null, null)
                okJson(savedPath)
            }

            override fun evaluate(tabId: String, script: String): String {
                if (!currentPermissions.allowEvaluateJs) {
                    val approved = onRequestCapabilityFn(
                        ScriptCapability.EVALUATE_JS,
                        "Script '$scriptName' requests permission to execute custom JavaScript via page.evaluate()."
                    )
                    if (!approved) {
                        return errJson("Security", "User denied page.evaluate() capability for '$scriptName'.")
                    }
                    currentPermissions = currentPermissions.copy(allowEvaluateJs = true)
                }
                val check = BridgeSecurityGuard.validateEvaluateScript(script, currentPermissions)
                if (check.isFailure) {
                    return errJson("Security", check.exceptionOrNull()?.message ?: "Script blocked")
                }
                return runTabCommand(tabId) { controller ->
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.evalUserScript(script)))
                }
            }

            override fun evaluateOnElement(tabId: String, selector: String, index: Int, script: String, argJson: String): String {
                if (!currentPermissions.allowEvaluateJs) {
                    val approved = onRequestCapabilityFn(
                        ScriptCapability.EVALUATE_JS,
                        "Script '$scriptName' requests permission to execute custom JavaScript via locator.evaluate()."
                    )
                    if (!approved) {
                        return errJson("Security", "User denied locator.evaluate() capability for '$scriptName'.")
                    }
                    currentPermissions = currentPermissions.copy(allowEvaluateJs = true)
                }
                val check = BridgeSecurityGuard.validateEvaluateScript(script, currentPermissions)
                if (check.isFailure) {
                    return errJson("Security", check.exceptionOrNull()?.message ?: "Script blocked")
                }
                return runTabCommand(tabId) { controller ->
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.evalOnElement(selector, index, script, argJson)))
                }
            }

            override fun waitForSelector(tabId: String, selector: String, state: String, timeoutMs: Long): String =
                waitForSelectorIndex(tabId, selector, 0, state, timeoutMs)

            override fun waitForSelectorIndex(tabId: String, selector: String, index: Int, state: String, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    val requireHidden = state == "hidden" || state == "detached"
                    val requireVisible = state == "visible"
                    waitForDomCondition(controller, selector, index, requireVisible, requireHidden, resolvedTimeout)
                    okJson(true)
                }
            }

            override fun waitForNavigation(tabId: String, timeoutMs: Long): String = runTabCommand(tabId) { controller ->
                val url = controller.waitForNextNavigation(resolveTimeout(timeoutMs))
                okJson(url)
            }

            override fun waitForUrl(tabId: String, pattern: String, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                val regex = runCatching { Regex(pattern) }.getOrNull()
                return runTabCommand(tabId) { controller ->
                    withTimeout(resolvedTimeout) {
                        while (true) {
                            if (isCancelledFn()) throw kotlinx.coroutines.CancellationException("Stopped")
                            val curUrl = controller.getCurrentUrl()
                            val matched = curUrl.contains(pattern, ignoreCase = true) ||
                                (regex != null && regex.containsMatchIn(curUrl))
                            if (matched) return@withTimeout okJson(curUrl)
                            delay(120)
                        }
                    }
                    errJson("Timeout", "Timed out waiting for URL matching: $pattern")
                }
            }

            override fun waitForLoadState(tabId: String, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    withTimeout(resolvedTimeout) {
                        while (true) {
                            if (isCancelledFn()) throw kotlinx.coroutines.CancellationException("Stopped")
                            val raw = unwrapEvalResult(controller.evaluateJs(JsDomScripts.documentReadyState()))
                            val state = JSONObject(raw).optString("value", "loading")
                            if (state == "complete") return@withTimeout okJson(state)
                            delay(120)
                        }
                    }
                    errJson("Timeout", "Timed out waiting for document readyState=complete")
                }
            }

            override fun waitForTimeout(ms: Long): String {
                val clamped = ms.coerceIn(0L, 60_000L)
                var remaining = clamped
                runBlocking {
                    while (remaining > 0) {
                        if (isCancelledFn()) return@runBlocking
                        waitIfPausedFn()
                        val step = minOf(remaining, 100L)
                        delay(step)
                        remaining -= step
                    }
                }
                return if (isCancelledFn()) errJson("Cancelled", "Stopped") else okJson(true)
            }

            override fun click(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.click(selector, index)))
                }
            }

            override fun tap(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    val centerRaw = unwrapEvalResult(controller.evaluateJs(JsDomScripts.elementCenter(selector, index)))
                    val centerJson = JSONObject(centerRaw)
                    if (!centerJson.optBoolean("ok", false)) {
                        return@runTabCommand centerRaw
                    }
                    val pt = centerJson.getJSONObject("value")
                    val x = pt.getDouble("x").toFloat()
                    val y = pt.getDouble("y").toFloat()
                    val dispatched = controller.dispatchRealTouch(x, y)
                    if (dispatched) okJson(true) else unwrapEvalResult(controller.evaluateJs(JsDomScripts.click(selector, index)))
                }
            }

            override fun fill(tabId: String, selector: String, index: Int, value: String, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.fill(selector, index, value)))
                }
            }

            override fun clearInput(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.clearInput(selector, index)))
                }
            }

            override fun typeText(tabId: String, selector: String, index: Int, value: String, delayMs: Long, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    val stepDelay = delayMs.coerceIn(0L, 250L)
                    if (stepDelay == 0L) {
                        unwrapEvalResult(controller.evaluateJs(JsDomScripts.fill(selector, index, value)))
                    } else {
                        val builder = StringBuilder()
                        for (ch in value) {
                            if (isCancelledFn()) return@runTabCommand errJson("Cancelled", "Stopped")
                            builder.append(ch)
                            controller.evaluateJs(JsDomScripts.fill(selector, index, builder.toString()))
                            delay(stepDelay)
                        }
                        okJson(true)
                    }
                }
            }

            override fun pressKey(tabId: String, selector: String, index: Int, key: String, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    if (selector.isNotBlank()) {
                        waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    }
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.pressKey(selector, index, key)))
                }
            }

            override fun hover(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.hover(selector, index)))
                }
            }

            override fun selectOption(tabId: String, selector: String, index: Int, value: String, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.selectOption(selector, index, value)))
                }
            }

            override fun setChecked(tabId: String, selector: String, index: Int, checked: Boolean, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.setChecked(selector, index, checked)))
                }
            }

            override fun isChecked(tabId: String, selector: String, index: Int): String = runTabCommand(tabId) { controller ->
                val raw = unwrapEvalResult(controller.evaluateJs(JsDomScripts.queryState(selector, index)))
                val checked = JSONObject(raw).optBoolean("checked", false)
                okJson(checked)
            }

            override fun inputValue(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = false, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.inputValue(selector, index)))
                }
            }

            override fun boundingBox(tabId: String, selector: String, index: Int): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.boundingBox(selector, index)))
            }

            override fun scrollIntoView(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = false, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.scrollIntoView(selector, index)))
                }
            }

            override fun textContent(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = false, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.textContent(selector, index)))
                }
            }

            override fun innerText(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = false, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.innerText(selector, index)))
                }
            }

            override fun getAttribute(tabId: String, selector: String, index: Int, name: String, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = false, requireHidden = false, timeoutMs = resolvedTimeout)
                    unwrapEvalResult(controller.evaluateJs(JsDomScripts.getAttribute(selector, index, name)))
                }
            }

            override fun count(tabId: String, selector: String): String = runTabCommand(tabId) { controller ->
                val raw = unwrapEvalResult(controller.evaluateJs(JsDomScripts.queryState(selector, 0)))
                val count = JSONObject(raw).optInt("count", 0)
                okJson(count)
            }

            override fun isVisible(tabId: String, selector: String, index: Int): String = runTabCommand(tabId) { controller ->
                val raw = unwrapEvalResult(controller.evaluateJs(JsDomScripts.queryState(selector, index)))
                val visible = JSONObject(raw).optBoolean("visible", false)
                okJson(visible)
            }

            override fun isEnabled(tabId: String, selector: String, index: Int): String = runTabCommand(tabId) { controller ->
                val raw = unwrapEvalResult(controller.evaluateJs(JsDomScripts.queryState(selector, index)))
                val enabled = JSONObject(raw).optBoolean("enabled", false)
                okJson(enabled)
            }

            override fun allTextContents(tabId: String, selector: String): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.allTextContents(selector)))
            }

            override fun extractLinks(tabId: String): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.extractLinks()))
            }

            override fun extractImages(tabId: String): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.extractImages()))
            }

            override fun extractTables(tabId: String): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.extractTables()))
            }

            override fun extractForms(tabId: String): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.extractForms()))
            }

            override fun inspectPageElements(tabId: String): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.inspectInteractiveElements()))
            }

            override fun getLocalStorage(tabId: String): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.getLocalStorage()))
            }

            override fun setLocalStorage(tabId: String, key: String, value: String): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.setLocalStorage(key, value)))
            }

            override fun scrollBy(tabId: String, x: Int, y: Int): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.scrollBy(x, y)))
            }

            override fun mouseMove(tabId: String, x: Double, y: Double): String = runTabCommand(tabId) { controller ->
                unwrapEvalResult(controller.evaluateJs(JsDomScripts.mouseMove(x, y)))
            }

            override fun mouseClick(tabId: String, x: Double, y: Double): String = runTabCommand(tabId) { controller ->
                val tapped = controller.dispatchRealTouch(x.toFloat(), y.toFloat())
                okJson(tapped)
            }

            override fun getSecret(alias: String): String {
                if (!currentPermissions.allowSecretsAccess) {
                    val approved = onRequestCapabilityFn(
                        ScriptCapability.ACCESS_SECRET,
                        "Script '$scriptName' requests read access to Keystore secret '$alias'."
                    )
                    if (!approved) {
                        return errJson("Security", "User denied secret access for '$alias'.")
                    }
                    currentPermissions = currentPermissions.copy(allowSecretsAccess = true)
                }
                val value = onSecretLookupFn(alias)
                return if (value != null) okJson(value) else okJson(null)
            }
        }
    }
}
