package com.example.sessions

import android.webkit.CookieManager
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import com.example.browser.WebViewTabController
import com.example.storage.SettingsDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.util.UUID

@Serializable
data class InAppBrowserProfile(
    val id: String,
    val displayName: String,
    val webViewProfileName: String,
    val isBuiltIn: Boolean = false
)

data class DomainSessionStatus(
    val domain: String,
    val originUrl: String,
    val cookieCount: Int,
    val hasActiveCookies: Boolean
)

/**
 * Manages persistent in-app WebView profiles and site cookie persistence inside the app sandbox.
 * All normal tabs sharing the active profile immediately share cookies, LocalStorage, and logins
 * across every page opened inside AutoBrowser Pro without relying on Android Credential Manager
 * or external browsers.
 */
class InAppProfileManager(
    private val settingsDataStore: SettingsDataStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    private val builtInDefault = InAppBrowserProfile(
        id = DEFAULT_PROFILE_ID,
        displayName = "Default (Shared Across All Tabs)",
        webViewProfileName = Profile.DEFAULT_PROFILE_NAME,
        isBuiltIn = true
    )

    private val _profiles = MutableStateFlow(listOf(builtInDefault))
    val profiles: StateFlow<List<InAppBrowserProfile>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow(builtInDefault)
    val activeProfile: StateFlow<InAppBrowserProfile> = _activeProfile.asStateFlow()

    val isMultiProfileSupported: Boolean
        get() = WebViewTabController.isMultiProfileSupported()

    init {
        scope.launch {
            val settings = settingsDataStore.settingsFlow.first()
            val savedCustom = runCatching {
                json.decodeFromString<List<InAppBrowserProfile>>(settings.inAppProfilesJson)
            }.getOrDefault(emptyList()).filter { !it.isBuiltIn && it.id != DEFAULT_PROFILE_ID }

            val all = listOf(builtInDefault) + savedCustom
            _profiles.value = all
            val selected = all.firstOrNull { it.id == settings.activeInAppProfileId } ?: builtInDefault
            _activeProfile.value = selected
        }
    }

    suspend fun createProfile(rawName: String): Result<InAppBrowserProfile> {
        val cleanName = rawName.trim()
        if (cleanName.isEmpty()) {
            return Result.failure(IllegalArgumentException("Please enter a profile name."))
        }
        if (!isMultiProfileSupported) {
            return Result.failure(
                IllegalStateException(
                    "Multi-profile isolation is not supported by this Android WebView version. The Default shared profile remains saved inside the app."
                )
            )
        }
        val id = "prof_${UUID.randomUUID().toString().take(8)}"
        val created = InAppBrowserProfile(
            id = id,
            displayName = cleanName,
            webViewProfileName = "inapp_$id",
            isBuiltIn = false
        )
        runCatching { ProfileStore.getInstance().getOrCreateProfile(created.webViewProfileName) }
        val updated = _profiles.value + created
        _profiles.value = updated
        _activeProfile.value = created
        persistState(updated, created.id)
        return Result.success(created)
    }

    suspend fun selectProfile(profileId: String): InAppBrowserProfile {
        val target = _profiles.value.firstOrNull { it.id == profileId } ?: builtInDefault
        _activeProfile.value = target
        settingsDataStore.updateActiveInAppProfile(target.id)
        return target
    }

    suspend fun deleteProfile(profileId: String): Boolean {
        val target = _profiles.value.firstOrNull { it.id == profileId } ?: return false
        if (target.isBuiltIn) return false
        val remaining = _profiles.value.filterNot { it.id == profileId }
        _profiles.value = remaining
        val nextActive = if (_activeProfile.value.id == profileId) builtInDefault else _activeProfile.value
        _activeProfile.value = nextActive
        if (isMultiProfileSupported && target.webViewProfileName != Profile.DEFAULT_PROFILE_NAME) {
            runCatching { ProfileStore.getInstance().deleteProfile(target.webViewProfileName) }
        }
        persistState(remaining, nextActive.id)
        return true
    }

    fun inspectSavedDomainSessions(urls: List<String>, profileName: String = _activeProfile.value.webViewProfileName): List<DomainSessionStatus> {
        val cookieMgr = resolveCookieManager(profileName) ?: return emptyList()
        val seenHosts = LinkedHashSet<String>()
        val results = mutableListOf<DomainSessionStatus>()

        urls.forEach { rawUrl ->
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return@forEach
            val scheme = uri.scheme?.lowercase() ?: return@forEach
            if (scheme != "http" && scheme != "https") return@forEach
            val host = uri.host?.lowercase() ?: return@forEach
            if (!seenHosts.add(host)) return@forEach

            val origin = "$scheme://$host"
            val cookieHeader = runCatching { cookieMgr.getCookie(origin) }.getOrNull().orEmpty()
            val count = if (cookieHeader.isBlank()) {
                0
            } else {
                cookieHeader.split(";").count { it.trim().isNotEmpty() }
            }
            results.add(
                DomainSessionStatus(
                    domain = host,
                    originUrl = origin,
                    cookieCount = count,
                    hasActiveCookies = count > 0
                )
            )
        }
        return results
    }

    fun clearDomainCookies(originUrl: String, profileName: String = _activeProfile.value.webViewProfileName) {
        val cookieMgr = resolveCookieManager(profileName) ?: return
        val raw = runCatching { cookieMgr.getCookie(originUrl) }.getOrNull().orEmpty()
        if (raw.isBlank()) return
        val uri = runCatching { URI(originUrl) }.getOrNull()
        val host = uri?.host.orEmpty()
        raw.split(";").forEach { pair ->
            val name = pair.substringBefore("=").trim()
            if (name.isNotEmpty()) {
                cookieMgr.setCookie(originUrl, "$name=; Max-Age=0; Path=/")
                if (host.isNotEmpty()) {
                    cookieMgr.setCookie(originUrl, "$name=; Domain=$host; Max-Age=0; Path=/")
                }
            }
        }
        cookieMgr.flush()
    }

    fun flushCookies(profileName: String = _activeProfile.value.webViewProfileName) {
        runCatching { resolveCookieManager(profileName)?.flush() }
    }

    private fun resolveCookieManager(profileName: String): CookieManager? {
        return runCatching {
            if (isMultiProfileSupported && profileName != Profile.DEFAULT_PROFILE_NAME) {
                ProfileStore.getInstance().getOrCreateProfile(profileName).cookieManager
            } else {
                CookieManager.getInstance()
            }
        }.getOrNull()
    }

    private suspend fun persistState(allProfiles: List<InAppBrowserProfile>, activeId: String) {
        val customOnly = allProfiles.filterNot { it.isBuiltIn }
        settingsDataStore.saveInAppProfiles(json.encodeToString(customOnly), activeId)
    }

    companion object {
        const val DEFAULT_PROFILE_ID = "default"
    }
}
