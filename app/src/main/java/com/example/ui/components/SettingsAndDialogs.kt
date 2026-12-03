package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.auth.GoogleSignInUiState
import com.example.automation.PlaywrightFeasibilityReport
import com.example.sessions.ResourceSnapshot
import com.example.storage.AppSettings
import com.example.storage.BackendPreference
import com.example.storage.LanguagePreference
import com.example.storage.ThemePreference
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsAndVaultSheet(
    settings: AppSettings,
    resourceSnapshot: ResourceSnapshot,
    secretAliases: List<String>,
    googleAuthState: GoogleSignInUiState = GoogleSignInUiState.SignedOut,
    onOpenGoogleAccount: () -> Unit = {},
    onUpdateTheme: (ThemePreference) -> Unit,
    onUpdateLanguage: (LanguagePreference) -> Unit,
    onUpdateBackend: (BackendPreference) -> Unit,
    onUpdateConcurrency: (Int) -> Unit,
    onUpdateTimeoutMs: (Long) -> Unit,
    onUpdateHttpsOnly: (Boolean) -> Unit,
    onUpdateRestoreTabs: (Boolean) -> Unit,
    onUpdateAutoSave: (Boolean) -> Unit,
    onUpdateIsolateCookies: (Boolean) -> Unit,
    onUpdateConfirmSensitive: (Boolean) -> Unit,
    onSaveSecret: (String, String) -> Unit,
    onDeleteSecret: (String) -> Unit,
    onExportConfigJson: () -> Unit,
    onOpenPlaywrightReport: () -> Unit,
    onDismiss: () -> Unit
) {
    var aliasInput by remember { mutableStateOf("") }
    var secretInput by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text("Settings & Security Vault", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(10.dp))

            // Google Account & Official OAuth Summary Card
            val signedInSession = when (googleAuthState) {
                is GoogleSignInUiState.SignedIn -> googleAuthState.session
                is GoogleSignInUiState.Error -> googleAuthState.fallbackSession
                else -> null
            }
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AccountCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Google Account & OAuth", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = signedInSession?.let { "${it.displayName} (${it.email})" }
                                ?: "Not signed in • Credential Manager & Custom Tabs",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = { onDismiss(); onOpenGoogleAccount() },
                        modifier = Modifier.testTag("settings_google_account_button")
                    ) {
                        Text(if (signedInSession != null) "Manage" else "Sign In")
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            // Theme
            Text("Theme", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemePreference.entries.forEach { pref ->
                    FilterChip(
                        selected = settings.theme == pref,
                        onClick = { onUpdateTheme(pref) },
                        label = { Text(pref.name) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("Language / اللغة", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LanguagePreference.entries.forEach { pref ->
                    FilterChip(
                        selected = settings.language == pref,
                        onClick = { onUpdateLanguage(pref) },
                        label = { Text(pref.name) }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("Automation Backend", style = MaterialTheme.typography.titleSmall)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = settings.backend == BackendPreference.WEBVIEW,
                    onClick = { onUpdateBackend(BackendPreference.WEBVIEW) },
                    label = { Text("WebView Engine") }
                )
                FilterChip(
                    selected = settings.backend == BackendPreference.PLAYWRIGHT_OFFICIAL,
                    onClick = { onOpenPlaywrightReport() },
                    label = { Text("Playwright (Unavailable)") }
                )
            }
            TextButton(onClick = onOpenPlaywrightReport) {
                Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Inspect Official Playwright Technical Report")
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(
                text = "Max Concurrency: ${settings.maxConcurrency} (Recommended: ${resourceSnapshot.recommendedMaxConcurrency}, Avail RAM: ${resourceSnapshot.systemAvailableMb} MB)" +
                    if (resourceSnapshot.isPowerSaveMode) " • Power Save Active" else "",
                style = MaterialTheme.typography.bodySmall
            )
            Slider(
                value = settings.maxConcurrency.toFloat(),
                onValueChange = { onUpdateConcurrency(it.roundToInt().coerceIn(1, 4)) },
                valueRange = 1f..4f,
                steps = 2
            )

            Text(
                text = "Command Timeout: ${settings.commandTimeoutMs / 1000}s",
                style = MaterialTheme.typography.bodySmall
            )
            Slider(
                value = (settings.commandTimeoutMs / 1000f),
                onValueChange = { onUpdateTimeoutMs((it.roundToInt() * 1000L).coerceIn(3000L, 60000L)) },
                valueRange = 5f..60f,
                steps = 10
            )

            SettingSwitch("HTTPS-Only Mode (Default)", settings.httpsOnly, onUpdateHttpsOnly)
            SettingSwitch("Restore Tabs on Launch", settings.restoreTabsOnLaunch, onUpdateRestoreTabs)
            SettingSwitch("Auto-Save Python Scripts", settings.autoSaveScripts, onUpdateAutoSave)
            SettingSwitch("Isolate Cookies Per Task", settings.isolateCookiesPerTask, onUpdateIsolateCookies)
            Text(
                text = if (resourceSnapshot.isMultiProfileSupported) {
                    "Multi-Profile Isolation: Active (WebView ProfileStore separates cookies & WebStorage per isolated task/tab)."
                } else {
                    "Multi-Profile Isolation: Unsupported on this Android WebView build — isolated tabs sandbox DOM storage best-effort, while cookies remain process-shared."
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (resourceSnapshot.isMultiProfileSupported) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.tertiary
                }
            )
            Spacer(Modifier.height(4.dp))
            SettingSwitch("Confirm Sensitive Actions (HTTP/Downloads)", settings.confirmSensitiveActions, onUpdateConfirmSensitive)

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("Android Keystore Secrets Vault", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "Stored with hardware AES-256-GCM encryption. Use secrets.get(\"ALIAS\") in Python; values are auto-redacted from Console logs.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = { aliasInput = it },
                    label = { Text("Alias") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = secretInput,
                    onValueChange = { secretInput = it },
                    label = { Text("Secret Value") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    if (aliasInput.isNotBlank() && secretInput.isNotBlank()) {
                        onSaveSecret(aliasInput, secretInput)
                        aliasInput = ""
                        secretInput = ""
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Encrypt & Store Secret")
            }
            secretAliases.forEach { alias ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                ) {
                    Text(alias, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onDeleteSecret(alias) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete secret $alias")
                    }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            OutlinedButton(
                onClick = { onExportConfigJson(); onDismiss() },
                modifier = Modifier.fillMaxWidth().testTag("export_config_json_button")
            ) {
                Text("Export JSON Configuration & Scripts")
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun SaveAsDialog(
    initialName: String,
    initialFolder: String,
    onConfirm: (name: String, folder: String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var folder by remember { mutableStateOf(initialFolder) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save Script As") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Script Name (.py)") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = folder,
                    onValueChange = { folder = it },
                    label = { Text("Folder") },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(onClick = { if (name.isNotBlank()) onConfirm(name, folder); onDismiss() }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun PlaywrightFeasibilityDialog(
    report: PlaywrightFeasibilityReport,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary) },
        title = { Text("Official Playwright Engine Report") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                ReportItem("Node.js on Android", report.nodeJsOnAndroid)
                ReportItem("Chromium Availability", report.chromiumAvailability)
                ReportItem("CDP Protocol Status", report.cdpProtocolStatus)
                ReportItem("CPU & ABI Compatibility", report.abiCompatibility)
                ReportItem("APK Size Impact", report.apkSizeImpact)
                ReportItem("Memory Requirements", report.memoryRequirements)
                ReportItem("Offline / No-ADB / No-Server", report.offlineNoAdbNoServer)
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = report.conclusion,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Use WebView Engine") }
        }
    )
}

@Composable
private fun ReportItem(title: String, body: String) {
    Column {
        Text(title, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.primary)
        Text(body, style = MaterialTheme.typography.bodySmall)
    }
}
