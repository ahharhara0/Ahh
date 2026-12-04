package com.example.browser

import android.content.Context
import android.net.Uri
import android.os.Message
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import com.example.security.UrlSecurityPolicy
import com.example.sessions.InAppProfileManager
import com.example.storage.BrowserRepository
import com.example.storage.LogRepository
import com.example.storage.SettingsDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages browser tabs, WebView controller pool (capped at MAX_OPEN_TABS), exclusive task locking,
 * multi-profile privacy isolation, renderer crash recovery, and tab restoration.
 */
class TabManager(
    private val context: Context,
    private val browserRepository: BrowserRepository,
    private val logRepository: LogRepository,
    private val settingsDataStore: SettingsDataStore,
    private val inAppProfileManager: InAppProfileManager
) : BrowserEngine {

    sealed class BrowserEvent {
        data class HttpConfirmationRequired(val tabId: String, val url: String, val reason: String) : BrowserEvent()
        data class DownloadConfirmationRequired(val url: String, val mimeType: String?, val userAgent: String?) : BrowserEvent()
        data class GoogleWebViewRestrictionNotice(val url: String) : BrowserEvent()
        data class JsDialogRequested(
            val tabId: String,
            val type: WebViewTabController.JsDialogType,
            val url: String,
            val message: String,
            val defaultValue: String?,
            val jsResult: JsResult?,
            val jsPromptResult: JsPromptResult?
        ) : BrowserEvent()
        data class FileChooserRequested(
            val callback: ValueCallback<Array<Uri>>,
            val allowMultiple: Boolean
        ) : BrowserEvent()
        data class FindMatchesUpdated(val activeOrdinal: Int, val totalMatches: Int) : BrowserEvent()
        data class Message(val text: String) : BrowserEvent()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val json = Json { ignoreUnknownKeys = true }

    private val _tabs = MutableStateFlow<List<BrowserTab>>(emptyList())
    override val tabs: StateFlow<List<BrowserTab>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow<String?>(null)
    override val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    override val isMultiProfileSupported: Boolean
        get() = WebViewTabController.isMultiProfileSupported()

    private val _events = MutableSharedFlow<BrowserEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<BrowserEvent> = _events.asSharedFlow()

    private val controllers = ConcurrentHashMap<String, WebViewTabController>()
    private val tabLocks = ConcurrentHashMap<String, Mutex>()

    @Volatile
    var onTabClosedByUser: ((String) -> Unit)? = null

    @Volatile
    var httpsOnlyEnabled: Boolean = true
    @Volatile
    var confirmSensitiveActions: Boolean = true

    init {
        scope.launch {
            val settings = settingsDataStore.settingsFlow.first()
            httpsOnlyEnabled = settings.httpsOnly
            confirmSensitiveActions = settings.confirmSensitiveActions
            val restored = if (settings.restoreTabsOnLaunch) {
                runCatching {
                    json.decodeFromString<List<SavedTabSnapshot>>(settings.savedTabsJson)
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            if (restored.isNotEmpty()) {
                restored.take(MAX_OPEN_TABS).forEach { snap ->
                    createTab(
                        initialUrl = snap.url,
                        isPrivate = snap.isPrivateSession,
                        switchToTab = _activeTabId.value == null
                    )
                }
            } else {
                createTab(initialUrl = "https://example.com", switchToTab = true)
            }
        }
    }

    fun getController(tabId: String): WebViewTabController? = controllers[tabId]

    fun isTabLocked(tabId: String): Boolean =
        _tabs.value.firstOrNull { it.id == tabId }?.lockedByTaskId != null

    suspend fun <T> withTabLock(tabId: String, taskId: String, block: suspend (WebViewTabController) -> T): T {
        val lock = tabLocks.getOrPut(tabId) { Mutex() }
        return lock.withLock {
            markTabLocked(tabId, taskId)
            try {
                val controller = controllers[tabId]
                    ?: throw IllegalStateException("Tab $tabId was closed before or during execution")
                block(controller)
            } finally {
                markTabLocked(tabId, null)
            }
        }
    }

    private fun markTabLocked(tabId: String, taskId: String?) {
        _tabs.update { list ->
            list.map { if (it.id == tabId) it.copy(lockedByTaskId = taskId) else it }
        }
    }

    override fun createTab(
        initialUrl: String,
        isPrivate: Boolean,
        sessionId: String,
        profileName: String,
        isTaskOwned: Boolean,
        switchToTab: Boolean
    ): BrowserTab {
        if (_tabs.value.size >= MAX_OPEN_TABS) {
            // Recycle idle blank/error tabs first, then oldest idle task-owned tab, else any unlocked non-active tab
            val evictable = _tabs.value.firstOrNull {
                it.isTaskOwned && it.lockedByTaskId == null && it.id != _activeTabId.value &&
                    (it.url == "about:blank" || it.lastError != null)
            } ?: _tabs.value.firstOrNull {
                it.isTaskOwned && it.lockedByTaskId == null && it.id != _activeTabId.value
            } ?: _tabs.value.firstOrNull {
                it.lockedByTaskId == null && it.id != _activeTabId.value
            }

            if (evictable != null) {
                closeTabInternal(evictable.id, notifyTaskCancel = false)
            } else {
                throw IllegalStateException("Maximum open WebView tabs limit ($MAX_OPEN_TABS) reached.")
            }
        }

        val id = "tab_${UUID.randomUUID().toString().take(8)}"
        val activeInAppProfileName = inAppProfileManager.activeProfile.value.webViewProfileName
        val resolvedProfile = when {
            profileName != Profile.DEFAULT_PROFILE_NAME -> profileName
            isPrivate -> "priv_$id"
            else -> activeInAppProfileName
        }
        val profileIsolated = isMultiProfileSupported && resolvedProfile != Profile.DEFAULT_PROFILE_NAME

        val tab = BrowserTab(
            id = id,
            title = if (isPrivate) "Private Tab" else "New Tab",
            url = initialUrl,
            isPrivateSession = isPrivate,
            sessionId = sessionId,
            profileName = resolvedProfile,
            isProfileIsolated = profileIsolated,
            isTaskOwned = isTaskOwned
        )
        val controller = WebViewTabController(
            context = context,
            tabId = id,
            isPrivate = isPrivate,
            profileName = resolvedProfile,
            onStateChanged = { event -> handleWebViewEvent(id, event) },
            onOpenPopupUrl = { popupUrl ->
                createTab(initialUrl = popupUrl, isPrivate = isPrivate, sessionId = sessionId, profileName = resolvedProfile, switchToTab = true)
            },
            onOpenWindowTransport = { transport, resultMsg ->
                createPopupWindowTab(
                    isPrivate = isPrivate,
                    sessionId = sessionId,
                    profileName = resolvedProfile,
                    transport = transport,
                    resultMsg = resultMsg
                )
            },
            onCloseWindowRequested = {
                closeTabInternal(id, notifyTaskCancel = false)
            },
            onDownloadRequested = { url, mime, ua ->
                if (confirmSensitiveActions) {
                    _events.tryEmit(BrowserEvent.DownloadConfirmationRequired(url, mime, ua))
                } else {
                    performDownload(url, mime, ua)
                }
            }
        )
        controllers[id] = controller
        tabLocks[id] = Mutex()
        _tabs.update { it + tab }
        if (switchToTab || _activeTabId.value == null) {
            _activeTabId.value = id
        }
        if (initialUrl.isNotBlank() && initialUrl != "about:blank") {
            navigate(id, initialUrl)
        }
        persistTabsSnapshot()
        return tab
    }

    private fun createPopupWindowTab(
        isPrivate: Boolean,
        sessionId: String,
        profileName: String,
        transport: WebView.WebViewTransport,
        resultMsg: Message
    ) {
        runCatching {
            val popupTab = createTab(
                initialUrl = "about:blank",
                isPrivate = isPrivate,
                sessionId = sessionId,
                profileName = profileName,
                switchToTab = true
            )
            val popupController = controllers[popupTab.id]
            val popupWebView = popupController?.getOrCreateWebView()
            if (popupWebView != null) {
                transport.webView = popupWebView
                resultMsg.sendToTarget()
            }
        }
    }

    override fun closeTab(tabId: String) {
        closeTabInternal(tabId, notifyTaskCancel = true)
    }

    private fun closeTabInternal(tabId: String, notifyTaskCancel: Boolean) {
        if (notifyTaskCancel) {
            onTabClosedByUser?.invoke(tabId)
        }
        val controller = controllers.remove(tabId)
        scope.launch(Dispatchers.Main) {
            controller?.destroy()
        }
        tabLocks.remove(tabId)
        val remaining = _tabs.value.filterNot { it.id == tabId }
        if (remaining.isEmpty()) {
            _tabs.value = emptyList()
            _activeTabId.value = null
            createTab("https://example.com", switchToTab = true)
        } else {
            _tabs.value = remaining
            if (_activeTabId.value == tabId) {
                _activeTabId.value = remaining.last().id
            }
        }
        persistTabsSnapshot()
    }

    override fun switchTab(tabId: String) {
        if (_tabs.value.any { it.id == tabId }) {
            _activeTabId.value = tabId
        }
    }

    override fun navigate(tabId: String, rawUrlOrQuery: String, bypassHttpWarning: Boolean) {
        val effectiveHttpsOnly = if (bypassHttpWarning) false else httpsOnlyEnabled
        when (val decision = UrlSecurityPolicy.evaluateNavigation(rawUrlOrQuery, effectiveHttpsOnly)) {
            is UrlSecurityPolicy.UrlDecision.Allowed -> {
                _tabs.update { list ->
                    list.map {
                        if (it.id == tabId) {
                            it.copy(url = decision.normalizedUrl, lastError = null, isSslError = false, rendererTerminated = false)
                        } else it
                    }
                }
                scope.launch {
                    controllers[tabId]?.loadUrlNow(decision.normalizedUrl)
                    persistTabsSnapshot()
                }
            }
            is UrlSecurityPolicy.UrlDecision.RequiresConfirmation -> {
                _events.tryEmit(
                    BrowserEvent.HttpConfirmationRequired(tabId, decision.normalizedUrl, decision.reason)
                )
            }
            is UrlSecurityPolicy.UrlDecision.Blocked -> {
                _tabs.update { list ->
                    list.map { if (it.id == tabId) it.copy(lastError = decision.reason) else it }
                }
                _events.tryEmit(BrowserEvent.Message(decision.reason))
            }
        }
    }

    override fun reload(tabId: String) {
        scope.launch {
            _tabs.update { list ->
                list.map { if (it.id == tabId) it.copy(rendererTerminated = false, lastError = null) else it }
            }
            controllers[tabId]?.reload()
        }
    }

    override fun stopLoading(tabId: String) {
        scope.launch {
            controllers[tabId]?.stopLoading()
            _tabs.update { list -> list.map { if (it.id == tabId) it.copy(isLoading = false) else it } }
        }
    }

    override fun goBack(tabId: String): Boolean {
        scope.launch { controllers[tabId]?.goBack() }
        return _tabs.value.firstOrNull { it.id == tabId }?.canGoBack == true
    }

    override fun goForward(tabId: String): Boolean {
        scope.launch { controllers[tabId]?.goForward() }
        return _tabs.value.firstOrNull { it.id == tabId }?.canGoForward == true
    }

    override fun clearBrowsingData(clearCookies: Boolean, clearCache: Boolean) {
        scope.launch(Dispatchers.Main) {
            if (clearCookies) {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                if (isMultiProfileSupported) {
                    runCatching {
                        val store = ProfileStore.getInstance()
                        store.getAllProfileNames().forEach { name ->
                            store.getProfile(name)?.cookieManager?.removeAllCookies(null)
                        }
                    }
                }
            }
            if (clearCache) {
                WebStorage.getInstance().deleteAllData()
                controllers.values.forEach { it.getOrCreateWebView().clearCache(true) }
            }
            browserRepository.clearHistory()
            _events.tryEmit(BrowserEvent.Message("Browsing data cleared."))
        }
    }

    fun flushAllCookies() {
        controllers.values.forEach { it.flushCookies() }
        inAppProfileManager.flushCookies()
        persistTabsSnapshot()
    }

    fun findInActiveTab(query: String) {
        val tabId = _activeTabId.value ?: return
        controllers[tabId]?.findInPage(query)
    }

    fun findNextInActiveTab(forward: Boolean) {
        val tabId = _activeTabId.value ?: return
        controllers[tabId]?.findNextInPage(forward)
    }

    fun clearFindInActiveTab() {
        val tabId = _activeTabId.value ?: return
        controllers[tabId]?.clearFindInPage()
    }

    fun performDownload(url: String, mimeType: String?, userAgent: String?) {
        val result = WebViewTabController.enqueueSystemDownload(context, url, mimeType, userAgent)
        if (result.isSuccess) {
            _events.tryEmit(BrowserEvent.Message("Download started via Android DownloadManager."))
        } else {
            _events.tryEmit(
                BrowserEvent.Message("Download failed: ${result.exceptionOrNull()?.message}")
            )
        }
    }

    private fun handleWebViewEvent(tabId: String, event: WebViewTabController.TabWebViewEvent) {
        when (event) {
            is WebViewTabController.TabWebViewEvent.PageStarted -> {
                _tabs.update { list ->
                    list.map {
                        if (it.id == tabId) {
                            it.copy(
                                url = event.url,
                                isLoading = true,
                                progress = 10,
                                lastError = null,
                                isSslError = false,
                                rendererTerminated = false
                            )
                        } else it
                    }
                }
            }
            is WebViewTabController.TabWebViewEvent.ProgressChanged -> {
                _tabs.update { list ->
                    list.map {
                        if (it.id == tabId) {
                            it.copy(
                                progress = event.progress,
                                isLoading = event.progress < 100,
                                title = event.title?.takeIf { t -> t.isNotBlank() } ?: it.title
                            )
                        } else it
                    }
                }
            }
            is WebViewTabController.TabWebViewEvent.PageFinished -> {
                val tab = _tabs.value.firstOrNull { it.id == tabId }
                _tabs.update { list ->
                    list.map {
                        if (it.id == tabId) {
                            it.copy(
                                url = event.url,
                                title = event.title.ifBlank { event.url },
                                isLoading = false,
                                progress = 100,
                                canGoBack = event.canBack,
                                canGoForward = event.canFwd
                            )
                        } else it
                    }
                }
                if (tab != null && !tab.isPrivateSession && !tab.isTaskOwned && event.url != "about:blank") {
                    scope.launch(Dispatchers.IO) {
                        browserRepository.recordHistory(event.title, event.url)
                    }
                }
                persistTabsSnapshot()
            }
            is WebViewTabController.TabWebViewEvent.UrlChanged -> {
                _tabs.update { list ->
                    list.map {
                        if (it.id == tabId) {
                            it.copy(
                                url = event.url,
                                canGoBack = event.canBack,
                                canGoForward = event.canFwd
                            )
                        } else it
                    }
                }
            }
            is WebViewTabController.TabWebViewEvent.NetworkError -> {
                _tabs.update { list ->
                    list.map {
                        if (it.id == tabId) {
                            it.copy(isLoading = false, lastError = event.description)
                        } else it
                    }
                }
                scope.launch(Dispatchers.IO) {
                    logRepository.appendLog(
                        taskId = "browser",
                        scriptName = "WebView",
                        level = "WARN",
                        message = "Network error (${event.url}): ${event.description}"
                    )
                }
            }
            is WebViewTabController.TabWebViewEvent.SslSecurityError -> {
                _tabs.update { list ->
                    list.map {
                        if (it.id == tabId) {
                            it.copy(
                                isLoading = false,
                                isSslError = true,
                                lastError = "TLS certificate error (${event.errorCode}). Connection blocked."
                            )
                        } else it
                    }
                }
                scope.launch(Dispatchers.IO) {
                    logRepository.appendLog(
                        taskId = "browser",
                        scriptName = "Security",
                        level = "ERROR",
                        message = "Blocked untrusted TLS certificate for ${event.url} (code ${event.errorCode})"
                    )
                }
            }
            is WebViewTabController.TabWebViewEvent.ConsoleJsError -> {
                val activeTaskId = _tabs.value.firstOrNull { it.id == tabId }?.lockedByTaskId ?: "browser"
                scope.launch(Dispatchers.IO) {
                    logRepository.appendLog(
                        taskId = activeTaskId,
                        scriptName = "WebView JS",
                        level = "JS_ERROR",
                        message = event.message,
                        lineNumber = event.line
                    )
                }
            }
            is WebViewTabController.TabWebViewEvent.RendererGone -> {
                _tabs.update { list ->
                    list.map {
                        if (it.id == tabId) {
                            it.copy(
                                isLoading = false,
                                rendererTerminated = true,
                                lastError = "WebView renderer terminated (didCrash=${event.didCrash}). Tap Retry to recover."
                            )
                        } else it
                    }
                }
                scope.launch(Dispatchers.IO) {
                    logRepository.appendLog(
                        taskId = "browser",
                        scriptName = "WebView",
                        level = "ERROR",
                        message = "WebView renderer terminated on tab $tabId (didCrash=${event.didCrash}). Handled safely."
                    )
                }
            }
            is WebViewTabController.TabWebViewEvent.GoogleWebViewRestrictionDetected -> {
                _events.tryEmit(BrowserEvent.GoogleWebViewRestrictionNotice(event.url))
            }
            is WebViewTabController.TabWebViewEvent.JsDialogRequested -> {
                _events.tryEmit(
                    BrowserEvent.JsDialogRequested(
                        tabId = tabId,
                        type = event.type,
                        url = event.url,
                        message = event.message,
                        defaultValue = event.defaultValue,
                        jsResult = event.jsResult,
                        jsPromptResult = event.jsPromptResult
                    )
                )
            }
            is WebViewTabController.TabWebViewEvent.FileChooserRequested -> {
                _events.tryEmit(BrowserEvent.FileChooserRequested(event.callback, event.allowMultiple))
            }
            is WebViewTabController.TabWebViewEvent.FindMatchCount -> {
                _events.tryEmit(BrowserEvent.FindMatchesUpdated(event.activeOrdinal, event.totalMatches))
            }
        }
    }

    private fun persistTabsSnapshot() {
        val snapshots = _tabs.value
            .filter { !it.isPrivateSession && !it.isTaskOwned }
            .map { SavedTabSnapshot(it.id, it.url, it.title, it.isPrivateSession) }
        scope.launch(Dispatchers.IO) {
            settingsDataStore.saveTabsSnapshot(json.encodeToString(snapshots))
        }
    }

    companion object {
        const val MAX_OPEN_TABS = 24
    }
}
