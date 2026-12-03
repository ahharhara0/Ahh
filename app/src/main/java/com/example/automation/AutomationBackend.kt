package com.example.automation

import com.example.pythonruntime.PythonBridgeCallback
import com.example.security.ScriptCapability
import com.example.security.ScriptPermissions

enum class BackendType(val displayName: String) {
    WEBVIEW("WebView Engine"),
    PLAYWRIGHT_OFFICIAL("Official Playwright (CDP)")
}

sealed class BackendAvailability {
    data object Available : BackendAvailability()
    data class Unavailable(
        val shortReason: String,
        val technicalReport: PlaywrightFeasibilityReport
    ) : BackendAvailability()
}

data class PlaywrightFeasibilityReport(
    val nodeJsOnAndroid: String,
    val chromiumAvailability: String,
    val cdpProtocolStatus: String,
    val abiCompatibility: String,
    val apkSizeImpact: String,
    val memoryRequirements: String,
    val offlineNoAdbNoServer: String,
    val conclusion: String
)

interface AutomationBackend {
    val type: BackendType
    val displayName: String
    fun checkAvailability(): BackendAvailability
    fun createBridge(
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
    ): PythonBridgeCallback
}

interface AutomationEngine {
    fun getActiveBackend(): AutomationBackend
    fun getBackend(type: BackendType): AutomationBackend
    fun listBackends(): List<AutomationBackend>
}
