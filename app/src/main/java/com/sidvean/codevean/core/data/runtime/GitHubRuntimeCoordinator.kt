package com.sidvean.codevean.core.data.runtime

import android.content.Context
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubCodespaceDto
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.projects.WorkspaceProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.File
import java.time.Instant

internal object GitHubRuntimeCoordinator {
    private const val MAX_ACTIONS_POLL_ATTEMPTS = 90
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

    private fun parseIsoInstantEpochSec(iso: String?): Long? {
        val trimmed = iso?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return runCatching { Instant.parse(trimmed).epochSecond }.getOrNull()
    }

    suspend fun runAndroidCloudBuild(
        appContext: Context,
        apkCacheDir: File,
        gitHubApiClient: GitHubApiClient,
        secretVault: SecretVault,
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
                    return downloadArtifactForRun(
                        appContext = appContext,
                        apkCacheDir = apkCacheDir,
                        gitHubApiClient = gitHubApiClient,
                        owner = owner,
                        repo = repo,
                        runId = run.id,
                        runNumber = run.runNumber,
                        onLog = onLog
                    )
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
        appContext: Context,
        apkCacheDir: File,
        gitHubApiClient: GitHubApiClient,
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

    suspend fun runCodespaceStartupStateMachine(
        owner: String,
        repo: String,
        listCodespaces: suspend () -> List<GitHubCodespaceDto>,
        getCodespace: suspend (String) -> GitHubCodespaceDto,
        createCodespace: suspend () -> GitHubCodespaceDto,
        startCodespace: suspend (String) -> GitHubCodespaceDto,
        timeoutMs: Long,
        pollIntervalMs: Long,
        nowMs: () -> Long,
        delayFn: suspend (Long) -> Unit,
        onPhaseUpdate: (CodespaceStartupUpdate) -> Unit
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
            onPhaseUpdate(CodespaceStartupUpdate(ExecutionRuntimeManager.PHASE_TIMED_OUT, session))
            return CodespaceStartOutcome.TimedOut(
                session = session,
                lastState = stateLabel,
                message = "Container did not become Available within ${timeoutMs / 1000}s (last state: $stateLabel)."
            )
        }

        try {
            onPhaseUpdate(CodespaceStartupUpdate(ExecutionRuntimeManager.PHASE_CHECKING_CONTAINERS, null))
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

            onPhaseUpdate(CodespaceStartupUpdate(ExecutionRuntimeManager.PHASE_CONTAINER_READY, readySession))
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
}
