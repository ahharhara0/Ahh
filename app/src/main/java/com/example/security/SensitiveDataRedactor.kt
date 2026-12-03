package com.example.security

import java.util.concurrent.CopyOnWriteArraySet

/**
 * Redacts credentials, cookies, tokens, and registered vault secrets from logs and console output.
 */
object SensitiveDataRedactor {
    private val registeredSecrets = CopyOnWriteArraySet<String>()

    private val authHeaderRegex = Regex(
        pattern = "(?i)(authorization|cookie|set-cookie|x-api-key)\\s*[:=]\\s*([^\\s;\\n]+(?:\\s+[^\\s;\\n]+)?)",
        option = RegexOption.MULTILINE
    )
    private val keyValueRegex = Regex(
        pattern = "(?i)(password|passwd|pwd|secret|token|api_key|apikey|access_token|refresh_token|session_id)\\s*[:=]\\s*(['\"]?)([^\\s,'\";\\n]+)\\2"
    )

    fun registerSecretValue(secret: String) {
        if (secret.length >= 4) {
            registeredSecrets.add(secret)
        }
    }

    fun unregisterSecretValue(secret: String) {
        registeredSecrets.remove(secret)
    }

    fun redact(input: String): String {
        if (input.isEmpty()) return input
        var sanitized = authHeaderRegex.replace(input) { match ->
            "${match.groupValues[1]}: [REDACTED]"
        }
        sanitized = keyValueRegex.replace(sanitized) { match ->
            "${match.groupValues[1]}=${match.groupValues[2]}[REDACTED]${match.groupValues[2]}"
        }
        for (secret in registeredSecrets) {
            if (secret.isNotBlank() && sanitized.contains(secret)) {
                sanitized = sanitized.replace(secret, "[REDACTED_SECRET]")
            }
        }
        return sanitized
    }
}
