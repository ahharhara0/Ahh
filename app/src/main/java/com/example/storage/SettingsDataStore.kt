package com.example.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "autobrowser_settings")

enum class ThemePreference { DARK, LIGHT, SYSTEM }
enum class LanguagePreference { SYSTEM, EN, AR }
enum class BackendPreference { WEBVIEW, PLAYWRIGHT_OFFICIAL }

data class AppSettings(
    val theme: ThemePreference = ThemePreference.DARK,
    val language: LanguagePreference = LanguagePreference.SYSTEM,
    val backend: BackendPreference = BackendPreference.WEBVIEW,
    val maxConcurrency: Int = 1,
    val commandTimeoutMs: Long = 15_000L,
    val httpsOnly: Boolean = true,
    val restoreTabsOnLaunch: Boolean = true,
    val autoSaveScripts: Boolean = true,
    val isolateCookiesPerTask: Boolean = true,
    val confirmSensitiveActions: Boolean = true,
    val savedTabsJson: String = "[]",
    val googleWebClientId: String = "",
    val googleAccountCipher: String = "",
    val googleAccountIv: String = ""
)

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val LANGUAGE = stringPreferencesKey("language")
        val BACKEND = stringPreferencesKey("backend")
        val MAX_CONCURRENCY = intPreferencesKey("max_concurrency")
        val COMMAND_TIMEOUT_MS = longPreferencesKey("command_timeout_ms")
        val HTTPS_ONLY = booleanPreferencesKey("https_only")
        val RESTORE_TABS = booleanPreferencesKey("restore_tabs")
        val AUTO_SAVE = booleanPreferencesKey("auto_save")
        val ISOLATE_COOKIES = booleanPreferencesKey("isolate_cookies")
        val CONFIRM_SENSITIVE = booleanPreferencesKey("confirm_sensitive")
        val SAVED_TABS_JSON = stringPreferencesKey("saved_tabs_json")
        val GOOGLE_WEB_CLIENT_ID = stringPreferencesKey("google_web_client_id")
        val GOOGLE_ACCOUNT_CIPHER = stringPreferencesKey("google_account_cipher")
        val GOOGLE_ACCOUNT_IV = stringPreferencesKey("google_account_iv")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            theme = prefs[Keys.THEME]?.let { runCatching { ThemePreference.valueOf(it) }.getOrNull() }
                ?: ThemePreference.DARK,
            language = prefs[Keys.LANGUAGE]?.let { runCatching { LanguagePreference.valueOf(it) }.getOrNull() }
                ?: LanguagePreference.SYSTEM,
            backend = prefs[Keys.BACKEND]?.let { runCatching { BackendPreference.valueOf(it) }.getOrNull() }
                ?: BackendPreference.WEBVIEW,
            maxConcurrency = (prefs[Keys.MAX_CONCURRENCY] ?: 1).coerceIn(1, 4),
            commandTimeoutMs = (prefs[Keys.COMMAND_TIMEOUT_MS] ?: 15_000L).coerceIn(2_000L, 120_000L),
            httpsOnly = prefs[Keys.HTTPS_ONLY] ?: true,
            restoreTabsOnLaunch = prefs[Keys.RESTORE_TABS] ?: true,
            autoSaveScripts = prefs[Keys.AUTO_SAVE] ?: true,
            isolateCookiesPerTask = prefs[Keys.ISOLATE_COOKIES] ?: true,
            confirmSensitiveActions = prefs[Keys.CONFIRM_SENSITIVE] ?: true,
            savedTabsJson = prefs[Keys.SAVED_TABS_JSON] ?: "[]",
            googleWebClientId = prefs[Keys.GOOGLE_WEB_CLIENT_ID] ?: "",
            googleAccountCipher = prefs[Keys.GOOGLE_ACCOUNT_CIPHER] ?: "",
            googleAccountIv = prefs[Keys.GOOGLE_ACCOUNT_IV] ?: ""
        )
    }

    suspend fun updateTheme(theme: ThemePreference) {
        context.dataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun updateLanguage(language: LanguagePreference) {
        context.dataStore.edit { it[Keys.LANGUAGE] = language.name }
    }

    suspend fun updateBackend(backend: BackendPreference) {
        context.dataStore.edit { it[Keys.BACKEND] = backend.name }
    }

    suspend fun updateMaxConcurrency(value: Int) {
        context.dataStore.edit { it[Keys.MAX_CONCURRENCY] = value.coerceIn(1, 4) }
    }

    suspend fun updateCommandTimeoutMs(value: Long) {
        context.dataStore.edit { it[Keys.COMMAND_TIMEOUT_MS] = value.coerceIn(2_000L, 120_000L) }
    }

    suspend fun updateHttpsOnly(enabled: Boolean) {
        context.dataStore.edit { it[Keys.HTTPS_ONLY] = enabled }
    }

    suspend fun updateRestoreTabs(enabled: Boolean) {
        context.dataStore.edit { it[Keys.RESTORE_TABS] = enabled }
    }

    suspend fun updateAutoSave(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SAVE] = enabled }
    }

    suspend fun updateIsolateCookies(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ISOLATE_COOKIES] = enabled }
    }

    suspend fun updateConfirmSensitive(enabled: Boolean) {
        context.dataStore.edit { it[Keys.CONFIRM_SENSITIVE] = enabled }
    }

    suspend fun saveTabsSnapshot(json: String) {
        context.dataStore.edit { it[Keys.SAVED_TABS_JSON] = json }
    }

    suspend fun updateGoogleWebClientId(clientId: String) {
        context.dataStore.edit { it[Keys.GOOGLE_WEB_CLIENT_ID] = clientId.trim() }
    }

    suspend fun saveEncryptedGoogleAccount(cipherBase64: String, ivBase64: String) {
        context.dataStore.edit {
            it[Keys.GOOGLE_ACCOUNT_CIPHER] = cipherBase64
            it[Keys.GOOGLE_ACCOUNT_IV] = ivBase64
        }
    }

    suspend fun clearEncryptedGoogleAccount() {
        context.dataStore.edit {
            it.remove(Keys.GOOGLE_ACCOUNT_CIPHER)
            it.remove(Keys.GOOGLE_ACCOUNT_IV)
        }
    }
}
