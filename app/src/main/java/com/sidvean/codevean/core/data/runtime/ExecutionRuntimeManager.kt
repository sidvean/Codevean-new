package com.sidvean.codevean.core.data.runtime

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubCodespaceDto
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.projects.WorkspaceProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class ExecutionRuntime(
    val runnerLabel: String,
    val secondTabLabel: String
) {
    C_RUNNER("C Runner", "Runtime Info"),
    CPP_RUNNER("C++ Runner", "Runtime Info"),
    PYTHON_RUNNER("Python Runner", "Runtime Info"),
    JAVA_RUNNER("Java Runner", "Runtime Info"),
    JS_RUNNER("Node.js Runner", "Runtime Info"),
    SQL_RUNNER("SQL Runner", "Runtime Info"),
    WEB_PREVIEW("Live Web Preview", "Live Preview"),
    TEXT_PREVIEW("Text Preview", "Text Preview"),
    MARKDOWN_PREVIEW("Markdown Preview", "Markdown Preview"),
    ANDROID_APK("Android APK Build", "APK Ready")
}

enum class RunnerBackendKind {
    CUSTOM_REMOTE,
    VEANTER_LOCAL,
    BUILT_IN_OFFLINE,
    CODEVEAN_CLOUD
}

data class ResolvedInteractiveRunnerTarget(
    val baseUrl: String,
    val isVeanterLocal: Boolean,
    val isBuiltInOffline: Boolean = false,
    val backendKind: RunnerBackendKind = if (isVeanterLocal) {
        RunnerBackendKind.VEANTER_LOCAL
    } else {
        RunnerBackendKind.CODEVEAN_CLOUD
    }
)

data class WebPreviewHandle(
    val htmlContent: String,
    val baseUrl: String,
    val entryPath: String = "index.html",
    val serverUrl: String? = null
)

data class CodespaceSession(
    val name: String,
    val state: String,
    val webUrl: String,
    val repoSlug: String
) {
    val isAvailable: Boolean
        get() = state.equals("Available", ignoreCase = true)
}

data class CodespaceStartupUpdate(
    val phaseLabel: String,
    val session: CodespaceSession? = null
)

sealed interface CodespaceStartOutcome {
    data class Ready(val session: CodespaceSession) : CodespaceStartOutcome
    data class TimedOut(
        val session: CodespaceSession?,
        val lastState: String,
        val message: String
    ) : CodespaceStartOutcome
    data class Failed(
        val message: String,
        val session: CodespaceSession? = null
    ) : CodespaceStartOutcome
}

data class ErrorFileHint(
    val path: String,
    val line: Int? = null
)

sealed interface AndroidBuildOutcome {
    data class ApkReady(
        val apkFile: File,
        val metadata: ApkMetadata?,
        val runId: Long,
        val runNumber: Int
    ) : AndroidBuildOutcome

    data class BuildFailed(
        val message: String,
        val runId: Long? = null,
        val workflowPath: String? = null
    ) : AndroidBuildOutcome

    data class StillRunning(
        val message: String,
        val runId: Long,
        val runNumber: Int
    ) : AndroidBuildOutcome

    data class NeedsSetup(
        val message: String
    ) : AndroidBuildOutcome
}

sealed interface TermuxExecutionResult {
    data class Completed(
        val exitCode: Int,
        val stdout: String,
        val stderr: String
    ) : TermuxExecutionResult

    data class NotInstalled(
        val message: String
    ) : TermuxExecutionResult

    data class PermissionMissing(
        val message: String
    ) : TermuxExecutionResult

    data class Failure(
        val message: String
    ) : TermuxExecutionResult
}

sealed interface CustomRunnerResult {
    data class Completed(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val timedOut: Boolean = false,
        val streamedLive: Boolean = false
    ) : CustomRunnerResult

    data class Failure(
        val message: String
    ) : CustomRunnerResult
}

/**
 * Live handle for an active interactive WebSocket + PTY session on the Cloud Code Runner.
 */
interface InteractiveCloudRunnerSession {
    fun sendLine(text: String): Boolean
    fun sendRaw(data: String): Boolean
    fun sendEof(): Boolean
    fun stop()
}

internal sealed interface InteractiveRunnerServerFrame {
    data class Status(val message: String) : InteractiveRunnerServerFrame
    data class Output(val data: String, val isError: Boolean = false) : InteractiveRunnerServerFrame
    data class Exit(val exitCode: Int, val timedOut: Boolean = false) : InteractiveRunnerServerFrame
    data class Error(val message: String) : InteractiveRunnerServerFrame
}

/**
 * Coordinates real execution runtimes for Codevean:
 * - Web projects: local sandboxed WebView preview handle
 * - Android Kotlin projects: GitHub Actions workflow dispatch, live step polling, and APK artifact extraction
 * - Cloud Shell: GitHub Codespaces start/create/stop returning trusted HTTPS `web_url`
 * - Custom Cloud Runner: user-configured HTTPS endpoint (`POST /run`, `GET /health`) for C & Python
 * - Termux Bridge (optional): `com.termux.RUN_COMMAND` intent + scoped PendingIntent BroadcastReceiver
 */
