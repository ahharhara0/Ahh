package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NoAccounts
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.auth.GoogleAccountSession
import com.example.auth.GoogleOAuthPolicyHelper
import com.example.auth.GoogleServiceScope
import com.example.auth.GoogleSignInUiState
import com.example.ui.theme.JetBrainsMonoFamily

private tailrec fun Context.unwrapActivityContext(): Context = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.unwrapActivityContext()
    else -> this
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoogleAccountSheet(
    uiState: GoogleSignInUiState,
    configuredWebClientId: String,
    onSignInWithGoogle: (Context) -> Unit,
    onSignInOneTap: (Context) -> Unit,
    onSwitchAccount: (Context) -> Unit,
    onSignOut: () -> Unit,
    onRevokePermissions: () -> Unit,
    onRequestServiceScope: (Context, GoogleServiceScope) -> Unit,
    onOpenCustomTabOAuth: (Context, String) -> Unit,
    onSaveWebClientId: (String) -> Unit,
    onClearError: () -> Unit,
    onDismiss: () -> Unit
) {
    val rawContext = LocalContext.current
    val activityContext = remember(rawContext) { rawContext.unwrapActivityContext() }
    var clientIdInput by remember(configuredWebClientId) { mutableStateOf(configuredWebClientId) }
    var showSetupGuide by remember { mutableStateOf(configuredWebClientId.isBlank()) }

    val activeSession: GoogleAccountSession? = when (uiState) {
        is GoogleSignInUiState.SignedIn -> uiState.session
        is GoogleSignInUiState.Error -> uiState.fallbackSession
        else -> null
    }
    val isLoading = uiState is GoogleSignInUiState.Loading

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.GppGood,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("Google Account & Official OAuth", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "Credential Manager • Custom Tabs • Isolated from WebView cookies",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Error Banner (user cancelled, no Google account, expired session, etc.)
            if (uiState is GoogleSignInUiState.Error) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("google_auth_error_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = uiState.error.userMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onClearError,
                            modifier = Modifier.testTag("dismiss_google_auth_error_button")
                        ) {
                            Text("Dismiss")
                        }
                    }
                }
            }

            // Active Session Card OR Sign-in CTA
            if (activeSession != null) {
                ActiveGoogleSessionCard(
                    session = activeSession,
                    isLoading = isLoading,
                    onSwitchAccount = { onSwitchAccount(activityContext) },
                    onSignOut = onSignOut,
                    onRevokePermissions = onRevokePermissions
                )
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AccountCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(34.dp)
                            )
                            Column {
                                Text(
                                    text = "Not signed in to AutoBrowser Pro",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Choose an on-device Google account via Android Credential Manager.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        OfficialSignInWithGoogleButton(
                            isLoading = isLoading,
                            onClick = { onSignInWithGoogle(activityContext) }
                        )

                        OutlinedButton(
                            onClick = { onSignInOneTap(activityContext) },
                            enabled = !isLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("google_one_tap_button")
                        ) {
                            Text("One-Tap Quick Sign-In")
                        }
                    }
                }
            }

            // Session Isolation Notice (Policy & Security transparency)
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Session Isolation: App Google Sign-In is stored separately using Keystore AES-256-GCM encryption. WebView site cookies and LocalStorage are never cleared, injected, or spoofed during app login or logout.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            HorizontalDivider()

            // Least-Privilege Incremental Scopes (Drive / Gmail / YouTube)
            Text(
                text = "Official Google API Scopes (Least-Privilege)",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = "Request read-only permissions individually only when needed via Google Identity AuthorizationClient.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            GoogleServiceScope.entries.forEach { scope ->
                val isGranted = activeSession?.grantedScopes?.contains(scope.scopeUri) == true
                val hasActiveToken = activeSession != null && !activeSession.isAccessTokenExpired()
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(scope.title, style = MaterialTheme.typography.labelLarge)
                                if (isGranted) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "Authorized",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                            Text(
                                text = scope.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = { onRequestServiceScope(activityContext, scope) },
                            enabled = activeSession != null && !isLoading,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("authorize_scope_${scope.name.lowercase()}")
                        ) {
                            Text(
                                when {
                                    isGranted && hasActiveToken -> "Refresh"
                                    isGranted -> "Renew"
                                    else -> "Authorize"
                                }
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            // External Site OAuth via Official Chrome Custom Tabs
            Text(
                text = "Web OAuth via Chrome Custom Tabs",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = "Google blocks authentication inside embedded WebViews. Open Google Accounts or external OAuth flows safely in official Chrome Custom Tabs without spoofing User-Agent.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(
                onClick = { onOpenCustomTabOAuth(activityContext, "https://accounts.google.com") },
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("open_custom_tab_oauth_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Open Google Sign-In in Custom Tab")
            }

            HorizontalDivider()

            // Google Cloud Console Setup & Web Client ID
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showSetupGuide = !showSetupGuide }
                    .padding(vertical = 4.dp)
                    .testTag("toggle_google_setup_guide")
            ) {
                Text(
                    text = "Google Cloud OAuth Setup & Web Client ID",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (showSetupGuide) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null
                )
            }

            AnimatedVisibility(visible = showSetupGuide) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Text(
                                text = "Package ID: ${BuildConfig.APPLICATION_ID}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily)
                            )
                            Text(
                                text = "Redirect URI: ${GoogleOAuthPolicyHelper.OAUTH_REDIRECT_URI}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily)
                            )
                            Text(
                                text = "Create an Android OAuth Client (with SHA-1/SHA-256) and a Web Application OAuth Client in Google Cloud Console. Paste only the public Web Client ID below — never put a Client Secret in the APK.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    OutlinedTextField(
                        value = clientIdInput,
                        onValueChange = { clientIdInput = it },
                        label = { Text("Web OAuth Client ID (*.apps.googleusercontent.com)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("google_web_client_id_input")
                    )
                    Button(
                        onClick = { onSaveWebClientId(clientIdInput) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("save_google_web_client_id_button")
                    ) {
                        Text("Save Web Client ID")
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ActiveGoogleSessionCard(
    session: GoogleAccountSession,
    isLoading: Boolean,
    onSwitchAccount: () -> Unit,
    onSignOut: () -> Unit,
    onRevokePermissions: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth().testTag("google_signed_in_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = session.initials(),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = session.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = session.email,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val idStatus = if (session.isIdTokenExpired()) "ID token expired (refresh recommended)" else "Credential Manager session active"
                    Text(
                        text = idStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (session.isIdTokenExpired()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onSwitchAccount,
                    enabled = !isLoading,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("switch_google_account_button")
                ) {
                    Icon(Icons.Filled.SwitchAccount, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Switch", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onSignOut,
                    enabled = !isLoading,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("sign_out_google_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Sign Out", maxLines = 1)
                }
            }

            TextButton(
                onClick = onRevokePermissions,
                enabled = !isLoading,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("revoke_google_access_button")
            ) {
                Icon(Icons.Filled.NoAccounts, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Revoke OAuth Permissions & Clear Session")
            }
        }
    }
}

@Composable
fun OfficialSignInWithGoogleButton(
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        enabled = !isLoading,
        shape = RoundedCornerShape(24.dp),
        color = Color.White,
        contentColor = Color(0xFF1F1F1F),
        border = BorderStroke(1.dp, Color(0xFF747775)),
        shadowElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("sign_in_with_google_button")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = Color(0xFF4285F4),
                    modifier = Modifier.size(18.dp)
                )
            } else {
                GoogleGMark(modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = if (isLoading) "Connecting to Google..." else "Sign in with Google",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                color = Color(0xFF1F1F1F)
            )
        }
    }
}

@Composable
private fun GoogleGMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.20f
        val inset = strokeWidth / 2f
        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
        val topLeft = Offset(inset, inset)

        // Blue right-bottom arc
        drawArc(
            color = Color(0xFF4285F4),
            startAngle = -15f,
            sweepAngle = 60f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
        )
        // Green bottom arc
        drawArc(
            color = Color(0xFF34A853),
            startAngle = 45f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
        )
        // Yellow left arc
        drawArc(
            color = Color(0xFFFBBC05),
            startAngle = 145f,
            sweepAngle = 70f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
        )
        // Red top arc
        drawArc(
            color = Color(0xFFEA4335),
            startAngle = 215f,
            sweepAngle = 105f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
        )
        // Horizontal bar of 'G'
        val yMid = size.height / 2f
        drawLine(
            color = Color(0xFF4285F4),
            start = Offset(size.width * 0.50f, yMid),
            end = Offset(size.width - inset * 0.4f, yMid),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Butt
        )
    }
}
