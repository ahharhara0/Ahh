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

    private data class FrameInspection(
        val found: Boolean,
        val sameOrigin: Boolean,
        val src: String,
        val title: String,
        val left: Double,
        val top: Double,
        val vw: Double,
        val vh: Double,
        val targetSelector: String
    )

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

            private suspend fun inspectFrameIfNeeded(
                controller: com.example.browser.WebViewTabController,
                selector: String
            ): FrameInspection? {
                if (!selector.startsWith("__ab_frame__:")) return null
                val spec = runCatching { JSONObject(selector.removePrefix("__ab_frame__:")) }.getOrNull() ?: return null
                val framesArr = spec.optJSONArray("frames") ?: return null
                if (framesArr.length() == 0) return null
                val firstFrame = framesArr.optString(0)
                val targetRaw = spec.optString("target")
                val nextTarget = if (framesArr.length() == 1) {
                    targetRaw
                } else {
                    val rest = JSONArray()
                    for (i in 1 until framesArr.length()) rest.put(framesArr.optString(i))
                    "__ab_frame__:" + JSONObject().put("frames", rest).put("target", targetRaw).toString()
                }

                val raw = unwrapEvalResult(controller.evaluateJs(JsDomScripts.inspectFrameTarget(firstFrame)))
                val json = runCatching { JSONObject(raw) }.getOrNull()
                    ?: return FrameInspection(false, false, "", "", 0.0, 0.0, 0.0, 0.0, nextTarget)
                val found = json.optBoolean("found", false)
                if (!found) {
                    return FrameInspection(false, false, "", "", 0.0, 0.0, 0.0, 0.0, nextTarget)
                }
                val rect = json.optJSONObject("rect")
                return FrameInspection(
                    found = true,
                    sameOrigin = json.optBoolean("sameOrigin", false),
                    src = json.optString("src"),
                    title = json.optString("title"),
                    left = rect?.optDouble("left", 0.0) ?: 0.0,
                    top = rect?.optDouble("top", 0.0) ?: 0.0,
                    vw = json.optDouble("vw", 0.0),
                    vh = json.optDouble("vh", 0.0),
                    targetSelector = nextTarget
                )
            }

            private suspend fun queryDomState(
                controller: com.example.browser.WebViewTabController,
                selector: String,
                index: Int
            ): JSONObject {
                val frameInfo = inspectFrameIfNeeded(controller, selector)
                if (frameInfo != null) {
                    if (!frameInfo.found) {
                        return JSONObject().put("count", 0).put("found", false).put("checked", false)
                    }
                    if (!frameInfo.sameOrigin) {
                        val reply = controller.dispatchToCrossOriginFrame(
                            iframeSrcHint = frameInfo.src,
                            iframeTitleHint = frameInfo.title,
                            action = "queryState",
                            selector = frameInfo.targetSelector,
                            index = index
                        ) ?: return JSONObject().put("count", 0).put("found", false).put("checked", false)
                        return runCatching { JSONObject(reply) }.getOrElse {
                            JSONObject().put("count", 0).put("found", false).put("checked", false)
                        }
                    }
                }
                val raw = unwrapEvalResult(controller.evaluateJs(JsDomScripts.queryState(selector, index)))
                return JSONObject(raw)
            }

            private suspend fun runDomAction(
                controller: com.example.browser.WebViewTabController,
                selector: String,
                index: Int,
                action: String,
                extraFields: Map<String, Any?> = emptyMap(),
                mainFrameJs: () -> String
            ): String {
                val frameInfo = inspectFrameIfNeeded(controller, selector)
                if (frameInfo != null && !frameInfo.sameOrigin) {
                    if (!frameInfo.found) {
                        return when (action) {
                            "boundingBox" -> okJson(null)
                            "allTextContents" -> okJson(JSONArray())
                            else -> errJson("ElementNotFound", "Frame not found for selector: $selector")
                        }
                    }
                    val reply = controller.dispatchToCrossOriginFrame(
                        iframeSrcHint = frameInfo.src,
                        iframeTitleHint = frameInfo.title,
                        action = action,
                        selector = frameInfo.targetSelector,
                        index = index,
                        extraFields = extraFields
                    ) ?: return when (action) {
                        "boundingBox" -> okJson(null)
                        "allTextContents" -> okJson(JSONArray())
                        else -> errJson("ElementNotFound", "Cross-origin iframe channel not ready yet for selector: $selector")
                    }

                    if (action == "boundingBox" || action == "elementCenter") {
                        return runCatching {
                            val obj = JSONObject(reply)
                            val valObj = obj.optJSONObject("value")
                            if (obj.optBoolean("ok", false) && valObj != null) {
                                valObj.put("x", valObj.optDouble("x", 0.0) + frameInfo.left)
                                valObj.put("y", valObj.optDouble("y", 0.0) + frameInfo.top)
                                if (action == "elementCenter") {
                                    valObj.put("vw", frameInfo.vw)
                                    valObj.put("vh", frameInfo.vh)
                                }
                                obj.toString()
                            } else {
                                reply
                            }
                        }.getOrDefault(reply)
                    }
                    return reply
                }
                return unwrapEvalResult(controller.evaluateJs(mainFrameJs()))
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
                        val json = queryDomState(controller, selector, index)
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
                    runDomAction(
                        controller = controller,
                        selector = selector,
                        index = index,
                        action = "evalOnElement",
                        extraFields = mapOf("script" to script, "argJson" to argJson)
                    ) {
                        JsDomScripts.evalOnElement(selector, index, script, argJson)
                    }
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
                    runDomAction(controller, selector, index, "click") {
                        JsDomScripts.click(selector, index)
                    }
                }
            }

            override fun tap(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    val centerRaw = runDomAction(controller, selector, index, "elementCenter") {
                        JsDomScripts.elementCenter(selector, index)
                    }
                    val centerJson = JSONObject(centerRaw)
                    if (!centerJson.optBoolean("ok", false)) {
                        return@runTabCommand centerRaw
                    }
                    val pt = centerJson.getJSONObject("value")
                    val x = pt.getDouble("x").toFloat()
                    val y = pt.getDouble("y").toFloat()
                    val vw = pt.optDouble("vw", 0.0).toFloat()
                    val vh = pt.optDouble("vh", 0.0).toFloat()
                    val dispatched = controller.dispatchRealTouch(x, y, vw, vh)
                    if (dispatched) okJson(true) else runDomAction(controller, selector, index, "click") {
                        JsDomScripts.click(selector, index)
                    }
                }
            }

            override fun fill(tabId: String, selector: String, index: Int, value: String, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    runDomAction(controller, selector, index, "fill", mapOf("value" to value)) {
                        JsDomScripts.fill(selector, index, value)
                    }
                }
            }

            override fun clearInput(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    runDomAction(controller, selector, index, "fill", mapOf("value" to "")) {
                        JsDomScripts.clearInput(selector, index)
                    }
                }
            }

            override fun typeText(tabId: String, selector: String, index: Int, value: String, delayMs: Long, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    val stepDelay = delayMs.coerceIn(0L, 250L)
                    if (stepDelay == 0L) {
                        runDomAction(controller, selector, index, "fill", mapOf("value" to value)) {
                            JsDomScripts.fill(selector, index, value)
                        }
                    } else {
                        val builder = StringBuilder()
                        for (ch in value) {
                            if (isCancelledFn()) return@runTabCommand errJson("Cancelled", "Stopped")
                            builder.append(ch)
                            val partial = builder.toString()
                            runDomAction(controller, selector, index, "fill", mapOf("value" to partial)) {
                                JsDomScripts.fill(selector, index, partial)
                            }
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
                    runDomAction(controller, selector, index, "pressKey", mapOf("key" to key)) {
                        JsDomScripts.pressKey(selector, index, key)
                    }
                }
            }

            override fun hover(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    runDomAction(controller, selector, index, "hover") {
                        JsDomScripts.hover(selector, index)
                    }
                }
            }

            override fun selectOption(tabId: String, selector: String, index: Int, value: String, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    runDomAction(controller, selector, index, "selectOption", mapOf("value" to value)) {
                        JsDomScripts.selectOption(selector, index, value)
                    }
                }
            }

            override fun setChecked(tabId: String, selector: String, index: Int, checked: Boolean, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = true, requireHidden = false, timeoutMs = resolvedTimeout)
                    runDomAction(controller, selector, index, "setChecked", mapOf("checked" to checked)) {
                        JsDomScripts.setChecked(selector, index, checked)
                    }
                }
            }

            override fun isChecked(tabId: String, selector: String, index: Int): String = runTabCommand(tabId) { controller ->
                val checked = queryDomState(controller, selector, index).optBoolean("checked", false)
                okJson(checked)
            }

            override fun inputValue(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = false, requireHidden = false, timeoutMs = resolvedTimeout)
                    runDomAction(controller, selector, index, "inputValue") {
                        JsDomScripts.inputValue(selector, index)
                    }
                }
            }

            override fun boundingBox(tabId: String, selector: String, index: Int): String = runTabCommand(tabId) { controller ->
                runDomAction(controller, selector, index, "boundingBox") {
                    JsDomScripts.boundingBox(selector, index)
                }
            }

            override fun scrollIntoView(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = false, requireHidden = false, timeoutMs = resolvedTimeout)
                    runDomAction(controller, selector, index, "scrollIntoView") {
                        JsDomScripts.scrollIntoView(selector, index)
                    }
                }
            }

            override fun textContent(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = false, requireHidden = false, timeoutMs = resolvedTimeout)
                    runDomAction(controller, selector, index, "textContent") {
                        JsDomScripts.textContent(selector, index)
                    }
                }
            }

            override fun innerText(tabId: String, selector: String, index: Int, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = false, requireHidden = false, timeoutMs = resolvedTimeout)
                    runDomAction(controller, selector, index, "innerText") {
                        JsDomScripts.innerText(selector, index)
                    }
                }
            }

            override fun getAttribute(tabId: String, selector: String, index: Int, name: String, timeoutMs: Long): String {
                val resolvedTimeout = resolveTimeout(timeoutMs)
                return runTabCommand(tabId) { controller ->
                    waitForDomCondition(controller, selector, index, requireVisible = false, requireHidden = false, timeoutMs = resolvedTimeout)
                    runDomAction(controller, selector, index, "getAttribute", mapOf("attrName" to name)) {
                        JsDomScripts.getAttribute(selector, index, name)
                    }
                }
            }

            override fun count(tabId: String, selector: String): String = runTabCommand(tabId) { controller ->
                val count = queryDomState(controller, selector, 0).optInt("count", 0)
                okJson(count)
            }

            override fun isVisible(tabId: String, selector: String, index: Int): String = runTabCommand(tabId) { controller ->
                val visible = queryDomState(controller, selector, index).optBoolean("visible", false)
                okJson(visible)
            }

            override fun isEnabled(tabId: String, selector: String, index: Int): String = runTabCommand(tabId) { controller ->
                val enabled = queryDomState(controller, selector, index).optBoolean("enabled", false)
                okJson(enabled)
            }

            override fun allTextContents(tabId: String, selector: String): String = runTabCommand(tabId) { controller ->
                runDomAction(controller, selector, 0, "allTextContents") {
                    JsDomScripts.allTextContents(selector)
                }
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
                val res = unwrapEvalResult(controller.evaluateJs(JsDomScripts.mouseMove(x, y)))
                if (controller.hasConnectedChildFrames()) {
                    runCatching {
                        val previewInfo = JSONObject(
                            unwrapEvalResult(
                                controller.evaluateJs(
                                    JsDomScripts.inspectFrameTarget("iframe[title=\"Preview\"], ms-applet-viewer iframe")
                                )
                            )
                        )
                        if (previewInfo.optBoolean("found", false) && !previewInfo.optBoolean("sameOrigin", true)) {
                            val rect = previewInfo.optJSONObject("rect")
                            val relX = (x - (rect?.optDouble("left", 0.0) ?: 0.0)).coerceAtLeast(10.0)
                            val relY = (y - (rect?.optDouble("top", 0.0) ?: 0.0)).coerceAtLeast(10.0)
                            controller.dispatchToCrossOriginFrame(
                                iframeSrcHint = previewInfo.optString("src"),
                                iframeTitleHint = previewInfo.optString("title"),
                                action = "mouseMove",
                                selector = "",
                                index = 0,
                                extraFields = mapOf("x" to relX, "y" to relY),
                                timeoutMs = 1_500L
                            )
                        }
                    }
                }
                res
            }

            override fun mouseClick(tabId: String, x: Double, y: Double): String = runTabCommand(tabId) { controller ->
                val sizeJson = runCatching {
                    JSONObject(
                        unwrapEvalResult(
                            controller.evaluateJs(
                                JsDomScripts.evalUserScript("() => ({ vw: window.innerWidth, vh: window.innerHeight })")
                            )
                        )
                    ).optJSONObject("value")
                }.getOrNull()
                val vw = sizeJson?.optDouble("vw", 0.0)?.toFloat() ?: 0f
                val vh = sizeJson?.optDouble("vh", 0.0)?.toFloat() ?: 0f
                val tapped = controller.dispatchRealTouch(x.toFloat(), y.toFloat(), vw, vh)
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
