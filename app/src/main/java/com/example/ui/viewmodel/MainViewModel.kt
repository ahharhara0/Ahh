package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AutoBrowserApp
import com.example.automation.BackendAvailability
import com.example.automation.BackendType
import com.example.automation.JsDomScripts
import com.example.automation.PlaywrightFeasibilityReport
import com.example.browser.BrowserTab
import com.example.browser.TabManager
import com.example.editor.PythonEditorTools
import com.example.services.ScheduledTaskWorker
import com.example.sessions.BrowserSession
import com.example.sessions.DomainSessionStatus
import com.example.sessions.InAppBrowserProfile
import com.example.sessions.ResourceSnapshot
import com.example.storage.AppSettings
import com.example.storage.BackendPreference
import com.example.storage.BookmarkEntity
import com.example.storage.ConfigExportBundle
import com.example.storage.ExportableSettings
import com.example.storage.HistoryEntity
import com.example.storage.LanguagePreference
import com.example.storage.ScriptEntity
import com.example.storage.TaskLogEntity
import com.example.storage.ThemePreference
import com.example.taskmanager.AutomationTask
import com.example.taskmanager.TaskPriority
import com.example.taskmanager.TaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

enum class WorkspaceLayoutMode {
    SPLIT,
    BROWSER_FULLSCREEN,
    EDITOR_FULLSCREEN,
    PANEL_HIDDEN
}

enum class AutomationPanelTab {
    EDITOR,
    CONSOLE,
    TASKS
}

