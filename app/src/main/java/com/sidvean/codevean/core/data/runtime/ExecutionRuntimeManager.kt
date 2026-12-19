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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID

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
     * Resolves the interactive C/Python runner target using 3-tier priority.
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
    ): WebPreviewHandle? = RuntimeProjectDetector.resolveWebPreviewForWorkspace(
        workspaceFileManager = workspaceFileManager,
        localWebPreviewServer = localWebPreviewServer,
        workspacePath = workspacePath,
        activeFilePath = activeFilePath
    )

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
    ): AndroidBuildOutcome = GitHubRuntimeCoordinator.runAndroidCloudBuild(
        appContext = appContext,
        apkCacheDir = apkCacheDir,
        gitHubApiClient = gitHubApiClient,
        secretVault = secretVault,
        project = project,
        onLog = onLog,
        onProgress = onProgress
    )

    suspend fun downloadArtifactForRun(
        owner: String,
        repo: String,
        runId: Long,
        runNumber: Int,
        onLog: ((String, Boolean, Boolean) -> Unit)? = null
    ): AndroidBuildOutcome = GitHubRuntimeCoordinator.downloadArtifactForRun(
        appContext = appContext,
        apkCacheDir = apkCacheDir,
        gitHubApiClient = gitHubApiClient,
        owner = owner,
        repo = repo,
        runId = runId,
        runNumber = runNumber,
        onLog = onLog
    )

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

        private const val TERMUX_TIMEOUT_MS = 25_000L
        private const val MAX_TERMUX_OUTPUT_CHARS = 12_000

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
        internal const val MAX_FIX_WITH_CORE_FILE_HINTS = 3

        internal data class NormalizedRunnerEndpoints(
            val baseUrl: HttpUrl,
            val runUrl: HttpUrl,
            val healthUrl: HttpUrl,
            val wsRunUrl: String
        ) {
            val normalizedBaseString: String
                get() = baseUrl.toString().trimEnd('/')
        }

        internal sealed interface InteractiveWsAttempt {
            data class Finished(val result: CustomRunnerResult) : InteractiveWsAttempt
            data object FallbackToHttp : InteractiveWsAttempt
            data class Unauthorized(val message: String) : InteractiveWsAttempt
        }

        internal fun computeTermuxPendingIntentFlags(sdkInt: Int = Build.VERSION.SDK_INT): Int =
            RuntimeProjectDetector.computeTermuxPendingIntentFlags(sdkInt)

        internal fun normalizePreviewRelativePath(raw: String?): String? =
            RuntimeProjectDetector.normalizePreviewRelativePath(raw)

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
        ): CodespaceStartOutcome = GitHubRuntimeCoordinator.runCodespaceStartupStateMachine(
            owner = owner,
            repo = repo,
            listCodespaces = listCodespaces,
            getCodespace = getCodespace,
            createCodespace = createCodespace,
            startCodespace = startCodespace,
            timeoutMs = timeoutMs,
            pollIntervalMs = pollIntervalMs,
            nowMs = nowMs,
            delayFn = delayFn,
            onPhaseUpdate = onPhaseUpdate
        )

        internal fun isAndroidGradleWorkspace(workspaceDir: File): Boolean =
            RuntimeProjectDetector.isAndroidGradleWorkspace(workspaceDir)

        fun resolveRuntime(
            activeFilePath: String?,
            workspaceDir: File,
            projectTemplate: String
        ): ExecutionRuntime = RuntimeProjectDetector.resolveRuntime(
            activeFilePath = activeFilePath,
            workspaceDir = workspaceDir,
            projectTemplate = projectTemplate
        )

        fun resolveRuntimeFromExtensionOrTemplate(
            activeFilePath: String?,
            projectTemplate: String
        ): ExecutionRuntime = RuntimeProjectDetector.resolveRuntimeFromExtensionOrTemplate(
            activeFilePath = activeFilePath,
            projectTemplate = projectTemplate
        )

        fun resolveRuntimeFromTemplate(projectTemplate: String): ExecutionRuntime =
            RuntimeProjectDetector.resolveRuntimeFromTemplate(projectTemplate)

        fun buildTermuxCRunCommand(relativeFilePath: String): String =
            RuntimeProjectDetector.buildTermuxCRunCommand(relativeFilePath)

        fun buildTermuxPythonRunCommand(relativeFilePath: String): String =
            RuntimeProjectDetector.buildTermuxPythonRunCommand(relativeFilePath)

        internal fun isCustomThirdPartyRunnerOverride(
            configuredRunnerUrl: String,
            defaultCloudRunnerUrl: String = DEFAULT_CLOUD_RUNNER_URL
        ): Boolean = CloudRunnerClient.isCustomThirdPartyRunnerOverride(configuredRunnerUrl, defaultCloudRunnerUrl)

        internal fun isCodeveanCloudRunnerTarget(
            rawUrl: String,
            defaultCloudRunnerUrl: String = DEFAULT_CLOUD_RUNNER_URL
        ): Boolean = CloudRunnerClient.isCodeveanCloudRunnerTarget(rawUrl, defaultCloudRunnerUrl)

        internal fun isVeanterHealthResponse(body: String): Boolean =
            CloudRunnerClient.isVeanterHealthResponse(body)

        internal suspend fun probeVeanterLocalRunnerHttp(
            okHttpClient: OkHttpClient,
            veanterBaseUrl: String = VEANTER_LOCAL_RUNNER_URL,
            timeoutMs: Long = VEANTER_LOCAL_HEALTH_TIMEOUT_MS
        ): Boolean = CloudRunnerClient.probeVeanterLocalRunnerHttp(okHttpClient, veanterBaseUrl, timeoutMs)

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
        ): ResolvedInteractiveRunnerTarget? = CloudRunnerClient.resolveInteractiveRunnerTargetHttp(
            okHttpClient = okHttpClient,
            configuredRunnerUrl = configuredRunnerUrl,
            defaultCloudRunnerUrl = defaultCloudRunnerUrl,
            veanterBaseUrl = veanterBaseUrl,
            timeoutMs = timeoutMs,
            language = language,
            isSingleFile = isSingleFile,
            preferOfflineRunner = preferOfflineRunner,
            isDeviceOnline = isDeviceOnline,
            isBuiltInOfflineSupported = isBuiltInOfflineSupported,
            isCloudRunnerSignedIn = isCloudRunnerSignedIn
        )

        internal fun isDefaultCloudRunnerUrl(
            rawUrl: String,
            defaultUrl: String = DEFAULT_CLOUD_RUNNER_URL
        ): Boolean = CloudRunnerClient.isDefaultCloudRunnerUrl(rawUrl, defaultUrl)

        internal suspend fun fetchFirebaseIdTokenOrNull(forceRefresh: Boolean = false): String? =
            CloudRunnerClient.fetchFirebaseIdTokenOrNull(forceRefresh)

        internal suspend fun resolveCustomRunnerAuthToken(
            rawUrl: String,
            vaultToken: String?,
            forceRefreshFirebase: Boolean = false,
            defaultUrl: String = DEFAULT_CLOUD_RUNNER_URL,
            firebaseTokenProvider: suspend (Boolean) -> String? = ::fetchFirebaseIdTokenOrNull
        ): String = CloudRunnerClient.resolveCustomRunnerAuthToken(
            rawUrl = rawUrl,
            vaultToken = vaultToken,
            forceRefreshFirebase = forceRefreshFirebase,
            defaultUrl = defaultUrl,
            firebaseTokenProvider = firebaseTokenProvider
        )

        internal fun isAllowedCleartextRunnerHost(
            host: String,
            allowEmulatorHost: Boolean = BuildConfig.DEBUG
        ): Boolean = CloudRunnerClient.isAllowedCleartextRunnerHost(host, allowEmulatorHost)

        internal fun normalizeRunnerRelativePath(raw: String): String? =
            RuntimeProjectDetector.normalizeRunnerRelativePath(raw)

        internal fun isRunnerWorkspaceFileEligible(
            relativePath: String,
            runtime: ExecutionRuntime
        ): Boolean = RuntimeProjectDetector.isRunnerWorkspaceFileEligible(relativePath, runtime)

        internal fun applyCustomRunnerPayloadCaps(
            files: Map<String, String>,
            entry: String = "",
            maxFiles: Int = CUSTOM_RUNNER_MAX_FILES,
            maxTotalBytes: Int = CUSTOM_RUNNER_MAX_TOTAL_BYTES
        ): Map<String, String> = RuntimeProjectDetector.applyCustomRunnerPayloadCaps(
            files = files,
            entry = entry,
            maxFiles = maxFiles,
            maxTotalBytes = maxTotalBytes
        )

        internal fun buildCustomRunnerPayloadJson(
            language: String,
            code: String,
            stdin: String = "",
            files: Map<String, String> = emptyMap(),
            entry: String = ""
        ): String = RuntimeProjectDetector.buildCustomRunnerPayloadJson(
            language = language,
            code = code,
            stdin = stdin,
            files = files,
            entry = entry
        )

        internal fun collectCustomRunnerWorkspaceFiles(
            workspaceDir: File,
            runtime: ExecutionRuntime,
            activeEntryPath: String,
            activeEntryContent: String,
            openTabBuffers: Map<String, String> = emptyMap(),
            maxFiles: Int = CUSTOM_RUNNER_MAX_FILES,
            maxTotalBytes: Int = CUSTOM_RUNNER_MAX_TOTAL_BYTES
        ): Map<String, String> = RuntimeProjectDetector.collectCustomRunnerWorkspaceFiles(
            workspaceDir = workspaceDir,
            runtime = runtime,
            activeEntryPath = activeEntryPath,
            activeEntryContent = activeEntryContent,
            openTabBuffers = openTabBuffers,
            maxFiles = maxFiles,
            maxTotalBytes = maxTotalBytes
        )

        internal fun defaultCustomRunnerHttpClient(): OkHttpClient =
            CloudRunnerClient.defaultCustomRunnerHttpClient()

        internal fun normalizeCustomRunnerEndpoints(
            rawUrl: String,
            allowEmulatorHost: Boolean = BuildConfig.DEBUG
        ): Result<NormalizedRunnerEndpoints> =
            CloudRunnerClient.normalizeCustomRunnerEndpoints(rawUrl, allowEmulatorHost)

        internal fun normalizeCustomRunnerWebSocketUrl(rawUrl: String): Result<String> =
            CloudRunnerClient.normalizeCustomRunnerWebSocketUrl(rawUrl)

        internal fun shouldFallbackToHttpRun(httpCode: Int?): Boolean =
            CloudRunnerClient.shouldFallbackToHttpRun(httpCode)

        internal fun stripAnsiEscapes(raw: String): String =
            CloudRunnerClient.stripAnsiEscapes(raw)

        internal fun formatRunnerExitMessage(
            runnerLabel: String,
            exitCode: Int,
            timedOut: Boolean = false
        ): String = CloudRunnerClient.formatRunnerExitMessage(runnerLabel, exitCode, timedOut)

        internal fun buildInteractiveStartFrameJson(
            language: String,
            code: String,
            initialStdin: String = "",
            files: Map<String, String> = emptyMap(),
            entry: String = ""
        ): String = CloudRunnerClient.buildInteractiveStartFrameJson(
            language = language,
            code = code,
            initialStdin = initialStdin,
            files = files,
            entry = entry
        )

        internal fun buildInteractiveStdinFrameJson(data: String): String =
            CloudRunnerClient.buildInteractiveStdinFrameJson(data)

        internal fun buildInteractiveEofFrameJson(): String =
            CloudRunnerClient.buildInteractiveEofFrameJson()

        internal fun buildInteractiveKillFrameJson(): String =
            CloudRunnerClient.buildInteractiveKillFrameJson()

        internal fun parseInteractiveServerFrame(rawText: String): InteractiveRunnerServerFrame? =
            CloudRunnerClient.parseInteractiveServerFrame(rawText)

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
        ): CustomRunnerResult = CloudRunnerClient.executeInteractiveWithVeanterAutoDetectHttp(
            okHttpClient = okHttpClient,
            configuredRunnerUrl = configuredRunnerUrl,
            language = language,
            code = code,
            initialStdin = initialStdin,
            files = files,
            entry = entry,
            defaultCloudRunnerUrl = defaultCloudRunnerUrl,
            veanterBaseUrl = veanterBaseUrl,
            veanterTimeoutMs = veanterTimeoutMs,
            isCloudRunnerSignedIn = isCloudRunnerSignedIn,
            resolvedTargetOverride = resolvedTargetOverride,
            tokenResolver = tokenResolver,
            canRefreshFirebaseToken = canRefreshFirebaseToken,
            httpFallbackExecutor = httpFallbackExecutor,
            onRunnerBackendResolved = onRunnerBackendResolved,
            onStatus = onStatus,
            onSessionReady = onSessionReady,
            onOutput = onOutput
        )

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
        ): InteractiveWsAttempt = CloudRunnerClient.executeCustomRunnerWebSocket(
            okHttpClient = okHttpClient,
            rawUrl = rawUrl,
            language = language,
            code = code,
            initialStdin = initialStdin,
            files = files,
            entry = entry,
            bearerToken = bearerToken,
            emitWakingStatus = emitWakingStatus,
            onStatus = onStatus,
            onSessionReady = onSessionReady,
            onOutput = onOutput
        )

        internal fun normalizeCloudRunnerLanguage(language: String): String? =
            CloudRunnerClient.normalizeCloudRunnerLanguage(language)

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
        ): CustomRunnerResult = CloudRunnerClient.executeCustomRunnerHttp(
            okHttpClient = okHttpClient,
            rawUrl = rawUrl,
            language = language,
            code = code,
            stdin = stdin,
            files = files,
            entry = entry,
            bearerToken = bearerToken,
            onStatus = onStatus
        )

        internal suspend fun probeCustomRunnerHealthHttp(
            okHttpClient: OkHttpClient,
            rawUrl: String,
            bearerToken: String = ""
        ): Result<String> = CloudRunnerClient.probeCustomRunnerHealthHttp(
            okHttpClient = okHttpClient,
            rawUrl = rawUrl,
            bearerToken = bearerToken
        )

        internal suspend fun pingServiceHealthHttp(
            okHttpClient: OkHttpClient,
            healthUrl: String
        ): com.sidvean.codevean.feature.tools.AdminEndpointPingStatus =
            CloudRunnerClient.pingServiceHealthHttp(okHttpClient, healthUrl)

        internal fun redactBuiltInRunnerUrl(
            text: String,
            defaultUrl: String = DEFAULT_CLOUD_RUNNER_URL
        ): String = CloudRunnerClient.redactBuiltInRunnerUrl(text, defaultUrl)

        internal fun redactRunnerSecret(text: String, secret: String): String =
            CloudRunnerClient.redactRunnerSecret(text, secret)

        internal fun isWorkflowDispatchTriggerError(
            errorText: String,
            activeWorkflowPath: String? = null,
            resolvedRuntime: ExecutionRuntime? = null
        ): Boolean = RuntimeProjectDetector.isWorkflowDispatchTriggerError(
            errorText = errorText,
            activeWorkflowPath = activeWorkflowPath,
            resolvedRuntime = resolvedRuntime
        )

        internal fun resolveActiveWorkflowPath(
            errorText: String,
            activeWorkflowPath: String? = null,
            workspacePath: String? = null
        ): String? = RuntimeProjectDetector.resolveActiveWorkflowPath(
            errorText = errorText,
            activeWorkflowPath = activeWorkflowPath,
            workspacePath = workspacePath
        )

        internal fun extractErrorFileReferences(
            errorText: String,
            workspacePath: String? = null,
            candidateRelativePaths: List<String> = emptyList(),
            maxHints: Int = MAX_FIX_WITH_CORE_FILE_HINTS
        ): List<ErrorFileHint> = RuntimeProjectDetector.extractErrorFileReferences(
            errorText = errorText,
            workspacePath = workspacePath,
            candidateRelativePaths = candidateRelativePaths,
            maxHints = maxHints
        )

        internal fun buildSmartFixWithCorePrompt(
            errorSummary: String,
            allLogsText: String = errorSummary,
            workspacePath: String? = null,
            activeWorkflowPath: String? = null,
            targetFilePath: String? = null,
            activeFilePath: String? = null,
            resolvedRuntime: ExecutionRuntime? = null,
            preParsedFileHints: List<ErrorFileHint> = emptyList()
        ): String = RuntimeProjectDetector.buildSmartFixWithCorePrompt(
            errorSummary = errorSummary,
            allLogsText = allLogsText,
            workspacePath = workspacePath,
            activeWorkflowPath = activeWorkflowPath,
            targetFilePath = targetFilePath,
            activeFilePath = activeFilePath,
            resolvedRuntime = resolvedRuntime,
            preParsedFileHints = preParsedFileHints
        )
    }
}
