package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AutoBrowserApp
import com.example.auth.CustomTabsOAuthLauncher
import com.example.auth.GoogleOAuthPolicyHelper
import com.example.auth.GoogleServiceScope
import com.example.auth.GoogleSignInUiState
import com.example.automation.BackendAvailability
import com.example.automation.BackendType
import com.example.automation.PlaywrightFeasibilityReport
import com.example.browser.BrowserTab
import com.example.browser.TabManager
import com.example.editor.PythonEditorTools
import com.example.services.ScheduledTaskWorker
import com.example.sessions.BrowserSession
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
    val googleAuthState: StateFlow<GoogleSignInUiState> = container.googleAuthManager.uiState

    private val _lastOAuthCallbackNotice = MutableStateFlow<String?>(null)
    val lastOAuthCallbackNotice: StateFlow<String?> = _lastOAuthCallbackNotice.asStateFlow()

    private val _pendingScopeRequest = MutableStateFlow<List<GoogleServiceScope>>(emptyList())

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
                    is TabManager.BrowserEvent.OAuthRedirectReceived -> handleOAuthRedirectUri(evt.uri)
                    else -> _pendingBrowserEvent.value = evt
                }
            }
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

    fun dismissPendingBrowserEvent() {
        _pendingBrowserEvent.value = null
    }

    fun openOAuthInCustomTab(activityContext: Context, url: String) {
        _pendingBrowserEvent.value = null
        val res = CustomTabsOAuthLauncher.launch(activityContext, url)
        if (res.isFailure) {
            _toastMessages.tryEmit("Unable to open Custom Tab: ${res.exceptionOrNull()?.message}")
        }
    }

    fun handleOAuthRedirectUri(rawUri: String) {
        val parsed = GoogleOAuthPolicyHelper.parseOAuthCallbackUri(rawUri) ?: return
        val notice = if (parsed.isSuccess) {
            "OAuth redirect returned safely to AutoBrowser Pro${if (parsed.hasCode) " (authorization code received; exchange via backend or PKCE client)." else "."}"
        } else {
            "OAuth redirect returned error: ${parsed.error}"
        }
        _lastOAuthCallbackNotice.value = notice
        _toastMessages.tryEmit(notice)
    }

    fun dismissOAuthCallbackNotice() {
        _lastOAuthCallbackNotice.value = null
    }

    // --- Official Google Credential Manager & AuthorizationClient ---
    fun signInWithGoogle(activityContext: Context) {
        viewModelScope.launch {
            val res = container.googleAuthManager.signInWithGoogleButton(activityContext)
            res.onSuccess { session ->
                _toastMessages.tryEmit("Signed in as ${session.email}")
            }
        }
    }

    fun signInWithGoogleOneTap(activityContext: Context) {
        viewModelScope.launch {
            val res = container.googleAuthManager.signInWithOneTap(activityContext)
            res.onSuccess { session ->
                _toastMessages.tryEmit("Signed in as ${session.email}")
            }
        }
    }

    fun switchGoogleAccount(activityContext: Context) {
        viewModelScope.launch {
            val res = container.googleAuthManager.switchAccount(activityContext)
            res.onSuccess { session ->
                _toastMessages.tryEmit("Switched Google account to ${session.email}")
            }
        }
    }

    fun signOutGoogle() {
        viewModelScope.launch {
            container.googleAuthManager.signOut()
            _toastMessages.tryEmit("Signed out of app Google account (WebView browsing sessions preserved)")
        }
    }

    fun revokeGooglePermissions() {
        viewModelScope.launch {
            val res = container.googleAuthManager.revokePermissionsAndSignOut()
            if (res.isSuccess) {
                _toastMessages.tryEmit("Google permissions revoked & app session cleared")
            } else {
                _toastMessages.tryEmit("Local session cleared; remote revocation note: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun requestGoogleServiceScope(
        activityContext: Context,
        scope: GoogleServiceScope,
        resolutionLauncher: ActivityResultLauncher<IntentSenderRequest>
    ) {
        val scopes = listOf(scope)
        _pendingScopeRequest.value = scopes
        viewModelScope.launch {
            val res = container.googleAuthManager.authorizeServiceScopes(activityContext, scopes, resolutionLauncher)
            res.onSuccess { updated ->
                if (updated.grantedScopes.contains(scope.scopeUri)) {
                    container.googleAuthManager.persistUpdatedSession(updated)
                    _toastMessages.tryEmit("Authorized ${scope.title}")
                }
            }
        }
    }

    fun handleGoogleAuthorizationResult(data: Intent?) {
        val requested = _pendingScopeRequest.value
        if (requested.isEmpty()) return
        viewModelScope.launch {
            val res = container.googleAuthManager.handleAuthorizationIntentResult(data, requested)
            res.onSuccess {
                _toastMessages.tryEmit("Authorized ${requested.joinToString { s -> s.title }}")
            }
        }
    }

    fun clearGoogleAuthError() {
        container.googleAuthManager.clearError()
    }

    fun updateGoogleWebClientId(clientId: String) {
        viewModelScope.launch {
            val trimmed = clientId.trim()
            if (trimmed.isNotEmpty()) {
                val valid = GoogleOAuthPolicyHelper.validateWebClientId(trimmed)
                if (valid.isFailure) {
                    _toastMessages.tryEmit(valid.exceptionOrNull()?.message ?: "Invalid Web Client ID")
                    return@launch
                }
            }
            container.settingsDataStore.updateGoogleWebClientId(trimmed)
            _toastMessages.tryEmit(
                if (trimmed.isEmpty()) "Google Web Client ID cleared" else "Google Web Client ID saved"
            )
        }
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
