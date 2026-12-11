package com.sidvean.codevean

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.core.navigation.CodeveanAppShell
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val pendingBackgroundJobId = MutableStateFlow<String?>(null)
    private val pendingWorkflowRunId = MutableStateFlow<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        lifecycleScope.launch(Dispatchers.IO) {
            CodeveanMessagingService.ensureNotificationChannel(applicationContext)
        }
        extractBackgroundJobId(intent)
        extractWorkflowRunId(intent)
        val appContainer = (application as CodeveanApplication).appContainer
        setContent {
            val settings by appContainer.settingsRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = CodeveanSettings())
            val isLightSurface = settings.themeSurfaceMode == ThemeSurfaceMode.WHITE
            DisposableEffect(isLightSurface) {
                enableEdgeToEdge(
                    statusBarStyle = if (isLightSurface) {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isLightSurface) {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    }
                )
                onDispose {}
            }
            val activeBackgroundJobId by pendingBackgroundJobId.collectAsStateWithLifecycle()
            val activeWorkflowRunId by pendingWorkflowRunId.collectAsStateWithLifecycle()
            CodeveanTheme(
                themeFamily = settings.themeFamily,
                themeSurfaceMode = settings.themeSurfaceMode
            ) {
                CodeveanAppShell(
                    appContainer = appContainer,
                    pendingBackgroundJobId = activeBackgroundJobId,
                    onConsumePendingBackgroundJobId = { pendingBackgroundJobId.value = null },
                    pendingWorkflowRunId = activeWorkflowRunId,
                    onConsumePendingWorkflowRunId = { pendingWorkflowRunId.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractBackgroundJobId(intent)
        extractWorkflowRunId(intent)
    }

    override fun onResume() {
        super.onResume()
        val appContainer = (application as CodeveanApplication).appContainer
        lifecycleScope.launch(Dispatchers.IO) {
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

    private fun extractWorkflowRunId(intent: Intent?) {
        if (intent == null) return
        val runId = if (intent.hasExtra(CodeveanMessagingService.EXTRA_WORKFLOW_RUN_ID)) {
            intent.getLongExtra(CodeveanMessagingService.EXTRA_WORKFLOW_RUN_ID, -1L)
                .takeIf { it > 0L }
                ?: intent.getStringExtra(CodeveanMessagingService.EXTRA_WORKFLOW_RUN_ID)
                    ?.trim()
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
        } else {
            null
        }
        if (runId != null) {
            pendingWorkflowRunId.value = runId
            intent.removeExtra(CodeveanMessagingService.EXTRA_WORKFLOW_RUN_ID)
        }
    }
}
