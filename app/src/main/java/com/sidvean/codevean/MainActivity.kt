package com.sidvean.codevean

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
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
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.runtime.AppUpdateNotificationHelper
import com.sidvean.codevean.core.data.runtime.BugReportHelper
import com.sidvean.codevean.core.data.workspace.ExternalFileIntentHandler
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.core.navigation.CodeveanAppShell
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import com.sidvean.codevean.feature.social.SocialQrCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

sealed interface CopilotAuthCallbackResult {
    data class Success(val token: String) : CopilotAuthCallbackResult
    data class Error(val message: String) : CopilotAuthCallbackResult
}

class MainActivity : ComponentActivity() {

    private val pendingBackgroundJobId = MutableStateFlow<String?>(null)
    private val pendingWorkflowRunId = MutableStateFlow<Long?>(null)
    private val pendingCopilotAuthMessage = MutableStateFlow<String?>(null)
    private val pendingPublicProfileHandle = MutableStateFlow<String?>(null)
    private val pendingOpenUpdatePopup = MutableStateFlow(false)
    private val pendingCrashReport = MutableStateFlow<String?>(null)
    private val pendingExternalFileUri = MutableStateFlow<Uri?>(null)
    private val pendingExternalFileMimeType = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        restorePendingState(savedInstanceState)
        lifecycleScope.launch(Dispatchers.IO) {
            CodeveanMessagingService.ensureNotificationChannel(applicationContext)
            AppUpdateNotificationHelper.ensureNotificationChannel(applicationContext)
            val diskReport = BugReportHelper.readLastCrashReport(applicationContext.filesDir)
            if (!diskReport.isNullOrBlank()) {
                pendingCrashReport.value = diskReport
            }
        }
        extractBackgroundJobId(intent)
        extractWorkflowRunId(intent)
        extractOpenUpdatePopup(intent)
        handleCopilotAuthDeepLink(intent)
        handlePublicProfileDeepLink(intent)
        extractExternalFileIntent(intent)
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
            val activeCopilotAuthMessage by pendingCopilotAuthMessage.collectAsStateWithLifecycle()
            val activePublicProfileHandle by pendingPublicProfileHandle.collectAsStateWithLifecycle()
            val activeOpenUpdatePopup by pendingOpenUpdatePopup.collectAsStateWithLifecycle()
            val activeCrashReport by pendingCrashReport.collectAsStateWithLifecycle()
            val activeExternalFileUri by pendingExternalFileUri.collectAsStateWithLifecycle()
            val activeExternalFileMimeType by pendingExternalFileMimeType.collectAsStateWithLifecycle()
            CodeveanTheme(
                themeFamily = settings.themeFamily,
                themeSurfaceMode = settings.themeSurfaceMode
            ) {
                CodeveanAppShell(
                    appContainer = appContainer,
                    pendingBackgroundJobId = activeBackgroundJobId,
                    onConsumePendingBackgroundJobId = { pendingBackgroundJobId.value = null },
                    pendingWorkflowRunId = activeWorkflowRunId,
                    onConsumePendingWorkflowRunId = { pendingWorkflowRunId.value = null },
                    pendingCopilotAuthMessage = activeCopilotAuthMessage,
                    onConsumePendingCopilotAuthMessage = { pendingCopilotAuthMessage.value = null },
                    pendingPublicProfileHandle = activePublicProfileHandle,
                    onConsumePendingPublicProfileHandle = { pendingPublicProfileHandle.value = null },
                    pendingOpenUpdatePopup = activeOpenUpdatePopup,
                    onConsumePendingOpenUpdatePopup = { pendingOpenUpdatePopup.value = false },
                    pendingExternalFileUri = activeExternalFileUri,
                    pendingExternalFileMimeType = activeExternalFileMimeType,
                    onConsumePendingExternalFile = {
                        pendingExternalFileUri.value = null
                        pendingExternalFileMimeType.value = null
                    },
                    pendingCrashReport = activeCrashReport,
                    onReportCrashReport = { report ->
                        BugReportHelper.openBugReport(
                            context = this@MainActivity,
                            area = "App Crash",
                            errorDetails = report,
                            summaryTitle = "Uncaught app crash"
                        )
                        pendingCrashReport.value = null
                        lifecycleScope.launch(Dispatchers.IO) {
                            BugReportHelper.clearLastCrashReport(applicationContext.filesDir)
                        }
                    },
                    onDismissCrashReport = {
                        pendingCrashReport.value = null
                        lifecycleScope.launch(Dispatchers.IO) {
                            BugReportHelper.clearLastCrashReport(applicationContext.filesDir)
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractBackgroundJobId(intent)
        extractWorkflowRunId(intent)
        extractOpenUpdatePopup(intent)
        handleCopilotAuthDeepLink(intent)
        handlePublicProfileDeepLink(intent)
        extractExternalFileIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingBackgroundJobId.value?.let { outState.putString(STATE_PENDING_BACKGROUND_JOB_ID, it) }
        pendingWorkflowRunId.value?.let { outState.putLong(STATE_PENDING_WORKFLOW_RUN_ID, it) }
        pendingCopilotAuthMessage.value?.let { outState.putString(STATE_PENDING_COPILOT_AUTH_MESSAGE, it) }
        pendingPublicProfileHandle.value?.let { outState.putString(STATE_PENDING_PUBLIC_PROFILE_HANDLE, it) }
        outState.putBoolean(STATE_PENDING_OPEN_UPDATE_POPUP, pendingOpenUpdatePopup.value)
        pendingCrashReport.value?.let { outState.putString(STATE_PENDING_CRASH_REPORT, it) }
        pendingExternalFileUri.value?.let { outState.putParcelable(STATE_PENDING_EXTERNAL_FILE_URI, it) }
        pendingExternalFileMimeType.value?.let { outState.putString(STATE_PENDING_EXTERNAL_FILE_MIME, it) }
    }

    private fun restorePendingState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) return
        savedInstanceState.getString(STATE_PENDING_BACKGROUND_JOB_ID)
            ?.takeIf { it.isNotBlank() }
            ?.let { pendingBackgroundJobId.value = it }
        savedInstanceState.getLong(STATE_PENDING_WORKFLOW_RUN_ID, -1L)
            .takeIf { it > 0L }
            ?.let { pendingWorkflowRunId.value = it }
        savedInstanceState.getString(STATE_PENDING_COPILOT_AUTH_MESSAGE)
            ?.takeIf { it.isNotBlank() }
            ?.let { pendingCopilotAuthMessage.value = it }
        savedInstanceState.getString(STATE_PENDING_PUBLIC_PROFILE_HANDLE)
            ?.takeIf { it.isNotBlank() }
            ?.let { pendingPublicProfileHandle.value = it }
        if (savedInstanceState.getBoolean(STATE_PENDING_OPEN_UPDATE_POPUP, false)) {
            pendingOpenUpdatePopup.value = true
        }
        savedInstanceState.getString(STATE_PENDING_CRASH_REPORT)
            ?.takeIf { it.isNotBlank() }
            ?.let { pendingCrashReport.value = it }
        val restoredUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            savedInstanceState.getParcelable(STATE_PENDING_EXTERNAL_FILE_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            savedInstanceState.getParcelable(STATE_PENDING_EXTERNAL_FILE_URI) as? Uri
        }
        if (restoredUri != null) {
            pendingExternalFileUri.value = restoredUri
            pendingExternalFileMimeType.value = savedInstanceState.getString(STATE_PENDING_EXTERNAL_FILE_MIME)
        }
    }

    override fun onResume() {
        super.onResume()
        val appContainer = (application as CodeveanApplication).appContainer
        lifecycleScope.launch(Dispatchers.IO) {
            appContainer.authRepository.consumePendingAuthResult()
        }
    }

    private fun handleCopilotAuthDeepLink(intent: Intent?) {
        val dataUri = intent?.data ?: return
        if (!dataUri.scheme.equals(COPILOT_AUTH_SCHEME, ignoreCase = true) ||
            !dataUri.host.equals(COPILOT_AUTH_HOST, ignoreCase = true)
        ) {
            return
        }
        // Clear URI immediately so configuration changes do not re-process the OAuth callback.
        intent.data = null
        val rawUri = dataUri.toString()
        val incomingState = extractCopilotAuthStateParam(rawUri)
        if (incomingState.isNullOrBlank()) {
            // Silently ignore/reject deep links missing a state parameter.
            return
        }
        val appContainer = (application as CodeveanApplication).appContainer
        lifecycleScope.launch(Dispatchers.IO) {
            val isValidState = appContainer.settingsRepository.verifyAndConsumeCopilotAuthState(
                incomingState = incomingState
            )
            if (!isValidState) {
                // Silently ignore/reject deep links without a matching active non-expired nonce.
                return@launch
            }
            val result = parseCopilotAuthCallbackUri(
                rawUri = rawUri,
                expectedState = incomingState
            ) ?: return@launch
            when (result) {
                is CopilotAuthCallbackResult.Success -> {
                    runCatching {
                        appContainer.secretVault.saveCopilotBridgeToken(result.token)
                        appContainer.settingsRepository.setSelectedAiProvider(
                            provider = AiProvider.GITHUB_COPILOT,
                            resetModelToDefault = true
                        )
                        appContainer.settingsRepository.setSelectedModelId(
                            AiProvider.GITHUB_COPILOT.defaultModelId
                        )
                    }.onSuccess {
                        pendingCopilotAuthMessage.value = getString(R.string.tools_copilot_connected_snackbar)
                    }.onFailure {
                        pendingCopilotAuthMessage.value = getString(
                            R.string.tools_copilot_auth_error_snackbar,
                            "Unable to store Copilot session securely."
                        )
                    }
                }
                is CopilotAuthCallbackResult.Error -> {
                    pendingCopilotAuthMessage.value = getString(
                        R.string.tools_copilot_auth_error_snackbar,
                        result.message
                    )
                }
            }
        }
    }

    private fun handlePublicProfileDeepLink(intent: Intent?) {
        val dataUri = intent?.data ?: return
        if (!dataUri.scheme.equals("codevean", ignoreCase = true) ||
            !dataUri.host.equals("u", ignoreCase = true)
        ) {
            return
        }
        val handle = SocialQrCodec.parseProfileHandle(dataUri.toString()) ?: return
        intent.data = null
        pendingPublicProfileHandle.value = handle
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

    private fun extractOpenUpdatePopup(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(AppUpdateNotificationHelper.EXTRA_OPEN_UPDATE_POPUP, false)) {
            pendingOpenUpdatePopup.value = true
            intent.removeExtra(AppUpdateNotificationHelper.EXTRA_OPEN_UPDATE_POPUP)
        }
    }

    private fun extractExternalFileIntent(intent: Intent?) {
        val uri = ExternalFileIntentHandler.extractIncomingUri(intent) ?: return
        pendingExternalFileMimeType.value = intent?.type
        pendingExternalFileUri.value = uri
        ExternalFileIntentHandler.clearIncomingUri(intent)
    }

    companion object {
        internal const val STATE_PENDING_BACKGROUND_JOB_ID = "state_pending_background_job_id"
        internal const val STATE_PENDING_WORKFLOW_RUN_ID = "state_pending_workflow_run_id"
        internal const val STATE_PENDING_COPILOT_AUTH_MESSAGE = "state_pending_copilot_auth_message"
        internal const val STATE_PENDING_PUBLIC_PROFILE_HANDLE = "state_pending_public_profile_handle"
        internal const val STATE_PENDING_OPEN_UPDATE_POPUP = "state_pending_open_update_popup"
        internal const val STATE_PENDING_CRASH_REPORT = "state_pending_crash_report"
        internal const val STATE_PENDING_EXTERNAL_FILE_URI = "state_pending_external_file_uri"
        internal const val STATE_PENDING_EXTERNAL_FILE_MIME = "state_pending_external_file_mime"
        internal const val COPILOT_AUTH_SCHEME = "codevean"
        internal const val COPILOT_AUTH_HOST = "copilot-auth"
        private const val MAX_COPILOT_TOKEN_LENGTH = 4096
        private const val MAX_COPILOT_ERROR_LENGTH = 160
        private val TOKEN_REDACTION_REGEX = Regex("(?:cvb1|gh[pousr]_|github_pat_)[0-9A-Za-z._-]{8,}")

        internal fun buildCopilotAuthLaunchUrl(
            baseUrl: String,
            stateNonce: String
        ): String {
            val separator = if (baseUrl.contains('?')) '&' else '?'
            return "$baseUrl${separator}state=$stateNonce"
        }

        internal fun extractCopilotAuthStateParam(rawUri: String?): String? {
            val cleanedUri = rawUri?.trim().orEmpty()
            if (cleanedUri.isEmpty()) return null
            val parsed = runCatching { URI(cleanedUri) }.getOrNull() ?: return null
            if (!parsed.scheme.equals(COPILOT_AUTH_SCHEME, ignoreCase = true) ||
                !parsed.host.equals(COPILOT_AUTH_HOST, ignoreCase = true)
            ) {
                return null
            }
            return parseQueryParams(parsed.rawQuery)["state"]?.trim()?.takeIf { it.isNotEmpty() }
        }

        /**
         * Pure-JVM parser for `codevean://copilot-auth?token=...&state=...` or `?error=...&state=...`
         * callbacks. Requires a matching, non-expired CSRF `state` nonce; returns null for unrelated
         * URIs or any callback without a matching active state nonce. Never logs sensitive tokens.
         */
        internal fun parseCopilotAuthCallbackUri(
            rawUri: String?,
            expectedState: String?,
            stateExpiresAtEpochMs: Long? = null,
            nowEpochMs: Long = System.currentTimeMillis()
        ): CopilotAuthCallbackResult? {
            val cleanedUri = rawUri?.trim().orEmpty()
            if (cleanedUri.isEmpty()) return null
            val parsed = runCatching { URI(cleanedUri) }.getOrNull() ?: return null
            if (!parsed.scheme.equals(COPILOT_AUTH_SCHEME, ignoreCase = true) ||
                !parsed.host.equals(COPILOT_AUTH_HOST, ignoreCase = true)
            ) {
                return null
            }

            val expected = expectedState?.trim().orEmpty()
            if (expected.isEmpty()) return null
            if (stateExpiresAtEpochMs != null && nowEpochMs > stateExpiresAtEpochMs) return null

            val queryParams = parseQueryParams(parsed.rawQuery)
            val incomingState = queryParams["state"]?.trim().orEmpty()
            if (!com.sidvean.codevean.core.data.preferences.SettingsRepository.constantTimeEquals(expected, incomingState)) {
                return null
            }

            val rawError = queryParams["error"]?.trim().orEmpty()
            val rawErrorDescription = queryParams["error_description"]?.trim().orEmpty()
            if (rawError.isNotEmpty() || rawErrorDescription.isNotEmpty()) {
                val combined = rawErrorDescription.ifEmpty { rawError }
                return CopilotAuthCallbackResult.Error(sanitizeAuthError(combined))
            }

            val token = queryParams["token"]?.trim().orEmpty()
            if (token.isEmpty()) {
                return CopilotAuthCallbackResult.Error("Missing authentication token.")
            }
            if (token.length > MAX_COPILOT_TOKEN_LENGTH ||
                token.any { it.isISOControl() || it.isWhitespace() }
            ) {
                return CopilotAuthCallbackResult.Error("Received an invalid authentication token.")
            }
            return CopilotAuthCallbackResult.Success(token)
        }

        private fun parseQueryParams(rawQuery: String?): Map<String, String> {
            if (rawQuery.isNullOrBlank()) return emptyMap()
            val result = linkedMapOf<String, String>()
            rawQuery.split('&').forEach { pair ->
                if (pair.isBlank()) return@forEach
                val idx = pair.indexOf('=')
                val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
                val rawVal = if (idx >= 0) pair.substring(idx + 1) else ""
                val key = decodeQueryComponent(rawKey)
                if (key.isNotEmpty() && key !in result) {
                    result[key] = decodeQueryComponent(rawVal)
                }
            }
            return result
        }

        private fun decodeQueryComponent(component: String): String =
            runCatching {
                URLDecoder.decode(component, StandardCharsets.UTF_8.name())
            }.getOrDefault(component)

        private fun sanitizeAuthError(raw: String): String {
            val cleaned = raw
                .replace(TOKEN_REDACTION_REGEX, "[REDACTED]")
                .filter { !it.isISOControl() }
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(MAX_COPILOT_ERROR_LENGTH)
            return cleaned.ifEmpty { "Authentication was cancelled or failed." }
        }
    }
}