data class EditorUiState(
    val scriptId: String = "starter_extract_headings",
    val scriptName: String = "extract_example.py",
    val folder: String = "Starter",
    val code: String = "",
    val isDirty: Boolean = false,
    val undoStack: List<String> = emptyList(),
    val redoStack: List<String> = emptyList(),
    val searchQuery: String = "",
    val replaceQuery: String = "",
    val searchVisible: Boolean = false,
    val matchIndices: List<Int> = emptyList(),
    val currentMatchIndex: Int = 0
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AutoBrowserApp
    private val container = app.container
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    val settings: StateFlow<AppSettings> = container.settingsDataStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val tabs: StateFlow<List<BrowserTab>> = container.tabManager.tabs
    val activeTabId: StateFlow<String?> = container.tabManager.activeTabId
    val scripts: StateFlow<List<ScriptEntity>> = container.scriptRepository.scripts
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val tasks: StateFlow<List<AutomationTask>> = container.taskManager.tasks
    val runningCount: StateFlow<Int> = container.taskManager.runningCount
    val queuedCount: StateFlow<Int> = container.taskManager.queuedCount
    val effectiveConcurrency: StateFlow<Int> = container.taskManager.effectiveConcurrency
    val lastScriptError = container.taskManager.lastScriptError
    val pendingCapabilityRequest = container.taskManager.pendingCapabilityRequest
    val logs: StateFlow<List<TaskLogEntity>> = container.logRepository.recentLogs
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val bookmarks: StateFlow<List<BookmarkEntity>> = container.browserRepository.bookmarks
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val history: StateFlow<List<HistoryEntity>> = container.browserRepository.history
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val secretAliases: StateFlow<List<String>> = container.secretRepository.secretAliases
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val resourceSnapshot: StateFlow<ResourceSnapshot> = container.sessionManager.resourceSnapshot
    val activeSessions: StateFlow<List<BrowserSession>> = container.sessionManager.sessions
    val pythonInitialized: StateFlow<Boolean> = container.pythonRuntime.isInitialized
    val inAppProfiles: StateFlow<List<InAppBrowserProfile>> = container.inAppProfileManager.profiles
    val activeInAppProfile: StateFlow<InAppBrowserProfile> = container.inAppProfileManager.activeProfile

    private val _domainSessions = MutableStateFlow<List<DomainSessionStatus>>(emptyList())
    val domainSessions: StateFlow<List<DomainSessionStatus>> = _domainSessions.asStateFlow()

    private val _layoutMode = MutableStateFlow(WorkspaceLayoutMode.SPLIT)
    val layoutMode: StateFlow<WorkspaceLayoutMode> = _layoutMode.asStateFlow()

    private val _splitRatio = MutableStateFlow(0.48f)
    val splitRatio: StateFlow<Float> = _splitRatio.asStateFlow()

    private val _activePanelTab = MutableStateFlow(AutomationPanelTab.EDITOR)
    val activePanelTab: StateFlow<AutomationPanelTab> = _activePanelTab.asStateFlow()

    private val _editorState = MutableStateFlow(EditorUiState())
    val editorState: StateFlow<EditorUiState> = _editorState.asStateFlow()

    private val _isolateTaskSession = MutableStateFlow(false)
    val isolateTaskSession: StateFlow<Boolean> = _isolateTaskSession.asStateFlow()

    private val _selectedTaskIdFilter = MutableStateFlow<String?>(null)
    val selectedTaskIdFilter: StateFlow<String?> = _selectedTaskIdFilter.asStateFlow()

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _pendingBrowserEvent = MutableStateFlow<TabManager.BrowserEvent?>(null)
    val pendingBrowserEvent: StateFlow<TabManager.BrowserEvent?> = _pendingBrowserEvent.asStateFlow()

    private val _findInPageVisible = MutableStateFlow(false)
    val findInPageVisible: StateFlow<Boolean> = _findInPageVisible.asStateFlow()

    private val _findInPageQuery = MutableStateFlow("")
    val findInPageQuery: StateFlow<String> = _findInPageQuery.asStateFlow()

    private val _findMatchesInfo = MutableStateFlow(0 to 0)
    val findMatchesInfo: StateFlow<Pair<Int, Int>> = _findMatchesInfo.asStateFlow()

    private val _toastMessages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toastMessages: SharedFlow<String> = _toastMessages.asSharedFlow()

    private var autoSaveJob: Job? = null

    init {
        observeConnectivity()
        observeBrowserEvents()
        loadInitialScript()
        startTelemetryTicker()
    }

    private fun startTelemetryTicker() {
        viewModelScope.launch {
            while (true) {
                container.sessionManager.refreshTelemetry()
                delay(3000)
            }
        }
    }

    private fun observeConnectivity() {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        fun updateStatus() {
            val activeNet = cm.activeNetwork
            val caps = cm.getNetworkCapabilities(activeNet)
            _isOnline.value = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
        updateStatus()
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { _isOnline.value = true }
                override fun onLost(network: Network) { updateStatus() }
            })
        }
    }

    private fun observeBrowserEvents() {
        viewModelScope.launch {
            container.tabManager.events.collect { evt ->
                when (evt) {
                    is TabManager.BrowserEvent.Message -> _toastMessages.tryEmit(evt.text)
                    is TabManager.BrowserEvent.FindMatchesUpdated -> {
                        _findMatchesInfo.value = evt.activeOrdinal to evt.totalMatches
                    }
                    else -> {
                        releaseUnresolvedPendingEvent(_pendingBrowserEvent.value)
                        _pendingBrowserEvent.value = evt
                    }
                }
            }
        }
    }

    private fun releaseUnresolvedPendingEvent(previous: TabManager.BrowserEvent?) {
        when (previous) {
            is TabManager.BrowserEvent.JsDialogRequested -> {
                runCatching { previous.jsPromptResult?.cancel() ?: previous.jsResult?.cancel() }
            }
            is TabManager.BrowserEvent.FileChooserRequested -> {
                runCatching { previous.callback.onReceiveValue(null) }
            }
            else -> Unit
        }
    }

    private fun loadInitialScript() {
        viewModelScope.launch {
            container.scriptRepository.seedDefaultsIfEmpty()
            val list = container.scriptRepository.scripts.first()
            val first = list.firstOrNull()
            if (first != null && _editorState.value.code.isEmpty()) {
                _editorState.value = EditorUiState(
                    scriptId = first.id,
                    scriptName = first.name,
                    folder = first.folder,
                    code = first.code,
                    isDirty = false
                )
            }
        }
    }

    fun getTabController(tabId: String) = container.tabManager.getController(tabId)

    // --- Browser Actions ---
    fun navigate(urlOrQuery: String) {
        val tabId = activeTabId.value ?: return
        container.tabManager.navigate(tabId, urlOrQuery)
    }

    fun confirmHttpNavigation(tabId: String, url: String) {
        _pendingBrowserEvent.value = null
        container.tabManager.navigate(tabId, url, bypassHttpWarning = true)
    }

    fun confirmDownload(url: String, mimeType: String?, userAgent: String?) {
        _pendingBrowserEvent.value = null
        container.tabManager.performDownload(url, mimeType, userAgent)
    }

    fun respondJsDialog(confirmed: Boolean, promptInput: String? = null) {
        val evt = _pendingBrowserEvent.value as? TabManager.BrowserEvent.JsDialogRequested
        _pendingBrowserEvent.value = null
        if (evt != null) {
            runCatching {
                when {
                    evt.jsPromptResult != null -> {
                        if (confirmed) evt.jsPromptResult.confirm(promptInput.orEmpty())
                        else evt.jsPromptResult.cancel()
                    }
                    confirmed -> evt.jsResult?.confirm()
                    else -> evt.jsResult?.cancel()
                }
            }
        }
    }

    fun handleFileChooserResult(uris: List<Uri>) {
        val evt = _pendingBrowserEvent.value as? TabManager.BrowserEvent.FileChooserRequested
        _pendingBrowserEvent.value = null
        if (evt != null) {
            runCatching {
                evt.callback.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
            }
        }
    }

    fun dismissPendingBrowserEvent() {
        releaseUnresolvedPendingEvent(_pendingBrowserEvent.value)
        _pendingBrowserEvent.value = null
    }

    fun openFindInPage() {
        _findInPageVisible.value = true
    }

    fun closeFindInPage() {
        _findInPageVisible.value = false
        _findInPageQuery.value = ""
        _findMatchesInfo.value = 0 to 0
        container.tabManager.clearFindInActiveTab()
    }

    fun updateFindInPageQuery(query: String) {
        _findInPageQuery.value = query
        container.tabManager.findInActiveTab(query)
    }

    fun findNextInPage(forward: Boolean) {
        container.tabManager.findNextInActiveTab(forward)
    }

    fun inspectActivePageToPythonScript() {
        val tabId = activeTabId.value ?: return
        val controller = container.tabManager.getController(tabId) ?: return
        viewModelScope.launch {
            runCatching {
                val raw = controller.evaluateJs(JsDomScripts.inspectInteractiveElements())
                val generated = PythonEditorTools.generateAutomationScriptFromInspection(raw)
                val cur = _editorState.value
                if (cur.isDirty && cur.code.isNotBlank()) {
                    saveCurrentScript(silent = true)
                }
                val activeUrl = tabs.value.firstOrNull { it.id == tabId }?.url.orEmpty()
                val host = runCatching { Uri.parse(activeUrl).host }
                    .getOrNull()
                    ?.replace(".", "_")
                    ?.take(24)
                    ?.takeIf { it.isNotBlank() }
                    ?: "page"
                _editorState.value = EditorUiState(
                    scriptId = "inspect_${UUID.randomUUID().toString().take(8)}",
                    scriptName = "automate_${host}.py",
                    folder = "Generated",
                    code = generated,
                    isDirty = true
                )
                _activePanelTab.value = AutomationPanelTab.EDITOR
                if (_layoutMode.value == WorkspaceLayoutMode.BROWSER_FULLSCREEN ||
                    _layoutMode.value == WorkspaceLayoutMode.PANEL_HIDDEN
                ) {
                    _layoutMode.value = WorkspaceLayoutMode.SPLIT
                }
                _toastMessages.tryEmit("Generated Python script from active browser page")
            }.onFailure { err ->
                _toastMessages.tryEmit("Page inspect failed: ${err.message}")
            }
        }
    }

    // --- In-App Sessions & Profiles (100% inside the app, no external Android pages) ---
    fun flushInAppCookies() {
        container.tabManager.flushAllCookies()
    }

    fun refreshDomainSessions() {
        viewModelScope.launch(Dispatchers.Main) {
            val urls = buildList {
                tabs.value.forEach { add(it.url) }
                bookmarks.value.forEach { add(it.url) }
                history.value.take(30).forEach { add(it.url) }
            }
            _domainSessions.value = container.inAppProfileManager.inspectSavedDomainSessions(urls)
        }
    }

    fun createInAppProfile(name: String) {
        viewModelScope.launch {
            val res = container.inAppProfileManager.createProfile(name)
            res.onSuccess { created ->
                _toastMessages.tryEmit("Created & activated in-app profile '${created.displayName}'")
                refreshDomainSessions()
            }.onFailure { err ->
                _toastMessages.tryEmit(err.message ?: "Unable to create profile")
            }
        }
    }

    fun selectInAppProfile(profileId: String, openNewTabWithProfile: Boolean = false) {
        viewModelScope.launch {
            val selected = container.inAppProfileManager.selectProfile(profileId)
            if (openNewTabWithProfile) {
                container.tabManager.createTab(
                    initialUrl = activeTabId.value?.let { id -> tabs.value.firstOrNull { it.id == id }?.url }
                        ?: "https://example.com",
                    profileName = selected.webViewProfileName,
                    switchToTab = true
                )
            }
            _toastMessages.tryEmit("Active in-app profile: ${selected.displayName}")
            refreshDomainSessions()
        }
    }

    fun deleteInAppProfile(profileId: String) {
        viewModelScope.launch {
            if (container.inAppProfileManager.deleteProfile(profileId)) {
                _toastMessages.tryEmit("Deleted custom in-app profile")
                refreshDomainSessions()
            }
        }
    }

    fun clearDomainCookies(originUrl: String) {
        viewModelScope.launch(Dispatchers.Main) {
            container.inAppProfileManager.clearDomainCookies(originUrl)
            _toastMessages.tryEmit("Cleared saved cookies for $originUrl")
            refreshDomainSessions()
        }
    }

    fun openUrlInAppTab(rawUrl: String) {
        container.tabManager.createTab(
            initialUrl = rawUrl,
            isPrivate = false,
            profileName = container.inAppProfileManager.activeProfile.value.webViewProfileName,
            switchToTab = true
        )
    }

    fun createNewTab(url: String = "https://example.com", isPrivate: Boolean = false) {
        container.tabManager.createTab(initialUrl = url, isPrivate = isPrivate, switchToTab = true)
    }

    fun switchTab(tabId: String) = container.tabManager.switchTab(tabId)
    fun closeTab(tabId: String) = container.tabManager.closeTab(tabId)
    fun goBack() { activeTabId.value?.let { container.tabManager.goBack(it) } }
    fun goForward() { activeTabId.value?.let { container.tabManager.goForward(it) } }
    fun reload() { activeTabId.value?.let { container.tabManager.reload(it) } }
    fun stopLoading() { activeTabId.value?.let { container.tabManager.stopLoading(it) } }

    fun toggleBookmark() {
        val tab = tabs.value.firstOrNull { it.id == activeTabId.value } ?: return
        viewModelScope.launch {
            container.browserRepository.toggleBookmark(tab.title, tab.url)
            _toastMessages.tryEmit("Bookmark updated")
        }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch { container.browserRepository.deleteBookmark(id) }
    }

    fun clearBrowsingData() {
        container.tabManager.clearBrowsingData(clearCookies = true, clearCache = true)
    }

    // --- Layout & Panel ---
    fun setLayoutMode(mode: WorkspaceLayoutMode) { _layoutMode.value = mode }
    fun togglePanelVisibility() {
        _layoutMode.value = if (_layoutMode.value == WorkspaceLayoutMode.PANEL_HIDDEN) {
            WorkspaceLayoutMode.SPLIT
        } else {
            WorkspaceLayoutMode.PANEL_HIDDEN
        }
    }
    fun updateSplitRatio(deltaFraction: Float) {
        _splitRatio.update { (it + deltaFraction).coerceIn(0.22f, 0.78f) }
    }
    fun selectPanelTab(tab: AutomationPanelTab) { _activePanelTab.value = tab }
    fun setIsolateTaskSession(isolate: Boolean) { _isolateTaskSession.value = isolate }

    // --- Editor Actions ---
    fun updateCode(newCode: String) {
        val current = _editorState.value
        if (newCode == current.code) return
        val newUndo = (current.undoStack + current.code).takeLast(40)
        val matches = if (current.searchQuery.isNotBlank()) {
            PythonEditorTools.findMatchIndices(newCode, current.searchQuery)
        } else emptyList()

        _editorState.value = current.copy(
            code = newCode,
            isDirty = true,
            undoStack = newUndo,
            redoStack = emptyList(),
            matchIndices = matches
        )

        if (settings.value.autoSaveScripts) {
            autoSaveJob?.cancel()
            autoSaveJob = viewModelScope.launch {
                delay(1200)
                saveCurrentScript(silent = true)
            }
        }
    }

    fun insertSnippet(snippet: String) {
        val cur = _editorState.value
        val sep = if (cur.code.isEmpty() || cur.code.endsWith("\n")) "" else "\n"
        updateCode(cur.code + sep + snippet)
    }

    fun undo() {
        val current = _editorState.value
        val prev = current.undoStack.lastOrNull() ?: return
        _editorState.value = current.copy(
            code = prev,
            isDirty = true,
            undoStack = current.undoStack.dropLast(1),
            redoStack = (current.redoStack + current.code).takeLast(40)
        )
    }

    fun redo() {
        val current = _editorState.value
        val next = current.redoStack.lastOrNull() ?: return
        _editorState.value = current.copy(
            code = next,
            isDirty = true,
            undoStack = (current.undoStack + current.code).takeLast(40),
            redoStack = current.redoStack.dropLast(1)
        )
    }

    fun formatCode() {
        updateCode(PythonEditorTools.formatPythonCode(_editorState.value.code))
    }

    fun toggleSearch() {
        _editorState.update { it.copy(searchVisible = !it.searchVisible) }
    }

    fun updateSearchQuery(query: String) {
        val code = _editorState.value.code
        val matches = PythonEditorTools.findMatchIndices(code, query)
        _editorState.update {
            it.copy(searchQuery = query, matchIndices = matches, currentMatchIndex = 0)
        }
    }

    fun updateReplaceQuery(query: String) {
        _editorState.update { it.copy(replaceQuery = query) }
    }

    fun replaceNext() {
        val cur = _editorState.value
        if (cur.searchQuery.isBlank()) return
        val startAt = cur.matchIndices.getOrElse(cur.currentMatchIndex) { 0 }
        val replaced = PythonEditorTools.replaceFirst(cur.code, cur.searchQuery, cur.replaceQuery, startAt)
        updateCode(replaced)
    }

    fun replaceAllMatches() {
        val cur = _editorState.value
        if (cur.searchQuery.isBlank()) return
        val replaced = PythonEditorTools.replaceAll(cur.code, cur.searchQuery, cur.replaceQuery)
        updateCode(replaced)
    }

    fun nextSearchMatch() {
        val current = _editorState.value
        if (current.matchIndices.isEmpty()) return
        _editorState.update {
            it.copy(currentMatchIndex = (current.currentMatchIndex + 1) % current.matchIndices.size)
        }
    }

    fun respondToCapability(requestId: String, granted: Boolean) {
        container.taskManager.respondToCapabilityRequest(requestId, granted)
    }

    fun clearScriptError() {
        container.taskManager.clearScriptError()
    }

    fun newScript() {
        _editorState.value = EditorUiState(
            scriptId = "script_${UUID.randomUUID().toString().take(8)}",
            scriptName = "untitled_${System.currentTimeMillis() % 1000}.py",
            folder = "Custom",
            code = "# AutoBrowser Pro Python Script\npage.goto(\"https://example.com\")\nprint(page.title())\n",
            isDirty = true
        )
    }

    fun openScript(script: ScriptEntity) {
        _editorState.value = EditorUiState(
            scriptId = script.id,
            scriptName = script.name,
            folder = script.folder,
            code = script.code,
            isDirty = false
        )
    }

    fun saveCurrentScript(silent: Boolean = false) {
        val cur = _editorState.value
        viewModelScope.launch {
            container.scriptRepository.saveScript(
                ScriptEntity(
                    id = cur.scriptId,
                    name = cur.scriptName,
                    folder = cur.folder,
                    code = cur.code,
                    isTemplate = false
                )
            )
            _editorState.update { it.copy(isDirty = false) }
            if (!silent) _toastMessages.tryEmit("Saved ${cur.scriptName}")
        }
    }

    fun saveScriptAs(newName: String, folder: String) {
        val cleanName = if (newName.endsWith(".py")) newName else "$newName.py"
        val newId = "script_${UUID.randomUUID().toString().take(8)}"
        val code = _editorState.value.code
        viewModelScope.launch {
            container.scriptRepository.saveScript(
                ScriptEntity(
                    id = newId,
                    name = cleanName,
                    folder = folder.ifBlank { "Custom" },
                    code = code,
                    isTemplate = false
                )
            )
            _editorState.update {
                it.copy(scriptId = newId, scriptName = cleanName, folder = folder.ifBlank { "Custom" }, isDirty = false)
            }
            _toastMessages.tryEmit("Saved as $cleanName")
        }
    }

    fun deleteScript(id: String) {
        viewModelScope.launch { container.scriptRepository.deleteScript(id) }
    }

    // --- SAF Import / Export ---
    fun importPythonFile(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Unable to read selected file")
            }.onSuccess { text ->
                val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                    ?: "imported_${System.currentTimeMillis() % 1000}.py"
                val finalName = if (name.endsWith(".py")) name else "$name.py"
                val newId = "script_${UUID.randomUUID().toString().take(8)}"
                container.scriptRepository.saveScript(
                    ScriptEntity(id = newId, name = finalName, folder = "Imported", code = text)
                )
                _editorState.value = EditorUiState(
                    scriptId = newId,
                    scriptName = finalName,
                    folder = "Imported",
                    code = text,
                    isDirty = false
                )
                _toastMessages.tryEmit("Imported $finalName")
            }.onFailure { err ->
                _toastMessages.tryEmit("Import failed: ${err.message}")
            }
        }
    }

    fun exportCurrentScript(uri: Uri) {
        val code = _editorState.value.code
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(code) }
            }.onSuccess {
                _toastMessages.tryEmit("Exported ${_editorState.value.scriptName}")
            }.onFailure { err ->
                _toastMessages.tryEmit("Export failed: ${err.message}")
            }
        }
    }

    fun exportLogs(uri: Uri, asJson: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val payload = if (asJson) {
                    container.logRepository.exportLogsAsJson()
                } else {
                    container.logRepository.exportLogsAsText()
                }
                app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
            }.onSuccess {
                _toastMessages.tryEmit("Logs exported successfully")
            }.onFailure { err ->
                _toastMessages.tryEmit("Export failed: ${err.message}")
            }
        }
    }

    fun exportConfigJson(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val s = settings.value
                val bundle = ConfigExportBundle(
                    settings = ExportableSettings(
                        maxConcurrency = s.maxConcurrency,
                        commandTimeoutMs = s.commandTimeoutMs,
                        httpsOnly = s.httpsOnly,
                        restoreTabsOnLaunch = s.restoreTabsOnLaunch,
                        autoSaveScripts = s.autoSaveScripts,
                        isolateCookiesPerTask = s.isolateCookiesPerTask
                    ),
                    scripts = scripts.value,
                    bookmarks = bookmarks.value
                )
                val out = json.encodeToString(bundle)
                app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(out) }
            }.onSuccess {
                _toastMessages.tryEmit("JSON configuration exported")
            }.onFailure { err ->
                _toastMessages.tryEmit("Config export failed: ${err.message}")
            }
        }
    }

    // --- Task Execution ---
    fun runCurrentScript(allowDuplicate: Boolean = false) {
        val cur = _editorState.value
        val tabId = activeTabId.value
        viewModelScope.launch {
            val res = container.taskManager.enqueueTask(
                name = cur.scriptName,
                scriptId = cur.scriptId,
                scriptName = cur.scriptName,
                scriptCode = cur.code,
                targetTabId = tabId,
                isolateSession = _isolateTaskSession.value,
                priority = TaskPriority.NORMAL,
                allowDuplicate = allowDuplicate
            )
            if (res.isSuccess) {
                _activePanelTab.value = AutomationPanelTab.CONSOLE
                if (_layoutMode.value == WorkspaceLayoutMode.BROWSER_FULLSCREEN ||
                    _layoutMode.value == WorkspaceLayoutMode.PANEL_HIDDEN
                ) {
                    _layoutMode.value = WorkspaceLayoutMode.SPLIT
                }
            } else {
                _toastMessages.tryEmit(res.exceptionOrNull()?.message ?: "Could not enqueue task")
            }
        }
    }

    fun pauseOrResumeActiveTask() {
        val active = tasks.value.firstOrNull {
            it.status == TaskStatus.RUNNING || it.status == TaskStatus.PAUSED
        } ?: return
        if (active.status == TaskStatus.RUNNING) {
            container.taskManager.pauseTask(active.id)
        } else {
            container.taskManager.resumeTask(active.id)
        }
    }

    fun stopActiveTask() {
        val active = tasks.value.firstOrNull {
            it.status == TaskStatus.RUNNING || it.status == TaskStatus.PAUSED
        }
        if (active != null) {
            container.taskManager.cancelTask(active.id)
        } else {
            container.taskManager.emergencyStopAll()
        }
    }

    fun pauseTask(taskId: String) = container.taskManager.pauseTask(taskId)
    fun resumeTask(taskId: String) = container.taskManager.resumeTask(taskId)
    fun cancelTask(taskId: String) = container.taskManager.cancelTask(taskId)
    fun emergencyStopAll() = container.taskManager.emergencyStopAll()

    fun retryTask(taskId: String) {
        viewModelScope.launch { container.taskManager.retryTask(taskId) }
    }

    fun cycleTaskPriority(task: AutomationTask) {
        val next = when (task.priority) {
            TaskPriority.LOW -> TaskPriority.NORMAL
            TaskPriority.NORMAL -> TaskPriority.HIGH
            TaskPriority.HIGH -> TaskPriority.LOW
        }
        viewModelScope.launch { container.taskManager.updatePriority(task.id, next) }
    }

    fun clearFinishedTasks() {
        viewModelScope.launch { container.taskManager.clearFinished() }
    }

    fun queueBatch20Tasks() {
        viewModelScope.launch {
            val batch = (1..20).map { idx ->
                AutomationTask(
                    id = "batch_${UUID.randomUUID().toString().take(6)}",
                    name = "Batch Job #$idx",
                    scriptId = "batch_template",
                    scriptName = "batch_$idx.py",
                    scriptCode = """
                        print("Starting batch job #$idx")
                        page.goto("https://example.com")
                        print("Job #$idx title:", page.title())
                    """.trimIndent(),
                    targetTabId = null,
                    isolateSession = true,
                    priority = if (idx <= 3) TaskPriority.HIGH else TaskPriority.NORMAL
                )
            }
            val res = container.taskManager.enqueueBatch(batch, allowDuplicates = true)
            if (res.isSuccess) {
                _toastMessages.tryEmit("Queued 20 isolated tasks (concurrency=${settings.value.maxConcurrency})")
                _activePanelTab.value = AutomationPanelTab.TASKS
            } else {
                _toastMessages.tryEmit(res.exceptionOrNull()?.message ?: "Batch queue limit reached")
            }
        }
    }

    fun scheduleCurrentScript(delayMinutes: Long) {
        saveCurrentScript(silent = true)
        ScheduledTaskWorker.scheduleScriptRun(app, _editorState.value.scriptId, delayMinutes)
        _toastMessages.tryEmit("Scheduled '${_editorState.value.scriptName}' in $delayMinutes min via WorkManager")
    }

    // --- Console ---
    fun clearLogs() {
        viewModelScope.launch { container.logRepository.clearAll() }
    }

    fun setTaskFilter(taskId: String?) {
        _selectedTaskIdFilter.value = taskId
    }

    // --- Settings & Security ---
    fun updateTheme(theme: ThemePreference) {
        viewModelScope.launch { container.settingsDataStore.updateTheme(theme) }
    }
    fun updateLanguage(lang: LanguagePreference) {
        viewModelScope.launch { container.settingsDataStore.updateLanguage(lang) }
    }
    fun updateBackend(pref: BackendPreference) {
        viewModelScope.launch { container.settingsDataStore.updateBackend(pref) }
    }
    fun updateMaxConcurrency(value: Int) {
        viewModelScope.launch { container.settingsDataStore.updateMaxConcurrency(value) }
    }
    fun updateCommandTimeout(ms: Long) {
        viewModelScope.launch { container.settingsDataStore.updateCommandTimeoutMs(ms) }
    }
    fun updateHttpsOnly(enabled: Boolean) {
        viewModelScope.launch { container.settingsDataStore.updateHttpsOnly(enabled) }
    }
    fun updateRestoreTabs(enabled: Boolean) {
        viewModelScope.launch { container.settingsDataStore.updateRestoreTabs(enabled) }
    }
    fun updateAutoSave(enabled: Boolean) {
        viewModelScope.launch { container.settingsDataStore.updateAutoSave(enabled) }
    }
    fun updateIsolateCookies(enabled: Boolean) {
        viewModelScope.launch { container.settingsDataStore.updateIsolateCookies(enabled) }
    }
    fun updateConfirmSensitive(enabled: Boolean) {
        viewModelScope.launch { container.settingsDataStore.updateConfirmSensitive(enabled) }
    }

    fun saveSecret(alias: String, value: String) {
        viewModelScope.launch {
            runCatching { container.secretRepository.saveSecret(alias, value) }
                .onSuccess { _toastMessages.tryEmit("Secret '$alias' encrypted in Android Keystore") }
                .onFailure { _toastMessages.tryEmit("Error: ${it.message}") }
        }
    }

    fun deleteSecret(alias: String) {
        viewModelScope.launch { container.secretRepository.deleteSecret(alias) }
    }

    fun getPlaywrightFeasibilityReport(): PlaywrightFeasibilityReport? {
        val avail = container.automationEngine.getBackend(BackendType.PLAYWRIGHT_OFFICIAL).checkAvailability()
        return (avail as? BackendAvailability.Unavailable)?.technicalReport
    }

    fun getActiveEngineLabel(): String =
        container.automationEngine.getActiveBackend().type.displayName
}
