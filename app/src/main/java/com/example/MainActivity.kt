package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.data.preferences.CodeveanSettings
import com.example.core.designsystem.CodeveanTheme
import com.example.core.navigation.CodeveanAppShell
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onResume() {
        super.onResume()
        val authRepository = (application as CodeveanApplication).appContainer.authRepository
        lifecycleScope.launch {
            authRepository.resumePendingGitHubAuthResult()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        val appContainer = (application as CodeveanApplication).appContainer
        setContent {
            val settings by appContainer.settingsRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = CodeveanSettings())
            CodeveanTheme(themeMode = settings.themeMode) {
                CodeveanAppShell(appContainer = appContainer)
            }
        }
    }
}
