package com.example.auth

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URI
import java.security.SecureRandom

/**
 * Least-privilege incremental Google API scopes that users can authorize individually
 * via official Google Identity AuthorizationClient.
 */
enum class GoogleServiceScope(
    val scopeUri: String,
    val title: String,
    val description: String
) {
    DRIVE_READONLY(
        scopeUri = "https://www.googleapis.com/auth/drive.readonly",
        title = "Google Drive (Read-only)",
        description = "Read-only metadata & file listing via official Google Drive API."
    ),
    GMAIL_READONLY(
        scopeUri = "https://www.googleapis.com/auth/gmail.readonly",
        title = "Gmail (Read-only)",
        description = "Read-only message access via official Gmail REST API."
    ),
    YOUTUBE_READONLY(
        scopeUri = "https://www.googleapis.com/auth/youtube.readonly",
        title = "YouTube (Read-only)",
        description = "Read-only channel & playlist access via official YouTube Data API."
    )
}

/**
 * App-level Google account session encrypted at rest with Android Keystore AES-256-GCM.
 * Strictly separated from WebView cookies and LocalStorage. Never stores user passwords or Client Secrets.
 */
@Serializable
data class GoogleAccountSession(
    val email: String,
    val displayName: String,
    val givenName: String? = null,
    val familyName: String? = null,
    val subjectId: String? = null,
    val photoUrl: String? = null,
    val idToken: String? = null,
    val idTokenExpiresAtMs: Long? = null,
    val accessToken: String? = null,
    val accessTokenExpiresAtMs: Long? = null,
    val grantedScopes: Set<String> = emptySet(),
    val signedInAtMs: Long = System.currentTimeMillis()
) {
    fun isIdTokenExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        val exp = idTokenExpiresAtMs ?: return false
        return nowMs >= exp
    }

    fun isAccessTokenExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (accessToken.isNullOrBlank()) return true
        val exp = accessTokenExpiresAtMs ?: return true
        return nowMs >= exp
    }

    fun initials(): String {
        val parts = displayName.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return when {
            parts.size >= 2 -> "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> email.take(2).uppercase()
        }
    }
}

sealed class GoogleAuthError(val userMessage: String) {
    data class NotConfigured(val detail: String) : GoogleAuthError(detail)
    data object UserCancelled : GoogleAuthError("Sign-in cancelled by user.")
    data object NoGoogleAccount : GoogleAuthError(
        "No matching Google Account found on this device. Add a Google account in Android Settings or enable Google Sign-in prompts."
    )
    data class PermissionDenied(val detail: String) : GoogleAuthError(detail)
    data object SessionExpired : GoogleAuthError("Google session token expired. Please sign in or refresh authorization.")
    data class ProviderUnavailable(val detail: String) : GoogleAuthError(detail)
    data class NetworkOrPlayServicesError(val detail: String) : GoogleAuthError(detail)
    data class TokenParseError(val detail: String) : GoogleAuthError(detail)
}

sealed interface GoogleSignInUiState {
    data object SignedOut : GoogleSignInUiState
    data object Loading : GoogleSignInUiState
    data class SignedIn(val session: GoogleAccountSession) : GoogleSignInUiState
    data class Error(val error: GoogleAuthError, val fallbackSession: GoogleAccountSession? = null) : GoogleSignInUiState
}

/**
 * Pure Kotlin helper for Google OAuth policies, Custom Tabs routing, App Link callback parsing,
 * Web Client ID validation, and local JWT expiration inspection (pure JVM testable).
 */
object GoogleOAuthPolicyHelper {
    const val OAUTH_REDIRECT_SCHEME = "com.aistudio.autobrowserpro.kxmpzq"
    const val OAUTH_REDIRECT_PATH = "/oauth2redirect"
    const val OAUTH_REDIRECT_URI = "$OAUTH_REDIRECT_SCHEME:$OAUTH_REDIRECT_PATH"

    private val json = Json { ignoreUnknownKeys = true }
    private val secureRandom = SecureRandom()

    private val googleOAuthHostSet = setOf(
        "accounts.google.com",
        "accounts.youtube.com"
    )

    private val googleOAuthPathPrefixes = listOf(
        "/o/oauth2",
        "/signin/oauth",
        "/v3/signin",
        "/servicelogin",
        "/accountchooser",
        "/interactiveLogin"
    )

