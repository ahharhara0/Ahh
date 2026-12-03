package com.example.auth

import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.example.storage.SettingsDataStore
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume

/**
 * Official Google Credential Manager + Google Identity AuthorizationClient manager.
 *
 * Strictly separates App Google Account state from WebView browser cookies/LocalStorage:
 * signing in, switching accounts, signing out, or revoking scopes never modifies WebView storage.
 */
class GoogleAuthManager(
    private val appContext: Context,
    private val accountStore: GoogleAccountStore,
    private val settingsDataStore: SettingsDataStore
) {
    private val credentialManager by lazy { CredentialManager.create(appContext) }

    private val _uiState = MutableStateFlow<GoogleSignInUiState>(GoogleSignInUiState.SignedOut)
    val uiState: StateFlow<GoogleSignInUiState> = _uiState.asStateFlow()

    suspend fun restoreSavedSession() {
        val saved = withContext(Dispatchers.IO) { accountStore.loadSession() }
        if (saved == null) {
            _uiState.value = GoogleSignInUiState.SignedOut
            return
        }
        if (saved.isIdTokenExpired()) {
            _uiState.value = GoogleSignInUiState.Error(
                error = GoogleAuthError.SessionExpired,
                fallbackSession = saved
            )
        } else {
            _uiState.value = GoogleSignInUiState.SignedIn(saved)
        }
    }

    suspend fun resolveWebClientId(): String {
        val fromSettings = settingsDataStore.settingsFlow.first().googleWebClientId.trim()
        if (fromSettings.isNotEmpty()) return fromSettings
        return appContext.getString(R.string.google_web_client_id).trim()
    }

    /**
     * Interactive "Sign in with Google" button flow using GetSignInWithGoogleOption.
     * Displays the official Google account picker dialog for device accounts.
     */
    suspend fun signInWithGoogleButton(activityContext: Context): Result<GoogleAccountSession> {
        val webClientId = resolveWebClientId()
        val validation = GoogleOAuthPolicyHelper.validateWebClientId(webClientId)
        if (validation.isFailure) {
            val err = GoogleAuthError.NotConfigured(
                validation.exceptionOrNull()?.message ?: "Web Client ID required."
            )
            _uiState.value = GoogleSignInUiState.Error(err, currentSessionOrNull())
            return Result.failure(IllegalStateException(err.userMessage))
        }

        _uiState.value = GoogleSignInUiState.Loading
        val option = GetSignInWithGoogleOption.Builder(validation.getOrThrow())
            .setNonce(GoogleOAuthPolicyHelper.generateSecureNonce())
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()

        return executeCredentialRequest(activityContext, request)
    }

    /**
     * One-Tap Bottom Sheet flow using GetGoogleIdOption.
     * Attempts authorized accounts first, then widens to all Google accounts if none authorized yet.
     */
    suspend fun signInWithOneTap(activityContext: Context): Result<GoogleAccountSession> {
        val webClientId = resolveWebClientId()
        val validation = GoogleOAuthPolicyHelper.validateWebClientId(webClientId)
        if (validation.isFailure) {
            val err = GoogleAuthError.NotConfigured(
                validation.exceptionOrNull()?.message ?: "Web Client ID required."
            )
            _uiState.value = GoogleSignInUiState.Error(err, currentSessionOrNull())
            return Result.failure(IllegalStateException(err.userMessage))
        }

        _uiState.value = GoogleSignInUiState.Loading
        val clientId = validation.getOrThrow()

        val authorizedFirst = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setAutoSelectEnabled(true)
            .setServerClientId(clientId)
            .setNonce(GoogleOAuthPolicyHelper.generateSecureNonce())
            .build()

        val firstReq = GetCredentialRequest.Builder().addCredentialOption(authorizedFirst).build()
        val firstRes = executeCredentialRequest(activityContext, firstReq, emitNoCredentialError = false)
        if (firstRes.isSuccess || _uiState.value is GoogleSignInUiState.Error &&
            (_uiState.value as GoogleSignInUiState.Error).error == GoogleAuthError.UserCancelled
        ) {
            return firstRes
        }

        // Fallback to all available Google accounts on device
        val allAccounts = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .setServerClientId(clientId)
            .setNonce(GoogleOAuthPolicyHelper.generateSecureNonce())
            .build()

        val fallbackReq = GetCredentialRequest.Builder().addCredentialOption(allAccounts).build()
        return executeCredentialRequest(activityContext, fallbackReq)
    }

    /**
     * Clears active Credential Manager session and launches the account selector so user can pick another account.
     * Does NOT alter WebView cookies or browsing sessions.
     */
    suspend fun switchAccount(activityContext: Context): Result<GoogleAccountSession> {
        clearCredentialStateOnly()
        return signInWithGoogleButton(activityContext)
    }

    /**
     * Signs out of the app Google account via CredentialManager.clearCredentialState()
     * and clears encrypted local session tokens. WebView sessions remain untouched.
     */
    suspend fun signOut() {
        val prev = currentSessionOrNull()
        clearCredentialStateOnly()
        withContext(Dispatchers.IO) { accountStore.clearSession(prev) }
        _uiState.value = GoogleSignInUiState.SignedOut
    }

    /**
     * Revokes granted OAuth access token via Google's official RFC 7009 revocation endpoint
     * (no Client Secret required for native Android tokens) and clears Credential Manager state.
     */
    suspend fun revokePermissionsAndSignOut(): Result<Unit> {
        val prev = currentSessionOrNull()
        val tokenToRevoke = prev?.accessToken
        val revokeOutcome = if (!tokenToRevoke.isNullOrBlank()) {
            withContext(Dispatchers.IO) { revokeTokenRemotely(tokenToRevoke) }
        } else {
            Result.success(Unit)
        }
        clearCredentialStateOnly()
        withContext(Dispatchers.IO) { accountStore.clearSession(prev) }
        _uiState.value = GoogleSignInUiState.SignedOut
        return revokeOutcome
    }

    /**
     * Incremental, least-privilege Google API scope authorization (Drive / Gmail / YouTube read-only)
     * via official Google Identity AuthorizationClient.
     */
    suspend fun authorizeServiceScopes(
        activityContext: Context,
        scopes: List<GoogleServiceScope>,
        resolutionLauncher: ActivityResultLauncher<IntentSenderRequest>
    ): Result<GoogleAccountSession> {
        val current = currentSessionOrNull()
            ?: return Result.failure(IllegalStateException("Sign in with Google first before authorizing API scopes."))
        if (scopes.isEmpty()) return Result.success(current)

        val scopeList = scopes.map { Scope(it.scopeUri) }
        val authReq = AuthorizationRequest.builder()
            .setRequestedScopes(scopeList)
            .build()

        return suspendCancellableCoroutine { cont ->
            Identity.getAuthorizationClient(activityContext)
                .authorize(authReq)
                .addOnSuccessListener { result ->
                    if (result.hasResolution()) {
                        val pendingIntent = result.pendingIntent
                        if (pendingIntent != null) {
                            resolutionLauncher.launch(
                                IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                            )
                            if (cont.isActive) cont.resume(Result.success(current))
                        } else {
                            val err = GoogleAuthError.PermissionDenied("Missing consent resolution intent.")
                            _uiState.value = GoogleSignInUiState.Error(err, current)
                            if (cont.isActive) cont.resume(Result.failure(IllegalStateException(err.userMessage)))
                        }
                    } else {
                        val updated = current.copy(
                            accessToken = result.accessToken,
                            accessTokenExpiresAtMs = System.currentTimeMillis() + ACCESS_TOKEN_TTL_MS,
                            grantedScopes = current.grantedScopes + scopes.map { it.scopeUri }
                        )
                        _uiState.value = GoogleSignInUiState.SignedIn(updated)
                        if (cont.isActive) cont.resume(Result.success(updated))
                    }
                }
                .addOnFailureListener { exc ->
                    val err = mapPlayApiException(exc)
                    _uiState.value = GoogleSignInUiState.Error(err, current)
                    if (cont.isActive) cont.resume(Result.failure(exc))
                }
        }
    }

    suspend fun handleAuthorizationIntentResult(
        data: Intent?,
        requestedScopes: List<GoogleServiceScope>
    ): Result<GoogleAccountSession> {
        val current = currentSessionOrNull()
            ?: return Result.failure(IllegalStateException("No signed-in Google account."))
        return try {
            val result = Identity.getAuthorizationClient(appContext).getAuthorizationResultFromIntent(data)
            val granted = result.grantedScopes.toSet().ifEmpty { requestedScopes.map { it.scopeUri }.toSet() }
            val updated = current.copy(
                accessToken = result.accessToken,
                accessTokenExpiresAtMs = if (!result.accessToken.isNullOrBlank()) {
                    System.currentTimeMillis() + ACCESS_TOKEN_TTL_MS
                } else null,
                grantedScopes = current.grantedScopes + granted
            )
            withContext(Dispatchers.IO) { accountStore.saveSession(updated) }
            _uiState.value = GoogleSignInUiState.SignedIn(updated)
            Result.success(updated)
        } catch (apiEx: ApiException) {
            val err = mapPlayApiException(apiEx)
            _uiState.value = GoogleSignInUiState.Error(err, current)
            Result.failure(apiEx)
        } catch (t: Throwable) {
            val err = GoogleAuthError.PermissionDenied(t.message ?: "Authorization cancelled or failed.")
            _uiState.value = GoogleSignInUiState.Error(err, current)
            Result.failure(t)
        }
    }

    suspend fun persistUpdatedSession(session: GoogleAccountSession) {
        withContext(Dispatchers.IO) { accountStore.saveSession(session) }
        _uiState.value = GoogleSignInUiState.SignedIn(session)
    }

    fun clearError() {
        val cur = currentSessionOrNull()
        _uiState.value = if (cur != null) {
            GoogleSignInUiState.SignedIn(cur)
        } else {
            GoogleSignInUiState.SignedOut
        }
    }

    private suspend fun executeCredentialRequest(
        activityContext: Context,
        request: GetCredentialRequest,
        emitNoCredentialError: Boolean = true
    ): Result<GoogleAccountSession> {
        val prev = currentSessionOrNull()
        // Wrap Activity context in MutableContextWrapper as recommended by Android Credential Manager docs
        val mutableContext = MutableContextWrapper(activityContext)
        return try {
            val response: GetCredentialResponse = credentialManager.getCredential(
                context = mutableContext,
                request = request
            )
            val session = extractGoogleSession(response, prev)
            withContext(Dispatchers.IO) { accountStore.saveSession(session) }
            _uiState.value = GoogleSignInUiState.SignedIn(session)
            Result.success(session)
        } catch (e: GetCredentialCancellationException) {
            _uiState.value = GoogleSignInUiState.Error(GoogleAuthError.UserCancelled, prev)
            Result.failure(e)
        } catch (e: NoCredentialException) {
            if (emitNoCredentialError) {
                _uiState.value = GoogleSignInUiState.Error(GoogleAuthError.NoGoogleAccount, prev)
            }
            Result.failure(e)
        } catch (e: GetCredentialUnsupportedException) {
            val err = GoogleAuthError.ProviderUnavailable(
                "Credential Manager is unsupported or disabled on this device: ${e.message}"
            )
            _uiState.value = GoogleSignInUiState.Error(err, prev)
            Result.failure(e)
        } catch (e: GetCredentialProviderConfigurationException) {
            val err = GoogleAuthError.ProviderUnavailable(
                "Google Play Services Credential Provider unavailable on this device."
            )
            _uiState.value = GoogleSignInUiState.Error(err, prev)
            Result.failure(e)
        } catch (e: GetCredentialInterruptedException) {
            val err = GoogleAuthError.NetworkOrPlayServicesError(
                "Sign-in was interrupted. Please try again."
            )
            _uiState.value = GoogleSignInUiState.Error(err, prev)
            Result.failure(e)
        } catch (e: GetCredentialException) {
            val err = GoogleAuthError.NetworkOrPlayServicesError(
                e.message ?: "Google Sign-In failed (${e.javaClass.simpleName})."
            )
            _uiState.value = GoogleSignInUiState.Error(err, prev)
            Result.failure(e)
        } catch (e: GoogleIdTokenParsingException) {
            val err = GoogleAuthError.TokenParseError("Invalid Google ID token format: ${e.message}")
            _uiState.value = GoogleSignInUiState.Error(err, prev)
            Result.failure(e)
        } catch (t: Throwable) {
            val err = GoogleAuthError.NetworkOrPlayServicesError(t.message ?: "Unexpected sign-in error.")
            _uiState.value = GoogleSignInUiState.Error(err, prev)
            Result.failure(t)
        }
    }

    private fun extractGoogleSession(
        response: GetCredentialResponse,
        previous: GoogleAccountSession?
    ): GoogleAccountSession {
        val cred = response.credential
        if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
            val email = googleCred.id
            val sameAccount = previous?.email.equals(email, ignoreCase = true)
            return GoogleAccountSession(
                email = email,
                displayName = googleCred.displayName ?: email.substringBefore("@"),
                givenName = googleCred.givenName,
                familyName = googleCred.familyName,
                photoUrl = googleCred.profilePictureUri?.toString(),
                idToken = googleCred.idToken,
                idTokenExpiresAtMs = GoogleOAuthPolicyHelper.parseJwtExpirationMs(googleCred.idToken),
                accessToken = if (sameAccount) previous?.accessToken else null,
                accessTokenExpiresAtMs = if (sameAccount) previous?.accessTokenExpiresAtMs else null,
                grantedScopes = if (sameAccount) previous?.grantedScopes.orEmpty() else emptySet(),
                signedInAtMs = System.currentTimeMillis()
            )
        }
        throw IllegalStateException("Unexpected credential type returned by Credential Manager.")
    }

    private suspend fun clearCredentialStateOnly() {
        runCatching {
            withTimeoutOrNull(1_500L) {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            }
        }.onFailure { err ->
            if (err !is ClearCredentialException) {
                // Non-fatal fallback
            }
        }
    }

    private fun revokeTokenRemotely(token: String): Result<Unit> = runCatching {
        val url = URL("https://oauth2.googleapis.com/revoke")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 8_000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        try {
            val body = "token=${URLEncoder.encode(token, "UTF-8")}".toByteArray(Charsets.UTF_8)
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            if (code !in 200..299) {
                error("Google OAuth revocation returned HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun mapPlayApiException(exc: Exception): GoogleAuthError {
        val msg = exc.message ?: exc.javaClass.simpleName
        return if (msg.contains("cancel", ignoreCase = true) || msg.contains("16")) {
            GoogleAuthError.PermissionDenied("Authorization was denied or cancelled by user.")
        } else if (msg.contains("network", ignoreCase = true) || msg.contains("7")) {
            GoogleAuthError.NetworkOrPlayServicesError("Network error communicating with Google Play Services.")
        } else {
            GoogleAuthError.PermissionDenied("Google authorization failed: $msg")
        }
    }

    fun currentSessionOrNull(): GoogleAccountSession? = when (val st = _uiState.value) {
        is GoogleSignInUiState.SignedIn -> st.session
        is GoogleSignInUiState.Error -> st.fallbackSession
        else -> null
    }

    companion object {
        // Google OAuth access tokens expire after 1 hour; mark stale at 55 minutes.
        private const val ACCESS_TOKEN_TTL_MS = 55 * 60 * 1000L
    }
}
