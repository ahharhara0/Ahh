package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SaveAs
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Splitscreen
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.editor.PythonEditorTools
import com.example.editor.PythonSyntaxVisualTransformation
import com.example.storage.TaskLogEntity
import com.example.taskmanager.AutomationTask
import com.example.taskmanager.ScriptErrorInfo
import com.example.taskmanager.TaskStatus
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.viewmodel.AutomationPanelTab
import com.example.ui.viewmodel.EditorUiState
import com.example.ui.viewmodel.WorkspaceLayoutMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AutomationPanelHeader(
    activeTab: AutomationPanelTab,
    layoutMode: WorkspaceLayoutMode,
    runningCount: Int,
    queuedCount: Int,
    onSelectTab: (AutomationPanelTab) -> Unit,
    onSetLayoutMode: (WorkspaceLayoutMode) -> Unit,
    onEmergencyStop: () -> Unit
) {
    val strings = LocalAppStrings.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        ) {
            TabRow(
                selectedTabIndex = activeTab.ordinal,
                containerColor = Color.Transparent,
                modifier = Modifier.weight(1f)
            ) {
                Tab(
                    selected = activeTab == AutomationPanelTab.EDITOR,
                    onClick = { onSelectTab(AutomationPanelTab.EDITOR) },
                    modifier = Modifier.testTag("panel_tab_editor"),
                    text = { Text(strings.editorTab, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                )
                Tab(
                    selected = activeTab == AutomationPanelTab.CONSOLE,
                    onClick = { onSelectTab(AutomationPanelTab.CONSOLE) },
                    modifier = Modifier.testTag("panel_tab_console"),
                    text = { Text(strings.consoleTab, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                )
                Tab(
                    selected = activeTab == AutomationPanelTab.TASKS,
                    onClick = { onSelectTab(AutomationPanelTab.TASKS) },
                    modifier = Modifier.testTag("panel_tab_tasks"),
                    text = {
                        val badge = if (runningCount + queuedCount > 0) " (${runningCount + queuedCount})" else ""
                        Text("${strings.tasksTab}$badge", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                )
            }

            if (runningCount + queuedCount > 0) {
                IconButton(
                    onClick = onEmergencyStop,
                    modifier = Modifier.testTag("emergency_stop_button").size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Stop,
                        contentDescription = strings.stopAll,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            IconButton(
                onClick = {
                    val next = if (layoutMode == WorkspaceLayoutMode.EDITOR_FULLSCREEN) {
                        WorkspaceLayoutMode.SPLIT
                    } else {
                        WorkspaceLayoutMode.EDITOR_FULLSCREEN
                    }
                    onSetLayoutMode(next)
                },
                modifier = Modifier.testTag("editor_fullscreen_button").size(36.dp)
            ) {
                Icon(
                    imageVector = if (layoutMode == WorkspaceLayoutMode.EDITOR_FULLSCREEN) {
                        Icons.Filled.Splitscreen
                    } else {
                        Icons.Filled.Fullscreen
                    },
                    contentDescription = strings.editorFullscreen,
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(
                onClick = { onSetLayoutMode(WorkspaceLayoutMode.BROWSER_FULLSCREEN) },
                modifier = Modifier.testTag("browser_fullscreen_button").size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = strings.browserFullscreen,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    }
}

@Composable
fun PythonEditorPane(
    editorState: EditorUiState,
    isolateSession: Boolean,
    hasActiveTask: Boolean,
    isActiveTaskPaused: Boolean,
    scriptError: ScriptErrorInfo?,
    onCodeChanged: (String) -> Unit,
    onNew: () -> Unit,
    onOpenScripts: () -> Unit,
    onSave: () -> Unit,
    onOpenSaveAs: () -> Unit,
    onRun: () -> Unit,
    onPauseResume: () -> Unit,
    onStop: () -> Unit,
    onFormat: () -> Unit,
    onToggleSearch: () -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onReplaceQueryChanged: (String) -> Unit,
    onNextSearchMatch: () -> Unit,
    onReplaceNext: () -> Unit,
    onReplaceAll: () -> Unit,
    onDismissError: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onInsertSnippet: (String) -> Unit,
    onToggleIsolate: (Boolean) -> Unit,
    onOpenDocs: () -> Unit,
    onOpenExamples: () -> Unit,
    onScheduleRun: () -> Unit,
    onInspectPage: () -> Unit = {},
    onImportPy: () -> Unit = {}
) {
    val strings = LocalAppStrings.current
    val isDark = LocalIsDarkTheme.current
    val syntaxTransformation = remember(isDark) { PythonSyntaxVisualTransformation(isDark) }
    val lines = remember(editorState.code) {
        editorState.code.split("\n").size.coerceAtLeast(1)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Action Toolbar (Run, Pause, Stop + File + Edit actions)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Button(
                onClick = onRun,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary
                ),
                modifier = Modifier.testTag("run_script_button").height(36.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp)
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.run, style = MaterialTheme.typography.labelMedium)
            }

            if (hasActiveTask) {
                OutlinedButton(
                    onClick = onPauseResume,
                    modifier = Modifier.testTag("pause_resume_button").height(36.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Icon(
                        if (isActiveTaskPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (isActiveTaskPaused) strings.resume else strings.pause, style = MaterialTheme.typography.labelMedium)
                }

                OutlinedButton(
                    onClick = onStop,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("stop_script_button").height(36.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(strings.stop, style = MaterialTheme.typography.labelMedium)
                }
            }

            ToolbarIcon(Icons.Filled.Add, strings.newScript, "editor_new_button", onNew)
            ToolbarIcon(Icons.Filled.FolderOpen, strings.openScript, "editor_open_button", onOpenScripts)
            OutlinedButton(
                onClick = onImportPy,
                modifier = Modifier.testTag("editor_import_py_button").height(32.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.importScript, style = MaterialTheme.typography.labelSmall)
            }
            ToolbarIcon(Icons.Filled.Save, strings.save, "editor_save_button", onSave)
            ToolbarIcon(Icons.Filled.SaveAs, strings.saveAs, "editor_save_as_button", onOpenSaveAs)
            ToolbarIcon(Icons.AutoMirrored.Filled.Undo, strings.undo, "editor_undo_button", onUndo, enabled = editorState.undoStack.isNotEmpty())
            ToolbarIcon(Icons.AutoMirrored.Filled.Redo, strings.redo, "editor_redo_button", onRedo, enabled = editorState.redoStack.isNotEmpty())
            ToolbarIcon(Icons.Filled.AutoFixHigh, strings.format, "editor_format_button", onFormat)
            ToolbarIcon(Icons.Filled.Search, strings.search, "editor_search_button", onToggleSearch)
            ToolbarIcon(Icons.Filled.Schedule, "Schedule", "editor_schedule_button", onScheduleRun)

            FilterChip(
                selected = isolateSession,
                onClick = { onToggleIsolate(!isolateSession) },
                label = { Text(strings.isolateSession, style = MaterialTheme.typography.labelSmall) },
                leadingIcon = { Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(14.dp)) },
                modifier = Modifier.testTag("isolate_session_chip").height(32.dp)
            )

            OutlinedButton(
                onClick = onInspectPage,
                modifier = Modifier.testTag("inspect_page_to_python_button").height(32.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.inspectPageToPython, style = MaterialTheme.typography.labelSmall)
            }

            OutlinedButton(
                onClick = onOpenDocs,
                modifier = Modifier.testTag("editor_docs_button").height(32.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.docs, style = MaterialTheme.typography.labelSmall)
            }

            OutlinedButton(
                onClick = onOpenExamples,
                modifier = Modifier.testTag("editor_examples_button").height(32.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.examples, style = MaterialTheme.typography.labelSmall)
            }
        }

        // File Indicator + Search Bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            Text(
                text = "${editorState.folder}/${editorState.scriptName}${if (editorState.isDirty) " •" else ""}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "Python 3.11",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        AnimatedVisibility(visible = editorState.searchVisible) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (editorState.searchQuery.isEmpty()) {
                            Text(
                                text = "Find...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                        BasicTextField(
                            value = editorState.searchQuery,
                            onValueChange = onSearchQueryChanged,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth().testTag("editor_search_input")
                        )
                    }
                    Text(
                        text = "${editorState.matchIndices.size} matches",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clickable(onClick = onNextSearchMatch)
                            .padding(horizontal = 8.dp)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Rep:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (editorState.replaceQuery.isEmpty()) {
                            Text(
                                text = "Replace with...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                        BasicTextField(
                            value = editorState.replaceQuery,
                            onValueChange = onReplaceQueryChanged,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth().testTag("editor_replace_input")
                        )
                    }
                    OutlinedButton(
                        onClick = onReplaceNext,
                        enabled = editorState.matchIndices.isNotEmpty(),
                        modifier = Modifier.height(26.dp).testTag("editor_replace_next_button"),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("Replace", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = onReplaceAll,
                        enabled = editorState.matchIndices.isNotEmpty(),
                        modifier = Modifier.height(26.dp).testTag("editor_replace_all_button"),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("All", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        if (scriptError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                modifier = Modifier.fillMaxWidth().testTag("editor_error_banner")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = buildString {
                            append(scriptError.scriptName)
                            scriptError.lineNumber?.let { append(":L$it") }
                            append(" — ")
                            append(scriptError.message)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onDismissError,
                        modifier = Modifier.size(28.dp).testTag("dismiss_editor_error_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Dismiss error",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Autocomplete Quick Bar
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            PythonEditorTools.completions.forEach { item ->
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .clickable { onInsertSnippet(item.insertText) }
                        .padding(vertical = 1.dp)
                ) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // Line Number Gutter + Highlighted Python Editor
        val verticalScroll = rememberScrollState()
        val horizontalScroll = rememberScrollState()
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(verticalScroll)
                .padding(vertical = 8.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier
                    .width(42.dp)
                    .padding(end = 8.dp)
            ) {
                for (i in 1..lines) {
                    val isErrorLine = scriptError?.scriptId == editorState.scriptId && scriptError.lineNumber == i
                    Text(
                        text = i.toString(),
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            fontWeight = if (isErrorLine) FontWeight.Bold else FontWeight.Normal,
                            color = if (isErrorLine) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            }
                        ),
                        modifier = if (isErrorLine) {
                            Modifier
                                .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f), RoundedCornerShape(3.dp))
                                .padding(horizontal = 2.dp)
                        } else {
                            Modifier
                        }
                    )
                }
            }

            BasicTextField(
                value = editorState.code,
                onValueChange = onCodeChanged,
                visualTransformation = syntaxTransformation,
                textStyle = TextStyle(
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(horizontalScroll)
                    .padding(end = 16.dp)
                    .testTag("python_code_editor")
            )
        }
    }
}

@Composable
private fun ToolbarIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.testTag(tag).size(36.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
fun ConsolePane(
    logs: List<TaskLogEntity>,
    tasks: List<AutomationTask>,
    selectedTaskFilter: String?,
    onSelectTaskFilter: (String?) -> Unit,
    onClear: () -> Unit,
    onExportTxt: () -> Unit,
    onExportJson: () -> Unit
) {
    val strings = LocalAppStrings.current
    val clipboard = LocalClipboardManager.current
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    val filtered = remember(logs, selectedTaskFilter) {
        if (selectedTaskFilter == null) logs else logs.filter { it.taskId == selectedTaskFilter }
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            FilterChip(
                selected = selectedTaskFilter == null,
                onClick = { onSelectTaskFilter(null) },
                label = { Text(strings.filterAll, style = MaterialTheme.typography.labelSmall) }
            )
            tasks.take(6).forEach { task ->
                FilterChip(
                    selected = selectedTaskFilter == task.id,
                    onClick = { onSelectTaskFilter(task.id) },
                    label = { Text(task.id.takeLast(6), style = MaterialTheme.typography.labelSmall) }
                )
            }
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = {
                    val allText = filtered.joinToString("\n") { "[${it.level}] ${it.message}" }
                    clipboard.setText(AnnotatedString(allText))
                },
                modifier = Modifier.testTag("copy_console_button").size(36.dp)
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = strings.copyConsole, modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = onExportTxt,
                modifier = Modifier.testTag("export_console_txt_button").size(36.dp)
            ) {
                Icon(Icons.Filled.Download, contentDescription = strings.exportLogs, modifier = Modifier.size(18.dp))
            }
            OutlinedButton(
                onClick = onExportJson,
                modifier = Modifier.testTag("export_console_json_button").height(32.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Text("JSON", style = MaterialTheme.typography.labelSmall)
            }
            IconButton(
                onClick = onClear,
                modifier = Modifier.testTag("clear_console_button").size(36.dp)
            ) {
                Icon(Icons.Filled.DeleteSweep, contentDescription = strings.clearConsole, modifier = Modifier.size(18.dp))
            }
        }

        if (filtered.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize().padding(24.dp)
            ) {
                Text(
                    text = strings.noLogsYet,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp).testTag("console_log_list"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filtered, key = { it.id }) { log ->
                    var expanded by remember { mutableStateOf(false) }
                    val levelColor = when (log.level) {
                        "ERROR", "JS_ERROR" -> MaterialTheme.colorScheme.error
                        "WARN" -> MaterialTheme.colorScheme.tertiary
                        "OUTPUT" -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.primary
                    }
                    Surface(
                        color = if (log.level == "ERROR" || log.level == "JS_ERROR") {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                        },
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !log.traceback.isNullOrBlank()) { expanded = !expanded }
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = timeFormatter.format(Date(log.timestamp)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "[${log.level}]",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = levelColor
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "${log.scriptName}${log.lineNumber?.let { ":$it" } ?: ""} (${log.taskId.takeLast(6)})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = log.message,
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                modifier = Modifier.padding(top = 2.dp)
                            )
                            if (expanded && !log.traceback.isNullOrBlank()) {
                                Text(
                                    text = log.traceback,
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.error
                                    ),
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
