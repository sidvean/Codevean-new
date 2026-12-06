package com.example.core.data.runtime

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.core.data.remote.GitHubApiClient
import com.example.core.data.remote.GitHubApiException
import com.example.core.data.remote.GitHubCodespaceDto
import com.example.core.data.security.SecretVault
import com.example.core.data.workspace.WorkspaceFileManager
import com.example.core.util.suspendRunCatching
import com.example.feature.projects.WorkspaceProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant
import java.util.UUID

enum class ExecutionRuntime(
    val runnerLabel: String,
    val secondTabLabel: String
) {
    C_RUNNER("C Runner", "Runtime Info"),
    PYTHON_RUNNER("Python Runner", "Runtime Info"),
    WEB_PREVIEW("Live Web Preview", "Live Preview"),
    ANDROID_APK("Android APK Build", "APK Ready")
}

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

sealed interface AndroidBuildOutcome {
    data class ApkReady(
        val apkFile: File,
        val metadata: ApkMetadata?,
        val runId: Long,
        val runNumber: Int
    ) : AndroidBuildOutcome

    data class BuildFailed(
        val message: String,
        val runId: Long? = null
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

/**
 * Coordinates real execution runtimes for Codevean:
 * - Web projects: local sandboxed WebView preview handle
 * - Android Kotlin projects: GitHub Actions workflow dispatch, live step polling, and APK artifact extraction
 * - Cloud Shell: GitHub Codespaces start/create/stop returning trusted HTTPS `web_url`
 * - Termux Bridge (optional): `com.termux.RUN_COMMAND` intent + scoped PendingIntent BroadcastReceiver
 */
class ExecutionRuntimeManager(
    context: Context,
    private val gitHubApiClient: GitHubApiClient,
    private val workspaceFileManager: WorkspaceFileManager,
    private val secretVault: SecretVault
) {

    private val appContext = context.applicationContext
    private val localWebPreviewServer = LocalWebPreviewServer()

    val apkCacheDir: File
        get() = File(appContext.cacheDir, "apks").apply { mkdirs() }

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

    // -------------------------------------------------------------------------
    // 1. Web Projects -> Local WebView Entry
    // -------------------------------------------------------------------------

    suspend fun resolveWebPreview(
        project: WorkspaceProject,
        activeFilePath: String? = null
    ): WebPreviewHandle? {
        val tree = suspendRunCatching {
            workspaceFileManager.listWorkspaceTree(project.workspacePath)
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
                compareBy<com.example.core.data.workspace.WorkspaceFileNode> {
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
                        compareBy<com.example.core.data.workspace.WorkspaceFileNode> {
                            if (isDeprioritizedWebAssetPath(it.relativePath)) 1 else 0
                        }.thenBy { it.depth }.thenBy { it.relativePath.length }
                    )
                    .firstOrNull()
            }
        } ?: return null

        val html = suspendRunCatching {
            workspaceFileManager.readFileText(project.workspacePath, targetFile.relativePath)
        }.getOrNull() ?: return null
        val workspaceDir = File(project.workspacePath)
        val serverUrl = withContext(Dispatchers.IO) {
            try {
                val port = localWebPreviewServer.ensureStarted(workspaceDir)
                LocalWebPreviewServer.buildUrl(port, targetFile.relativePath)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                null
            }
        }
        val targetParentDir = File(project.workspacePath, targetFile.relativePath).parentFile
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
                "Link this workspace to a GitHub repository (clone from GitHub or configure in Tools -> GitHub & builds) to run GitHub Actions APK builds."
            )
        }
        if (!secretVault.hasSecret(SecretVault.KEY_GITHUB_OAUTH_TOKEN)) {
            return AndroidBuildOutcome.NeedsSetup(
                "Add a GitHub Fine-Grained PAT (Actions + Contents) in Tools -> GitHub & builds to trigger and download debug APKs."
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

        onLog("> Triggering workflow '${activeWorkflow.name}' on $branch...", false, false)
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
            onLog("✗ Workflow dispatch failed: $detail", true, false)
            return AndroidBuildOutcome.BuildFailed(detail)
        }

        onProgress(0.45f)
        delay(1_800L)

        var latchedRunId: Long? = null
        var latestRunNumber = 0
        val seenSteps = mutableSetOf<String>()

        // Poll with backoff up to ~2 minutes for the newly dispatched workflow run to appear and complete
        for (attempt in 0 until MAX_ACTIONS_POLL_ATTEMPTS) {
            val runs = gitHubApiClient.listWorkflowRuns(owner, repo, perPage = 10).getOrElse { err ->
                val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Failed polling workflow runs."
                return AndroidBuildOutcome.BuildFailed(msg, latchedRunId)
            }

            val run = if (latchedRunId != null) {
                runs.firstOrNull { it.id == latchedRunId }
            } else {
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
                        runId = run.id
                    )
                }
            }

