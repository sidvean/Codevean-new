package com.sidvean.codevean

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.core.navigation.CodeveanAppShell
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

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

    override fun onResume() {
        super.onResume()
        val appContainer = (application as CodeveanApplication).appContainer
        lifecycleScope.launch {
            appContainer.authRepository.consumePendingAuthResult()
        }
    }
}
