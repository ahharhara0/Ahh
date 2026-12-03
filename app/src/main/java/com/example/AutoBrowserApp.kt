package com.example

import android.app.Application
import com.example.auth.GoogleAccountStore
import com.example.auth.GoogleAuthManager
import com.example.automation.AutomationEngine
import com.example.automation.BackendType
import com.example.automation.DefaultAutomationEngine
import com.example.automation.OfficialPlaywrightBackend
import com.example.automation.WebViewAutomationBackend
import com.example.browser.TabManager
import com.example.pythonruntime.PythonRuntime
import com.example.pythonruntime.PythonRuntimeManager
import com.example.security.KeystoreManager
import com.example.services.AutomationForegroundService
import com.example.sessions.BrowserSessionManager
import com.example.storage.AppDatabase
import com.example.storage.BackendPreference
import com.example.storage.BrowserRepository
import com.example.storage.LogRepository
import com.example.storage.RoomBrowserRepository
import com.example.storage.RoomLogRepository
import com.example.storage.RoomScriptRepository
import com.example.storage.RoomTaskRepository
import com.example.storage.ScriptRepository
import com.example.storage.SecretRepository
import com.example.storage.SettingsDataStore
import com.example.storage.TaskRepository
import com.example.taskmanager.TaskExecutor
import com.example.taskmanager.TaskManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class AppContainer(context: Application) {
    val database: AppDatabase = AppDatabase.getInstance(context)
    val settingsDataStore: SettingsDataStore = SettingsDataStore(context)
    val keystoreManager: KeystoreManager = KeystoreManager()

    val scriptRepository: ScriptRepository = RoomScriptRepository(database.scriptDao())
    val logRepository: LogRepository = RoomLogRepository(database.taskLogDao())
    val taskRepository: TaskRepository = RoomTaskRepository(database.taskDao())
    val browserRepository: BrowserRepository = RoomBrowserRepository(
        database.bookmarkDao(),
        database.historyDao()
    )
    val secretRepository: SecretRepository = SecretRepository(
        database.secretDao(),
        keystoreManager
    )

    val googleAccountStore: GoogleAccountStore = GoogleAccountStore(
        keystoreManager = keystoreManager,
        settingsDataStore = settingsDataStore
    )

    val googleAuthManager: GoogleAuthManager = GoogleAuthManager(
        appContext = context,
        accountStore = googleAccountStore,
        settingsDataStore = settingsDataStore
    )

    val tabManager: TabManager = TabManager(
        context = context,
        browserRepository = browserRepository,
        logRepository = logRepository,
        settingsDataStore = settingsDataStore
    )

    val sessionManager: BrowserSessionManager = BrowserSessionManager(
        context = context,
        tabManager = tabManager
    )

    val pythonRuntime: PythonRuntime = PythonRuntimeManager(context)

    val webViewBackend = WebViewAutomationBackend(tabManager)
    val officialPlaywrightBackend = OfficialPlaywrightBackend(context)

    @Volatile
    var selectedBackend: BackendType = BackendType.WEBVIEW

    val automationEngine: AutomationEngine = DefaultAutomationEngine(
        webViewBackend = webViewBackend,
        officialPlaywrightBackend = officialPlaywrightBackend,
        selectedBackendProvider = { selectedBackend }
    )

    val taskManager: TaskManager = TaskExecutor(
        taskRepository = taskRepository,
        logRepository = logRepository,
        pythonRuntime = pythonRuntime,
        automationEngine = automationEngine,
        tabManager = tabManager,
        sessionManager = sessionManager,
        secretRepository = secretRepository,
        settingsDataStore = settingsDataStore,
        onActiveRunningChanged = { running, queued ->
            AutomationForegroundService.syncServiceState(context, running, queued)
        }
    )

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        tabManager.onTabClosedByUser = { closedTabId ->
            taskManager.cancelTasksForTab(closedTabId)
        }
        appScope.launch {
            scriptRepository.seedDefaultsIfEmpty()
            taskManager.recoverOnStartup()
            googleAuthManager.restoreSavedSession()
            val settings = settingsDataStore.settingsFlow.first()
            selectedBackend = when (settings.backend) {
                BackendPreference.WEBVIEW -> BackendType.WEBVIEW
                BackendPreference.PLAYWRIGHT_OFFICIAL -> BackendType.PLAYWRIGHT_OFFICIAL
            }
            settingsDataStore.settingsFlow.collect { updated ->
                tabManager.httpsOnlyEnabled = updated.httpsOnly
                tabManager.confirmSensitiveActions = updated.confirmSensitiveActions
                selectedBackend = when (updated.backend) {
                    BackendPreference.WEBVIEW -> BackendType.WEBVIEW
                    BackendPreference.PLAYWRIGHT_OFFICIAL -> BackendType.PLAYWRIGHT_OFFICIAL
                }
            }
        }
        // Pre-warm Chaquopy Python interpreter off main thread
        appScope.launch {
            runCatching { pythonRuntime.ensureStarted() }
        }
    }
}

class AutoBrowserApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
