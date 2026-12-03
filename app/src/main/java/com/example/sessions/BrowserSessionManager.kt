package com.example.sessions

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.Profile
import com.example.browser.TabManager
import com.example.browser.WebViewTabController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class BrowserSession(
    val id: String,
    val name: String,
    val isIsolated: Boolean,
    val isTruePlatformIsolation: Boolean,
    val profileName: String,
    val tabId: String,
    val refCount: Int = 1,
    val createdTemporaryTab: Boolean = false,
    val lastUsedAt: Long = System.currentTimeMillis()
)

data class ResourceSnapshot(
    val usedMemoryMb: Long = 0L,
    val maxMemoryMb: Long = 0L,
    val systemAvailableMb: Long = 0L,
    val activeWebViewCount: Int = 0,
    val recommendedMaxConcurrency: Int = 2,
    val isLowMemory: Boolean = false,
    val isPowerSaveMode: Boolean = false,
    val isMultiProfileSupported: Boolean = false
)

interface SessionManager {
    val sessions: StateFlow<List<BrowserSession>>
    val resourceSnapshot: StateFlow<ResourceSnapshot>
    suspend fun acquireSession(
        taskId: String,
        preferredTabId: String?,
        isolateSession: Boolean
    ): BrowserSession
    suspend fun releaseSession(sessionId: String)
    fun cleanupUnusedSessions()
    fun refreshTelemetry()
}

/**
 * Reference-counted BrowserSessionManager ensuring:
 * - Isolated sessions use real Android WebView Multi-Profile (ProfileStore) when supported
 * - Shared sessions never close user-created tabs on release
 * - Sessions cannot be destroyed while another task still holds a reference (refCount > 0)
 * - Honest capability reporting when MULTI_PROFILE is unavailable on older WebView builds
 */
class BrowserSessionManager(
    private val context: Context,
    private val tabManager: TabManager
) : SessionManager {

    private val _sessions = MutableStateFlow<List<BrowserSession>>(emptyList())
    override val sessions: StateFlow<List<BrowserSession>> = _sessions.asStateFlow()

    private val _resourceSnapshot = MutableStateFlow(ResourceSnapshot())
    override val resourceSnapshot: StateFlow<ResourceSnapshot> = _resourceSnapshot.asStateFlow()

    private val sessionMutex = Mutex()
    private val sessionMap = ConcurrentHashMap<String, BrowserSession>()

    override suspend fun acquireSession(
        taskId: String,
        preferredTabId: String?,
        isolateSession: Boolean
    ): BrowserSession = sessionMutex.withLock {
        withContext(Dispatchers.Main) {
            refreshTelemetry()
            val multiProfileSupported = WebViewTabController.isMultiProfileSupported()

            if (!isolateSession) {
                val targetId = preferredTabId
                    ?.takeIf { id -> tabManager.tabs.value.any { it.id == id } }
                    ?: tabManager.activeTabId.value
                    ?: tabManager.createTab("https://example.com", switchToTab = true).id
                val sharedId = "shared_$targetId"
                val existing = sessionMap[sharedId]
                val updated = if (existing != null) {
                    existing.copy(refCount = existing.refCount + 1, lastUsedAt = System.currentTimeMillis())
                } else {
                    BrowserSession(
                        id = sharedId,
                        name = "Shared ($targetId)",
                        isIsolated = false,
                        isTruePlatformIsolation = false,
                        profileName = Profile.DEFAULT_PROFILE_NAME,
                        tabId = targetId,
                        refCount = 1,
                        createdTemporaryTab = false
                    )
                }
                sessionMap[sharedId] = updated
                _sessions.value = sessionMap.values.toList()
                refreshTelemetry()
                return@withContext updated
            }

            val sessionId = "iso_${UUID.randomUUID().toString().take(8)}"
            val profileName = "profile_$sessionId"
            val isoTab = tabManager.createTab(
                initialUrl = "about:blank",
                isPrivate = true,
                sessionId = sessionId,
                profileName = profileName,
                isTaskOwned = true,
                switchToTab = false
            )

            val session = BrowserSession(
                id = sessionId,
                name = "Isolated ($sessionId)",
                isIsolated = true,
                isTruePlatformIsolation = multiProfileSupported,
                profileName = profileName,
                tabId = isoTab.id,
                refCount = 1,
                createdTemporaryTab = true
            )
            sessionMap[sessionId] = session
            _sessions.value = sessionMap.values.toList()
            refreshTelemetry()
            session
        }
    }

    override suspend fun releaseSession(sessionId: String) = sessionMutex.withLock {
        withContext(Dispatchers.Main) {
            val current = sessionMap[sessionId] ?: return@withContext
            val nextRef = (current.refCount - 1).coerceAtLeast(0)
            if (nextRef > 0) {
                sessionMap[sessionId] = current.copy(refCount = nextRef, lastUsedAt = System.currentTimeMillis())
            } else {
                sessionMap.remove(sessionId)
                // Only clean up temporary task-owned tabs; never close user tabs!
                if (current.createdTemporaryTab && tabManager.tabs.value.any { it.id == current.tabId }) {
                    tabManager.closeTab(current.tabId)
                }
            }
            _sessions.value = sessionMap.values.toList()
            refreshTelemetry()
        }
    }

    override fun cleanupUnusedSessions() {
        val now = System.currentTimeMillis()
        val staleIds = sessionMap.values
            .filter { it.refCount <= 0 && (now - it.lastUsedAt) > 120_000L }
            .map { it.id }
        staleIds.forEach { sessionMap.remove(it) }
        _sessions.value = sessionMap.values.toList()
        refreshTelemetry()
    }

    fun clearAllSessionCookiesAndStorage() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }

    override fun refreshTelemetry() {
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val maxMb = rt.maxMemory() / (1024L * 1024L)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val availMb = memInfo.availMem / (1024L * 1024L)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val powerSave = pm?.isPowerSaveMode == true
        val cores = rt.availableProcessors().coerceAtLeast(1)
        val heapPressure = maxMb > 0 && (usedMb.toFloat() / maxMb.toFloat()) > 0.78f

        val recommended = when {
            memInfo.lowMemory || availMb < 500 || heapPressure || powerSave -> 1
            availMb >= 2500 && cores >= 6 -> 3
            else -> 2
        }
        _resourceSnapshot.update {
            ResourceSnapshot(
                usedMemoryMb = usedMb,
                maxMemoryMb = maxMb,
                systemAvailableMb = availMb,
                activeWebViewCount = tabManager.tabs.value.size,
                recommendedMaxConcurrency = recommended,
                isLowMemory = memInfo.lowMemory || heapPressure,
                isPowerSaveMode = powerSave,
                isMultiProfileSupported = WebViewTabController.isMultiProfileSupported()
            )
        }
    }
}
