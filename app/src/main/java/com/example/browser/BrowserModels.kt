package com.example.browser

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable
data class SavedTabSnapshot(
    val id: String,
    val url: String,
    val title: String,
    val isPrivateSession: Boolean = false
)

data class BrowserTab(
    val id: String,
    val title: String = "New Tab",
    val url: String = "about:blank",
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isPrivateSession: Boolean = false,
    val sessionId: String = "default",
    val profileName: String = "Default",
    val isProfileIsolated: Boolean = false,
    val isTaskOwned: Boolean = false,
    val lockedByTaskId: String? = null,
    val lastError: String? = null,
    val isSslError: Boolean = false,
    val rendererTerminated: Boolean = false
)

interface BrowserEngine {
    val tabs: StateFlow<List<BrowserTab>>
    val activeTabId: StateFlow<String?>
    val isMultiProfileSupported: Boolean

    fun createTab(
        initialUrl: String = "https://example.com",
        isPrivate: Boolean = false,
        sessionId: String = "default",
        profileName: String = "Default",
        isTaskOwned: Boolean = false,
        switchToTab: Boolean = true
    ): BrowserTab

    fun closeTab(tabId: String)
    fun switchTab(tabId: String)
    fun navigate(tabId: String, rawUrlOrQuery: String, bypassHttpWarning: Boolean = false)
    fun reload(tabId: String)
    fun stopLoading(tabId: String)
    fun goBack(tabId: String): Boolean
    fun goForward(tabId: String): Boolean
    fun clearBrowsingData(clearCookies: Boolean = true, clearCache: Boolean = true)
}
