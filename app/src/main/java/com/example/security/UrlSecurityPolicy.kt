package com.example.security

import java.net.URI
import java.net.URLEncoder

/**
 * Enforces HTTPS-by-default navigation, safe URL schemes, and sensitive script action checks.
 */
object UrlSecurityPolicy {

    sealed class UrlDecision {
        data class Allowed(val normalizedUrl: String) : UrlDecision()
        data class RequiresConfirmation(val normalizedUrl: String, val reason: String) : UrlDecision()
        data class Blocked(val reason: String) : UrlDecision()
    }

    private val allowedSchemes = setOf("https", "http", "about")
    private val blockedSchemes = setOf("file", "content", "javascript", "data", "intent", "market")

    fun evaluateNavigation(rawInput: String, httpsOnly: Boolean): UrlDecision {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return UrlDecision.Blocked("Empty URL")
        }
        if (trimmed == "about:blank") {
            return UrlDecision.Allowed(trimmed)
        }

        val lower = trimmed.lowercase()
        for (scheme in blockedSchemes) {
            if (lower.startsWith("$scheme:")) {
                return UrlDecision.Blocked("Scheme '$scheme:' is blocked for security.")
            }
        }

        val normalized = when {
            lower.startsWith("https://") -> trimmed
            lower.startsWith("http://") -> {
                if (httpsOnly) {
                    "https://" + trimmed.substring(7)
                } else {
                    trimmed
                }
            }
            trimmed.contains(" ") || !trimmed.contains(".") -> {
                val encoded = URLEncoder.encode(trimmed, "UTF-8")
                "https://duckduckgo.com/?q=$encoded"
            }
            else -> "https://$trimmed"
        }

        val uri = runCatching { URI(normalized) }.getOrNull()
            ?: return UrlDecision.Blocked("Malformed URL")

        val scheme = uri.scheme?.lowercase() ?: ""
        if (scheme !in allowedSchemes) {
            return UrlDecision.Blocked("Unsupported URL scheme: $scheme")
        }
        if (scheme == "http" && httpsOnly) {
            return UrlDecision.RequiresConfirmation(
                normalizedUrl = normalized,
                reason = "Unencrypted HTTP connection requested while HTTPS-only is enabled."
            )
        }
        return UrlDecision.Allowed(normalized)
    }

    fun isScriptPermissionRequired(actionName: String, url: String): Boolean {
        return when (actionName) {
            "evaluate", "download", "secret_access" -> true
            "goto" -> url.lowercase().startsWith("http://")
            else -> false
        }
    }
}
