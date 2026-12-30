package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.LifecycleStartEffect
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

            LifecycleStartEffect(viewModel) {
                viewModel.onAppReturned()
                onStopOrDispose { viewModel.onAppLeft() }
            }

            val darkTheme = when (state.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
            }

            // Otherwise the status bar icons would be black on black when the phone is in light mode.
            LaunchedEffect(darkTheme) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }

            val baseDensity = LocalDensity.current
            val effectiveDensity = if (state.largeTextMode) {
                Density(
                    density = baseDensity.density,
                    fontScale = (baseDensity.fontScale * 1.24f).coerceAtMost(1.8f)
                )
            } else {
                baseDensity
            }

            CompositionLocalProvider(LocalDensity provides effectiveDensity) {
                StimmKiTheme(darkTheme = darkTheme) {
                    StimmKiApp(
                        state = state,
                        viewModel = viewModel
                    )
                }
            }
        }
    }
}
