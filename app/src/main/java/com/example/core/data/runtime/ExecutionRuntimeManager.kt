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
import com.example.core.data.security.SecretVault
import com.example.core.data.workspace.WorkspaceFileManager
import com.example.feature.projects.WorkspaceProject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

data class WebPreviewHandle(
    val htmlContent: String,
    val baseUrl: String
)

data class CodespaceSession(
    val name: String,
    val state: String,
    val webUrl: String,
    val repoSlug: String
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

    val apkCacheDir: File
        get() = File(appContext.cacheDir, "apks").apply { mkdirs() }

    // -------------------------------------------------------------------------
    // 1. Web Projects -> Local WebView Entry
    // -------------------------------------------------------------------------

    suspend fun resolveWebPreview(project: WorkspaceProject): WebPreviewHandle? {
        val tree = runCatching {
            workspaceFileManager.listWorkspaceTree(project.workspacePath)
        }.getOrDefault(emptyList())
        val indexFile = tree.firstOrNull { !it.isDirectory && it.name.equals("index.html", ignoreCase = true) }
            ?: return null
        val html = runCatching {
            workspaceFileManager.readFileText(project.workspacePath, indexFile.relativePath)
        }.getOrNull() ?: return null
        val baseUrl = File(project.workspacePath).toURI().toString()
        return WebPreviewHandle(htmlContent = html, baseUrl = baseUrl)
    }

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

        if (activeWorkflow != null) {
            onLog("> Triggering workflow '${activeWorkflow.name}' on $branch...", false, false)
            gitHubApiClient.triggerWorkflowDispatch(
                owner = owner,
                repo = repo,
                workflowId = activeWorkflow.id.toString(),
                ref = branch
            ).onSuccess {
                onLog("✓ Workflow dispatch accepted by GitHub Actions.", false, true)
            }.onFailure { err ->
                val detail = (err as? GitHubApiException)?.userMessage ?: err.message.orEmpty()
                onLog("> Dispatch note: $detail — inspecting latest workflow run instead.", false, false)
            }
        } else {
            onLog("> No active workflow_dispatch definition found; checking latest Actions runs...", false, false)
        }

        onProgress(0.45f)
        delay(1_800L)

        var latestRunId: Long? = null
        var latestRunNumber = 0
        val seenSteps = mutableSetOf<String>()

        // Poll up to ~2 minutes for workflow completion
        for (attempt in 0 until MAX_ACTIONS_POLL_ATTEMPTS) {
            val runs = gitHubApiClient.listWorkflowRuns(owner, repo, perPage = 5).getOrElse { err ->
                val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Failed polling workflow runs."
                return AndroidBuildOutcome.BuildFailed(msg, latestRunId)
            }
            val run = runs.firstOrNull { it.headBranch == branch } ?: runs.firstOrNull()
                ?: return AndroidBuildOutcome.NeedsSetup(
                    "No GitHub Actions runs found for $owner/$repo yet. Push a workflow under .github/workflows/ first."
                )

            latestRunId = run.id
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

        return AndroidBuildOutcome.BuildFailed(
            message = "Build is still running on GitHub Actions (Run #$latestRunNumber). Check Tools -> GitHub & builds to download the APK once finished.",
            runId = latestRunId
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
        val apkArtifact = artifacts.firstOrNull {
            !it.expired && (it.name.contains("apk", ignoreCase = true) || it.name.contains("debug", ignoreCase = true))
        } ?: artifacts.firstOrNull { !it.expired }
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

    // -------------------------------------------------------------------------
    // 3. Cloud Shell (GitHub Codespaces)
    // -------------------------------------------------------------------------

    suspend fun openOrStartCodespace(
        owner: String,
        repo: String,
        branch: String
    ): Result<CodespaceSession> = withContext(Dispatchers.IO) {
        runCatching {
            val targetSlug = "$owner/$repo"
            val existingList = gitHubApiClient.listCodespaces().getOrThrow()
            val matching = existingList.firstOrNull {
                it.repository?.fullName.equals(targetSlug, ignoreCase = true)
            }

            val resolved = when {
                matching == null -> {
                    gitHubApiClient.createCodespace(owner, repo, branch).getOrThrow()
                }
                matching.state.equals("Available", ignoreCase = true) -> {
                    matching
                }
                else -> {
                    gitHubApiClient.startCodespace(matching.name).getOrThrow()
                }
            }

            val url = resolved.webUrl.trim()
            if (!GitHubApiClient.isTrustedCodespaceUrl(url)) {
                throw GitHubApiException.HttpFailure(
                    502,
                    "Codespace returned an unexpected or empty web URL."
                )
            }

            CodespaceSession(
                name = resolved.name,
                state = resolved.state,
                webUrl = url,
                repoSlug = targetSlug
            )
        }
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
            val pendingFlags = PendingIntent.FLAG_ONE_SHOT or
                PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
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

        private const val MAX_ACTIONS_POLL_ATTEMPTS = 28
        private const val TERMUX_TIMEOUT_MS = 25_000L
        private const val MAX_TERMUX_OUTPUT_CHARS = 12_000
    }
}
