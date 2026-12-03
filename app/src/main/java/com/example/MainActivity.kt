package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.screens.AutoBrowserMainScreen
import com.example.ui.theme.AutoBrowserTheme
import com.example.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingOAuthIntent(intent)
        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            AutoBrowserTheme(
                themePreference = settings.theme,
                languagePreference = settings.language
            ) {
                AutoBrowserMainScreen(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingOAuthIntent(intent)
    }

    private fun handleIncomingOAuthIntent(intent: Intent?) {
        val dataUri = intent?.dataString ?: return
        viewModel.handleOAuthRedirectUri(dataUri)
    }
}