    /**
     * Detects Google Sign-In / OAuth authentication pages that Google policy restricts inside embedded WebViews.
     * Regular Google Search / Docs / Maps URLs are NOT intercepted so normal browsing works in WebView.
     */
    fun isGoogleOAuthOrSignInUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (host !in googleOAuthHostSet) return false
        val path = (uri.path ?: "").lowercase()
        if (path.isEmpty() || path == "/") return true
        return googleOAuthPathPrefixes.any { prefix -> path.startsWith(prefix.lowercase()) }
    }

    /**
     * Checks whether an incoming Intent URI matches AutoBrowser Pro's registered OAuth Redirect URI.
     */
    fun isOAuthCallbackUri(rawUri: String): Boolean {
        val uri = runCatching { URI(rawUri.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        val ssp = uri.schemeSpecificPart ?: ""
        return scheme == OAUTH_REDIRECT_SCHEME && ssp.startsWith(OAUTH_REDIRECT_PATH)
    }

    data class OAuthRedirectResult(
        val isSuccess: Boolean,
        val error: String?,
        val hasCode: Boolean,
        val state: String?
    )

    fun parseOAuthCallbackUri(rawUri: String): OAuthRedirectResult? {
        if (!isOAuthCallbackUri(rawUri)) return null
        val uri = runCatching { URI(rawUri.trim()) }.getOrNull() ?: return null
        val query = uri.rawQuery.orEmpty()
        val params = query.split("&")
            .filter { it.contains("=") }
            .associate { pair ->
                val idx = pair.indexOf('=')
                pair.substring(0, idx) to pair.substring(idx + 1)
            }
        val err = params["error"]
        val hasCode = !params["code"].isNullOrBlank()
        val state = params["state"]
        return OAuthRedirectResult(
            isSuccess = err.isNullOrBlank(),
            error = err,
            hasCode = hasCode,
            state = state
        )
    }

    fun validateWebClientId(rawClientId: String): Result<String> {
        val trimmed = rawClientId.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(
                IllegalArgumentException(
                    "Google Cloud Web OAuth Client ID is not configured yet. Add it in Account Settings or strings.xml."
                )
            )
        }
        if (!trimmed.endsWith(".apps.googleusercontent.com") || trimmed.length < 30 || trimmed.contains(" ")) {
            return Result.failure(
                IllegalArgumentException(
                    "Invalid Web Client ID format. Expected '<id>.apps.googleusercontent.com' from Google Cloud Console."
                )
            )
        }
        return Result.success(trimmed)
    }

    fun generateSecureNonce(byteLength: Int = 32): String {
        val bytes = ByteArray(byteLength)
        secureRandom.nextBytes(bytes)
        return base64UrlEncode(bytes)
    }

    /**
     * Parses the 'exp' (seconds since epoch) claim from a Google ID JWT locally without verification.
     * Note: Full signature verification happens on a backend relying party server when one is used.
     */
    fun parseJwtExpirationMs(idToken: String): Long? {
        val parts = idToken.split(".")
        if (parts.size < 2) return null
        val payloadBytes = base64UrlDecode(parts[1]) ?: return null
        val payloadStr = runCatching { String(payloadBytes, Charsets.UTF_8) }.getOrNull() ?: return null
        val obj = runCatching { json.parseToJsonElement(payloadStr).jsonObject }.getOrNull() ?: return null
        val expSec = obj["exp"]?.jsonPrimitive?.longOrNull ?: return null
        return expSec * 1000L
    }

    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    internal fun base64UrlEncode(input: ByteArray): String {
        val sb = StringBuilder((input.size * 4 + 2) / 3)
        var i = 0
        while (i < input.size) {
            val b0 = input[i++].toInt() and 0xFF
            val hasB1 = i < input.size
            val b1 = if (hasB1) input[i++].toInt() and 0xFF else 0
            val hasB2 = i < input.size
            val b2 = if (hasB2) input[i++].toInt() and 0xFF else 0
            sb.append(B64_ALPHABET[(b0 ushr 2) and 0x3F])
            sb.append(B64_ALPHABET[((b0 shl 4) or (b1 ushr 4)) and 0x3F])
            if (hasB1) sb.append(B64_ALPHABET[((b1 shl 2) or (b2 ushr 6)) and 0x3F])
            if (hasB2) sb.append(B64_ALPHABET[b2 and 0x3F])
        }
        return sb.toString()
    }

    internal fun base64UrlDecode(input: String): ByteArray? {
        val clean = input.trimEnd('=')
        if (clean.isEmpty()) return ByteArray(0)
        val out = ArrayList<Byte>(clean.length * 3 / 4)
        var acc = 0
        var bits = 0
        for (ch in clean) {
            val v = when (ch) {
                in 'A'..'Z' -> ch.code - 'A'.code
                in 'a'..'z' -> ch.code - 'a'.code + 26
                in '0'..'9' -> ch.code - '0'.code + 52
                '-', '+' -> 62
                '_', '/' -> 63
                else -> return null
            }
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.add(((acc ushr bits) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }
}
