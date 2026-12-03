package com.example.ui.components

import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.auth.GoogleSignInUiState
import com.example.browser.BrowserTab
import com.example.browser.WebViewTabController
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalAppStrings

@Composable
fun BrowserTopBar(
    activeTab: BrowserTab?,
    tabCount: Int,
    isBookmarked: Boolean,
    isPanelVisible: Boolean,
    googleAuthState: GoogleSignInUiState = GoogleSignInUiState.SignedOut,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onStopLoading: () -> Unit,
    onNavigate: (String) -> Unit,
    onNewTab: () -> Unit,
    onOpenTabsSheet: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenBookmarksHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenGoogleAccount: () -> Unit = {},
    onTogglePanel: () -> Unit,
    onOpenPlaywrightReport: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val focusManager = LocalFocusManager.current
    var urlInput by remember(activeTab?.id, activeTab?.url) {
        mutableStateOf(activeTab?.url?.takeIf { it != "about:blank" } ?: "")
    }
    var menuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(activeTab?.url) {
        val u = activeTab?.url.orEmpty()
        if (u != "about:blank") urlInput = u
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    enabled = activeTab?.canGoBack == true,
                    modifier = Modifier.testTag("browser_back_button").size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onForward,
                    enabled = activeTab?.canGoForward == true,
                    modifier = Modifier.testTag("browser_forward_button").size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = stringResource(R.string.cd_forward),
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Address Bar
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .padding(horizontal = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    ) {
                        val isHttps = activeTab?.url?.startsWith("https://") == true
                        val isSslErr = activeTab?.isSslError == true
                        Icon(
                            imageVector = when {
                                isSslErr -> Icons.Filled.Warning
                                isHttps -> Icons.Filled.Lock
                                else -> Icons.Filled.Shield
                            },
                            contentDescription = null,
                            tint = when {
                                isSslErr -> MaterialTheme.colorScheme.error
                                isHttps -> MaterialTheme.colorScheme.secondary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        BasicTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    focusManager.clearFocus()
                                    onNavigate(urlInput)
                                }
                            ),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (urlInput.isEmpty()) {
                                        Text(
                                            text = strings.urlHint,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    inner()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("browser_url_input")
                        )
                        if (activeTab?.isLoading == true) {
                            IconButton(
                                onClick = onStopLoading,
                                modifier = Modifier.testTag("browser_stop_button").size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.cd_stop_loading),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else {
                            IconButton(
                                onClick = onReload,
                                modifier = Modifier.testTag("browser_reload_button").size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = stringResource(R.string.cd_reload),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                // Tab Counter Badge
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenTabsSheet)
                        .testTag("tab_counter_button")
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(24.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = tabCount.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onTogglePanel,
                    modifier = Modifier.testTag("toggle_automation_panel_button").size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Code,
                        contentDescription = stringResource(R.string.cd_toggle_panel),
                        tint = if (isPanelVisible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onOpenGoogleAccount,
                    modifier = Modifier.testTag("google_account_button").size(40.dp)
                ) {
                    val activeSession = when (googleAuthState) {
                        is GoogleSignInUiState.SignedIn -> googleAuthState.session
                        is GoogleSignInUiState.Error -> googleAuthState.fallbackSession
                        else -> null
                    }
                    if (activeSession != null) {
                        Surface(
                            shape = androidx.compose.foundation.shape.CircleShape,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = activeSession.initials(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Filled.AccountCircle,
                            contentDescription = stringResource(R.string.cd_google_account),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("browser_menu_button").size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.cd_settings),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.cd_new_tab)) },
                            leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
                            onClick = { menuExpanded = false; onNewTab() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (isBookmarked) "Remove Bookmark" else "Bookmark Page") },
                            leadingIcon = {
                                Icon(
                                    if (isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                                    contentDescription = null
                                )
                            },
                            onClick = { menuExpanded = false; onToggleBookmark() }
                        )
                        DropdownMenuItem(
                            text = { Text(strings.bookmarksAndHistory) },
                            onClick = { menuExpanded = false; onOpenBookmarksHistory() }
                        )
                        DropdownMenuItem(
                            text = { Text(strings.engineReport) },
                            onClick = { menuExpanded = false; onOpenPlaywrightReport() }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.cd_google_account)) },
                            leadingIcon = { Icon(Icons.Filled.AccountCircle, contentDescription = null) },
                            onClick = { menuExpanded = false; onOpenGoogleAccount() }
                        )
                        DropdownMenuItem(
                            text = { Text(strings.settings) },
                            onClick = { menuExpanded = false; onOpenSettings() }
                        )
                    }
                }
            }

            AnimatedVisibility(visible = activeTab?.isLoading == true) {
                LinearProgressIndicator(
                    progress = { ((activeTab?.progress ?: 0).coerceIn(5, 100)) / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp)
                )
            }
        }
    }
}

/**
 * Hosts the active tab's WebView in foreground and keeps background/isolated tab WebViews
 * attached in a 1x1 hidden overlay so DOM/JS automation tasks run reliably in parallel.
 */
@Composable
fun WebViewViewport(
    tabs: List<BrowserTab>,
    activeTabId: String?,
    controllerProvider: (String) -> WebViewTabController?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeTab = tabs.firstOrNull { it.id == activeTabId }
    val backgroundControllers = tabs.filter { it.id != activeTabId }.mapNotNull { controllerProvider(it.id) }
    val activeController = activeTabId?.let { controllerProvider(it) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("webview_viewport")
    ) {
        // Keep background automation WebViews attached so JS/layout runs properly
        if (backgroundControllers.isNotEmpty()) {
            AndroidView(
                factory = { ctx -> FrameLayout(ctx) },
                update = { container ->
                    container.removeAllViews()
                    backgroundControllers.forEach { ctrl ->
                        val wv = ctrl.getOrCreateWebView()
                        (wv.parent as? ViewGroup)?.removeView(wv)
                        container.addView(
                            wv,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                },
                modifier = Modifier
                    .size(1.dp)
                    .alpha(0f)
            )
        }

        if (activeController != null) {
            AndroidView(
                factory = { ctx -> FrameLayout(ctx) },
                update = { container ->
                    val wv: WebView = activeController.getOrCreateWebView()
                    if (container.childCount != 1 || container.getChildAt(0) !== wv) {
                        container.removeAllViews()
                        (wv.parent as? ViewGroup)?.removeView(wv)
                        container.addView(
                            wv,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Error banner overlay for TLS / network errors
        if (activeTab?.lastError != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = activeTab.lastError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (!activeTab.isSslError) {
                        Text(
                            text = "Retry",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable(onClick = onRetry)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}