class ExecutionRuntimeManager(
    context: Context,
    private val gitHubApiClient: GitHubApiClient,
    private val workspaceFileManager: WorkspaceFileManager,
    private val secretVault: SecretVault,
    private val settingsRepository: SettingsRepository,
    private val okHttpClient: OkHttpClient = defaultCustomRunnerHttpClient(),
    private val offlineRuntimeManager: OfflineRuntimeManager = OfflineRuntimeManager(context),
    private val isSignedInProvider: () -> Boolean = {
        runCatching { FirebaseAuth.getInstance().currentUser != null }.getOrDefault(false)
    }
) {

    private val appContext = context.applicationContext
    private val localWebPreviewServer = LocalWebPreviewServer()

    val apkCacheDir: File
        get() = File(appContext.cacheDir, "apks").apply { mkdirs() }

    fun isBuiltInOfflineAvailable(language: String): Boolean =
        offlineRuntimeManager.supportsLanguage(language)

    fun isUserSignedInForCloudRunner(): Boolean = isSignedInProvider()

    fun isDeviceOnline(): Boolean {
        return runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val activeNetwork = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    // -------------------------------------------------------------------------
    // 0. Dynamic Runtime Resolution (Active File -> Disk Scan -> Project Template)
    // -------------------------------------------------------------------------

    fun resolveRuntime(
        activeFilePath: String?,
        workspaceDir: File,
        projectTemplate: String
    ): ExecutionRuntime = Companion.resolveRuntime(
        activeFilePath = activeFilePath,
        workspaceDir = workspaceDir,
        projectTemplate = projectTemplate
    )

    fun resolveRuntimeFromTemplate(projectTemplate: String): ExecutionRuntime =
        Companion.resolveRuntimeFromTemplate(projectTemplate)

    // -------------------------------------------------------------------------
    // 0b. Custom Cloud Runner (POST /run & GET /health for C / Python)
    // -------------------------------------------------------------------------

    suspend fun getConfiguredCustomRunnerUrl(): String =
        settingsRepository.settingsFlow.first().customRunnerUrl.trim().trimEnd('/')

    /**
     * Executes C or Python source code on the configured Custom Cloud Runner (`POST <base>/run`).
     * Never logs or exposes `custom_runner_token` in Logcat, exceptions, or UI messages.
     */
    suspend fun executeViaCustomRunner(
        language: String,
        code: String,
        stdin: String = "",
        files: Map<String, String> = emptyMap(),
        entry: String = "",
        customRunnerUrlOverride: String? = null,
        workspaceDir: File? = null,
        isSingleFile: Boolean = files.size <= 1,
        onStatus: (String) -> Unit = {}
    ): CustomRunnerResult {
        val settings = settingsRepository.settingsFlow.first()
        val rawUrl = (customRunnerUrlOverride ?: settings.customRunnerUrl.trim().trimEnd('/')).trim()
        val online = isDeviceOnline()
        val isThirdPartyOverride = isCustomThirdPartyRunnerOverride(rawUrl)
        val isSignedIn = isUserSignedInForCloudRunner()

        // Smart 3-tier routing for batch runs too (when no custom third-party URL overrides)
        if (!isThirdPartyOverride &&
            offlineRuntimeManager.supportsLanguage(language) &&
            (!online || (isSingleFile && (settings.preferOfflineRunner || !isSignedIn)))
        ) {
            val offlineResult = offlineRuntimeManager.executeBatch(
                language = language,
                code = code,
                stdin = stdin,
                files = files,
                entry = entry,
                workspaceDir = workspaceDir,
                onStatus = onStatus
            )
            if (offlineResult !is CustomRunnerResult.Failure || !online) {
                return offlineResult
            }
            if (!isSignedIn && isCodeveanCloudRunnerTarget(rawUrl)) {
                return CustomRunnerResult.Failure("${offlineResult.message} $CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE")
            }
            onStatus("${offlineResult.message} Falling back to Codevean Cloud Runner...")
        }

        if (!isSignedIn && isCodeveanCloudRunnerTarget(rawUrl)) {
            return CustomRunnerResult.Failure(CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE)
        }

        if (!online && !isThirdPartyOverride && (rawUrl.isEmpty() || isDefaultCloudRunnerUrl(rawUrl))) {
            return CustomRunnerResult.Failure(OFFLINE_UNAVAILABLE_MESSAGE)
        }

        val effectiveUrl = rawUrl.ifEmpty { DEFAULT_CLOUD_RUNNER_URL }
        val vaultToken = secretVault.getCustomRunnerToken()
        val token = resolveCustomRunnerAuthToken(
            rawUrl = effectiveUrl,
            vaultToken = vaultToken,
            forceRefreshFirebase = false
        )
        val firstResult = executeCustomRunnerHttp(
            okHttpClient = okHttpClient,
            rawUrl = effectiveUrl,
            language = language,
            code = code,
            stdin = stdin,
            files = files,
            entry = entry,
            bearerToken = token,
            onStatus = onStatus
        )
        // If Firebase ID token expired between cache read and server verification, force-refresh once.
        if (firstResult is CustomRunnerResult.Failure &&
            firstResult.message.contains("HTTP 401", ignoreCase = true) &&
            vaultToken.isNullOrBlank() &&
            isDefaultCloudRunnerUrl(effectiveUrl)
        ) {
            val refreshedToken = resolveCustomRunnerAuthToken(
                rawUrl = effectiveUrl,
                vaultToken = null,
                forceRefreshFirebase = true
            )
            if (refreshedToken.isNotBlank() && refreshedToken != token) {
                return executeCustomRunnerHttp(
                    okHttpClient = okHttpClient,
                    rawUrl = effectiveUrl,
                    language = language,
                    code = code,
                    stdin = stdin,
                    files = files,
                    entry = entry,
                    bearerToken = refreshedToken,
                    onStatus = onStatus
                )
            }
        }
        return firstResult
    }

    /**
     * Resolves the interactive C/Python runner target using 3-tier priority:
     * 1. Custom third-party runner URL (if explicitly configured).
     * 2. Veanter local runner (`http://127.0.0.1:18765/health`).
     * 3. Built-in Offline Runtime (`libtcc_cli.so` / `libpython3_cli.so`) when available AND
     *    either device is offline OR "Prefer Offline Runner" is enabled for single-file C/Python.
     * 4. Codevean Cloud Runner (`runner.65-52-164-114.sslip.io`).
     */
    suspend fun resolveInteractiveRunnerTarget(
        configuredRunnerUrl: String = "",
        language: String = "",
        isSingleFile: Boolean = true,
        veanterBaseUrl: String = VEANTER_LOCAL_RUNNER_URL
    ): ResolvedInteractiveRunnerTarget? {
        val settings = settingsRepository.settingsFlow.first()
        val rawUrl = configuredRunnerUrl.trim().ifEmpty { settings.customRunnerUrl.trim().trimEnd('/') }
        return resolveInteractiveRunnerTargetHttp(
            okHttpClient = okHttpClient,
            configuredRunnerUrl = rawUrl,
            defaultCloudRunnerUrl = DEFAULT_CLOUD_RUNNER_URL,
            veanterBaseUrl = veanterBaseUrl,
            timeoutMs = VEANTER_LOCAL_HEALTH_TIMEOUT_MS,
            language = language,
            isSingleFile = isSingleFile,
            preferOfflineRunner = settings.preferOfflineRunner,
            isDeviceOnline = isDeviceOnline(),
            isBuiltInOfflineSupported = offlineRuntimeManager::supportsLanguage,
            isCloudRunnerSignedIn = isUserSignedInForCloudRunner()
        )
    }

    /**
     * Executes C or Python interactively following 3-tier routing:
     * Custom third-party URL -> Veanter Local PTY -> Built-in Offline Runtime -> Codevean Cloud Runner.
     */
    suspend fun executeInteractiveViaCustomRunner(
        language: String,
        code: String,
        initialStdin: String = "",
        files: Map<String, String> = emptyMap(),
        entry: String = "",
        customRunnerUrlOverride: String? = null,
        workspaceDir: File? = null,
        isSingleFile: Boolean = files.size <= 1,
        resolvedTargetOverride: ResolvedInteractiveRunnerTarget? = null,
        onRunnerBackendResolved: (isVeanterLocal: Boolean) -> Unit = {},
        onBuiltInOfflineResolved: (isBuiltInOffline: Boolean) -> Unit = {},
        onStatus: (String) -> Unit = {},
        onSessionReady: (InteractiveCloudRunnerSession) -> Unit = {},
        onOutput: (chunk: String, isError: Boolean) -> Unit = { _, _ -> }
    ): CustomRunnerResult {
        val settings = settingsRepository.settingsFlow.first()
        val configuredUrl = (customRunnerUrlOverride ?: settings.customRunnerUrl.trim().trimEnd('/')).trim()
        val online = isDeviceOnline()
        val isSignedIn = isUserSignedInForCloudRunner()
        val target = resolvedTargetOverride ?: resolveInteractiveRunnerTargetHttp(
            okHttpClient = okHttpClient,
            configuredRunnerUrl = configuredUrl,
            defaultCloudRunnerUrl = DEFAULT_CLOUD_RUNNER_URL,
            veanterBaseUrl = VEANTER_LOCAL_RUNNER_URL,
            timeoutMs = VEANTER_LOCAL_HEALTH_TIMEOUT_MS,
            language = language,
            isSingleFile = isSingleFile,
            preferOfflineRunner = settings.preferOfflineRunner,
            isDeviceOnline = online,
            isBuiltInOfflineSupported = offlineRuntimeManager::supportsLanguage,
            isCloudRunnerSignedIn = isSignedIn
        ) ?: return CustomRunnerResult.Failure(
            when {
                !isSignedIn && isCodeveanCloudRunnerTarget(configuredUrl) -> CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE
                !online -> OFFLINE_UNAVAILABLE_MESSAGE
                else -> "No code runner is configured."
            }
        )

        var effectiveTarget = target
        if (effectiveTarget.isBuiltInOffline) {
            onRunnerBackendResolved(false)
            onBuiltInOfflineResolved(true)
            val offlineResult = offlineRuntimeManager.executeInteractive(
                language = language,
                code = code,
                initialStdin = initialStdin,
                files = files,
                entry = entry,
                workspaceDir = workspaceDir,
                onStatus = onStatus,
                onSessionReady = onSessionReady,
                onOutput = onOutput
            )
            if (offlineResult !is CustomRunnerResult.Failure || !online) {
                return offlineResult
            }
            if (!isSignedIn && isCodeveanCloudRunnerTarget(configuredUrl)) {
                return CustomRunnerResult.Failure("${offlineResult.message} $CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE")
            }
            onStatus("${offlineResult.message} Falling back to Codevean Cloud Runner...")
            effectiveTarget = ResolvedInteractiveRunnerTarget(
                baseUrl = configuredUrl.ifEmpty { DEFAULT_CLOUD_RUNNER_URL },
                isVeanterLocal = false,
                backendKind = RunnerBackendKind.CODEVEAN_CLOUD
            )
        }

        onBuiltInOfflineResolved(false)
        if (!isSignedIn &&
            !effectiveTarget.isVeanterLocal &&
            !effectiveTarget.isBuiltInOffline &&
            (effectiveTarget.backendKind == RunnerBackendKind.CODEVEAN_CLOUD ||
                isCodeveanCloudRunnerTarget(effectiveTarget.baseUrl))
        ) {
            onRunnerBackendResolved(false)
            return CustomRunnerResult.Failure(CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE)
        }
        if (!online && effectiveTarget.backendKind == RunnerBackendKind.CODEVEAN_CLOUD) {
            onRunnerBackendResolved(false)
            return CustomRunnerResult.Failure(OFFLINE_UNAVAILABLE_MESSAGE)
        }

        val vaultToken = secretVault.getCustomRunnerToken()
        return executeInteractiveWithVeanterAutoDetectHttp(
            okHttpClient = okHttpClient,
            configuredRunnerUrl = configuredUrl,
            language = language,
            code = code,
            initialStdin = initialStdin,
            files = files,
            entry = entry,
            isCloudRunnerSignedIn = isSignedIn,
            resolvedTargetOverride = effectiveTarget,
            tokenResolver = { targetUrl, forceRefresh ->
                resolveCustomRunnerAuthToken(
                    rawUrl = targetUrl,
                    vaultToken = if (forceRefresh) null else vaultToken,
                    forceRefreshFirebase = forceRefresh
                )
            },
            canRefreshFirebaseToken = { targetUrl ->
                vaultToken.isNullOrBlank() && isDefaultCloudRunnerUrl(targetUrl)
            },
            httpFallbackExecutor = { targetUrl ->
                executeViaCustomRunner(
                    language = language,
                    code = code,
                    stdin = initialStdin,
                    files = files,
                    entry = entry,
                    customRunnerUrlOverride = targetUrl,
                    workspaceDir = workspaceDir,
                    isSingleFile = isSingleFile,
                    onStatus = {}
                )
            },
            onRunnerBackendResolved = onRunnerBackendResolved,
            onStatus = onStatus,
            onSessionReady = onSessionReady,
            onOutput = onOutput
        )
    }

    /**
     * Checks health of a Custom Cloud Runner endpoint via `GET <base>/health` (65s read timeout).
     */
    suspend fun testCustomRunnerHealth(rawUrl: String): Result<String> =
        testCustomRunnerHealth(rawUrl = rawUrl, bearerTokenOverride = null)

    internal suspend fun testCustomRunnerHealth(
        rawUrl: String,
        bearerTokenOverride: String?
    ): Result<String> {
        if (!isUserSignedInForCloudRunner() && isCodeveanCloudRunnerTarget(rawUrl)) {
            return Result.failure(IllegalStateException(CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE))
        }
        val token = bearerTokenOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: resolveCustomRunnerAuthToken(
                rawUrl = rawUrl,
                vaultToken = secretVault.getCustomRunnerToken(),
                forceRefreshFirebase = false
            )
        return probeCustomRunnerHealthHttp(
            okHttpClient = okHttpClient,
            rawUrl = rawUrl,
            bearerToken = token
        )
    }

    /**
     * Measures HTTP GET latency in milliseconds against a service `/health` endpoint.
     * Diagnostics-only; never attaches user API keys or OAuth tokens.
     */
    suspend fun pingServiceHealth(
        healthUrl: String
    ): com.sidvean.codevean.feature.tools.AdminEndpointPingStatus =
        pingServiceHealthHttp(
            okHttpClient = okHttpClient,
            healthUrl = healthUrl
        )

    /**
     * Fetches Founder-only Azure Cloud Runner telemetry from `GET <runnerBaseUrl>/admin/status`.
     * Strictly requires [isFounderAccount] == true AND [runnerBaseUrl] matching
     * [DEFAULT_CLOUD_RUNNER_URL] so the GitHub token is never sent to third-party runner hosts.
     */
    suspend fun fetchRunnerAdminStatus(
        runnerBaseUrl: String,
        githubToken: String?,
        isFounderAccount: Boolean
    ): com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState =
        fetchRunnerAdminStatusHttp(
            okHttpClient = okHttpClient,
            runnerBaseUrl = runnerBaseUrl,
            githubToken = githubToken,
            isFounderAccount = isFounderAccount,
            defaultRunnerUrl = DEFAULT_CLOUD_RUNNER_URL
        )

    // -------------------------------------------------------------------------
    // 1. Web Projects -> Local WebView Entry
    // -------------------------------------------------------------------------

    suspend fun resolveWebPreview(
        project: WorkspaceProject,
        activeFilePath: String? = null
    ): WebPreviewHandle? = resolveWebPreviewForWorkspace(
        workspacePath = project.workspacePath,
        activeFilePath = activeFilePath
    )

    suspend fun resolveWebPreviewForWorkspace(
        workspacePath: String,
        activeFilePath: String? = null
    ): WebPreviewHandle? {
        val tree = suspendRunCatching {
            workspaceFileManager.listWorkspaceTree(workspacePath)
        }.getOrDefault(emptyList())

        val normalizedActive = normalizePreviewRelativePath(activeFilePath)
        val activeIsHtml = normalizedActive != null && (
            normalizedActive.endsWith(".html", ignoreCase = true) ||
                normalizedActive.endsWith(".htm", ignoreCase = true)
            )

        val filesOnly = tree.filterNot { it.isDirectory }
        val preferredIndexHtml = filesOnly
            .filter { it.name.equals("index.html", ignoreCase = true) }
            .sortedWith(
                compareBy<com.sidvean.codevean.core.data.workspace.WorkspaceFileNode> {
                    val norm = normalizePreviewRelativePath(it.relativePath).orEmpty()
                    when {
                        norm.equals("index.html", ignoreCase = true) -> 0
                        isDeprioritizedWebAssetPath(norm) -> 2
                        else -> 1
                    }
                }.thenBy { it.depth }.thenBy { it.relativePath.length }
            )
            .firstOrNull()

        val targetFile = when {
            activeIsHtml -> {
                filesOnly.firstOrNull {
                    normalizePreviewRelativePath(it.relativePath)
                        .equals(normalizedActive, ignoreCase = true)
                } ?: preferredIndexHtml
            }
            else -> {
                preferredIndexHtml ?: filesOnly
                    .filter {
                        it.name.endsWith(".html", ignoreCase = true) ||
                            it.name.endsWith(".htm", ignoreCase = true)
                    }
                    .sortedWith(
                        compareBy<com.sidvean.codevean.core.data.workspace.WorkspaceFileNode> {
                            if (isDeprioritizedWebAssetPath(it.relativePath)) 1 else 0
                        }.thenBy { it.depth }.thenBy { it.relativePath.length }
                    )
                    .firstOrNull()
            }
        } ?: return null

        val html = suspendRunCatching {
            workspaceFileManager.readFileText(workspacePath, targetFile.relativePath)
        }.getOrNull() ?: return null
        val workspaceDir = File(workspacePath)
        val serverUrl = withContext(Dispatchers.IO) {
            try {
                val port = localWebPreviewServer.ensureStarted(workspaceDir)
                LocalWebPreviewServer.buildUrl(port, targetFile.relativePath)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                null
            }
        }
        val targetParentDir = File(workspacePath, targetFile.relativePath).parentFile
            ?: workspaceDir
        val baseUrl = serverUrl ?: targetParentDir.toURI().toString()
        return WebPreviewHandle(
            htmlContent = html,
            baseUrl = baseUrl,
            entryPath = targetFile.relativePath,
            serverUrl = serverUrl
        )
    }

    /**
     * Bumps the loopback web preview server's live-reload revision counter whenever a file is saved in Weave.
     */
    fun notifyWebPreviewContentSaved(): Long = localWebPreviewServer.notifyContentChanged()

    // -------------------------------------------------------------------------
    // 2. Android Kotlin Projects -> GitHub Actions CI + APK Artifact Download
    // -------------------------------------------------------------------------

    suspend fun runAndroidCloudBuild(
        project: WorkspaceProject,
        onLog: (String, Boolean, Boolean) -> Unit,
        onProgress: (Float) -> Unit
    ): AndroidBuildOutcome {
        val slug = project.remoteSlug?.trim().orEmpty()
        val parts = slug.split('/').filter { it.isNotBlank() }
        if (parts.size != 2) {
            return AndroidBuildOutcome.NeedsSetup(
                "Link this workspace to a GitHub repository in the GitHub tab to run GitHub Actions APK builds."
            )
        }
        if (!secretVault.hasGitHubToken()) {
            return AndroidBuildOutcome.NeedsSetup(
                "Add a GitHub Fine-Grained PAT (Actions + Contents) in the GitHub tab to trigger and download APKs."
            )
        }

        val owner = parts[0]
        val repo = parts[1]
        val branch = project.branch.ifBlank { "main" }

        onLog("$ gh workflow run --repo $owner/$repo --ref $branch", false, false)
        onProgress(0.32f)

        val workflows = gitHubApiClient.listWorkflows(owner, repo).getOrElse { err ->
            val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Unable to query GitHub Actions."
            return AndroidBuildOutcome.BuildFailed(msg)
        }

        val activeWorkflow = workflows.firstOrNull {
            it.state.equals("active", ignoreCase = true) &&
                (it.name.contains("android", ignoreCase = true) ||
                    it.name.contains("debug", ignoreCase = true) ||
                    it.name.contains("build", ignoreCase = true))
        } ?: workflows.firstOrNull { it.state.equals("active", ignoreCase = true) }

        if (activeWorkflow == null) {
            onLog("✗ No active GitHub Actions workflow found for $owner/$repo.", true, false)
            return AndroidBuildOutcome.NeedsSetup(
                "No active GitHub Actions workflow found for $owner/$repo. Push an Android workflow under .github/workflows/ with workflow_dispatch enabled."
            )
        }

        val previousMaxRunId = gitHubApiClient.listWorkflowRuns(owner, repo, perPage = 5)
            .getOrNull()
            ?.maxOfOrNull { it.id }
            ?: 0L
        val dispatchStartedEpochSec = (System.currentTimeMillis() / 1000L) - 5L

        val activeWorkflowPath = activeWorkflow.path.trim().takeIf { it.isNotEmpty() }
        val activeWorkflowTag = activeWorkflowPath?.let { " ($it)" }.orEmpty()
        onLog("> Triggering workflow '${activeWorkflow.name}'$activeWorkflowTag on $branch...", false, false)
        gitHubApiClient.triggerWorkflowDispatch(
            owner = owner,
            repo = repo,
            workflowId = activeWorkflow.id.toString(),
            ref = branch
        ).onSuccess {
            onLog("✓ Workflow dispatch accepted by GitHub Actions.", false, true)
        }.onFailure { err ->
            val detail = (err as? GitHubApiException)?.userMessage
                ?: err.message
                ?: "Failed to dispatch GitHub Actions workflow."
            onLog("✗ Workflow dispatch failed$activeWorkflowTag: $detail", true, false)
            return AndroidBuildOutcome.BuildFailed(
                message = detail,
                workflowPath = activeWorkflowPath
            )
        }

        onProgress(0.45f)
        delay(1_800L)

        var latchedRunId: Long? = null
        var latestRunNumber = 0
        val seenSteps = mutableSetOf<String>()

        // Poll with backoff up to ~6 minutes for the newly dispatched workflow run to appear and complete
        for (attempt in 0 until MAX_ACTIONS_POLL_ATTEMPTS) {
            val run = if (latchedRunId != null) {
                gitHubApiClient.getWorkflowRun(owner, repo, latchedRunId).getOrElse { err ->
                    val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Failed polling workflow run."
                    return AndroidBuildOutcome.BuildFailed(msg, latchedRunId)
                }
            } else {
                val runs = gitHubApiClient.listWorkflowRuns(owner, repo, perPage = 10).getOrElse { err ->
                    val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Failed polling workflow runs."
                    return AndroidBuildOutcome.BuildFailed(msg, latchedRunId)
                }
                runs.firstOrNull { candidate ->
                    val branchMatches = candidate.headBranch == branch
                    val workflowMatches = candidate.workflowId == 0L || candidate.workflowId == activeWorkflow.id
                    val eventMatches = candidate.event.isBlank() ||
                        candidate.event.equals("workflow_dispatch", ignoreCase = true)
                    val createdEpoch = parseIsoInstantEpochSec(candidate.createdAt)
                    val isNewRun = if (previousMaxRunId > 0L) {
                        candidate.id > previousMaxRunId
                    } else {
                        createdEpoch == null || createdEpoch >= dispatchStartedEpochSec
                    }
                    branchMatches && workflowMatches && eventMatches && isNewRun
                }
            }

            if (run == null) {
                onLog(
                    "> Waiting for new workflow_dispatch run on '$branch' (poll ${attempt + 1}/$MAX_ACTIONS_POLL_ATTEMPTS)...",
                    false,
                    false
                )
                val backoffMs = (2_000L + attempt * 1_000L).coerceAtMost(4_000L)
                delay(backoffMs)
                continue
            }

            latchedRunId = run.id
            latestRunNumber = run.runNumber

            val jobs = gitHubApiClient.listRunJobs(owner, repo, run.id).getOrDefault(emptyList())
            jobs.forEach { job ->
                job.steps.forEach { step ->
                    val stepKey = "${job.id}:${step.number}:${step.status}:${step.conclusion}"
                    if (stepKey !in seenSteps && (step.status == "in_progress" || step.status == "completed")) {
                        seenSteps += stepKey
                        val icon = when (step.conclusion) {
                            "success" -> "✓"
                            "failure" -> "✗"
                            else -> "…"
                        }
                        onLog(
                            "$icon [${job.name}] ${step.name} (${step.conclusion ?: step.status})",
                            step.conclusion == "failure",
                            step.conclusion == "success"
                        )
                    }
                }
            }

            if (run.status.equals("completed", ignoreCase = true)) {
                if (run.conclusion.equals("success", ignoreCase = true)) {
                    onLog("✓ GitHub Actions Run #${run.runNumber} succeeded. Fetching APK artifact...", false, true)
                    onProgress(0.85f)
                    return downloadArtifactForRun(owner, repo, run.id, run.runNumber, onLog)
                } else {
                    val reason = run.conclusion ?: "failed"
                    return AndroidBuildOutcome.BuildFailed(
                        message = "GitHub Actions Run #${run.runNumber} finished with status '$reason'.",
                        runId = run.id,
                        workflowPath = activeWorkflowPath
                    )
                }
            }

            onLog("> Run #${run.runNumber}: ${run.status} (poll ${attempt + 1}/$MAX_ACTIONS_POLL_ATTEMPTS)...", false, false)
            onProgress((0.50f + (attempt * 0.004f)).coerceAtMost(0.84f))
            delay(4_000L)
        }

        val activeRunId = latchedRunId
        if (activeRunId == null) {
            return AndroidBuildOutcome.BuildFailed(
                message = "Dispatched workflow '${activeWorkflow.name}' on '$branch', but no matching workflow_dispatch run appeared within the polling window.",
                workflowPath = activeWorkflowPath
            )
        }

        return AndroidBuildOutcome.StillRunning(
            message = "Build is still running on GitHub Actions (Run #$latestRunNumber). Check Tools -> GitHub & builds to download the APK once finished.",
            runId = activeRunId,
            runNumber = latestRunNumber
        )
    }

    suspend fun downloadArtifactForRun(
        owner: String,
        repo: String,
        runId: Long,
        runNumber: Int,
        onLog: ((String, Boolean, Boolean) -> Unit)? = null
    ): AndroidBuildOutcome {
        val artifacts = gitHubApiClient.listRunArtifacts(owner, repo, runId).getOrElse { err ->
            val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Unable to list run artifacts."
            return AndroidBuildOutcome.BuildFailed(msg, runId)
        }
        val nonExpired = artifacts.filter { !it.expired }
        val nonTestArtifacts = nonExpired.filterNot {
            it.name.contains("androidTest", ignoreCase = true)
        }
        val candidatePool = nonTestArtifacts.ifEmpty { nonExpired }
        val apkArtifact = candidatePool.firstOrNull {
            it.name.contains("debug", ignoreCase = true) ||
                it.name.contains("release", ignoreCase = true) ||
                it.name.contains("apk", ignoreCase = true)
        } ?: candidatePool.firstOrNull()
            ?: return AndroidBuildOutcome.BuildFailed(
                message = "Run #$runNumber completed, but no non-expired APK artifact was uploaded by the workflow.",
                runId = runId
            )

        onLog?.invoke("> Downloading artifact '${apkArtifact.name}'...", false, false)
        val tempZip = File(appContext.cacheDir, "artifact_${apkArtifact.id}.zip")
        val apkResult = gitHubApiClient.downloadArtifactZipAndExtractApk(
            owner = owner,
            repo = repo,
            artifactId = apkArtifact.id,
            destZip = tempZip,
            apkOutputDir = apkCacheDir
        )
        suspendRunCatching { tempZip.delete() }

        return apkResult.fold(
            onSuccess = { apkFile ->
                val metadata = ApkInstaller.inspectApkMetadata(appContext, apkFile)
                onLog?.invoke("✓ Extracted ${apkFile.name} (${metadata?.fileSizeLabel ?: "${apkFile.length()} B"}).", false, true)
                AndroidBuildOutcome.ApkReady(
                    apkFile = apkFile,
                    metadata = metadata,
                    runId = runId,
                    runNumber = runNumber
                )
            },
            onFailure = { err ->
                val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Failed extracting .apk artifact."
                AndroidBuildOutcome.BuildFailed(msg, runId)
            }
        )
    }

    fun extractApkFromZip(zipFile: File, outputDir: File): File =
        gitHubApiClient.extractApkFromZip(zipFile, outputDir)

    // -------------------------------------------------------------------------
    // 3. Cloud Shell (GitHub Codespaces)
    // -------------------------------------------------------------------------

    suspend fun openOrStartCodespace(
        owner: String,
        repo: String,
        branch: String,
        onPhaseUpdate: (CodespaceStartupUpdate) -> Unit = {}
    ): CodespaceStartOutcome = withContext(Dispatchers.IO) {
        val requestedBranch = branch.trim().takeIf { it.isNotEmpty() }
        runCodespaceStartupStateMachine(
            owner = owner,
            repo = repo,
            listCodespaces = { gitHubApiClient.listCodespaces().getOrThrow() },
            getCodespace = { name -> gitHubApiClient.getCodespace(name).getOrThrow() },
            createCodespace = {
                gitHubApiClient.createCodespace(owner, repo, requestedBranch)
                    .recoverCatching { firstErr ->
                        if (requestedBranch != null &&
                            (firstErr is GitHubApiException.NotFound || firstErr is GitHubApiException.Conflict)
                        ) {
                            gitHubApiClient.createCodespace(owner, repo, ref = null).getOrThrow()
                        } else {
                            throw firstErr
                        }
                    }
                    .getOrThrow()
            },
            startCodespace = { name -> gitHubApiClient.startCodespace(name).getOrThrow() },
            onPhaseUpdate = onPhaseUpdate
        )
    }

    suspend fun stopCodespace(name: String): Result<Unit> =
        gitHubApiClient.stopCodespace(name).map { }

    // -------------------------------------------------------------------------
    // 4. Optional Termux RUN_COMMAND Bridge (C / Python / Raw CLI / Core Gate)
    // -------------------------------------------------------------------------

    fun isTermuxInstalled(): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getPackageInfo(
                    TERMUX_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun hasTermuxRunCommandPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            appContext,
            TERMUX_RUN_COMMAND_PERMISSION
        ) == PackageManager.PERMISSION_GRANTED

    /**
     * Executes [command] via Termux's `com.termux.RUN_COMMAND` background service intent
     * and captures stdout, stderr, and exit code via a scoped PendingIntent BroadcastReceiver.
     * Never fakes execution if Termux is not installed or permission is missing.
     */
    suspend fun executeViaTermux(
        command: String,
        workingDirectory: String? = null
    ): TermuxExecutionResult = withContext(Dispatchers.IO) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) {
            return@withContext TermuxExecutionResult.Failure("Command must not be empty.")
        }

        if (!isTermuxInstalled()) {
            return@withContext TermuxExecutionResult.NotInstalled(
                "Termux (com.termux) is not installed on this device. Install Termux from F-Droid/GitHub or use GitHub Codespaces Cloud Shell."
            )
        }

        if (!hasTermuxRunCommandPermission()) {
            return@withContext TermuxExecutionResult.PermissionMissing(
                TERMUX_SETUP_TIP
            )
        }

        val requestNonce = UUID.randomUUID().toString()
        val callbackAction = "${appContext.packageName}.TERMUX_RESULT.$requestNonce"
        val deferred = CompletableDeferred<TermuxExecutionResult>()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != callbackAction) return
                val bundle = intent.getBundleExtra(EXTRA_RESULT_BUNDLE)
                val stdout = bundle?.getString(EXTRA_STDOUT).orEmpty()
                val stderr = bundle?.getString(EXTRA_STDERR).orEmpty()
                val exitCode = bundle?.getInt(EXTRA_EXIT_CODE, -1) ?: -1
                val errMsg = bundle?.getString(EXTRA_ERRMSG)
                if (!errMsg.isNullOrBlank() && exitCode != 0 && stderr.isBlank()) {
                    deferred.complete(
                        TermuxExecutionResult.Failure(
                            "$errMsg\n$TERMUX_SETUP_TIP"
                        )
                    )
                } else {
                    deferred.complete(
                        TermuxExecutionResult.Completed(
                            exitCode = exitCode,
                            stdout = stdout.take(MAX_TERMUX_OUTPUT_CHARS),
                            stderr = stderr.take(MAX_TERMUX_OUTPUT_CHARS)
                        )
                    )
                }
            }
        }

        val filter = IntentFilter(callbackAction)
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        var pendingIntent: PendingIntent? = null
        try {
            val resultIntent = Intent(callbackAction).setPackage(appContext.packageName)
            val pendingFlags = computeTermuxPendingIntentFlags()
            pendingIntent = PendingIntent.getBroadcast(
                appContext,
                requestNonce.hashCode(),
                resultIntent,
                pendingFlags
            )

            val runIntent = Intent(ACTION_TERMUX_RUN_COMMAND).apply {
                component = ComponentName(TERMUX_PACKAGE, TERMUX_RUN_COMMAND_SERVICE)
                putExtra(EXTRA_COMMAND_PATH, TERMUX_SH_PATH)
                putExtra(EXTRA_ARGUMENTS, arrayOf("-lc", trimmed))
                if (!workingDirectory.isNullOrBlank()) {
                    putExtra(EXTRA_WORKDIR, workingDirectory)
                }
                putExtra(EXTRA_BACKGROUND, true)
                putExtra(EXTRA_PENDING_INTENT, pendingIntent)
            }

            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appContext.startForegroundService(runIntent)
                } else {
                    appContext.startService(runIntent)
                }
            } catch (sec: SecurityException) {
                return@withContext TermuxExecutionResult.PermissionMissing(TERMUX_SETUP_TIP)
            } catch (ex: Exception) {
                if (ex is CancellationException) throw ex
                return@withContext TermuxExecutionResult.Failure(
                    "${ex.message ?: "Failed starting Termux command service."}\n$TERMUX_SETUP_TIP"
                )
            }

            val result = withTimeoutOrNull(TERMUX_TIMEOUT_MS) {
                deferred.await()
            }
            if (result == null) {
                suspendRunCatching { pendingIntent?.cancel() }
                TermuxExecutionResult.Failure(
                    "Termux did not return output within 25s.\n$TERMUX_SETUP_TIP"
                )
            } else {
                result
            }
        } finally {
            suspendRunCatching { pendingIntent?.cancel() }
            suspendRunCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    companion object {
        const val TERMUX_PACKAGE = "com.termux"
        const val TERMUX_RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
        const val TERMUX_SETUP_TIP =
            "Enable allow-external-apps=true in ~/.termux/termux.properties and grant RUN_COMMAND permission to Codevean in Android App Info."

        private const val ACTION_TERMUX_RUN_COMMAND = "com.termux.RUN_COMMAND"
        private const val TERMUX_RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
        private const val TERMUX_SH_PATH = "/data/data/com.termux/files/usr/bin/sh"
        private const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
        private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
        private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
        private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
        private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"
        private const val EXTRA_RESULT_BUNDLE = "result"
        private const val EXTRA_STDOUT = "stdout"
        private const val EXTRA_STDERR = "stderr"
        private const val EXTRA_EXIT_CODE = "exitCode"
        private const val EXTRA_ERRMSG = "errmsg"

        const val CODESPACE_STARTUP_TIMEOUT_MS = 45_000L
        const val CODESPACE_POLL_INTERVAL_MS = 2_000L
        const val PHASE_CHECKING_CONTAINERS = "Checking containers..."
        const val PHASE_CONTAINER_READY = "Container ready"
        const val PHASE_TIMED_OUT = "Timed out"

        private const val MAX_ACTIONS_POLL_ATTEMPTS = 90
        private const val TERMUX_TIMEOUT_MS = 25_000L
        private const val MAX_TERMUX_OUTPUT_CHARS = 12_000
        private val ACTIVE_OR_STARTING_CODESPACE_STATES = setOf(
            "available",
            "starting",
            "queued",
            "provisioning",
            "rebuilding",
            "updating",
            "awaiting"
        )
        private val TERMINAL_ERROR_CODESPACE_STATES = setOf(
            "failed",
            "deleted"
        )

        internal fun computeTermuxPendingIntentFlags(sdkInt: Int = Build.VERSION.SDK_INT): Int {
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            if (sdkInt >= Build.VERSION_CODES.S) {
                flags = flags or PendingIntent.FLAG_MUTABLE
            }
            if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                flags = flags or PendingIntent.FLAG_ALLOW_UNSAFE_IMPLICIT_INTENT
            }
            return flags
        }

        internal fun normalizePreviewRelativePath(raw: String?): String? {
            if (raw == null) return null
            var cleaned = raw.trim().replace('\\', '/')
            while (cleaned.startsWith("./") || cleaned.startsWith("/")) {
                cleaned = when {
                    cleaned.startsWith("./") -> cleaned.removePrefix("./")
                    cleaned.startsWith("/") -> cleaned.removePrefix("/")
                    else -> cleaned
                }
            }
            return cleaned.takeIf { it.isNotEmpty() }
        }

        private fun isDeprioritizedWebAssetPath(relativePath: String): Boolean {
            val segments = relativePath.replace('\\', '/').trim('/').split('/')
            if (segments.size <= 1) return false
            val parentSegments = segments.dropLast(1)
            return parentSegments.any { seg ->
                seg.equals("dist", ignoreCase = true) ||
                    seg.equals("node_modules", ignoreCase = true) ||
                    seg.equals("build", ignoreCase = true) ||
                    seg.equals(".git", ignoreCase = true)
            }
        }

        private fun parseIsoInstantEpochSec(iso: String?): Long? {
            val trimmed = iso?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            return runCatching { Instant.parse(trimmed).epochSecond }.getOrNull()
        }

        /**
         * Pure, testable Codespaces startup state machine:
         * 1. Checks `GET /user/codespaces` to reuse an existing container for [owner]/[repo].
         * 2. Handles `ShuttingDown` by polling until `Shutdown`, then invokes `POST .../start`.
         * 3. Polls `GET /user/codespaces/{name}` with real phase labels until `state == "Available"`.
         * 4. Enforces a 45-second startup watchdog timeout so the UI never spins indefinitely.
         */
        suspend fun runCodespaceStartupStateMachine(
            owner: String,
            repo: String,
            listCodespaces: suspend () -> List<GitHubCodespaceDto>,
            getCodespace: suspend (String) -> GitHubCodespaceDto,
            createCodespace: suspend () -> GitHubCodespaceDto,
            startCodespace: suspend (String) -> GitHubCodespaceDto,
            timeoutMs: Long = CODESPACE_STARTUP_TIMEOUT_MS,
            pollIntervalMs: Long = CODESPACE_POLL_INTERVAL_MS,
            nowMs: () -> Long = { System.currentTimeMillis() },
            delayFn: suspend (Long) -> Unit = { ms -> delay(ms) },
            onPhaseUpdate: (CodespaceStartupUpdate) -> Unit = {}
        ): CodespaceStartOutcome {
            val targetSlug = "$owner/$repo"
            val deadlineMs = nowMs() + timeoutMs
            var lastKnownSession: CodespaceSession? = null

            fun dtoToSession(dto: GitHubCodespaceDto): CodespaceSession {
                val resolvedUrl = dto.webUrl.trim().ifEmpty {
                    if (dto.name.isNotBlank()) {
                        "https://github.com/codespaces/${dto.name}"
                    } else {
                        ""
                    }
                }
                return CodespaceSession(
                    name = dto.name,
                    state = dto.state,
                    webUrl = resolvedUrl,
                    repoSlug = targetSlug
                )
            }

            fun timedOutOutcome(dto: GitHubCodespaceDto?): CodespaceStartOutcome.TimedOut {
                val session = dto?.let(::dtoToSession) ?: lastKnownSession
                val stateLabel = dto?.state?.takeIf { it.isNotBlank() } ?: session?.state ?: "Starting"
                onPhaseUpdate(CodespaceStartupUpdate(PHASE_TIMED_OUT, session))
                return CodespaceStartOutcome.TimedOut(
                    session = session,
                    lastState = stateLabel,
                    message = "Container did not become Available within ${timeoutMs / 1000}s (last state: $stateLabel)."
                )
            }

            try {
                onPhaseUpdate(CodespaceStartupUpdate(PHASE_CHECKING_CONTAINERS, null))
                val existingList = listCodespaces()
                val matching = existingList
                    .filter {
                        it.repository?.fullName.equals(targetSlug, ignoreCase = true) &&
                            it.state.lowercase() !in TERMINAL_ERROR_CODESPACE_STATES
                    }
                    .minByOrNull { dto ->
                        when (dto.state.lowercase()) {
                            "available" -> 0
                            in ACTIVE_OR_STARTING_CODESPACE_STATES -> 1
                            "shutdown", "stopped" -> 2
                            "shuttingdown" -> 3
                            else -> 4
                        }
                    }

                var current: GitHubCodespaceDto = if (matching == null) {
                    onPhaseUpdate(CodespaceStartupUpdate("Waking container (Creating)...", null))
                    createCodespace()
                } else {
                    lastKnownSession = dtoToSession(matching)
                    when {
                        matching.state.equals("Available", ignoreCase = true) -> matching
                        matching.state.equals("ShuttingDown", ignoreCase = true) -> {
                            var shutting: GitHubCodespaceDto = matching
                            while (shutting.state.equals("ShuttingDown", ignoreCase = true)) {
                                lastKnownSession = dtoToSession(shutting)
                                onPhaseUpdate(
                                    CodespaceStartupUpdate(
                                        phaseLabel = "Waking container (${shutting.state})...",
                                        session = lastKnownSession
                                    )
                                )
                                val remaining = deadlineMs - nowMs()
                                if (remaining <= 0L) return timedOutOutcome(shutting)
                                delayFn(minOf(pollIntervalMs, remaining))
                                if (nowMs() >= deadlineMs) return timedOutOutcome(shutting)
                                shutting = getCodespace(shutting.name)
                            }
                            lastKnownSession = dtoToSession(shutting)
                            when {
                                shutting.state.equals("Available", ignoreCase = true) -> shutting
                                shutting.state.lowercase() in ACTIVE_OR_STARTING_CODESPACE_STATES -> shutting
                                shutting.state.lowercase() in TERMINAL_ERROR_CODESPACE_STATES -> {
                                    return CodespaceStartOutcome.Failed(
                                        message = "Codespace entered ${shutting.state} state.",
                                        session = lastKnownSession
                                    )
                                }
                                else -> {
                                    onPhaseUpdate(
                                        CodespaceStartupUpdate(
                                            phaseLabel = "Waking container (${shutting.state})...",
                                            session = lastKnownSession
                                        )
                                    )
                                    startCodespace(shutting.name)
                                }
                            }
                        }
                        matching.state.lowercase() in ACTIVE_OR_STARTING_CODESPACE_STATES -> matching
                        else -> {
                            onPhaseUpdate(
                                CodespaceStartupUpdate(
                                    phaseLabel = "Waking container (${matching.state})...",
                                    session = lastKnownSession
                                )
                            )
                            startCodespace(matching.name)
                        }
                    }
                }

                lastKnownSession = dtoToSession(current)
                var restartedAfterShutdown = false

                while (!current.state.equals("Available", ignoreCase = true)) {
                    val lowerState = current.state.lowercase()
                    if (lowerState in TERMINAL_ERROR_CODESPACE_STATES) {
                        return CodespaceStartOutcome.Failed(
                            message = "Codespace entered ${current.state} state.",
                            session = lastKnownSession
                        )
                    }
                    if ((lowerState == "shutdown" || lowerState == "stopped") && !restartedAfterShutdown) {
                        restartedAfterShutdown = true
                        onPhaseUpdate(
                            CodespaceStartupUpdate(
                                phaseLabel = "Waking container (${current.state})...",
                                session = lastKnownSession
                            )
                        )
                        current = startCodespace(current.name)
                        lastKnownSession = dtoToSession(current)
                        if (current.state.equals("Available", ignoreCase = true)) break
                    }

                    val displayState = current.state.ifBlank { "Starting" }
                    onPhaseUpdate(
                        CodespaceStartupUpdate(
                            phaseLabel = "Waking container ($displayState)...",
                            session = lastKnownSession
                        )
                    )

                    val remaining = deadlineMs - nowMs()
                    if (remaining <= 0L) return timedOutOutcome(current)
                    delayFn(minOf(pollIntervalMs, remaining))
                    if (nowMs() >= deadlineMs) return timedOutOutcome(current)

                    current = getCodespace(current.name)
                    lastKnownSession = dtoToSession(current)
                }

                val readySession = dtoToSession(current)
                if (!GitHubApiClient.isTrustedCodespaceUrl(readySession.webUrl)) {
                    return CodespaceStartOutcome.Failed(
                        message = "Codespace returned an unexpected or empty web URL.",
                        session = readySession
                    )
                }

                onPhaseUpdate(CodespaceStartupUpdate(PHASE_CONTAINER_READY, readySession))
                return CodespaceStartOutcome.Ready(readySession)
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not start GitHub Codespace."
                return CodespaceStartOutcome.Failed(
                    message = msg,
                    session = lastKnownSession
                )
            }
        }

        private val IGNORED_SCAN_DIRS = setOf(".git", ".gradle", "build", "node_modules", ".idea")

        /**
         * Returns true when [workspaceDir] looks like a Gradle/Android project containing Gradle
         * build scripts or an AndroidManifest.xml so `.java` files compile into an APK instead of
         * running as standalone Java snippets.
         */
        internal fun isAndroidGradleWorkspace(workspaceDir: File): Boolean {
            if (!workspaceDir.exists() || !workspaceDir.isDirectory) return false
            val markerRelativePaths = listOf(
                "build.gradle.kts",
                "build.gradle",
                "settings.gradle.kts",
                "settings.gradle",
                "app/build.gradle.kts",
                "app/build.gradle",
                "AndroidManifest.xml",
                "app/src/main/AndroidManifest.xml"
            )
            return markerRelativePaths.any { rel -> File(workspaceDir, rel).isFile }
        }

        /**
         * Resolves the execution engine strictly from project contents:
         * 1. Active open file extension (.c, .cpp/.cc, .py, .sql, .js/.mjs, .java, .html/.htm, .kt/.kts)
         * 2. Disk scan of [workspaceDir] (index.html, Android Gradle markers, *.c, *.cpp, *.py, *.sql, *.java, *.js)
         * 3. Fallback to [projectTemplate]
         */
        fun resolveRuntime(
            activeFilePath: String?,
            workspaceDir: File,
            projectTemplate: String
        ): ExecutionRuntime {
            val activeExt = activeFilePath
                ?.trim()
                ?.replace('\\', '/')
                ?.substringAfterLast('/')
                ?.takeIf { '.' in it }
                ?.substringAfterLast('.')
                ?.lowercase()

            when (activeExt) {
                "c" -> return ExecutionRuntime.C_RUNNER
                "cpp", "cc", "cxx" -> return ExecutionRuntime.CPP_RUNNER
                "py" -> return ExecutionRuntime.PYTHON_RUNNER
                "sql" -> return ExecutionRuntime.SQL_RUNNER
                "js", "mjs" -> return ExecutionRuntime.JS_RUNNER
                "java" -> return if (isAndroidGradleWorkspace(workspaceDir)) {
                    ExecutionRuntime.ANDROID_APK
                } else {
                    ExecutionRuntime.JAVA_RUNNER
                }
                "html", "htm" -> return ExecutionRuntime.WEB_PREVIEW
                "txt" -> return ExecutionRuntime.TEXT_PREVIEW
                "md", "markdown" -> return ExecutionRuntime.MARKDOWN_PREVIEW
                "kt", "kts" -> return ExecutionRuntime.ANDROID_APK
            }

            if (workspaceDir.exists() && workspaceDir.isDirectory) {
                var hasIndexHtml = false
                var hasGradleOrManifest = isAndroidGradleWorkspace(workspaceDir)
                var hasCFile = false
                var hasCppFile = false
                var hasPyFile = false
                var hasSqlFile = false
                var hasJavaFile = false
                var hasJsFile = false
                var hasMarkdownFile = false
                var hasTextFile = false
                var scanned = 0

                workspaceDir.walkTopDown()
                    .onEnter { dir -> dir == workspaceDir || dir.name !in IGNORED_SCAN_DIRS }
                    .forEach { file ->
                        if (scanned >= 400) return@forEach
                        if (!file.isFile) return@forEach
                        scanned++
                        val name = file.name.lowercase()
                        when {
                            name == "index.html" -> hasIndexHtml = true
                            name == "build.gradle.kts" || name == "build.gradle" || name == "androidmanifest.xml" ->
                                hasGradleOrManifest = true
                            name.endsWith(".c") -> hasCFile = true
                            name.endsWith(".cpp") || name.endsWith(".cc") || name.endsWith(".cxx") ->
                                hasCppFile = true
                            name.endsWith(".py") -> hasPyFile = true
                            name.endsWith(".sql") -> hasSqlFile = true
                            name.endsWith(".java") -> hasJavaFile = true
                            name.endsWith(".js") || name.endsWith(".mjs") -> hasJsFile = true
                            name.endsWith(".md") || name.endsWith(".markdown") -> hasMarkdownFile = true
                            name.endsWith(".txt") -> hasTextFile = true
                        }
                    }

                when {
                    hasIndexHtml -> return ExecutionRuntime.WEB_PREVIEW
                    hasGradleOrManifest -> return ExecutionRuntime.ANDROID_APK
                    hasCFile -> return ExecutionRuntime.C_RUNNER
                    hasCppFile -> return ExecutionRuntime.CPP_RUNNER
                    hasPyFile -> return ExecutionRuntime.PYTHON_RUNNER
                    hasSqlFile -> return ExecutionRuntime.SQL_RUNNER
                    hasJavaFile -> return ExecutionRuntime.JAVA_RUNNER
                    hasJsFile -> return ExecutionRuntime.JS_RUNNER
                    hasMarkdownFile -> return ExecutionRuntime.MARKDOWN_PREVIEW
                    hasTextFile -> return ExecutionRuntime.TEXT_PREVIEW
                }
            }

            return resolveRuntimeFromTemplate(projectTemplate)
        }

        fun resolveRuntimeFromExtensionOrTemplate(
            activeFilePath: String?,
            projectTemplate: String
        ): ExecutionRuntime {
            val activeExt = activeFilePath
                ?.trim()
                ?.replace('\\', '/')
                ?.substringAfterLast('/')
                ?.takeIf { '.' in it }
                ?.substringAfterLast('.')
                ?.lowercase()

            return when (activeExt) {
                "c" -> ExecutionRuntime.C_RUNNER
                "cpp", "cc", "cxx" -> ExecutionRuntime.CPP_RUNNER
                "py" -> ExecutionRuntime.PYTHON_RUNNER
                "sql" -> ExecutionRuntime.SQL_RUNNER
                "js", "mjs" -> ExecutionRuntime.JS_RUNNER
                "java" -> ExecutionRuntime.JAVA_RUNNER
                "html", "htm" -> ExecutionRuntime.WEB_PREVIEW
                "txt" -> ExecutionRuntime.TEXT_PREVIEW
                "md", "markdown" -> ExecutionRuntime.MARKDOWN_PREVIEW
                "kt", "kts" -> ExecutionRuntime.ANDROID_APK
                else -> resolveRuntimeFromTemplate(projectTemplate)
            }
        }

        fun resolveRuntimeFromTemplate(projectTemplate: String): ExecutionRuntime =
            when (projectTemplate.trim().lowercase()) {
                "c" -> ExecutionRuntime.C_RUNNER
                "cpp", "c++" -> ExecutionRuntime.CPP_RUNNER
                "python", "py" -> ExecutionRuntime.PYTHON_RUNNER
                "java" -> ExecutionRuntime.JAVA_RUNNER
                "js", "javascript", "node", "nodejs" -> ExecutionRuntime.JS_RUNNER
                "sql" -> ExecutionRuntime.SQL_RUNNER
                "web", "html" -> ExecutionRuntime.WEB_PREVIEW
                else -> ExecutionRuntime.ANDROID_APK
            }

        fun buildTermuxCRunCommand(relativeFilePath: String): String {
            val escaped = escapeForDoubleQuotes(relativeFilePath)
            return """if ! command -v clang >/dev/null 2>&1; then echo "clang is not installed in Termux. Run: pkg install clang" >&2; exit 127; fi; OUT="${'$'}(mktemp "${'$'}{TMPDIR:-/tmp}/codevean_c_XXXXXX")" || exit 1; trap 'rm -f "${'$'}OUT"' EXIT; clang "$escaped" -o "${'$'}OUT" && "${'$'}OUT""""
        }

        fun buildTermuxPythonRunCommand(relativeFilePath: String): String {
            val escaped = escapeForDoubleQuotes(relativeFilePath)
            return """if ! command -v python3 >/dev/null 2>&1; then echo "python3 is not installed in Termux. Run: pkg install python" >&2; exit 127; fi; python3 "$escaped""""
        }

        private fun escapeForDoubleQuotes(raw: String): String =
            raw.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("$", "\\$")
                .replace("`", "\\`")

        const val DEFAULT_CLOUD_RUNNER_URL = BuildConfig.DEFAULT_CLOUD_RUNNER_URL
        const val VEANTER_LOCAL_RUNNER_URL = "http://127.0.0.1:18765"
        const val VEANTER_LOCAL_HEALTH_TIMEOUT_MS = 400L
        const val RUNNER_LABEL_VEANTER_LOCAL_PTY = "Veanter Local PTY"
        const val RUNNER_LABEL_BUILTIN_OFFLINE = "Offline Runtime"
        const val RUNNER_LABEL_CLOUD_CODE_RUNNER = "Cloud Code Runner"
        const val STATUS_WAKING_CLOUD_RUNNER = "Waking cloud runner..."
        const val CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE =
            "Sign in with Google or GitHub in Profile to use Codevean Cloud Runner."
        const val OFFLINE_UNAVAILABLE_MESSAGE =
            "You're offline and the built-in offline C/Python runtime isn't bundled in this build. Connect to the internet, install a release APK with offline runtimes, or start Veanter local runner."
        const val CUSTOM_RUNNER_READ_TIMEOUT_SECONDS = 65L
        const val CUSTOM_RUNNER_MAX_FILES = 40
        const val CUSTOM_RUNNER_MAX_TOTAL_BYTES = 512 * 1024

        internal fun isCustomThirdPartyRunnerOverride(
            configuredRunnerUrl: String,
            defaultCloudRunnerUrl: String = DEFAULT_CLOUD_RUNNER_URL
        ): Boolean {
            val trimmed = configuredRunnerUrl.trim()
            return trimmed.isNotEmpty() && !isDefaultCloudRunnerUrl(trimmed, defaultCloudRunnerUrl)
        }

        internal fun isCodeveanCloudRunnerTarget(
            rawUrl: String,
            defaultCloudRunnerUrl: String = DEFAULT_CLOUD_RUNNER_URL
        ): Boolean {
            val trimmed = rawUrl.trim()
            return trimmed.isEmpty() || isDefaultCloudRunnerUrl(trimmed, defaultCloudRunnerUrl)
        }

        internal fun isVeanterHealthResponse(body: String): Boolean {
            if (body.isBlank()) return false
            return runCatching {
                val obj = runnerJson.parseToJsonElement(body).jsonObject
                obj["app"]?.jsonPrimitive?.contentOrNull?.trim().equals("veanter", ignoreCase = true)
            }.getOrDefault(false)
        }

        internal suspend fun probeVeanterLocalRunnerHttp(
            okHttpClient: OkHttpClient,
            veanterBaseUrl: String = VEANTER_LOCAL_RUNNER_URL,
            timeoutMs: Long = VEANTER_LOCAL_HEALTH_TIMEOUT_MS
        ): Boolean = withContext(Dispatchers.IO) {
            val healthUrl = normalizeCustomRunnerEndpoints(veanterBaseUrl).getOrNull()?.healthUrl
                ?: return@withContext false
            val probeClient = okHttpClient.newBuilder()
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false)
                .build()
            val request = Request.Builder()
                .url(healthUrl)
                .header("Accept", "application/json")
                .get()
                .build()
            suspendRunCatching {
                probeClient.newCall(request).execute().use { response ->
                    if (response.code != 200) return@use false
                    val body = response.body?.string().orEmpty()
                    isVeanterHealthResponse(body)
                }
            }.getOrDefault(false)
        }

        internal suspend fun resolveInteractiveRunnerTargetHttp(
            okHttpClient: OkHttpClient,
            configuredRunnerUrl: String,
            defaultCloudRunnerUrl: String = DEFAULT_CLOUD_RUNNER_URL,
            veanterBaseUrl: String = VEANTER_LOCAL_RUNNER_URL,
            timeoutMs: Long = VEANTER_LOCAL_HEALTH_TIMEOUT_MS,
            language: String = "",
            isSingleFile: Boolean = true,
            preferOfflineRunner: Boolean = false,
            isDeviceOnline: Boolean = true,
            isBuiltInOfflineSupported: (String) -> Boolean = { false },
            isCloudRunnerSignedIn: Boolean = true
        ): ResolvedInteractiveRunnerTarget? {
            val trimmed = configuredRunnerUrl.trim()
            // 1. Explicit custom third-party runner URL override
            if (isCustomThirdPartyRunnerOverride(trimmed, defaultCloudRunnerUrl)) {
                return ResolvedInteractiveRunnerTarget(
                    baseUrl = trimmed,
                    isVeanterLocal = false,
                    isBuiltInOffline = false,
                    backendKind = RunnerBackendKind.CUSTOM_REMOTE
                )
            }
            // 2. Veanter local runner (127.0.0.1:18765)
            if (probeVeanterLocalRunnerHttp(okHttpClient, veanterBaseUrl, timeoutMs)) {
                return ResolvedInteractiveRunnerTarget(
                    baseUrl = veanterBaseUrl,
                    isVeanterLocal = true,
                    isBuiltInOffline = false,
                    backendKind = RunnerBackendKind.VEANTER_LOCAL
                )
            }
            // 3. Built-in Offline Runtime (TinyCC / embedded CPython) when present AND
            //    either device is offline OR user has "Prefer Offline Runner" enabled OR user is signed out (for single-file C/Python)
            val offlineSupported = language.isNotBlank() && isBuiltInOfflineSupported(language)
            if (offlineSupported && (!isDeviceOnline || ((preferOfflineRunner || !isCloudRunnerSignedIn) && isSingleFile))) {
                return ResolvedInteractiveRunnerTarget(
                    baseUrl = "",
                    isVeanterLocal = false,
                    isBuiltInOffline = true,
                    backendKind = RunnerBackendKind.BUILT_IN_OFFLINE
                )
            }
            // 4. Codevean Cloud Runner fallback (requires sign-in)
            if (!isCloudRunnerSignedIn) {
                return null
            }
            val cloudFallback = trimmed.ifEmpty { defaultCloudRunnerUrl.trim() }
            return cloudFallback.takeIf { it.isNotEmpty() }?.let {
                ResolvedInteractiveRunnerTarget(
                    baseUrl = it,
                    isVeanterLocal = false,
                    isBuiltInOffline = false,
                    backendKind = RunnerBackendKind.CODEVEAN_CLOUD
                )
            }
        }

        internal fun isDefaultCloudRunnerUrl(
            rawUrl: String,
            defaultUrl: String = DEFAULT_CLOUD_RUNNER_URL
        ): Boolean {
            val cleanDefault = defaultUrl.trim().trimEnd('/')
            val cleanRaw = rawUrl.trim().trimEnd('/')
            if (cleanDefault.isEmpty() || cleanRaw.isEmpty()) return false
            val normalizedDefault = normalizeCustomRunnerEndpoints(cleanDefault)
                .getOrNull()?.normalizedBaseString ?: cleanDefault
            val normalizedRaw = normalizeCustomRunnerEndpoints(cleanRaw)
                .getOrNull()?.normalizedBaseString ?: cleanRaw
            return normalizedRaw.equals(normalizedDefault, ignoreCase = true)
        }

        internal suspend fun fetchFirebaseIdTokenOrNull(forceRefresh: Boolean = false): String? {
            val currentUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
                ?: return null
            return suspendRunCatching {
                suspendCancellableCoroutine<String?> { cont ->
                    currentUser.getIdToken(forceRefresh).addOnCompleteListener { task ->
                        if (!cont.isActive) return@addOnCompleteListener
                        val token = if (task.isSuccessful) task.result?.token?.trim() else null
                        cont.resume(token?.takeIf { it.isNotEmpty() }) {}
                    }
                }
            }.getOrNull()
        }

        /**
         * Resolves the effective Bearer token for [rawUrl].
         * Only attaches an explicitly saved manual token from [SecretVault]; the default
         * cloud runner does not require Firebase or bearer authentication.
         */
        internal suspend fun resolveCustomRunnerAuthToken(
            rawUrl: String,
            vaultToken: String?,
            forceRefreshFirebase: Boolean = false,
            defaultUrl: String = DEFAULT_CLOUD_RUNNER_URL,
            firebaseTokenProvider: suspend (Boolean) -> String? = ::fetchFirebaseIdTokenOrNull
        ): String {
            return vaultToken?.trim().orEmpty()
        }
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val ALLOWED_CLEARTEXT_RUNNER_HOSTS = setOf("localhost", "127.0.0.1")
        private const val EMULATOR_LOOPBACK_HOST = "10.0.2.2"

        internal fun isAllowedCleartextRunnerHost(
            host: String,
            allowEmulatorHost: Boolean = BuildConfig.DEBUG
        ): Boolean {
            val normalized = host.lowercase(Locale.US)
            return normalized in ALLOWED_CLEARTEXT_RUNNER_HOSTS ||
                (allowEmulatorHost && normalized == EMULATOR_LOOPBACK_HOST)
        }
        private val RUNNER_SKIP_DIRS = setOf(".git", "build", "node_modules")
        private val C_RUNNER_EXTENSIONS = setOf("c", "h")
        private val CPP_RUNNER_EXTENSIONS = setOf("cpp", "cc", "cxx", "c", "h", "hh", "hpp")
        private val PYTHON_RUNNER_EXTENSIONS = setOf("py", "txt", "json", "csv")
        private val JAVA_RUNNER_EXTENSIONS = setOf("java")
        private val JS_RUNNER_EXTENSIONS = setOf("js", "mjs", "cjs", "json")

        internal fun normalizeRunnerRelativePath(raw: String): String? {
            var cleaned = raw.trim().replace('\\', '/')
            while (cleaned.startsWith("./") || cleaned.startsWith("/")) {
                cleaned = when {
                    cleaned.startsWith("./") -> cleaned.removePrefix("./")
                    cleaned.startsWith("/") -> cleaned.removePrefix("/")
                    else -> cleaned
                }
            }
            if (cleaned.isEmpty()) return null
            val segments = cleaned.split('/')
            if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
            return segments.joinToString("/")
        }

        internal fun isRunnerWorkspaceFileEligible(
            relativePath: String,
            runtime: ExecutionRuntime
        ): Boolean {
            val normalized = normalizeRunnerRelativePath(relativePath) ?: return false
            val segments = normalized.split('/')
            if (segments.dropLast(1).any { it.lowercase(Locale.US) in RUNNER_SKIP_DIRS }) {
                return false
            }
            val fileName = segments.last()
            val dotIndex = fileName.lastIndexOf('.')
            if (dotIndex <= 0 || dotIndex == fileName.lastIndex) return false
            val ext = fileName.substring(dotIndex + 1).lowercase(Locale.US)
            return when (runtime) {
                ExecutionRuntime.C_RUNNER -> ext in C_RUNNER_EXTENSIONS
                ExecutionRuntime.CPP_RUNNER -> ext in CPP_RUNNER_EXTENSIONS
                ExecutionRuntime.PYTHON_RUNNER -> ext in PYTHON_RUNNER_EXTENSIONS
                ExecutionRuntime.JAVA_RUNNER -> ext in JAVA_RUNNER_EXTENSIONS
                ExecutionRuntime.JS_RUNNER -> ext in JS_RUNNER_EXTENSIONS
                else -> false
            }
        }

        /**
         * Enforces client-side safety caps for Custom Cloud Runner multi-file payloads:
         * max [maxFiles] files and max [maxTotalBytes] total UTF-8 bytes, always prioritizing
         * the active [entry] file first.
         */
        internal fun applyCustomRunnerPayloadCaps(
            files: Map<String, String>,
            entry: String = "",
            maxFiles: Int = CUSTOM_RUNNER_MAX_FILES,
            maxTotalBytes: Int = CUSTOM_RUNNER_MAX_TOTAL_BYTES
        ): Map<String, String> {
            if (files.isEmpty() || maxFiles <= 0 || maxTotalBytes <= 0) return emptyMap()
            val normalizedMap = LinkedHashMap<String, String>()
            files.forEach { (rawPath, content) ->
                val norm = normalizeRunnerRelativePath(rawPath) ?: return@forEach
                normalizedMap[norm] = content
            }
            if (normalizedMap.isEmpty()) return emptyMap()

            val normalizedEntry = normalizeRunnerRelativePath(entry)
            val result = LinkedHashMap<String, String>()
            var totalBytes = 0

            fun tryAdd(path: String, content: String) {
                if (result.size >= maxFiles) return
                val byteCount = content.toByteArray(Charsets.UTF_8).size
                if (totalBytes + byteCount > maxTotalBytes) return
                result[path] = content
                totalBytes += byteCount
            }

            if (normalizedEntry != null && normalizedMap.containsKey(normalizedEntry)) {
                tryAdd(normalizedEntry, normalizedMap.getValue(normalizedEntry))
            }

            normalizedMap.keys.sorted().forEach { path ->
                if (result.size >= maxFiles) return@forEach
                if (path == normalizedEntry) return@forEach
                tryAdd(path, normalizedMap.getValue(path))
            }
            return result
        }

        internal fun buildCustomRunnerPayloadJson(
            language: String,
            code: String,
            stdin: String = "",
            files: Map<String, String> = emptyMap(),
            entry: String = ""
        ): String {
            val cappedFiles = applyCustomRunnerPayloadCaps(files = files, entry = entry)
            val normalizedEntry = normalizeRunnerRelativePath(entry)
            return buildJsonObject {
                put("language", language)
                put("code", code)
                put("stdin", stdin)
                if (cappedFiles.isNotEmpty()) {
                    put(
                        "files",
                        buildJsonObject {
                            cappedFiles.forEach { (path, content) ->
                                put(path, content)
                            }
                        }
                    )
                    val resolvedEntry = normalizedEntry?.takeIf { it in cappedFiles }
                        ?: cappedFiles.keys.first()
                    put("entry", resolvedEntry)
                }
            }.toString()
        }

        /**
         * Collects eligible workspace files for multi-file Custom Cloud Runner execution on disk,
         * preferring live [openTabBuffers] over disk contents and skipping ignored directories,
         * binary files, and oversized files. Must be called on `Dispatchers.IO`.
         */
        internal fun collectCustomRunnerWorkspaceFiles(
            workspaceDir: File,
            runtime: ExecutionRuntime,
            activeEntryPath: String,
            activeEntryContent: String,
            openTabBuffers: Map<String, String> = emptyMap(),
            maxFiles: Int = CUSTOM_RUNNER_MAX_FILES,
            maxTotalBytes: Int = CUSTOM_RUNNER_MAX_TOTAL_BYTES
        ): Map<String, String> {
            val normalizedBuffers = LinkedHashMap<String, String>()
            openTabBuffers.forEach { (rawPath, content) ->
                val norm = normalizeRunnerRelativePath(rawPath) ?: return@forEach
                normalizedBuffers[norm] = content
            }
            val normalizedEntry = normalizeRunnerRelativePath(activeEntryPath)
            val collected = LinkedHashMap<String, String>()

            if (normalizedEntry != null) {
                collected[normalizedEntry] = activeEntryContent
            }

            // Include eligible live open-tab buffers first (covers unsaved or newly created files).
            normalizedBuffers.forEach { (path, content) ->
                if (path != normalizedEntry && isRunnerWorkspaceFileEligible(path, runtime)) {
                    collected[path] = content
                }
            }

            if (workspaceDir.exists() && workspaceDir.isDirectory) {
                val canonicalRoot = workspaceDir.canonicalFile
                workspaceDir.walkTopDown()
                    .onEnter { dir ->
                        dir == workspaceDir || dir.name.lowercase(Locale.US) !in RUNNER_SKIP_DIRS
                    }
                    .forEach { file ->
                        if (!file.isFile) return@forEach
                        val relRaw = runCatching {
                            file.canonicalFile.relativeTo(canonicalRoot).invariantSeparatorsPath
                        }.getOrNull() ?: return@forEach
                        val relPath = normalizeRunnerRelativePath(relRaw) ?: return@forEach
                        if (relPath in collected) return@forEach
                        if (!isRunnerWorkspaceFileEligible(relPath, runtime)) return@forEach

                        val len = file.length()
                        if (len < 0L || len > maxTotalBytes.toLong()) return@forEach
                        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@forEach
                        if (isLikelyBinaryBytes(bytes)) return@forEach
                        collected[relPath] = bytes.toString(Charsets.UTF_8)
                    }
            }

            return applyCustomRunnerPayloadCaps(
                files = collected,
                entry = normalizedEntry.orEmpty(),
                maxFiles = maxFiles,
                maxTotalBytes = maxTotalBytes
            )
        }

        private fun isLikelyBinaryBytes(bytes: ByteArray): Boolean {
            val limit = minOf(bytes.size, 4096)
            for (i in 0 until limit) {
                if (bytes[i] == 0.toByte()) return true
            }
            return false
        }

        internal data class NormalizedRunnerEndpoints(
            val baseUrl: HttpUrl,
            val runUrl: HttpUrl,
            val healthUrl: HttpUrl,
            val wsRunUrl: String
        ) {
            val normalizedBaseString: String
                get() = baseUrl.toString().trimEnd('/')
        }

        internal fun defaultCustomRunnerHttpClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()

        /**
         * Validates and normalizes a Custom Cloud Runner URL using OkHttp [HttpUrl].
         * Permits `https://` for any host, or `http://` strictly when host is `localhost` or
         * `127.0.0.1` (plus `10.0.2.2` in debug builds). Accepts either `<base>` or `<base>/run`.
         */
        internal fun normalizeCustomRunnerEndpoints(
            rawUrl: String,
            allowEmulatorHost: Boolean = BuildConfig.DEBUG
        ): Result<NormalizedRunnerEndpoints> {
            val cleaned = rawUrl.trim().trimEnd('/')
            if (cleaned.isEmpty()) {
                return Result.failure(IllegalArgumentException("Cloud runner URL is empty."))
            }
            val parsed = cleaned.toHttpUrlOrNull()
                ?: return Result.failure(
                    IllegalArgumentException("Invalid Cloud runner URL. Use a valid https:// URL.")
                )

            val scheme = parsed.scheme.lowercase(Locale.US)
            val host = parsed.host.lowercase(Locale.US)
            val isAllowed = when (scheme) {
                "https" -> true
                "http" -> isAllowedCleartextRunnerHost(host, allowEmulatorHost)
                else -> false
            }
            if (!isAllowed) {
                val allowedHostsMsg = if (allowEmulatorHost) {
                    "localhost, 127.0.0.1, or 10.0.2.2"
                } else {
                    "localhost or 127.0.0.1"
                }
                return Result.failure(
                    IllegalArgumentException(
                        "Cloud runner URL must use https:// (http:// is only allowed for $allowedHostsMsg)."
                    )
                )
            }

            val segments = parsed.pathSegments.filter { it.isNotEmpty() }.toMutableList()
            if (segments.lastOrNull()?.equals("run", ignoreCase = true) == true) {
                segments.removeAt(segments.lastIndex)
            }

            val baseUrl = parsed.newBuilder()
                .encodedPath("/")
                .query(null)
                .fragment(null)
                .apply { segments.forEach { addPathSegment(it) } }
                .build()
            val runUrl = baseUrl.newBuilder().addPathSegment("run").build()
            val healthUrl = baseUrl.newBuilder().addPathSegment("health").build()
            val wsHttpUrl = baseUrl.newBuilder()
                .addPathSegment("ws")
                .addPathSegment("run")
                .build()
            val wsScheme = if (scheme == "https") "wss" else "ws"
            val wsRunUrl = wsScheme + wsHttpUrl.toString().removePrefix(baseUrl.scheme)

            return Result.success(
                NormalizedRunnerEndpoints(
                    baseUrl = baseUrl,
                    runUrl = runUrl,
                    healthUrl = healthUrl,
                    wsRunUrl = wsRunUrl
                )
            )
        }

        internal fun normalizeCustomRunnerWebSocketUrl(rawUrl: String): Result<String> =
            normalizeCustomRunnerEndpoints(rawUrl).map { it.wsRunUrl }

        internal fun shouldFallbackToHttpRun(httpCode: Int?): Boolean =
            httpCode in setOf(404, 405, 426, 501)

        private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]""")

        internal fun stripAnsiEscapes(raw: String): String =
            ANSI_ESCAPE_REGEX.replace(raw, "")
                .replace("\r\n", "\n")
                .replace("\r", "\n")

        internal fun formatRunnerExitMessage(
            runnerLabel: String,
            exitCode: Int,
            timedOut: Boolean = false
        ): String {
            if (timedOut || exitCode == 124) {
                return "✗ $runnerLabel timed out."
            }
            if (exitCode == 0) {
                return "✓ $runnerLabel finished (exit 0)."
            }
            val signalLabel = when (exitCode) {
                -11, 139 -> "Segmentation fault (SIGSEGV)"
                -8, 136 -> "Arithmetic error (SIGFPE)"
                -6, 134 -> "Aborted (SIGABRT)"
                -9, 137 -> "Killed (SIGKILL)"
                -15, 143 -> "Terminated (SIGTERM)"
                -2, 130 -> "Interrupted (SIGINT)"
                else -> null
            }
            return if (signalLabel != null) {
                "✗ $runnerLabel exited with code $exitCode ($signalLabel)."
            } else {
                "✗ $runnerLabel exited with code $exitCode."
            }
        }

        internal fun buildInteractiveStartFrameJson(
            language: String,
            code: String,
            initialStdin: String = "",
            files: Map<String, String> = emptyMap(),
            entry: String = ""
        ): String {
            val cappedFiles = applyCustomRunnerPayloadCaps(files = files, entry = entry)
            val normalizedEntry = normalizeRunnerRelativePath(entry)
            return buildJsonObject {
                put("type", "start")
                put("language", language)
                put("code", code)
                if (initialStdin.isNotEmpty()) {
                    put("initialStdin", initialStdin)
                }
                if (cappedFiles.isNotEmpty()) {
                    put(
                        "files",
                        buildJsonObject {
                            cappedFiles.forEach { (path, content) ->
                                put(path, content)
                            }
                        }
                    )
                    val resolvedEntry = normalizedEntry?.takeIf { it in cappedFiles }
                        ?: cappedFiles.keys.first()
                    put("entry", resolvedEntry)
                }
            }.toString()
        }

        internal fun buildInteractiveStdinFrameJson(data: String): String =
            buildJsonObject {
                put("type", "stdin")
                put("data", data)
            }.toString()

        internal fun buildInteractiveEofFrameJson(): String =
            buildJsonObject {
                put("type", "eof")
            }.toString()

        internal fun buildInteractiveKillFrameJson(): String =
            buildJsonObject {
                put("type", "kill")
            }.toString()

        internal fun parseInteractiveServerFrame(rawText: String): InteractiveRunnerServerFrame? {
            if (rawText.isBlank()) return null
            return runCatching {
                val obj = runnerJson.parseToJsonElement(rawText).jsonObject
                when (obj["type"]?.jsonPrimitive?.contentOrNull?.lowercase(Locale.US)) {
                    "status" -> {
                        val msg = obj["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        if (msg.isNotEmpty()) InteractiveRunnerServerFrame.Status(msg) else null
                    }
                    "output" -> {
                        val data = obj["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val stream = obj["stream"]?.jsonPrimitive?.contentOrNull?.lowercase(Locale.US)
                        InteractiveRunnerServerFrame.Output(
                            data = data,
                            isError = stream == "stderr"
                        )
                    }
                    "exit" -> {
                        val exitCode = obj["exitCode"]?.jsonPrimitive?.intOrNull
                            ?: obj["exit_code"]?.jsonPrimitive?.intOrNull
                            ?: 0
                        val timedOut = obj["timedOut"]?.jsonPrimitive?.booleanOrNull
                            ?: obj["timed_out"]?.jsonPrimitive?.booleanOrNull
                            ?: false
                        InteractiveRunnerServerFrame.Exit(exitCode = exitCode, timedOut = timedOut)
                    }
                    "error" -> {
                        val msg = obj["message"]?.jsonPrimitive?.contentOrNull?.trim()
                            ?: obj["detail"]?.jsonPrimitive?.contentOrNull?.trim()
                            ?: "Interactive cloud runner error."
                        InteractiveRunnerServerFrame.Error(msg)
                    }
                    else -> null
                }
            }.getOrNull()
        }

        internal sealed interface InteractiveWsAttempt {
            data class Finished(val result: CustomRunnerResult) : InteractiveWsAttempt
            data object FallbackToHttp : InteractiveWsAttempt
            data class Unauthorized(val message: String) : InteractiveWsAttempt
        }

        private const val INTERACTIVE_OUTPUT_BUFFER_CAP = 256 * 1024

        internal suspend fun executeInteractiveWithVeanterAutoDetectHttp(
            okHttpClient: OkHttpClient,
            configuredRunnerUrl: String,
            language: String,
            code: String,
            initialStdin: String = "",
            files: Map<String, String> = emptyMap(),
            entry: String = "",
            defaultCloudRunnerUrl: String = DEFAULT_CLOUD_RUNNER_URL,
            veanterBaseUrl: String = VEANTER_LOCAL_RUNNER_URL,
            veanterTimeoutMs: Long = VEANTER_LOCAL_HEALTH_TIMEOUT_MS,
            isCloudRunnerSignedIn: Boolean = true,
            resolvedTargetOverride: ResolvedInteractiveRunnerTarget? = null,
            tokenResolver: suspend (targetUrl: String, forceRefresh: Boolean) -> String = { _, _ -> "" },
            canRefreshFirebaseToken: (targetUrl: String) -> Boolean = { false },
            httpFallbackExecutor: suspend (targetUrl: String) -> CustomRunnerResult = { targetUrl ->
                executeCustomRunnerHttp(
                    okHttpClient = okHttpClient,
                    rawUrl = targetUrl,
                    language = language,
                    code = code,
                    stdin = initialStdin,
                    files = files,
                    entry = entry,
                    bearerToken = tokenResolver(targetUrl, false),
                    onStatus = {}
                )
            },
            onRunnerBackendResolved: (isVeanterLocal: Boolean) -> Unit = {},
            onStatus: (String) -> Unit = {},
            onSessionReady: (InteractiveCloudRunnerSession) -> Unit = {},
            onOutput: (chunk: String, isError: Boolean) -> Unit = { _, _ -> }
        ): CustomRunnerResult {
            val target = resolvedTargetOverride ?: resolveInteractiveRunnerTargetHttp(
                okHttpClient = okHttpClient,
                configuredRunnerUrl = configuredRunnerUrl,
                defaultCloudRunnerUrl = defaultCloudRunnerUrl,
                veanterBaseUrl = veanterBaseUrl,
                timeoutMs = veanterTimeoutMs,
                isCloudRunnerSignedIn = isCloudRunnerSignedIn
            ) ?: return CustomRunnerResult.Failure(
                if (!isCloudRunnerSignedIn && isCodeveanCloudRunnerTarget(configuredRunnerUrl, defaultCloudRunnerUrl)) {
                    CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE
                } else {
                    "No code runner is configured."
                }
            )

            if (target.isVeanterLocal) {
                onRunnerBackendResolved(true)
                var sessionOpened = false
                val localAttempt = executeCustomRunnerWebSocket(
                    okHttpClient = okHttpClient,
                    rawUrl = target.baseUrl,
                    language = language,
                    code = code,
                    initialStdin = initialStdin,
                    files = files,
                    entry = entry,
                    bearerToken = "",
                    emitWakingStatus = false,
                    onStatus = onStatus,
                    onSessionReady = { session ->
                        sessionOpened = true
                        onSessionReady(session)
                    },
                    onOutput = onOutput
                )
                if (sessionOpened) {
                    return when (localAttempt) {
                        is InteractiveWsAttempt.Finished -> localAttempt.result
                        is InteractiveWsAttempt.FallbackToHttp ->
                            CustomRunnerResult.Failure("Veanter local session ended unexpectedly.")
                        is InteractiveWsAttempt.Unauthorized ->
                            CustomRunnerResult.Failure(localAttempt.message)
                    }
                }
                if (localAttempt is InteractiveWsAttempt.Finished &&
                    localAttempt.result is CustomRunnerResult.Completed
                ) {
                    return localAttempt.result
                }
                if (!isCloudRunnerSignedIn && isCodeveanCloudRunnerTarget(configuredRunnerUrl, defaultCloudRunnerUrl)) {
                    onRunnerBackendResolved(false)
                    return CustomRunnerResult.Failure(CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE)
                }
                // Veanter became unreachable between /health and /ws/run: fall back seamlessly to Azure Cloud Runner.
                val cloudFallbackUrl = configuredRunnerUrl.trim().ifEmpty { defaultCloudRunnerUrl.trim() }
                if (cloudFallbackUrl.isEmpty()) {
                    return when (localAttempt) {
                        is InteractiveWsAttempt.Finished -> localAttempt.result
                        is InteractiveWsAttempt.Unauthorized -> CustomRunnerResult.Failure(localAttempt.message)
                        is InteractiveWsAttempt.FallbackToHttp ->
                            CustomRunnerResult.Failure("Veanter local runner is unavailable.")
                    }
                }
                onRunnerBackendResolved(false)
                return executeCloudInteractiveRunnerWebSocketWithFallback(
                    okHttpClient = okHttpClient,
                    targetUrl = cloudFallbackUrl,
                    language = language,
                    code = code,
                    initialStdin = initialStdin,
                    files = files,
                    entry = entry,
                    tokenResolver = tokenResolver,
                    canRefreshFirebaseToken = canRefreshFirebaseToken,
                    httpFallbackExecutor = httpFallbackExecutor,
                    onStatus = onStatus,
                    onSessionReady = onSessionReady,
                    onOutput = onOutput
                )
            }

            if (!isCloudRunnerSignedIn &&
                !target.isBuiltInOffline &&
                (target.backendKind == RunnerBackendKind.CODEVEAN_CLOUD ||
                    isCodeveanCloudRunnerTarget(target.baseUrl, defaultCloudRunnerUrl))
            ) {
                onRunnerBackendResolved(false)
                return CustomRunnerResult.Failure(CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE)
            }

            onRunnerBackendResolved(false)
            return executeCloudInteractiveRunnerWebSocketWithFallback(
                okHttpClient = okHttpClient,
                targetUrl = target.baseUrl,
                language = language,
                code = code,
                initialStdin = initialStdin,
                files = files,
                entry = entry,
                tokenResolver = tokenResolver,
                canRefreshFirebaseToken = canRefreshFirebaseToken,
                httpFallbackExecutor = httpFallbackExecutor,
                onStatus = onStatus,
                onSessionReady = onSessionReady,
                onOutput = onOutput
            )
        }

        private suspend fun executeCloudInteractiveRunnerWebSocketWithFallback(
            okHttpClient: OkHttpClient,
            targetUrl: String,
            language: String,
            code: String,
            initialStdin: String,
            files: Map<String, String>,
            entry: String,
            tokenResolver: suspend (targetUrl: String, forceRefresh: Boolean) -> String,
            canRefreshFirebaseToken: (targetUrl: String) -> Boolean,
            httpFallbackExecutor: suspend (targetUrl: String) -> CustomRunnerResult,
            onStatus: (String) -> Unit,
            onSessionReady: (InteractiveCloudRunnerSession) -> Unit,
            onOutput: (chunk: String, isError: Boolean) -> Unit
        ): CustomRunnerResult {
            val token = tokenResolver(targetUrl, false)
            val firstAttempt = executeCustomRunnerWebSocket(
                okHttpClient = okHttpClient,
                rawUrl = targetUrl,
                language = language,
                code = code,
                initialStdin = initialStdin,
                files = files,
                entry = entry,
                bearerToken = token,
                emitWakingStatus = true,
                onStatus = onStatus,
                onSessionReady = onSessionReady,
                onOutput = onOutput
            )

            return when (firstAttempt) {
                is InteractiveWsAttempt.Finished -> firstAttempt.result
                is InteractiveWsAttempt.FallbackToHttp -> httpFallbackExecutor(targetUrl)
                is InteractiveWsAttempt.Unauthorized -> {
                    if (canRefreshFirebaseToken(targetUrl)) {
                        val refreshedToken = tokenResolver(targetUrl, true)
                        if (refreshedToken.isNotBlank() && refreshedToken != token) {
                            return when (
                                val retryAttempt = executeCustomRunnerWebSocket(
                                    okHttpClient = okHttpClient,
                                    rawUrl = targetUrl,
                                    language = language,
                                    code = code,
                                    initialStdin = initialStdin,
                                    files = files,
                                    entry = entry,
                                    bearerToken = refreshedToken,
                                    emitWakingStatus = false,
                                    onStatus = {},
                                    onSessionReady = onSessionReady,
                                    onOutput = onOutput
                                )
                            ) {
                                is InteractiveWsAttempt.Finished -> retryAttempt.result
                                is InteractiveWsAttempt.FallbackToHttp -> httpFallbackExecutor(targetUrl)
                                is InteractiveWsAttempt.Unauthorized ->
                                    CustomRunnerResult.Failure(retryAttempt.message)
                            }
                        }
                    }
                    CustomRunnerResult.Failure(firstAttempt.message)
                }
            }
        }

        internal suspend fun executeCustomRunnerWebSocket(
            okHttpClient: OkHttpClient,
            rawUrl: String,
            language: String,
            code: String,
            initialStdin: String = "",
            files: Map<String, String> = emptyMap(),
            entry: String = "",
            bearerToken: String = "",
            emitWakingStatus: Boolean = true,
            onStatus: (String) -> Unit = {},
            onSessionReady: (InteractiveCloudRunnerSession) -> Unit = {},
            onOutput: (chunk: String, isError: Boolean) -> Unit = { _, _ -> }
        ): InteractiveWsAttempt {
            val endpoints = normalizeCustomRunnerEndpoints(rawUrl).getOrElse { err ->
                return InteractiveWsAttempt.Finished(
                    CustomRunnerResult.Failure(err.message ?: "Invalid Cloud Runner URL.")
                )
            }

            val normalizedLanguage = normalizeCloudRunnerLanguage(language)
                ?: return InteractiveWsAttempt.Finished(
                    CustomRunnerResult.Failure("Unsupported Cloud Runner language: $language")
                )

            if (emitWakingStatus) {
                onStatus(STATUS_WAKING_CLOUD_RUNNER)
            }

            val startPayload = buildInteractiveStartFrameJson(
                language = normalizedLanguage,
                code = code,
                initialStdin = initialStdin,
                files = files,
                entry = entry
            )
            val token = bearerToken.trim()
            val requestBuilder = Request.Builder().url(endpoints.wsRunUrl)
            if (token.isNotEmpty()) {
                requestBuilder.header("Authorization", "Bearer $token")
            }

            val wsClient = okHttpClient.newBuilder()
                .connectTimeout(CUSTOM_RUNNER_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(20, TimeUnit.SECONDS)
                .build()

            return withContext(Dispatchers.IO) {
                suspendCancellableCoroutine { cont ->
                    val settled = AtomicBoolean(false)
                    val opened = AtomicBoolean(false)
                    val stoppedByUser = AtomicBoolean(false)
                    val stdoutBuf = StringBuilder()
                    val stderrBuf = StringBuilder()
                    var activeWebSocket: WebSocket? = null

                    fun finish(attempt: InteractiveWsAttempt) {
                        if (settled.compareAndSet(false, true) && cont.isActive) {
                            cont.resumeWith(Result.success(attempt))
                        }
                    }

                    val sessionHandle = object : InteractiveCloudRunnerSession {
                        override fun sendLine(text: String): Boolean = sendRaw(text + "\n")

                        override fun sendRaw(data: String): Boolean {
                            val ws = activeWebSocket ?: return false
                            return ws.send(buildInteractiveStdinFrameJson(data))
                        }

                        override fun sendEof(): Boolean {
                            val ws = activeWebSocket ?: return false
                            return ws.send(buildInteractiveEofFrameJson())
                        }

                        override fun stop() {
                            stoppedByUser.set(true)
                            activeWebSocket?.let { ws ->
                                runCatching { ws.send(buildInteractiveKillFrameJson()) }
                                runCatching { ws.close(1000, "Stopped by user") }
                            }
                        }
                    }

                    val listener = object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            activeWebSocket = webSocket
                            opened.set(true)
                            webSocket.send(startPayload)
                            onSessionReady(sessionHandle)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            when (val frame = parseInteractiveServerFrame(text)) {
                                is InteractiveRunnerServerFrame.Status -> {
                                    onStatus(frame.message)
                                }
                                is InteractiveRunnerServerFrame.Output -> {
                                    val clean = stripAnsiEscapes(frame.data)
                                    if (clean.isNotEmpty()) {
                                        val targetBuf = if (frame.isError) stderrBuf else stdoutBuf
                                        if (targetBuf.length < INTERACTIVE_OUTPUT_BUFFER_CAP) {
                                            val remaining = INTERACTIVE_OUTPUT_BUFFER_CAP - targetBuf.length
                                            targetBuf.append(clean.take(remaining))
                                        }
                                        onOutput(clean, frame.isError)
                                    }
                                }
                                is InteractiveRunnerServerFrame.Exit -> {
                                    runCatching { webSocket.close(1000, "Completed") }
                                    finish(
                                        InteractiveWsAttempt.Finished(
                                            CustomRunnerResult.Completed(
                                                exitCode = frame.exitCode,
                                                stdout = stdoutBuf.toString(),
                                                stderr = stderrBuf.toString(),
                                                timedOut = frame.timedOut,
                                                streamedLive = true
                                            )
                                        )
                                    )
                                }
                                is InteractiveRunnerServerFrame.Error -> {
                                    runCatching { webSocket.close(1000, "Error") }
                                    finish(
                                        InteractiveWsAttempt.Finished(
                                            CustomRunnerResult.Failure(
                                                redactRunnerSecret(frame.message, token)
                                            )
                                        )
                                    )
                                }
                                null -> Unit
                            }
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            runCatching { webSocket.close(1000, null) }
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            if (settled.get()) return
                            if (stoppedByUser.get()) {
                                finish(
                                    InteractiveWsAttempt.Finished(
                                        CustomRunnerResult.Completed(
                                            exitCode = -15,
                                            stdout = stdoutBuf.toString(),
                                            stderr = stderrBuf.toString(),
                                            streamedLive = true
                                        )
                                    )
                                )
                            } else {
                                val msg = reason.trim().ifEmpty {
                                    "Interactive session closed unexpectedly (code $code)."
                                }
                                finish(
                                    InteractiveWsAttempt.Finished(
                                        CustomRunnerResult.Failure(redactRunnerSecret(msg, token))
                                    )
                                )
                            }
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            if (settled.get()) return
                            val httpCode = response?.code
                            if (!opened.get()) {
                                if (shouldFallbackToHttpRun(httpCode)) {
                                    finish(InteractiveWsAttempt.FallbackToHttp)
                                    return
                                }
                                if (httpCode == 401) {
                                    val detail = runCatching {
                                        extractRunnerErrorDetail(response.body?.string().orEmpty())
                                    }.getOrNull()
                                    val msg = buildString {
                                        append("Cloud runner returned HTTP 401")
                                        if (!detail.isNullOrBlank()) {
                                            append(": ")
                                            append(detail)
                                        }
                                    }
                                    finish(InteractiveWsAttempt.Unauthorized(redactRunnerSecret(msg, token)))
                                    return
                                }
                                if (httpCode != null) {
                                    val detail = runCatching {
                                        extractRunnerErrorDetail(response.body?.string().orEmpty())
                                    }.getOrNull()
                                    val msg = buildString {
                                        append("Cloud runner returned HTTP $httpCode")
                                        if (!detail.isNullOrBlank()) {
                                            append(": ")
                                            append(detail)
                                        }
                                    }
                                    finish(
                                        InteractiveWsAttempt.Finished(
                                            CustomRunnerResult.Failure(redactRunnerSecret(msg, token))
                                        )
                                    )
                                    return
                                }
                            }
                            if (stoppedByUser.get()) {
                                finish(
                                    InteractiveWsAttempt.Finished(
                                        CustomRunnerResult.Completed(
                                            exitCode = -15,
                                            stdout = stdoutBuf.toString(),
                                            stderr = stderrBuf.toString(),
                                            streamedLive = true
                                        )
                                    )
                                )
                            } else {
                                finish(
                                    InteractiveWsAttempt.Finished(
                                        CustomRunnerResult.Failure(
                                            redactRunnerSecret(sanitizeRunnerNetworkError(t), token)
                                        )
                                    )
                                )
                            }
                        }
                    }

                    val ws = wsClient.newWebSocket(requestBuilder.build(), listener)
                    activeWebSocket = ws

                    cont.invokeOnCancellation {
                        stoppedByUser.set(true)
                        runCatching { ws.send(buildInteractiveKillFrameJson()) }
                        runCatching { ws.cancel() }
                    }
                }
            }
        }

        private val runnerJson = Json { ignoreUnknownKeys = true }

        internal fun normalizeCloudRunnerLanguage(language: String): String? =
            when (language.trim().lowercase(Locale.US)) {
                "c" -> "c"
                "cpp", "c++", "cc", "cxx" -> "cpp"
                "java" -> "java"
                "javascript", "js", "node", "nodejs", "mjs", "cjs" -> "javascript"
                "python", "py" -> "python"
                else -> null
            }

        internal suspend fun executeCustomRunnerHttp(
            okHttpClient: OkHttpClient,
            rawUrl: String,
            language: String,
            code: String,
            stdin: String = "",
            files: Map<String, String> = emptyMap(),
            entry: String = "",
            bearerToken: String = "",
            onStatus: (String) -> Unit = {}
        ): CustomRunnerResult {
            val endpoints = normalizeCustomRunnerEndpoints(rawUrl).getOrElse { err ->
                return CustomRunnerResult.Failure(err.message ?: "Invalid Cloud Runner URL.")
            }

            val normalizedLanguage = normalizeCloudRunnerLanguage(language)
                ?: return CustomRunnerResult.Failure("Unsupported Cloud Runner language: $language")

            onStatus(STATUS_WAKING_CLOUD_RUNNER)

            val payload = buildCustomRunnerPayloadJson(
                language = normalizedLanguage,
                code = code,
                stdin = stdin,
                files = files,
                entry = entry
            )

            val token = bearerToken.trim()
            val requestBuilder = Request.Builder()
                .url(endpoints.runUrl)
                .header("Accept", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            if (token.isNotEmpty()) {
                requestBuilder.header("Authorization", "Bearer $token")
            }

            val callClient = okHttpClient.newBuilder()
                .readTimeout(CUSTOM_RUNNER_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()

            return suspendRunCatching {
                callClient.awaitResponse(requestBuilder.build()).use { response ->
                    val bodyText = withContext(Dispatchers.IO) {
                        response.body?.string().orEmpty()
                    }
                    if (!response.isSuccessful) {
                        val detail = extractRunnerErrorDetail(bodyText)
                        val msg = buildString {
                            append("Cloud runner returned HTTP ${response.code}")
                            if (!detail.isNullOrBlank()) {
                                append(": ")
                                append(detail)
                            }
                        }
                        return@use CustomRunnerResult.Failure(redactRunnerSecret(msg, token))
                    }
                    parseCustomRunnerExecutionBody(bodyText)
                }
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                CustomRunnerResult.Failure(redactRunnerSecret(sanitizeRunnerNetworkError(err), token))
            }
        }

        internal suspend fun probeCustomRunnerHealthHttp(
            okHttpClient: OkHttpClient,
            rawUrl: String,
            bearerToken: String = ""
        ): Result<String> {
            val endpoints = normalizeCustomRunnerEndpoints(rawUrl).getOrElse { err ->
                return Result.failure(err)
            }

            val token = bearerToken.trim()
            val requestBuilder = Request.Builder()
                .url(endpoints.healthUrl)
                .header("Accept", "application/json")
                .get()
            if (token.isNotEmpty()) {
                requestBuilder.header("Authorization", "Bearer $token")
            }

            val callClient = okHttpClient.newBuilder()
                .readTimeout(CUSTOM_RUNNER_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()

            return suspendRunCatching {
                callClient.awaitResponse(requestBuilder.build()).use { response ->
                    val bodyText = withContext(Dispatchers.IO) {
                        response.body?.string().orEmpty()
                    }
                    if (!response.isSuccessful) {
                        val detail = extractRunnerErrorDetail(bodyText)
                        val msg = buildString {
                            append("Health check failed (HTTP ${response.code})")
                            if (!detail.isNullOrBlank()) {
                                append(": ")
                                append(detail)
                            }
                        }
                        error(redactRunnerSecret(msg, token))
                    }
                    val statusHint = extractRunnerHealthStatus(bodyText)
                    if (!statusHint.isNullOrBlank()) {
                        "Runner healthy ($statusHint · HTTP ${response.code})"
                    } else {
                        "Runner healthy (HTTP ${response.code})"
                    }
                }
            }.fold(
                onSuccess = { Result.success(it) },
                onFailure = { err ->
                    if (err is CancellationException) throw err
                    Result.failure(
                        IllegalStateException(
                            redactRunnerSecret(sanitizeRunnerNetworkError(err), token)
                        )
                    )
                }
            )
        }

        internal suspend fun pingServiceHealthHttp(
            okHttpClient: OkHttpClient,
            healthUrl: String
        ): com.sidvean.codevean.feature.tools.AdminEndpointPingStatus {
            val startedNs = System.nanoTime()
            return suspendRunCatching {
                val request = Request.Builder()
                    .url(healthUrl.trim())
                    .header("Accept", "application/json, text/plain")
                    .get()
                    .build()
                val pingClient = okHttpClient.newBuilder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .build()

                pingClient.awaitResponse(request).use { response ->
                    val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                    if (response.isSuccessful) {
                        com.sidvean.codevean.feature.tools.AdminEndpointPingStatus.Reachable(
                            httpCode = response.code,
                            latencyMs = elapsedMs
                        )
                    } else {
                        com.sidvean.codevean.feature.tools.AdminEndpointPingStatus.HttpError(
                            httpCode = response.code,
                            latencyMs = elapsedMs
                        )
                    }
                }
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                com.sidvean.codevean.feature.tools.AdminEndpointPingStatus.Failed(
                    reason = sanitizeRunnerNetworkError(err).take(40),
                    latencyMs = elapsedMs
                )
            }
        }

        internal suspend fun fetchRunnerAdminStatusHttp(
            okHttpClient: OkHttpClient,
            runnerBaseUrl: String,
            githubToken: String?,
            isFounderAccount: Boolean,
            defaultRunnerUrl: String = DEFAULT_CLOUD_RUNNER_URL
        ): com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState {
            if (!isFounderAccount) {
                return com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Unavailable(
                    reason = "Founder account required"
                )
            }
            val statusUrl = com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
                .resolveCloudRunnerAdminStatusUrl(
                    runnerBaseUrl = runnerBaseUrl,
                    defaultRunnerUrl = defaultRunnerUrl
                )
                ?: return com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Unavailable(
                    reason = "Custom runner active"
                )
            val cleanToken = githubToken?.trim().orEmpty()
            if (cleanToken.isEmpty()) {
                return com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Unavailable(
                    reason = "GitHub token unavailable"
                )
            }

            val startedNs = System.nanoTime()
            return suspendRunCatching {
                val request = Request.Builder()
                    .url(statusUrl)
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer $cleanToken")
                    .get()
                    .build()
                val adminClient = okHttpClient.newBuilder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .build()

                adminClient.awaitResponse(request).use { response ->
                    val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                    val bodyText = withContext(Dispatchers.IO) {
                        response.body?.string().orEmpty()
                    }
                    if (!response.isSuccessful) {
                        val detail = extractRunnerErrorDetail(bodyText)
                        val rawReason = if (!detail.isNullOrBlank()) {
                            "HTTP ${response.code} · $detail"
                        } else {
                            "HTTP ${response.code}"
                        }
                        val safeReason = com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
                            .redactSensitiveTokens(
                                redactRunnerSecret(rawReason, cleanToken),
                                explicitSecret = cleanToken
                            )
                            .take(64)
                        return@use com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Failed(
                            reason = safeReason
                        )
                    }
                    val snapshot = com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
                        .parseRunnerAdminStatusJson(bodyText)
                    if (snapshot != null) {
                        com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Loaded(
                            snapshot = snapshot,
                            latencyMs = elapsedMs
                        )
                    } else {
                        com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Failed(
                            reason = "Invalid telemetry payload"
                        )
                    }
                }
            }.getOrElse { err ->
                if (err is CancellationException) throw err
                val safeReason = com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
                    .redactSensitiveTokens(
                        redactRunnerSecret(sanitizeRunnerNetworkError(err), cleanToken),
                        explicitSecret = cleanToken
                    )
                    .take(64)
                com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Failed(
                    reason = safeReason
                )
            }
        }

        private suspend fun OkHttpClient.awaitResponse(request: Request): Response =
            withContext(Dispatchers.IO) {
                suspendCancellableCoroutine { cont ->
                    val call = newCall(request)
                    cont.invokeOnCancellation { call.cancel() }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (cont.isActive) {
                                cont.resumeWith(Result.failure(e))
                            }
                        }

                        override fun onResponse(call: Call, response: Response) {
                            if (cont.isActive) {
                                cont.resumeWith(Result.success(response))
                            } else {
                                response.close()
                            }
                        }
                    })
                }
            }

        private fun parseCustomRunnerExecutionBody(bodyText: String): CustomRunnerResult {
            if (bodyText.isBlank()) {
                return CustomRunnerResult.Failure("Cloud runner returned an empty response.")
            }
            return runCatching {
                val obj = runnerJson.parseToJsonElement(bodyText).jsonObject
                val stdout = obj["stdout"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val stderr = obj["stderr"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val exitCode = obj["exitCode"]?.jsonPrimitive?.intOrNull
                    ?: obj["exit_code"]?.jsonPrimitive?.intOrNull
                    ?: 0
                CustomRunnerResult.Completed(
                    exitCode = exitCode,
                    stdout = stdout,
                    stderr = stderr
                )
            }.getOrElse {
                CustomRunnerResult.Failure("Cloud runner returned an invalid JSON payload.")
            }
        }

        private fun extractRunnerErrorDetail(bodyText: String): String? {
            val trimmed = bodyText.trim()
            if (trimmed.isEmpty()) return null
            val parsed = runCatching {
                val obj = runnerJson.parseToJsonElement(trimmed).jsonObject
                obj["error"]?.jsonPrimitive?.contentOrNull
                    ?: obj["detail"]?.jsonPrimitive?.contentOrNull
                    ?: obj["message"]?.jsonPrimitive?.contentOrNull
                    ?: obj["stderr"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            val candidate = (parsed ?: trimmed).replace('\n', ' ').trim()
            return candidate.take(180).takeIf { it.isNotEmpty() }
        }

        private fun extractRunnerHealthStatus(bodyText: String): String? {
            val trimmed = bodyText.trim()
            if (trimmed.isEmpty()) return null
            return runCatching {
                val obj = runnerJson.parseToJsonElement(trimmed).jsonObject
                obj["status"]?.jsonPrimitive?.contentOrNull
                    ?: obj["state"]?.jsonPrimitive?.contentOrNull
                    ?: obj["message"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()?.trim()?.take(48)?.takeIf { it.isNotEmpty() }
        }

        private val RUNNER_BEARER_REGEX = Regex(
            """(?i)(Authorization\s*:\s*Bearer\s+|Bearer\s+)([^\s"'`,;]+)"""
        )

        internal fun redactBuiltInRunnerUrl(
            text: String,
            defaultUrl: String = DEFAULT_CLOUD_RUNNER_URL
        ): String {
            val cleanDefault = defaultUrl.trim().trimEnd('/')
            if (text.isBlank() || cleanDefault.isEmpty()) return text
            var sanitized = text.replace(cleanDefault, "Codevean Cloud Runner", ignoreCase = true)
            val parsedHost = normalizeCustomRunnerEndpoints(cleanDefault)
                .getOrNull()?.baseUrl?.host
                ?: runCatching { java.net.URI(cleanDefault).host }.getOrNull()
            if (!parsedHost.isNullOrBlank()) {
                sanitized = sanitized.replace(parsedHost, "Codevean Cloud Runner", ignoreCase = true)
            }
            return sanitized
        }

        internal fun redactRunnerSecret(text: String, secret: String): String {
            var sanitized = redactBuiltInRunnerUrl(text)
            val trimmed = secret.trim()
            if (trimmed.isNotEmpty()) {
                sanitized = sanitized.replace(trimmed, "[REDACTED]")
            }
            return RUNNER_BEARER_REGEX.replace(sanitized) { match ->
                "${match.groupValues[1]}[REDACTED]"
            }
        }

        private fun sanitizeRunnerNetworkError(err: Throwable): String {
            val raw = redactBuiltInRunnerUrl(err.message?.trim().orEmpty())
            return when {
                err is java.net.SocketTimeoutException ->
                    "Cloud runner timed out after ${CUSTOM_RUNNER_READ_TIMEOUT_SECONDS}s while waking up."
                err is java.net.UnknownHostException ->
                    "Could not resolve cloud runner host. Check the URL and internet connection."
                err is java.net.ConnectException ->
                    "Could not connect to cloud runner endpoint."
                err is IllegalStateException && raw.isNotEmpty() ->
                    raw.take(200)
                raw.isNotEmpty() ->
                    "Cloud runner request failed: ${raw.take(160)}"
                else ->
                    "Cloud runner request failed."
            }
        }

        internal const val MAX_FIX_WITH_CORE_FILE_HINTS = 3

        private val WORKFLOW_PATH_REGEX = Regex(
            """\.github/workflows/[A-Za-z0-9._\-]+\.ya?ml""",
            RegexOption.IGNORE_CASE
        )
        private val WORKFLOW_DISPATCH_TRIGGER_REGEX = Regex(
            """(?i)workflow\s+does\s+not\s+have\s+['"]?workflow_dispatch['"]?\s+trigger"""
        )
        private val HTTP_422_WORKFLOW_REGEX = Regex(
            """(?i)(?:http\s*422|status\s*(?:code\s*)?422|\(422\)|error\s*422|api\s*422|422\s+unprocessable|workflow[^:\n]*\b422\b|\b422\b[^:\n]*workflow)"""
        )
        private val STANDALONE_422_REGEX = Regex("""(?<![:\w])422(?![:\w])""")
        private val PYTHON_TRACEBACK_FILE_REGEX = Regex(
            """File\s+"([^"\r\n]+\.py)",\s*line\s+(\d+)""",
            RegexOption.IGNORE_CASE
        )
        private val COMPILER_FILE_LINE_REGEX = Regex(
            """(?:file://)?((?:[A-Za-z]:)?[A-Za-z0-9_./\\\-]+\.(?:kt|kts|java|c|cc|cpp|cxx|h|hh|hpp|py)):(\d+)(?::\d+)?""",
            RegexOption.IGNORE_CASE
        )
        private val JVM_STACKTRACE_FILE_LINE_REGEX = Regex(
            """\(([A-Za-z0-9_.\-]+\.(?:kt|java)):(\d+)\)"""
        )

        internal fun isWorkflowDispatchTriggerError(
            errorText: String,
            activeWorkflowPath: String? = null,
            resolvedRuntime: ExecutionRuntime? = null
        ): Boolean {
            if (errorText.isBlank()) return false
            if (WORKFLOW_DISPATCH_TRIGGER_REGEX.containsMatchIn(errorText)) return true
            if (HTTP_422_WORKFLOW_REGEX.containsMatchIn(errorText)) return true
            val isWorkflowContext = errorText.contains("workflow_dispatch", ignoreCase = true) ||
                errorText.contains("github actions", ignoreCase = true) ||
                !activeWorkflowPath.isNullOrBlank() ||
                resolvedRuntime == ExecutionRuntime.ANDROID_APK
            return isWorkflowContext && STANDALONE_422_REGEX.containsMatchIn(errorText)
        }

        internal fun resolveActiveWorkflowPath(
            errorText: String,
            activeWorkflowPath: String? = null,
            workspacePath: String? = null
        ): String? {
            normalizeWorkflowPath(activeWorkflowPath)?.let { return it }
            WORKFLOW_PATH_REGEX.find(errorText)?.value?.let { match ->
                normalizeWorkflowPath(match)?.let { return it }
            }
            if (!workspacePath.isNullOrBlank()) {
                val workflowsDir = File(workspacePath, ".github/workflows")
                if (workflowsDir.isDirectory) {
                    val yamlFiles = workflowsDir.listFiles()
                        ?.filter {
                            it.isFile && (it.name.endsWith(".yml", ignoreCase = true) ||
                                it.name.endsWith(".yaml", ignoreCase = true))
                        }
                        ?.sortedBy { it.name.lowercase(Locale.US) }
                        .orEmpty()
                    val preferred = yamlFiles.firstOrNull { f ->
                        val lower = f.name.lowercase(Locale.US)
                        lower.contains("apk") || lower.contains("android") || lower.contains("build")
                    } ?: yamlFiles.firstOrNull()
                    if (preferred != null) {
                        return ".github/workflows/${preferred.name}"
                    }
                }
            }
            return null
        }

        private fun normalizeWorkflowPath(raw: String?): String? {
            val cleaned = raw?.trim()?.replace('\\', '/')?.removePrefix("./")?.removePrefix("/")
                ?.takeIf { it.isNotEmpty() } ?: return null
            if (cleaned.contains("..")) return null
            return if (cleaned.startsWith(".github/workflows/", ignoreCase = true)) {
                ".github/workflows/" + cleaned.substringAfterLast('/')
            } else if (cleaned.endsWith(".yml", ignoreCase = true) || cleaned.endsWith(".yaml", ignoreCase = true)) {
                ".github/workflows/${cleaned.substringAfterLast('/')}"
            } else {
                null
            }
        }

        internal fun extractErrorFileReferences(
            errorText: String,
            workspacePath: String? = null,
            candidateRelativePaths: List<String> = emptyList(),
            maxHints: Int = MAX_FIX_WITH_CORE_FILE_HINTS
        ): List<ErrorFileHint> {
            if (errorText.isBlank() || maxHints <= 0) return emptyList()

            val normalizedRootPrefixes = buildList {
                if (!workspacePath.isNullOrBlank()) {
                    val rawNorm = workspacePath.replace('\\', '/').trimEnd('/') + "/"
                    add(rawNorm)
                    runCatching { File(workspacePath).canonicalPath }.getOrNull()?.let { canonical ->
                        val canonNorm = canonical.replace('\\', '/').trimEnd('/') + "/"
                        if (canonNorm != rawNorm) add(canonNorm)
                    }
                }
            }
            val cleanCandidates = candidateRelativePaths
                .mapNotNull { it.trim().replace('\\', '/').removePrefix("./").takeIf { p -> p.isNotEmpty() } }
                .distinct()

            val found = linkedMapOf<String, ErrorFileHint>()

            fun recordCandidate(rawPath: String, lineNum: Int?) {
                if (found.size >= maxHints) return
                val normalized = normalizeExtractedFilePath(
                    rawPath = rawPath,
                    rootPrefixes = normalizedRootPrefixes,
                    workspacePath = workspacePath,
                    candidateRelativePaths = cleanCandidates
                ) ?: return
                val key = normalized.lowercase(Locale.US)
                val existing = found[key]
                if (existing == null) {
                    found[key] = ErrorFileHint(path = normalized, line = lineNum)
                } else if (existing.line == null && lineNum != null) {
                    found[key] = existing.copy(line = lineNum)
                }
            }

            PYTHON_TRACEBACK_FILE_REGEX.findAll(errorText).forEach { match ->
                recordCandidate(
                    rawPath = match.groupValues[1],
                    lineNum = match.groupValues[2].toIntOrNull()
                )
            }
            COMPILER_FILE_LINE_REGEX.findAll(errorText).forEach { match ->
                recordCandidate(
                    rawPath = match.groupValues[1],
                    lineNum = match.groupValues[2].toIntOrNull()
                )
            }
            JVM_STACKTRACE_FILE_LINE_REGEX.findAll(errorText).forEach { match ->
                recordCandidate(
                    rawPath = match.groupValues[1],
                    lineNum = match.groupValues[2].toIntOrNull()
                )
            }

            return found.values.take(maxHints)
        }

        private fun normalizeExtractedFilePath(
            rawPath: String,
            rootPrefixes: List<String>,
            workspacePath: String?,
            candidateRelativePaths: List<String>
        ): String? {
            var p = rawPath.trim()
                .removePrefix("file://")
                .replace('\\', '/')
            if (p.isEmpty() || p.startsWith("<")) return null

            // Strip workspace root prefix when absolute path points inside workspace
            var strippedWorkspaceRoot = false
            for (prefix in rootPrefixes) {
                if (p.startsWith(prefix, ignoreCase = false)) {
                    p = p.removePrefix(prefix)
                    strippedWorkspaceRoot = true
                    break
                }
            }

            // If still absolute (e.g., /usr/lib/python3.11/... or CI runner /home/runner/work/repo/repo/app/...),
            // strip known GitHub runner / workspace prefix or reject external system paths.
            if (!strippedWorkspaceRoot && p.startsWith("/")) {
                val repoSubpath = Regex("""^/(?:home/runner/work/[^/]+/[^/]+|github/workspace)/(.+)$""")
                    .find(p)
                    ?.groupValues
                    ?.getOrNull(1)
                if (!repoSubpath.isNullOrBlank()) {
                    p = repoSubpath
                } else {
                    val fileName = p.substringAfterLast('/')
                    val matchedCandidate = candidateRelativePaths.firstOrNull {
                        it.equals(fileName, ignoreCase = true) || it.endsWith("/$fileName", ignoreCase = true)
                    }
                    if (matchedCandidate != null) {
                        p = matchedCandidate
                    } else {
                        return null
                    }
                }
            }

            p = p.removePrefix("./").trimStart('/')
            if (p.isEmpty() || p.contains("..")) return null

            // Resolve bare filename against known candidates or active workspace files
            if (!p.contains('/')) {
                val matchedCandidate = candidateRelativePaths.firstOrNull {
                    it.equals(p, ignoreCase = true) || it.endsWith("/$p", ignoreCase = true)
                }
                if (matchedCandidate != null) {
                    p = matchedCandidate
                } else if (!workspacePath.isNullOrBlank()) {
                    val direct = File(workspacePath, p)
                    if (!direct.isFile) {
                        // Keep the bare filename as a hint when not at workspace root
                        return p
                    }
                }
            }
            return p
        }

        internal fun buildSmartFixWithCorePrompt(
            errorSummary: String,
            allLogsText: String = errorSummary,
            workspacePath: String? = null,
            activeWorkflowPath: String? = null,
            targetFilePath: String? = null,
            activeFilePath: String? = null,
            resolvedRuntime: ExecutionRuntime? = null,
            preParsedFileHints: List<ErrorFileHint> = emptyList()
        ): String {
            val cleanSummary = redactBuiltInRunnerUrl(
                GitHubApiClient.redactSensitiveTokens(errorSummary.trim())
            ).take(4_000)
            val analysisText = buildString {
                append(errorSummary)
                if (allLogsText.isNotBlank() && allLogsText != errorSummary) {
                    append('\n')
                    append(allLogsText)
                }
            }

            // 1. GitHub Actions missing workflow_dispatch / HTTP 422 trigger error
            if (isWorkflowDispatchTriggerError(analysisText, activeWorkflowPath, resolvedRuntime)) {
                val pinnedWorkflow = resolveActiveWorkflowPath(
                    errorText = analysisText,
                    activeWorkflowPath = activeWorkflowPath,
                    workspacePath = workspacePath
                )
                return buildString {
                    appendLine("GitHub Actions workflow dispatch failed (422 / missing `workflow_dispatch` trigger).")
                    appendLine()
                    if (pinnedWorkflow != null) {
                        appendLine("Target workflow file: `$pinnedWorkflow` (in `.github/workflows/`).")
                        appendLine("Inspect ONLY `$pinnedWorkflow` using `read_file` (do not scan other workspace files) and use `patch_file` to add `workflow_dispatch:` under `on:`.")
                    } else {
                        appendLine("Target workflow directory: `.github/workflows/`.")
                        appendLine("List `.github/workflows/` with `list_files`, inspect ONLY the active workflow file with `read_file` (do not scan the rest of the workspace), and use `patch_file` to add `workflow_dispatch:` under `on:`.")
                    }
                    if (cleanSummary.isNotBlank()) {
                        appendLine()
                        appendLine("Error output:")
                        appendLine("```text")
                        appendLine(cleanSummary)
                        append("```")
                    }
                }.trim()
            }

            // 2. Compiler / runtime logs containing exact file + line references
            val candidates = listOfNotNull(targetFilePath, activeFilePath)
            val combinedHints = linkedMapOf<String, ErrorFileHint>()
            val normalizedRootPrefixes = buildList {
                if (!workspacePath.isNullOrBlank()) {
                    add(workspacePath.replace('\\', '/').trimEnd('/') + "/")
                    runCatching { File(workspacePath).canonicalPath }.getOrNull()?.let { canon ->
                        add(canon.replace('\\', '/').trimEnd('/') + "/")
                    }
                }
            }
            preParsedFileHints.forEach { hint ->
                if (combinedHints.size < MAX_FIX_WITH_CORE_FILE_HINTS) {
                    val norm = normalizeExtractedFilePath(
                        rawPath = hint.path,
                        rootPrefixes = normalizedRootPrefixes,
                        workspacePath = workspacePath,
                        candidateRelativePaths = candidates
                    )
                    if (norm != null) {
                        combinedHints.putIfAbsent(norm.lowercase(Locale.US), ErrorFileHint(norm, hint.line))
                    }
                }
            }
            extractErrorFileReferences(
                errorText = analysisText,
                workspacePath = workspacePath,
                candidateRelativePaths = candidates,
                maxHints = MAX_FIX_WITH_CORE_FILE_HINTS
            ).forEach { hint ->
                if (combinedHints.size < MAX_FIX_WITH_CORE_FILE_HINTS) {
                    val key = hint.path.lowercase(Locale.US)
                    val existing = combinedHints[key]
                    if (existing == null) {
                        combinedHints[key] = hint
                    } else if (existing.line == null && hint.line != null) {
                        combinedHints[key] = existing.copy(line = hint.line)
                    }
                }
            }

            val finalHints = combinedHints.values.take(MAX_FIX_WITH_CORE_FILE_HINTS)
            if (finalHints.isNotEmpty()) {
                return buildString {
                    appendLine("Fix this build/run error.")
                    appendLine()
                    appendLine("Referenced file(s) from error output:")
                    finalHints.forEach { hint ->
                        val lineSuffix = hint.line?.let { " (line $it)" }.orEmpty()
                        appendLine("- `${hint.path}`$lineSuffix")
                    }
                    appendLine()
                    if (finalHints.size == 1) {
                        val only = finalHints.first()
                        val aroundLine = only.line?.let { " around line $it" }.orEmpty()
                        appendLine("Open `${only.path}` immediately on Turn 1 with `read_file`$aroundLine (do not scan the entire workspace), diagnose the root cause, and apply a targeted fix with `patch_file`.")
                    } else {
                        val pathList = finalHints.joinToString(", ") { "`${it.path}`" }
                        appendLine("Open $pathList immediately on Turn 1 with `read_files` (do not scan the entire workspace), diagnose the root cause, and apply a targeted fix with `patch_file`.")
                    }
                    if (cleanSummary.isNotBlank()) {
                        appendLine()
                        appendLine("Error output:")
                        appendLine("```text")
                        appendLine(cleanSummary)
                        append("```")
                    }
                }.trim()
            }

            // 3. Clean fallback when no specific file:line or workflow_dispatch error was found
            val fallbackFile = targetFilePath?.takeIf { it.isNotBlank() }
                ?: activeFilePath?.takeIf { it.isNotBlank() }
            return buildString {
                if (fallbackFile != null) {
                    appendLine("Fix this build/run error while running `$fallbackFile`:")
                } else {
                    appendLine("Fix this build/run error:")
                }
                if (cleanSummary.isNotBlank()) {
                    appendLine()
                    appendLine("```text")
                    appendLine(cleanSummary)
                    append("```")
                }
            }.trim()
        }
    }
}
