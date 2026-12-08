package com.sidvean.codevean

import android.content.Intent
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
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val pendingBackgroundJobId = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        extractBackgroundJobId(intent)
        val appContainer = (application as CodeveanApplication).appContainer
        setContent {
            val settings by appContainer.settingsRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = CodeveanSettings())
            val activeBackgroundJobId by pendingBackgroundJobId.collectAsStateWithLifecycle()
            CodeveanTheme(themeMode = settings.themeMode) {
                CodeveanAppShell(
                    appContainer = appContainer,
                    pendingBackgroundJobId = activeBackgroundJobId,
                    onConsumePendingBackgroundJobId = { pendingBackgroundJobId.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractBackgroundJobId(intent)
    }

    override fun onResume() {
        super.onResume()
        val appContainer = (application as CodeveanApplication).appContainer
        lifecycleScope.launch {
            appContainer.authRepository.consumePendingAuthResult()
        }
    }

    private fun extractBackgroundJobId(intent: Intent?) {
        val jobId = intent?.getStringExtra(CodeveanMessagingService.EXTRA_BACKGROUND_JOB_ID)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (jobId != null) {
            pendingBackgroundJobId.value = jobId
            intent.removeExtra(CodeveanMessagingService.EXTRA_BACKGROUND_JOB_ID)
        }
    }
}