            onLog("> Run #${run.runNumber}: ${run.status} (poll ${attempt + 1}/$MAX_ACTIONS_POLL_ATTEMPTS)...", false, false)
            onProgress((0.50f + (attempt * 0.02f)).coerceAtMost(0.82f))
            delay(4_000L)
        }

        if (latchedRunId == null) {
            return AndroidBuildOutcome.BuildFailed(
                message = "Dispatched workflow '${activeWorkflow.name}' on '$branch', but no matching workflow_dispatch run appeared within the polling window."
            )
        }

        return AndroidBuildOutcome.BuildFailed(
            message = "Build is still running on GitHub Actions (Run #$latestRunNumber). Check Tools -> GitHub & builds to download the APK once finished.",
            runId = latchedRunId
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
        runCatching { tempZip.delete() }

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
        gitHubApiClient.stopCodespace(name).map { Unit }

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

        try {
            val resultIntent = Intent(callbackAction).setPackage(appContext.packageName)
            val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pendingIntent = PendingIntent.getBroadcast(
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
                return@withContext TermuxExecutionResult.Failure(
                    "${ex.message ?: "Failed starting Termux command service."}\n$TERMUX_SETUP_TIP"
                )
            }

            withTimeoutOrNull(TERMUX_TIMEOUT_MS) {
                deferred.await()
            } ?: TermuxExecutionResult.Failure(
                "Termux did not return output within 25s.\n$TERMUX_SETUP_TIP"
            )
        } finally {
            runCatching { appContext.unregisterReceiver(receiver) }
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

        private const val MAX_ACTIONS_POLL_ATTEMPTS = 28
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

        internal fun computeTermuxPendingIntentFlags(sdkInt: Int = Build.VERSION.SDK_INT): Int =
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (sdkInt >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)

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
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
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
         * Resolves execution runtime using 3-tier priority:
         * 1. Active open file extension (.c, .py, .html/.htm, .kt/.java/.kts)
         * 2. Disk scan of [workspaceDir] (index.html, *.c, *.py, build.gradle.kts)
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
                "py" -> return ExecutionRuntime.PYTHON_RUNNER
                "html", "htm" -> return ExecutionRuntime.WEB_PREVIEW
                "kt", "java", "kts" -> return ExecutionRuntime.ANDROID_APK
            }

            if (workspaceDir.exists() && workspaceDir.isDirectory) {
                var hasIndexHtml = false
                var hasCFile = false
                var hasPyFile = false
                var hasGradleKts = false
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
                            name.endsWith(".c") -> hasCFile = true
                            name.endsWith(".py") -> hasPyFile = true
                            name == "build.gradle.kts" -> hasGradleKts = true
                        }
                    }

                when {
                    hasIndexHtml -> return ExecutionRuntime.WEB_PREVIEW
                    hasCFile -> return ExecutionRuntime.C_RUNNER
                    hasPyFile -> return ExecutionRuntime.PYTHON_RUNNER
                    hasGradleKts -> return ExecutionRuntime.ANDROID_APK
                }
            }

            return when (projectTemplate.trim().lowercase()) {
                "c" -> ExecutionRuntime.C_RUNNER
                "python", "py" -> ExecutionRuntime.PYTHON_RUNNER
                "web", "html" -> ExecutionRuntime.WEB_PREVIEW
                else -> ExecutionRuntime.ANDROID_APK
            }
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
    }
}
