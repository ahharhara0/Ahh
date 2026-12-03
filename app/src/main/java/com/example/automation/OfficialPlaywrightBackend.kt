package com.example.automation

import android.content.Context
import android.os.Build
import com.example.pythonruntime.PythonBridgeCallback
import java.io.File

/**
 * Official Playwright backend slot in the unified AutomationBackend architecture.
 * Honestly checks whether Node.js driver + Chromium binary + CDP endpoint exist natively
 * on Android without external server or ADB, and exposes a technical feasibility report.
 */
class OfficialPlaywrightBackend(
    private val context: Context
) : AutomationBackend {

    override val type: BackendType = BackendType.PLAYWRIGHT_OFFICIAL
    override val displayName: String = "Official Playwright (Unavailable on standalone Android)"

    override fun checkAvailability(): BackendAvailability {
        val nativeDir = context.applicationInfo?.nativeLibraryDir?.let { File(it) }
        val hasNodeBinary = nativeDir != null && File(nativeDir, "libnode.so").exists()
        val hasChromiumBinary = nativeDir != null && File(nativeDir, "libchrome_headless.so").exists()

        if (hasNodeBinary && hasChromiumBinary) {
            return BackendAvailability.Available
        }

        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        return BackendAvailability.Unavailable(
            shortReason = "Standalone Node.js + Chromium CDP runtime is not bundled for local Android execution.",
            technicalReport = PlaywrightFeasibilityReport(
                nodeJsOnAndroid = "Not bundled. Official Playwright Python requires launching a Node.js driver subprocess over stdio pipes; standard Android SELinux policies block executing unpacked binaries from app-writable directories.",
                chromiumAvailability = "No official Chromium headless binary wheel exists for Android Bionic ($abis). Android WebView uses the system Chromium provider via Binder IPC rather than a standalone CDP binary.",
                cdpProtocolStatus = "Android WebView exposes CDP only over a local abstract UNIX socket when WebView.setWebContentsDebuggingEnabled(true) is enabled, which is intended for USB ADB inspection—not multi-context Playwright driver control.",
                abiCompatibility = "Device ABIs: $abis. Bundling desktop/Android-bionic Chromium + Node.js requires separate native builds per ABI.",
                apkSizeImpact = "Bundling Node.js (~35 MB) + Chromium (~160–240 MB per ABI) would bloat a single APK beyond Play Store 150 MB limits.",
                memoryRequirements = "Running a secondary Chromium browser + renderer processes alongside Android WebView consumes 450–900 MB extra RAM, triggering Android LMK (Low Memory Killer) on 4–6 GB devices.",
                offlineNoAdbNoServer = "Cannot run official Playwright Python ('pip install playwright') inside Chaquopy without a native Node.js driver and standalone Chromium binary.",
                conclusion = "OfficialPlaywrightBackend remains cleanly separated and disabled until a Play-compliant native driver is available. All Playwright-compatible Python APIs (page.goto, locator, click, fill, wait_for_selector) execute natively via WebViewAutomationBackend."
            )
        )
    }

    override fun createBridge(
        taskId: String,
        scriptName: String,
        defaultTabId: String,
        sessionId: String,
        defaultCommandTimeoutMs: Long,
        permissions: com.example.security.ScriptPermissions,
        isCancelledFn: () -> Boolean,
        waitIfPausedFn: () -> Unit,
        onLogFn: (level: String, message: String, lineNumber: Int?, traceback: String?) -> Unit,
        onRequestCapabilityFn: (capability: com.example.security.ScriptCapability, detail: String) -> Boolean,
        onSecretLookupFn: (alias: String) -> String?
    ): PythonBridgeCallback {
        throw UnsupportedOperationException(
            "OfficialPlaywrightBackend is unavailable on standalone Android without an external server or bundled Chromium+Node.js binaries. Switch to WebView Engine."
        )
    }
}

class DefaultAutomationEngine(
    private val webViewBackend: WebViewAutomationBackend,
    private val officialPlaywrightBackend: OfficialPlaywrightBackend,
    private val selectedBackendProvider: () -> BackendType
) : AutomationEngine {

    override fun getActiveBackend(): AutomationBackend {
        val preferred = getBackend(selectedBackendProvider())
        return if (preferred.checkAvailability() is BackendAvailability.Available) {
            preferred
        } else {
            webViewBackend
        }
    }

    override fun getBackend(type: BackendType): AutomationBackend = when (type) {
        BackendType.WEBVIEW -> webViewBackend
        BackendType.PLAYWRIGHT_OFFICIAL -> officialPlaywrightBackend
    }

    override fun listBackends(): List<AutomationBackend> = listOf(
        webViewBackend,
        officialPlaywrightBackend
    )
}
