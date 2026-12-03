package com.example.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import com.example.security.UrlSecurityPolicy

/**
 * Launches official Android Custom Tabs (or falls back to external browser) for Google OAuth
 * and external website Sign-In flows without spoofing User-Agent or bypassing WebView policies.
 */
object CustomTabsOAuthLauncher {

    fun launch(context: Context, rawUrl: String, toolbarColorArgb: Int = 0xFF0D141C.toInt()): Result<Unit> {
        val decision = UrlSecurityPolicy.evaluateNavigation(rawUrl, httpsOnly = true)
        val safeUrl = when (decision) {
            is UrlSecurityPolicy.UrlDecision.Allowed -> decision.normalizedUrl
            is UrlSecurityPolicy.UrlDecision.RequiresConfirmation -> {
                return Result.failure(SecurityException("Refusing insecure HTTP OAuth URL."))
            }
            is UrlSecurityPolicy.UrlDecision.Blocked -> {
                return Result.failure(SecurityException(decision.reason))
            }
        }

        return runCatching {
            val uri = Uri.parse(safeUrl)
            val colorParams = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(toolbarColorArgb)
                .build()
            val customTabsIntent = CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(colorParams)
                .setShowTitle(true)
                .setUrlBarHidingEnabled(false)
                .build()
            customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            customTabsIntent.launchUrl(context, uri)
        }.recoverCatching {
            // Fallback to system browser if no Custom Tabs provider is installed
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(viewIntent)
        }
    }
}
