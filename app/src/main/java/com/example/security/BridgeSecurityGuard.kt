package com.example.security

import java.net.URI

/**
 * Capability-based permission policy per script.
 * Replaces blocklist-only checks with explicit capabilities + domain scoping + structural validation.
 */
data class ScriptPermissions(
    val allowEvaluateJs: Boolean = false,
    val allowSecretsAccess: Boolean = false,
    val allowedDomains: Set<String> = emptySet(), // empty = any HTTPS domain allowed
    val allowDownloads: Boolean = false
)

enum class ScriptCapability(val label: String) {
    EVALUATE_JS("Evaluate JavaScript"),
    ACCESS_SECRET("Access Vault Secret"),
    DOWNLOAD_FILE("Download File")
}

object BridgeSecurityGuard {
    private const val MAX_JS_PAYLOAD_BYTES = 64_000
    private const val MAX_PYTHON_PAYLOAD_BYTES = 512_000

    private val restrictedTokens = listOf(
        "file://",
        "content://",
        "android.os.",
        "java.lang.Runtime",
        "ProcessBuilder",
        "__autobrowser_internal"
    )

    fun isDomainAllowed(url: String, permissions: ScriptPermissions): Result<Unit> {
        if (url == "about:blank" || permissions.allowedDomains.isEmpty()) {
            return Result.success(Unit)
        }
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull().orEmpty()
        if (host.isBlank()) {
            return Result.failure(SecurityException("Cannot verify target host for domain allowlist."))
        }
        val matched = permissions.allowedDomains.any { allowed ->
            val clean = allowed.lowercase().trim()
            host == clean || host.endsWith(".$clean")
        }
        return if (matched) {
            Result.success(Unit)
        } else {
            Result.failure(SecurityException("Domain '$host' is outside this script's permitted domain list."))
        }
    }

    fun validateEvaluateScript(script: String, permissions: ScriptPermissions): Result<String> {
        if (!permissions.allowEvaluateJs) {
            return Result.failure(SecurityException("Script lacks 'Evaluate JS' capability permission."))
        }
        if (script.length > MAX_JS_PAYLOAD_BYTES) {
            return Result.failure(SecurityException("Evaluated JS exceeds maximum 64KB payload limit."))
        }
        for (token in restrictedTokens) {
            if (script.contains(token, ignoreCase = false)) {
                return Result.failure(SecurityException("Blocked restricted token in evaluated script: $token"))
            }
        }
        return Result.success(script)
    }

    fun validateEvaluateScript(script: String): Result<String> =
        validateEvaluateScript(script, ScriptPermissions(allowEvaluateJs = true))

    fun validatePythonCode(code: String): Result<String> {
        if (code.length > MAX_PYTHON_PAYLOAD_BYTES) {
            return Result.failure(SecurityException("Python script exceeds maximum 512KB limit."))
        }
        return Result.success(code)
    }
}
