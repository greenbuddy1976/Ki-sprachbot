package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.ThemeMode
import com.example.core.configureAppCheck
import com.example.ui.StimmKiApp
import com.example.ui.StimmKiViewModel
import com.example.ui.theme.StimmKiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any UI or Firebase operations.
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            val viewModel: StimmKiViewModel = viewModel()
            val state by viewModel.uiState.collectAsStateWithLifecycle()

            val darkTheme = when (state.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }

            StimmKiTheme(darkTheme = darkTheme) {
                StimmKiApp(
                    state = state,
                    viewModel = viewModel
                )
            }
        }
    }
}
