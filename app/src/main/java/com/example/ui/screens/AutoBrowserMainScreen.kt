package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.browser.TabManager
import com.example.browser.WebViewTabController
import com.example.taskmanager.TaskStatus
import com.example.ui.components.AutomationPanelHeader
import com.example.ui.components.BookmarksHistorySheet
import com.example.ui.components.BrowserTopBar
import com.example.ui.components.ConsolePane
import com.example.ui.components.DocsAndExamplesSheet
import com.example.ui.components.InAppSessionsSheet
import com.example.ui.components.PlaywrightFeasibilityDialog
import com.example.ui.components.PythonEditorPane
import com.example.ui.components.SaveAsDialog
import com.example.ui.components.ScriptsExplorerSheet
import com.example.ui.components.SettingsAndVaultSheet
import com.example.ui.components.StatusBar
import com.example.ui.components.TabsManagerSheet
import com.example.ui.components.TaskManagerPane
import com.example.ui.components.WebViewViewport
import com.example.ui.viewmodel.AutomationPanelTab
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.WorkspaceLayoutMode

@Composable
fun AutoBrowserMainScreen(
    viewModel: MainViewModel
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val tabs by viewModel.tabs.collectAsStateWithLifecycle()
    val activeTabId by viewModel.activeTabId.collectAsStateWithLifecycle()
    val scripts by viewModel.scripts.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val runningCount by viewModel.runningCount.collectAsStateWithLifecycle()
    val queuedCount by viewModel.queuedCount.collectAsStateWithLifecycle()
    val effectiveConcurrency by viewModel.effectiveConcurrency.collectAsStateWithLifecycle()
    val lastScriptError by viewModel.lastScriptError.collectAsStateWithLifecycle()
    val pendingCapabilityRequest by viewModel.pendingCapabilityRequest.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val secretAliases by viewModel.secretAliases.collectAsStateWithLifecycle()
    val resourceSnapshot by viewModel.resourceSnapshot.collectAsStateWithLifecycle()
    val layoutMode by viewModel.layoutMode.collectAsStateWithLifecycle()
    val splitRatio by viewModel.splitRatio.collectAsStateWithLifecycle()
    val activePanelTab by viewModel.activePanelTab.collectAsStateWithLifecycle()
    val editorState by viewModel.editorState.collectAsStateWithLifecycle()
    val isolateSession by viewModel.isolateTaskSession.collectAsStateWithLifecycle()
    val selectedTaskFilter by viewModel.selectedTaskIdFilter.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val pendingBrowserEvent by viewModel.pendingBrowserEvent.collectAsStateWithLifecycle()
    val inAppProfiles by viewModel.inAppProfiles.collectAsStateWithLifecycle()
    val activeInAppProfile by viewModel.activeInAppProfile.collectAsStateWithLifecycle()
    val domainSessions by viewModel.domainSessions.collectAsStateWithLifecycle()
    val findInPageVisible by viewModel.findInPageVisible.collectAsStateWithLifecycle()
    val findInPageQuery by viewModel.findInPageQuery.collectAsStateWithLifecycle()
    val findMatchesInfo by viewModel.findMatchesInfo.collectAsStateWithLifecycle()

    val activeTab = tabs.firstOrNull { it.id == activeTabId }
    val isBookmarked = bookmarks.any { it.url == activeTab?.url }
    val activeTask = tasks.firstOrNull { it.status == TaskStatus.RUNNING || it.status == TaskStatus.PAUSED }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.toastMessages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Sheet & Dialog Visibility State
    var showTabsSheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showScriptsSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showDocsSheet by remember { mutableStateOf(false) }
    var docsInitialTab by remember { mutableIntStateOf(0) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var showPlaywrightReport by remember { mutableStateOf(false) }
    var showInAppSessionsSheet by remember { mutableStateOf(false) }

    // Notification Permission Launcher (Android 13+)
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.runCurrentScript()
    }

    val onRunWithPermissionCheck = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.runCurrentScript()
        }
    }

    // SAF Import/Export Launchers
    val importPyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.importPythonFile(it) } }

    val exportPyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-python")
    ) { uri -> uri?.let { viewModel.exportCurrentScript(it) } }

    val exportLogsTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri -> uri?.let { viewModel.exportLogs(it, asJson = false) } }

    val exportLogsJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let { viewModel.exportLogs(it, asJson = true) } }

    val exportConfigLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let { viewModel.exportConfigJson(it) } }

    // WebView <input type="file"> SAF Launchers (Zero Storage Permissions)
    val webFileUploadSingleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> viewModel.handleFileChooserResult(listOfNotNull(uri)) }

    val webFileUploadMultipleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> viewModel.handleFileChooserResult(uris) }

    LaunchedEffect(pendingBrowserEvent) {
        val evt = pendingBrowserEvent
        if (evt is TabManager.BrowserEvent.FileChooserRequested) {
            runCatching {
                if (evt.allowMultiple) {
                    webFileUploadMultipleLauncher.launch(arrayOf("*/*"))
                } else {
                    webFileUploadSingleLauncher.launch(arrayOf("*/*"))
                }
            }.onFailure {
                viewModel.handleFileChooserResult(emptyList())
            }
        }
    }

    // Back Navigation handling
    BackHandler(enabled = findInPageVisible || layoutMode != WorkspaceLayoutMode.SPLIT || activeTab?.canGoBack == true) {
        when {
            findInPageVisible -> viewModel.closeFindInPage()
            layoutMode == WorkspaceLayoutMode.EDITOR_FULLSCREEN ||
                layoutMode == WorkspaceLayoutMode.BROWSER_FULLSCREEN -> {
                viewModel.setLayoutMode(WorkspaceLayoutMode.SPLIT)
            }
            activeTab?.canGoBack == true -> viewModel.goBack()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        modifier = Modifier.fillMaxSize().imePadding()
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (layoutMode != WorkspaceLayoutMode.EDITOR_FULLSCREEN) {
                BrowserTopBar(
                    activeTab = activeTab,
                    tabCount = tabs.size,
                    isBookmarked = isBookmarked,
                    isPanelVisible = layoutMode != WorkspaceLayoutMode.BROWSER_FULLSCREEN &&
                        layoutMode != WorkspaceLayoutMode.PANEL_HIDDEN,
                    activeProfile = activeInAppProfile,
                    findInPageVisible = findInPageVisible,
                    findInPageQuery = findInPageQuery,
                    findMatchesInfo = findMatchesInfo,
                    onBack = viewModel::goBack,
                    onForward = viewModel::goForward,
                    onReload = viewModel::reload,
                    onStopLoading = viewModel::stopLoading,
                    onNavigate = viewModel::navigate,
                    onNewTab = { viewModel.createNewTab() },
                    onOpenTabsSheet = { showTabsSheet = true },
                    onToggleBookmark = viewModel::toggleBookmark,
                    onOpenBookmarksHistory = { showBookmarksSheet = true },
                    onOpenSettings = { showSettingsSheet = true },
                    onOpenInAppSessions = { showInAppSessionsSheet = true },
                    onOpenFindInPage = viewModel::openFindInPage,
                    onFindQueryChanged = viewModel::updateFindInPageQuery,
                    onFindNext = viewModel::findNextInPage,
                    onCloseFindInPage = viewModel::closeFindInPage,
                    onInspectPageToPython = viewModel::inspectActivePageToPythonScript,
                    onTogglePanel = viewModel::togglePanelVisibility,
                    onOpenPlaywrightReport = { showPlaywrightReport = true }
                )
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val isWide = maxWidth >= 720.dp
                val density = LocalDensity.current
                val totalPx = with(density) { (if (isWide) maxWidth else maxHeight).toPx().coerceAtLeast(1f) }

                val showBrowser = layoutMode != WorkspaceLayoutMode.EDITOR_FULLSCREEN
                val showPanel = layoutMode == WorkspaceLayoutMode.SPLIT ||
                    layoutMode == WorkspaceLayoutMode.EDITOR_FULLSCREEN

                if (isWide && showBrowser && showPanel) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .weight(splitRatio)
                                .fillMaxHeight()
                        ) {
                            WebViewViewport(
                                tabs = tabs,
                                activeTabId = activeTabId,
                                controllerProvider = viewModel::getTabController,
                                onRetry = viewModel::reload
                            )
                        }

                        // Horizontal draggable divider
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .width(10.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .pointerInput(totalPx) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        viewModel.updateSplitRatio(dragAmount.x / totalPx)
                                    }
                                }
                                .testTag("split_divider")
                        ) {
                            Surface(
                                shape = RoundedCornerShape(2.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.width(3.dp).height(36.dp)
                            ) {}
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f - splitRatio)
                                .fillMaxHeight()
                        ) {
                            AutomationWorkspacePanel(
                                viewModel = viewModel,
                                activePanelTab = activePanelTab,
                                layoutMode = layoutMode,
                                runningCount = runningCount,
                                queuedCount = queuedCount,
                                settingsMaxConcurrency = settings.maxConcurrency,
                                effectiveConcurrency = effectiveConcurrency,
                                editorState = editorState,
                                scriptError = lastScriptError,
                                isolateSession = isolateSession,
                                activeTask = activeTask,
                                tasks = tasks,
                                logs = logs,
                                selectedTaskFilter = selectedTaskFilter,
                                onRun = onRunWithPermissionCheck,
                                onOpenScripts = { showScriptsSheet = true },
                                onImportPy = { importPyLauncher.launch(arrayOf("text/*", "application/octet-stream")) },
                                onOpenSaveAs = { showSaveAsDialog = true },
                                onOpenDocs = { docsInitialTab = 0; showDocsSheet = true },
                                onOpenExamples = { docsInitialTab = 1; showDocsSheet = true },
                                onExportLogsTxt = { exportLogsTxtLauncher.launch("autobrowser_logs.txt") },
                                onExportLogsJson = { exportLogsJsonLauncher.launch("autobrowser_logs.json") }
                            )
                        }
                    }
                } else if (!showBrowser && showPanel) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // Keep active & background WebViews mounted at full viewport size behind the editor
                        WebViewViewport(
                            tabs = tabs,
                            activeTabId = activeTabId,
                            controllerProvider = viewModel::getTabController,
                            onRetry = viewModel::reload,
                            modifier = Modifier.fillMaxSize()
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            AutomationWorkspacePanel(
                                viewModel = viewModel,
                                activePanelTab = activePanelTab,
                                layoutMode = layoutMode,
                                runningCount = runningCount,
                                queuedCount = queuedCount,
                                settingsMaxConcurrency = settings.maxConcurrency,
                                effectiveConcurrency = effectiveConcurrency,
                                editorState = editorState,
                                scriptError = lastScriptError,
                                isolateSession = isolateSession,
                                activeTask = activeTask,
                                tasks = tasks,
                                logs = logs,
                                selectedTaskFilter = selectedTaskFilter,
                                onRun = onRunWithPermissionCheck,
                                onOpenScripts = { showScriptsSheet = true },
                                onImportPy = { importPyLauncher.launch(arrayOf("text/*", "application/octet-stream")) },
                                onOpenSaveAs = { showSaveAsDialog = true },
                                onOpenDocs = { docsInitialTab = 0; showDocsSheet = true },
                                onOpenExamples = { docsInitialTab = 1; showDocsSheet = true },
                                onExportLogsTxt = { exportLogsTxtLauncher.launch("autobrowser_logs.txt") },
                                onExportLogsJson = { exportLogsJsonLauncher.launch("autobrowser_logs.json") }
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (showBrowser) {
                            val browserModifier = if (showPanel) {
                                Modifier.weight(splitRatio).fillMaxWidth()
                            } else {
                                Modifier.weight(1f).fillMaxWidth()
                            }
                            Box(modifier = browserModifier) {
                                WebViewViewport(
                                    tabs = tabs,
                                    activeTabId = activeTabId,
                                    controllerProvider = viewModel::getTabController,
                                    onRetry = viewModel::reload
                                )
                            }
                        }

                        if (showBrowser && showPanel) {
                            // Vertical draggable divider
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(12.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .pointerInput(totalPx) {
                                        detectDragGestures { change, dragAmount ->
                                            change.consume()
                                            viewModel.updateSplitRatio(dragAmount.y / totalPx)
                                        }
                                    }
                                    .testTag("split_divider")
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(2.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.width(42.dp).height(4.dp)
                                ) {}
                            }
                        }

                        if (showPanel) {
                            val panelModifier = if (showBrowser) {
                                Modifier.weight(1f - splitRatio).fillMaxWidth()
                            } else {
                                Modifier.weight(1f).fillMaxWidth()
                            }
                            Box(modifier = panelModifier) {
                                AutomationWorkspacePanel(
                                    viewModel = viewModel,
                                    activePanelTab = activePanelTab,
                                    layoutMode = layoutMode,
                                    runningCount = runningCount,
                                    queuedCount = queuedCount,
                                    settingsMaxConcurrency = settings.maxConcurrency,
                                    effectiveConcurrency = effectiveConcurrency,
                                    editorState = editorState,
                                    scriptError = lastScriptError,
                                    isolateSession = isolateSession,
                                    activeTask = activeTask,
                                    tasks = tasks,
                                    logs = logs,
                                    selectedTaskFilter = selectedTaskFilter,
                                    onRun = onRunWithPermissionCheck,
                                    onOpenScripts = { showScriptsSheet = true },
                                    onImportPy = { importPyLauncher.launch(arrayOf("text/*", "application/octet-stream")) },
                                    onOpenSaveAs = { showSaveAsDialog = true },
                                    onOpenDocs = { docsInitialTab = 0; showDocsSheet = true },
                                    onOpenExamples = { docsInitialTab = 1; showDocsSheet = true },
                                    onExportLogsTxt = { exportLogsTxtLauncher.launch("autobrowser_logs.txt") },
                                    onExportLogsJson = { exportLogsJsonLauncher.launch("autobrowser_logs.json") }
                                )
                            }
                        }
                    }
                }
            }

            StatusBar(
                engineLabel = viewModel.getActiveEngineLabel(),
                activeTab = activeTab,
                runningCount = runningCount,
                queuedCount = queuedCount,
                effectiveConcurrency = effectiveConcurrency,
                resourceSnapshot = resourceSnapshot,
                isOnline = isOnline
            )
        }
    }

    // Bottom Sheets & Dialogs
    if (showTabsSheet) {
        TabsManagerSheet(
            tabs = tabs,
            activeTabId = activeTabId,
            onSelectTab = viewModel::switchTab,
            onCloseTab = viewModel::closeTab,
            onNewTab = { isPriv -> viewModel.createNewTab(isPrivate = isPriv) },
            onClearBrowsingData = viewModel::clearBrowsingData,
            onDismiss = { showTabsSheet = false }
        )
    }

    if (showBookmarksSheet) {
        BookmarksHistorySheet(
            bookmarks = bookmarks,
            history = history,
            onOpenUrl = viewModel::navigate,
            onDeleteBookmark = viewModel::deleteBookmark,
            onClearHistory = viewModel::clearBrowsingData,
            onDismiss = { showBookmarksSheet = false }
        )
    }

    if (showScriptsSheet) {
        ScriptsExplorerSheet(
            scripts = scripts,
            onSelectScript = viewModel::openScript,
            onDeleteScript = viewModel::deleteScript,
            onImportPythonFile = { importPyLauncher.launch(arrayOf("text/*", "application/octet-stream")) },
            onExportCurrentScript = { exportPyLauncher.launch(editorState.scriptName) },
            onScheduleScript = { script ->
                viewModel.openScript(script)
                viewModel.scheduleCurrentScript(delayMinutes = 1L)
                showScriptsSheet = false
            },
            onDismiss = { showScriptsSheet = false }
        )
    }

    if (showDocsSheet) {
        DocsAndExamplesSheet(
            initialTab = docsInitialTab,
            onLoadExample = { code ->
                viewModel.newScript()
                viewModel.updateCode(code)
            },
            onDismiss = { showDocsSheet = false }
        )
    }

    if (showSettingsSheet) {
        SettingsAndVaultSheet(
            settings = settings,
            resourceSnapshot = resourceSnapshot,
            secretAliases = secretAliases,
            activeInAppProfile = activeInAppProfile,
            onOpenInAppSessions = { showInAppSessionsSheet = true },
            onUpdateTheme = viewModel::updateTheme,
            onUpdateLanguage = viewModel::updateLanguage,
            onUpdateBackend = viewModel::updateBackend,
            onUpdateConcurrency = viewModel::updateMaxConcurrency,
            onUpdateTimeoutMs = viewModel::updateCommandTimeout,
            onUpdateHttpsOnly = viewModel::updateHttpsOnly,
            onUpdateRestoreTabs = viewModel::updateRestoreTabs,
            onUpdateAutoSave = viewModel::updateAutoSave,
            onUpdateIsolateCookies = viewModel::updateIsolateCookies,
            onUpdateConfirmSensitive = viewModel::updateConfirmSensitive,
            onSaveSecret = viewModel::saveSecret,
            onDeleteSecret = viewModel::deleteSecret,
            onExportConfigJson = { exportConfigLauncher.launch("autobrowser_config.json") },
            onOpenPlaywrightReport = {
                showSettingsSheet = false
                showPlaywrightReport = true
            },
            onDismiss = { showSettingsSheet = false }
        )
    }

    if (showSaveAsDialog) {
        SaveAsDialog(
            initialName = editorState.scriptName,
            initialFolder = editorState.folder,
            onConfirm = viewModel::saveScriptAs,
            onDismiss = { showSaveAsDialog = false }
        )
    }

    if (showPlaywrightReport) {
        viewModel.getPlaywrightFeasibilityReport()?.let { report ->
            PlaywrightFeasibilityDialog(
                report = report,
                onDismiss = { showPlaywrightReport = false }
            )
        }
    }

    // Security confirmation dialogs for unencrypted HTTP or downloads
    when (val evt = pendingBrowserEvent) {
        is TabManager.BrowserEvent.HttpConfirmationRequired -> {
            AlertDialog(
                onDismissRequest = viewModel::dismissPendingBrowserEvent,
                title = { Text("Unencrypted HTTP Warning") },
                text = { Text("${evt.reason}\n\nProceed to ${evt.url}?") },
                confirmButton = {
                    Button(onClick = { viewModel.confirmHttpNavigation(evt.tabId, evt.url) }) {
                        Text("Proceed")
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissPendingBrowserEvent) { Text("Cancel") }
                }
            )
        }
        is TabManager.BrowserEvent.DownloadConfirmationRequired -> {
            AlertDialog(
                onDismissRequest = viewModel::dismissPendingBrowserEvent,
                title = { Text("Confirm File Download") },
                text = { Text("Download file from:\n${evt.url}") },
                confirmButton = {
                    Button(onClick = { viewModel.confirmDownload(evt.url, evt.mimeType, evt.userAgent) }) {
                        Text("Download")
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissPendingBrowserEvent) { Text("Cancel") }
                }
            )
        }
        is TabManager.BrowserEvent.GoogleWebViewRestrictionNotice -> {
            AlertDialog(
                onDismissRequest = viewModel::dismissPendingBrowserEvent,
                title = { Text("Google Server WebView Policy") },
                text = {
                    Text(
                        "Google servers (accounts.google.com) rejected sign-in inside embedded Android WebView (Error 403 disallowed_useragent). AutoBrowser Pro keeps all browsing inside the app and does not spoof User-Agent or capture Google passwords. Normal site logins inside WebView remain saved across all app tabs."
                    )
                },
                confirmButton = {
                    Button(
                        onClick = viewModel::dismissPendingBrowserEvent,
                        modifier = Modifier.testTag("google_webview_notice_ok")
                    ) {
                        Text("OK")
                    }
                }
            )
        }
        is TabManager.BrowserEvent.JsDialogRequested -> {
            var promptValue by remember(evt) { mutableStateOf(evt.defaultValue.orEmpty()) }
            AlertDialog(
                onDismissRequest = { viewModel.respondJsDialog(confirmed = false) },
                title = {
                    Text(
                        when (evt.type) {
                            WebViewTabController.JsDialogType.ALERT -> "Page Alert"
                            WebViewTabController.JsDialogType.CONFIRM -> "Confirm Page Action"
                            WebViewTabController.JsDialogType.PROMPT -> "Page Input Required"
                        }
                    )
                },
                text = {
                    Column {
                        if (evt.url.isNotBlank()) {
                            Text(
                                text = evt.url,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        Text(evt.message)
                        if (evt.type == WebViewTabController.JsDialogType.PROMPT) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = promptValue,
                                onValueChange = { promptValue = it },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("js_dialog_prompt_input")
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { viewModel.respondJsDialog(confirmed = true, promptInput = promptValue) },
                        modifier = Modifier.testTag("js_dialog_confirm_button")
                    ) {
                        Text("OK")
                    }
                },
                dismissButton = {
                    if (evt.type != WebViewTabController.JsDialogType.ALERT) {
                        TextButton(
                            onClick = { viewModel.respondJsDialog(confirmed = false) },
                            modifier = Modifier.testTag("js_dialog_cancel_button")
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            )
        }
        else -> Unit
    }

    if (showInAppSessionsSheet) {
        InAppSessionsSheet(
            profiles = inAppProfiles,
            activeProfile = activeInAppProfile,
            isMultiProfileSupported = resourceSnapshot.isMultiProfileSupported,
            domainSessions = domainSessions,
            onRefreshSessions = viewModel::refreshDomainSessions,
            onSelectProfile = viewModel::selectInAppProfile,
            onCreateProfile = viewModel::createInAppProfile,
            onDeleteProfile = viewModel::deleteInAppProfile,
            onOpenUrlInAppTab = viewModel::openUrlInAppTab,
            onClearDomainCookies = viewModel::clearDomainCookies,
            onDismiss = { showInAppSessionsSheet = false }
        )
    }

    pendingCapabilityRequest?.let { req ->
        AlertDialog(
            onDismissRequest = { viewModel.respondToCapability(req.requestId, false) },
            title = { Text("Permission Required: ${req.capability.label}") },
            text = {
                Text("Script '${req.scriptName}' (Task ${req.taskId.takeLast(6)}) requests capability:\n\n${req.detail}")
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.respondToCapability(req.requestId, true) },
                    modifier = Modifier.testTag("capability_allow_button")
                ) {
                    Text("Allow")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.respondToCapability(req.requestId, false) },
                    modifier = Modifier.testTag("capability_deny_button")
                ) {
                    Text("Deny")
                }
            }
        )
    }
}

@Composable
private fun AutomationWorkspacePanel(
    viewModel: MainViewModel,
    activePanelTab: AutomationPanelTab,
    layoutMode: WorkspaceLayoutMode,
    runningCount: Int,
    queuedCount: Int,
    settingsMaxConcurrency: Int,
    effectiveConcurrency: Int,
    editorState: com.example.ui.viewmodel.EditorUiState,
    scriptError: com.example.taskmanager.ScriptErrorInfo?,
    isolateSession: Boolean,
    activeTask: com.example.taskmanager.AutomationTask?,
    tasks: List<com.example.taskmanager.AutomationTask>,
    logs: List<com.example.storage.TaskLogEntity>,
    selectedTaskFilter: String?,
    onRun: () -> Unit,
    onOpenScripts: () -> Unit,
    onImportPy: () -> Unit,
    onOpenSaveAs: () -> Unit,
    onOpenDocs: () -> Unit,
    onOpenExamples: () -> Unit,
    onExportLogsTxt: () -> Unit,
    onExportLogsJson: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        AutomationPanelHeader(
            activeTab = activePanelTab,
            layoutMode = layoutMode,
            runningCount = runningCount,
            queuedCount = queuedCount,
            onSelectTab = viewModel::selectPanelTab,
            onSetLayoutMode = viewModel::setLayoutMode,
            onEmergencyStop = viewModel::emergencyStopAll
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activePanelTab) {
                AutomationPanelTab.EDITOR -> PythonEditorPane(
                    editorState = editorState,
                    isolateSession = isolateSession,
                    hasActiveTask = activeTask != null,
                    isActiveTaskPaused = activeTask?.status == TaskStatus.PAUSED,
                    scriptError = scriptError,
                    onCodeChanged = viewModel::updateCode,
                    onNew = viewModel::newScript,
                    onOpenScripts = onOpenScripts,
                    onSave = { viewModel.saveCurrentScript() },
                    onOpenSaveAs = onOpenSaveAs,
                    onRun = onRun,
                    onPauseResume = viewModel::pauseOrResumeActiveTask,
                    onStop = viewModel::stopActiveTask,
                    onFormat = viewModel::formatCode,
                    onToggleSearch = viewModel::toggleSearch,
                    onSearchQueryChanged = viewModel::updateSearchQuery,
                    onReplaceQueryChanged = viewModel::updateReplaceQuery,
                    onNextSearchMatch = viewModel::nextSearchMatch,
                    onReplaceNext = viewModel::replaceNext,
                    onReplaceAll = viewModel::replaceAllMatches,
                    onDismissError = viewModel::clearScriptError,
                    onUndo = viewModel::undo,
                    onRedo = viewModel::redo,
                    onInsertSnippet = viewModel::insertSnippet,
                    onToggleIsolate = viewModel::setIsolateTaskSession,
                    onOpenDocs = onOpenDocs,
                    onOpenExamples = onOpenExamples,
                    onScheduleRun = { viewModel.scheduleCurrentScript(1L) },
                    onInspectPage = viewModel::inspectActivePageToPythonScript,
                    onImportPy = onImportPy
                )
                AutomationPanelTab.CONSOLE -> ConsolePane(
                    logs = logs,
                    tasks = tasks,
                    selectedTaskFilter = selectedTaskFilter,
                    onSelectTaskFilter = viewModel::setTaskFilter,
                    onClear = viewModel::clearLogs,
                    onExportTxt = onExportLogsTxt,
                    onExportJson = onExportLogsJson
                )
                AutomationPanelTab.TASKS -> TaskManagerPane(
                    tasks = tasks,
                    runningCount = runningCount,
                    queuedCount = queuedCount,
                    maxConcurrency = settingsMaxConcurrency,
                    effectiveConcurrency = effectiveConcurrency,
                    onPause = viewModel::pauseTask,
                    onResume = viewModel::resumeTask,
                    onCancel = viewModel::cancelTask,
                    onRetry = viewModel::retryTask,
                    onCyclePriority = viewModel::cycleTaskPriority,
                    onQueueBatch20 = viewModel::queueBatch20Tasks,
                    onClearFinished = viewModel::clearFinishedTasks,
                    onEmergencyStopAll = viewModel::emergencyStopAll
                )
            }
        }
    }
}
