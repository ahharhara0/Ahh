package com.example.auth

import com.example.security.KeystoreManager
import com.example.security.SensitiveDataRedactor
import com.example.storage.SettingsDataStore
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Hardware-encrypted persistence for the app's GoogleAccountSession using Android Keystore AES-256-GCM.
 * Never persists passwords or Client Secrets, automatically clears expired tokens, and registers
 * active tokens with SensitiveDataRedactor so nothing leaks into automation console logs.
 */
class GoogleAccountStore(
    private val keystoreManager: KeystoreManager,
    private val settingsDataStore: SettingsDataStore
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun saveSession(session: GoogleAccountSession) {
        val serialized = json.encodeToString(session)
        val encrypted = keystoreManager.encrypt(serialized)
        settingsDataStore.saveEncryptedGoogleAccount(
            cipherBase64 = encrypted.cipherTextBase64,
            ivBase64 = encrypted.ivBase64
        )
        registerTokensForRedaction(session)
    }

    suspend fun loadSession(): GoogleAccountSession? {
        val settings = settingsDataStore.settingsFlow.first()
        if (settings.googleAccountCipher.isBlank() || settings.googleAccountIv.isBlank()) {
            return null
        }
        val plain = runCatching {
            keystoreManager.decrypt(settings.googleAccountCipher, settings.googleAccountIv)
        }.getOrNull() ?: return null

        var session = runCatching {
            json.decodeFromString<GoogleAccountSession>(plain)
        }.getOrNull() ?: return null

        val now = System.currentTimeMillis()
        val staleToken = session.accessToken
        if (session.isAccessTokenExpired(now) && staleToken != null) {
            SensitiveDataRedactor.unregisterSecretValue(staleToken)
            session = session.copy(accessToken = null, accessTokenExpiresAtMs = null)
            saveSession(session)
        }
        registerTokensForRedaction(session)
        return session
    }

    suspend fun clearSession(previous: GoogleAccountSession?) {
        previous?.idToken?.let { SensitiveDataRedactor.unregisterSecretValue(it) }
        previous?.accessToken?.let { SensitiveDataRedactor.unregisterSecretValue(it) }
        settingsDataStore.clearEncryptedGoogleAccount()
    }

    private fun registerTokensForRedaction(session: GoogleAccountSession) {
        session.idToken?.takeIf { it.isNotBlank() }?.let { SensitiveDataRedactor.registerSecretValue(it) }
        session.accessToken?.takeIf { it.isNotBlank() }?.let { SensitiveDataRedactor.registerSecretValue(it) }
    }
}
