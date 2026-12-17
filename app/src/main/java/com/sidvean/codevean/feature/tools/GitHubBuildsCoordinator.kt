package com.sidvean.codevean.feature.tools

import android.content.Context
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubWorkflowRunDto
import com.sidvean.codevean.core.data.remote.WorkflowFailureLogReport
import com.sidvean.codevean.core.data.runtime.AndroidBuildOutcome
import com.sidvean.codevean.core.data.runtime.CodespaceStartOutcome
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * Coordinates GitHub Actions builds, live workflow run polling, failure log inspection,
 * APK artifact downloads, and GitHub Codespaces / Cloud Shell launches.
 */
internal class GitHubBuildsCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ToolsUiState>,
    private val gitHubApiClient: GitHubApiClient,
    private val secretVault: SecretVault,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val parseActiveOwnerRepo: () -> Pair<String, String>?,
    private val onRefreshGitHubData: () -> Unit
) {
    private var codespaceStartupJob: Job? = null
    private var workflowPollingJob: Job? = null
    private var workflowFailureFetchJob: Job? = null
    private var triggerBuildJob: Job? = null
    private var downloadApkJob: Job? = null
    private var prefetchFailureJob: Job? = null
    private var pendingWorkflowRunIdToWatch: Long? = null
    private var lastCodespaceRequest: Pair<String, String>? = null

    fun cancelWorkspaceJobs() {
        codespaceStartupJob?.cancel()
        codespaceStartupJob = null
        workflowPollingJob?.cancel()
        workflowPollingJob = null
        workflowFailureFetchJob?.cancel()
        workflowFailureFetchJob = null
        triggerBuildJob?.cancel()
        triggerBuildJob = null
        downloadApkJob?.cancel()
        downloadApkJob = null
        prefetchFailureJob?.cancel()
        prefetchFailureJob = null
    }

    fun clearLastCodespaceRequest() {
        lastCodespaceRequest = null
    }

    fun isWorkflowPollingActive(): Boolean = workflowPollingJob?.isActive == true

    fun flushPendingWorkflowRunIfReady() {
        val pendingRunId = pendingWorkflowRunIdToWatch
        if (pendingRunId != null && parseActiveOwnerRepo() != null) {
            pendingWorkflowRunIdToWatch = null
            watchWorkflowRun(pendingRunId)
        }
    }

    fun triggerGitHubActionsBuild() {
        if (uiState.value.github.isTriggeringBuild) return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            uiState.update {
                it.copy(
                    github = it.github.copy(
                        errorBanner = "Link this workspace to a GitHub repository first."
                    )
                )
            }
            return
        }
        val expectedProjectId = uiState.value.activeProject?.id
        val (owner, repo) = slugParts
        val branch = uiState.value.github.currentBranch

        triggerBuildJob?.cancel()
        triggerBuildJob = scope.launch {
            uiState.update {
                if (it.activeProject?.id != expectedProjectId) return@update it
                it.copy(
                    github = it.github.copy(
                        isTriggeringBuild = true,
                        errorBanner = null,
                        isConflictBanner = false
                    )
                )
            }
            val workflows = gitHubApiClient.listWorkflows(owner, repo).getOrElse { err ->
                val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Unable to read Actions workflows."
                uiState.update {
                    if (it.activeProject?.id != expectedProjectId) return@update it
                    it.copy(github = it.github.copy(isTriggeringBuild = false, errorBanner = msg))
                }
                return@launch
            }
            val activeWorkflows = workflows.filter { it.state.equals("active", ignoreCase = true) }
            val target = activeWorkflows.firstOrNull { wf ->
                wf.path.endsWith("release-apk.yml", ignoreCase = true) ||
                    wf.name.contains("Release APK", ignoreCase = true)
            } ?: activeWorkflows.firstOrNull { wf ->
                wf.path.endsWith("android-build.yml", ignoreCase = true) ||
                    wf.name.contains("Android", ignoreCase = true) ||
                    wf.name.contains("Debug", ignoreCase = true)
            } ?: activeWorkflows.firstOrNull()
            if (target == null) {
                uiState.update {
                    if (it.activeProject?.id != expectedProjectId) return@update it
                    it.copy(
                        github = it.github.copy(
                            isTriggeringBuild = false,
                            errorBanner = "No active workflow found in .github/workflows/ for $owner/$repo."
                        )
                    )
                }
                return@launch
            }
            val previousMaxRunId = gitHubApiClient.listWorkflowRuns(owner, repo, perPage = 5)
                .getOrNull()
                ?.maxOfOrNull { it.id }
                ?: (uiState.value.github.workflowRuns.maxOfOrNull { it.id } ?: 0L)

            gitHubApiClient.triggerWorkflowDispatch(owner, repo, target.id.toString(), branch)
                .onSuccess {
                    if (uiState.value.activeProject?.id != expectedProjectId) return@onSuccess
                    uiState.update {
                        if (it.activeProject?.id != expectedProjectId) return@update it
                        it.copy(
                            github = it.github.copy(isTriggeringBuild = false),
                            statusMessage = "Dispatched '${target.name}' on $branch · tracking live status…"
                        )
                    }
                    startLiveWorkflowPolling(
                        owner = owner,
                        repo = repo,
                        branch = branch,
                        workflowId = target.id,
                        workflowName = target.name,
                        previousMaxRunId = previousMaxRunId,
                        explicitRunId = null
                    )
                }
                .onFailure { err ->
                    val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Workflow dispatch failed."
                    uiState.update {
                        if (it.activeProject?.id != expectedProjectId) return@update it
                        it.copy(github = it.github.copy(isTriggeringBuild = false, errorBanner = msg))
                    }
                }
        }
    }

    /**
     * Focuses and tracks a specific GitHub Actions workflow run ([runId]), e.g. when opened from
     * an Android system notification or selected in GitHub & builds.
     */
    fun watchWorkflowRun(runId: Long) {
        if (runId <= 0L) return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            pendingWorkflowRunIdToWatch = runId
            return
        }
        pendingWorkflowRunIdToWatch = null
        val (owner, repo) = slugParts
        val branch = uiState.value.github.currentBranch.ifBlank { "main" }
        startLiveWorkflowPolling(
            owner = owner,
            repo = repo,
            branch = branch,
            workflowId = null,
            workflowName = uiState.value.github.liveWorkflowStatus?.name
                ?: uiState.value.github.latestBuild.workflowTitle.ifBlank { "GitHub Actions" },
            previousMaxRunId = 0L,
            explicitRunId = runId
        )
    }

    fun stopWorkflowPolling() {
        workflowPollingJob?.cancel()
        workflowPollingJob = null
    }

    private fun startLiveWorkflowPolling(
        owner: String,
        repo: String,
        branch: String,
        workflowId: Long?,
        workflowName: String,
        previousMaxRunId: Long,
        explicitRunId: Long?
    ) {
        val expectedProjectId = uiState.value.activeProject?.id
        workflowPollingJob?.cancel()
        workflowPollingJob = scope.launch {
            val startedMs = System.currentTimeMillis()
            var latchedRunId: Long? = explicitRunId
            var lastNotifiedTransitionKey: String? = null

            if (explicitRunId == null) {
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        github = state.github.copy(
                            liveWorkflowStatus = WorkflowLiveStatus(
                                runId = 0L,
                                runNumber = 0,
                                name = workflowName.ifBlank { "GitHub Actions" },
                                branch = branch,
                                status = "queued",
                                conclusion = null,
                                elapsedSeconds = 0
                            )
                        )
                    )
                }
            }

            // Poll on a bounded 6s interval for up to 10 minutes (100 attempts)
            val maxPollAttempts = 100
            val pollIntervalMs = 6_000L

            for (attempt in 0 until maxPollAttempts) {
                if (uiState.value.activeProject?.id != expectedProjectId || parseActiveOwnerRepo() != (owner to repo)) break
                val elapsedSec = ((System.currentTimeMillis() - startedMs) / 1000L).toInt().coerceAtLeast(0)

                val runDto: GitHubWorkflowRunDto? = if (latchedRunId != null && latchedRunId > 0L) {
                    gitHubApiClient.fetchWorkflowRunDetails(
                        owner = owner,
                        repo = repo,
                        branch = branch,
                        runId = latchedRunId
                    ).getOrNull()
                } else {
                    val recentRuns = gitHubApiClient.listWorkflowRuns(owner, repo, perPage = 10)
                        .getOrNull()
                        .orEmpty()
                    recentRuns.firstOrNull { candidate ->
                        val isNew = if (previousMaxRunId > 0L) {
                            candidate.id > previousMaxRunId
                        } else {
                            true
                        }
                        val branchMatches = branch.isBlank() ||
                            candidate.headBranch.equals(branch, ignoreCase = true)
                        val wfMatches = workflowId == null ||
                            workflowId == 0L ||
                            candidate.workflowId == 0L ||
                            candidate.workflowId == workflowId
                        isNew && branchMatches && wfMatches
                    }
                }

                if (uiState.value.activeProject?.id != expectedProjectId || parseActiveOwnerRepo() != (owner to repo)) break

                if (runDto == null) {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        val currentLive = state.github.liveWorkflowStatus
                        if (currentLive == null) state else state.copy(
                            github = state.github.copy(
                                liveWorkflowStatus = currentLive.copy(elapsedSeconds = elapsedSec)
                            )
                        )
                    }
                    delay(if (attempt < 2) 2_500L else pollIntervalMs)
                    continue
                }

                latchedRunId = runDto.id
                val cachedFailureReport = uiState.value.github.failureReportsByRunId[runDto.id]
                val nextLiveStatus = runDto.toLiveStatus(
                    existingElapsedSec = elapsedSec,
                    cachedReport = cachedFailureReport
                )

                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    val updatedRuns = buildList {
                        add(runDto)
                        state.github.workflowRuns.forEach { existing ->
                            if (existing.id != runDto.id) add(existing)
                        }
                    }.take(8)
                    state.copy(
                        github = state.github.copy(
                            workflowRuns = updatedRuns,
                            latestBuild = runDto.toSummary(),
                            liveWorkflowStatus = nextLiveStatus
                        )
                    )
                }

                val transitionKey = "${runDto.id}:${runDto.status.lowercase(Locale.US)}:${runDto.conclusion?.lowercase(Locale.US).orEmpty()}"
                val isCompleted = runDto.status.equals("completed", ignoreCase = true)
                val isFailure = isCompleted && !runDto.conclusion.equals("success", ignoreCase = true)

                if (transitionKey != lastNotifiedTransitionKey && !isFailure) {
                    lastNotifiedTransitionKey = transitionKey
                    CodeveanMessagingService.showWorkflowStatusNotification(
                        context = appContext,
                        runId = runDto.id,
                        workflowName = runDto.name.ifBlank { workflowName },
                        status = runDto.status,
                        conclusion = runDto.conclusion,
                        branch = runDto.headBranch.ifBlank { branch },
                        runNumber = runDto.runNumber
                    )
                }

                if (isCompleted) {
                    if (isFailure) {
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            val live = state.github.liveWorkflowStatus
                            state.copy(
                                github = state.github.copy(
                                    liveWorkflowStatus = live?.copy(isFetchingFailureLogs = true)
                                )
                            )
                        }
                        val report = gitHubApiClient.fetchFailedWorkflowLogs(
                            owner = owner,
                            repo = repo,
                            runId = runDto.id,
                            runHint = runDto
                        ).getOrNull()

                        if (uiState.value.activeProject?.id != expectedProjectId || parseActiveOwnerRepo() != (owner to repo)) break

                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            val updatedCache = if (report != null) {
                                state.github.failureReportsByRunId + (runDto.id to report)
                            } else {
                                state.github.failureReportsByRunId
                            }
                            state.copy(
                                github = state.github.copy(
                                    failureReportsByRunId = updatedCache,
                                    liveWorkflowStatus = runDto.toLiveStatus(
                                        existingElapsedSec = elapsedSec,
                                        cachedReport = report
                                    )
                                )
                            )
                        }

                        if (transitionKey != lastNotifiedTransitionKey) {
                            lastNotifiedTransitionKey = transitionKey
                            CodeveanMessagingService.showWorkflowStatusNotification(
                                context = appContext,
                                runId = runDto.id,
                                workflowName = runDto.name.ifBlank { workflowName },
                                status = runDto.status,
                                conclusion = runDto.conclusion,
                                branch = runDto.headBranch.ifBlank { branch },
                                runNumber = runDto.runNumber,
                                failedStepHint = report?.primaryFailedStepName ?: report?.primaryFailedJobName
                            )
                        }
                    }
                    break
                }

                delay(pollIntervalMs)
            }
        }
    }

    fun prefetchFailedRunReport(
        owner: String,
        repo: String,
        runDto: GitHubWorkflowRunDto
    ) {
        if (uiState.value.github.failureReportsByRunId.containsKey(runDto.id)) return
        val expectedProjectId = uiState.value.activeProject?.id
        prefetchFailureJob?.cancel()
        prefetchFailureJob = scope.launch {
            val report = gitHubApiClient.fetchFailedWorkflowLogs(
                owner = owner,
                repo = repo,
                runId = runDto.id,
                runHint = runDto
            ).getOrNull() ?: return@launch

            if (uiState.value.activeProject?.id != expectedProjectId || parseActiveOwnerRepo() != (owner to repo)) return@launch

            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                val currentLive = state.github.liveWorkflowStatus
                val updatedLive = if (currentLive?.runId == runDto.id) {
                    runDto.toLiveStatus(
                        existingElapsedSec = currentLive.elapsedSeconds,
                        cachedReport = report
                    )
                } else {
                    currentLive
                }
                state.copy(
                    github = state.github.copy(
                        failureReportsByRunId = state.github.failureReportsByRunId + (runDto.id to report),
                        liveWorkflowStatus = updatedLive
                    )
                )
            }
        }
    }

    /**
     * Loads the extracted failure log report for [runId] (or the current latest failed run) and
     * opens the in-app Failure Log inspection sheet.
     */
    fun viewWorkflowFailureLogs(runId: Long? = null) {
        val targetRunId = runId
            ?: uiState.value.github.liveWorkflowStatus?.runId?.takeIf { it > 0L }
            ?: uiState.value.github.latestBuild.runId
            ?: return

        val cached = uiState.value.github.failureReportsByRunId[targetRunId]
        if (cached != null) {
            uiState.update { state ->
                state.copy(
                    github = state.github.copy(activeFailureLogSheetReport = cached)
                )
            }
            return
        }

        val expectedProjectId = uiState.value.activeProject?.id
        val slugParts = parseActiveOwnerRepo() ?: return
        val (owner, repo) = slugParts
        val runHint = uiState.value.github.workflowRuns.firstOrNull { it.id == targetRunId }

        workflowFailureFetchJob?.cancel()
        workflowFailureFetchJob = scope.launch {
            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(
                    github = state.github.copy(
                        isLoadingFailureLogsRunId = targetRunId,
                        liveWorkflowStatus = state.github.liveWorkflowStatus?.let { live ->
                            if (live.runId == targetRunId) live.copy(isFetchingFailureLogs = true) else live
                        }
                    )
                )
            }

            gitHubApiClient.fetchFailedWorkflowLogs(
                owner = owner,
                repo = repo,
                runId = targetRunId,
                runHint = runHint
            ).onSuccess { report ->
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    val updatedLive = state.github.liveWorkflowStatus?.let { live ->
                        if (live.runId == targetRunId) {
                            live.copy(
                                isFetchingFailureLogs = false,
                                failedJobName = report.primaryFailedJobName,
                                failedStepName = report.primaryFailedStepName,
                                failureLogsPreview = report.logExcerpt.lineSequence().take(6).joinToString("\n"),
                                failureReport = report
                            )
                        } else {
                            live
                        }
                    }
                    state.copy(
                        github = state.github.copy(
                            isLoadingFailureLogsRunId = null,
                            failureReportsByRunId = state.github.failureReportsByRunId + (targetRunId to report),
                            activeFailureLogSheetReport = report,
                            liveWorkflowStatus = updatedLive
                        )
                    )
                }
            }.onFailure { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not fetch failed workflow logs."
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        github = state.github.copy(
                            isLoadingFailureLogsRunId = null,
                            liveWorkflowStatus = state.github.liveWorkflowStatus?.copy(isFetchingFailureLogs = false),
                            errorBanner = msg
                        ),
                        statusMessage = msg
                    )
                }
            }
        }
    }

    fun dismissWorkflowFailureLogSheet() {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(activeFailureLogSheetReport = null)
            )
        }
    }

    /**
     * Fetches the [WorkflowFailureLogReport] for [runId] (using cache when available) and invokes
     * [onReportReady] so the caller can navigate to Core and trigger `coreViewModel.diagnoseWorkflowFailure(report)`.
     */
    fun fixWorkflowFailureWithCore(
        runId: Long? = null,
        onReportReady: (WorkflowFailureLogReport) -> Unit
    ) {
        val targetRunId = runId
            ?: uiState.value.github.liveWorkflowStatus?.runId?.takeIf { it > 0L }
            ?: uiState.value.github.latestBuild.runId
            ?: return

        val cached = uiState.value.github.failureReportsByRunId[targetRunId]
        if (cached != null) {
            uiState.update { state ->
                state.copy(
                    github = state.github.copy(activeFailureLogSheetReport = null)
                )
            }
            onReportReady(cached)
            return
        }

        val expectedProjectId = uiState.value.activeProject?.id
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            uiState.update {
                it.copy(statusMessage = "Link this workspace to a GitHub repository first.")
            }
            return
        }
        val (owner, repo) = slugParts
        val runHint = uiState.value.github.workflowRuns.firstOrNull { it.id == targetRunId }

        workflowFailureFetchJob?.cancel()
        workflowFailureFetchJob = scope.launch {
            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(
                    github = state.github.copy(
                        isLoadingFailureLogsRunId = targetRunId,
                        activeFailureLogSheetReport = null,
                        liveWorkflowStatus = state.github.liveWorkflowStatus?.let { live ->
                            if (live.runId == targetRunId) live.copy(isFetchingFailureLogs = true) else live
                        }
                    ),
                    statusMessage = "Extracting failed workflow logs for Core…"
                )
            }

            gitHubApiClient.fetchFailedWorkflowLogs(
                owner = owner,
                repo = repo,
                runId = targetRunId,
                runHint = runHint
            ).onSuccess { report ->
                if (uiState.value.activeProject?.id != expectedProjectId) return@onSuccess
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    val updatedLive = state.github.liveWorkflowStatus?.let { live ->
                        if (live.runId == targetRunId) {
                            live.copy(
                                isFetchingFailureLogs = false,
                                failedJobName = report.primaryFailedJobName,
                                failedStepName = report.primaryFailedStepName,
                                failureLogsPreview = report.logExcerpt.lineSequence().take(6).joinToString("\n"),
                                failureReport = report
                            )
                        } else {
                            live
                        }
                    }
                    state.copy(
                        github = state.github.copy(
                            isLoadingFailureLogsRunId = null,
                            failureReportsByRunId = state.github.failureReportsByRunId + (targetRunId to report),
                            liveWorkflowStatus = updatedLive
                        )
                    )
                }
                if (uiState.value.activeProject?.id == expectedProjectId) {
                    onReportReady(report)
                }
            }.onFailure { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not fetch workflow logs for Core."
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        github = state.github.copy(
                            isLoadingFailureLogsRunId = null,
                            liveWorkflowStatus = state.github.liveWorkflowStatus?.copy(isFetchingFailureLogs = false),
                            errorBanner = msg
                        ),
                        statusMessage = msg
                    )
                }
            }
        }
    }

    fun onDownloadBuildApkForRun(
        runId: Long,
        runNumber: Int,
        onApkReady: (File) -> Unit = {}
    ) {
        downloadBuildApkInternal(
            explicitRunId = runId,
            explicitRunNumber = runNumber,
            onApkReady = onApkReady
        )
    }

    fun onDownloadBuildApk(onApkReady: (File) -> Unit = {}) {
        downloadBuildApkInternal(
            explicitRunId = null,
            explicitRunNumber = null,
            onApkReady = onApkReady
        )
    }

    private fun downloadBuildApkInternal(
        explicitRunId: Long?,
        explicitRunNumber: Int?,
        onApkReady: (File) -> Unit
    ) {
        if (uiState.value.github.isDownloadingApk) return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            uiState.update {
                it.copy(github = it.github.copy(errorBanner = "Link a GitHub repository first to download Actions APKs."))
            }
            return
        }
        val latestBuild = uiState.value.github.latestBuild
        val fallbackSuccessfulRun = uiState.value.github.workflowRuns.firstOrNull { run ->
            run.status.equals("completed", ignoreCase = true) &&
                run.conclusion.equals("success", ignoreCase = true)
        }
        val runId = explicitRunId ?: if (latestBuild.runId != null && latestBuild.isPassed && !latestBuild.isRunning) {
            latestBuild.runId
        } else {
            fallbackSuccessfulRun?.id ?: latestBuild.runId
        }
        val runNumber = explicitRunNumber ?: if (runId == fallbackSuccessfulRun?.id && fallbackSuccessfulRun != null) {
            fallbackSuccessfulRun.runNumber
        } else {
            latestBuild.runNumber
        }
        if (runId == null) {
            uiState.update {
                it.copy(github = it.github.copy(errorBanner = "Sync GitHub Actions first to locate a completed build run."))
            }
            return
        }

        val expectedProjectId = uiState.value.activeProject?.id
        val (owner, repo) = slugParts
        downloadApkJob?.cancel()
        downloadApkJob = scope.launch {
            uiState.update {
                if (it.activeProject?.id != expectedProjectId) return@update it
                it.copy(
                    github = it.github.copy(
                        isDownloadingApk = true,
                        downloadingApkRunId = explicitRunId,
                        errorBanner = null,
                        isConflictBanner = false
                    )
                )
            }
            val outcome = suspendRunCatching {
                executionRuntimeManager.downloadArtifactForRun(owner, repo, runId, runNumber)
            }.getOrElse { err ->
                AndroidBuildOutcome.BuildFailed(err.message ?: "Failed to download APK artifact.")
            }
            when (outcome) {
                is AndroidBuildOutcome.ApkReady -> {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            github = state.github.copy(
                                isDownloadingApk = false,
                                downloadingApkRunId = null,
                                downloadedApkPath = outcome.apkFile.absolutePath,
                                downloadedApkMeta = outcome.metadata
                            ),
                            statusMessage = "Downloaded ${outcome.apkFile.name} from Run #$runNumber (${outcome.metadata?.fileSizeLabel ?: "ready"})."
                        )
                    }
                    if (uiState.value.activeProject?.id == expectedProjectId) {
                        onApkReady(outcome.apkFile)
                    }
                }

                is AndroidBuildOutcome.StillRunning -> {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            github = state.github.copy(
                                isDownloadingApk = false,
                                downloadingApkRunId = null,
                                errorBanner = null
                            ),
                            statusMessage = outcome.message
                        )
                    }
                }

                is AndroidBuildOutcome.BuildFailed -> {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            github = state.github.copy(
                                isDownloadingApk = false,
                                downloadingApkRunId = null,
                                errorBanner = outcome.message
                            )
                        )
                    }
                }

                is AndroidBuildOutcome.NeedsSetup -> {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            github = state.github.copy(
                                isDownloadingApk = false,
                                downloadingApkRunId = null,
                                errorBanner = outcome.message
                            )
                        )
                    }
                }
            }
        }
    }

    fun openCloudShell() {
        if (!secretVault.hasGitHubToken()) {
            uiState.update {
                it.copy(
                    isRuntimeInfoSheetVisible = false,
                    statusMessage = "Sign in with GitHub (or add a GitHub PAT in Tools -> GitHub & builds) to launch Cloud Shell."
                )
            }
            return
        }

        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            uiState.update { state ->
                state.copy(
                    isRuntimeInfoSheetVisible = false,
                    github = state.github.copy(
                        isRepoPickerVisible = true,
                        launchCloudShellAfterRepoLink = true
                    ),
                    statusMessage = "Select a GitHub repository to launch Cloud Shell."
                )
            }
            if (uiState.value.github.userRepos.isEmpty()) {
                onRefreshGitHubData()
            }
            return
        }
        val (owner, repo) = slugParts
        val branch = uiState.value.github.currentBranch
        openCloudShellForRepo("$owner/$repo", branch)
    }

    fun openCloudShellForRepo(slug: String, branch: String) {
        val parts = slug.trim().split('/').filter { it.isNotBlank() }
        if (parts.size != 2) return
        val (owner, repo) = parts[0] to parts[1]
        val normalizedSlug = "$owner/$repo"
        lastCodespaceRequest = normalizedSlug to branch

        val expectedProjectId = uiState.value.activeProject?.id
        codespaceStartupJob?.cancel()
        codespaceStartupJob = scope.launch {
            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                val existingSessionForRepo = state.github.codespaceSession
                    ?.takeIf { it.repoSlug.equals(normalizedSlug, ignoreCase = true) }
                state.copy(
                    isRuntimeInfoSheetVisible = false,
                    github = state.github.copy(
                        activeCodespaceRepoSlug = normalizedSlug,
                        codespaceSession = existingSessionForRepo,
                        isStartingCodespace = true,
                        codespacePhaseLabel = ExecutionRuntimeManager.PHASE_CHECKING_CONTAINERS,
                        codespaceTimedOut = false,
                        codespaceError = null,
                        externalCodespaceUrlToOpen = null,
                        errorBanner = null,
                        isConflictBanner = false
                    ),
                    statusMessage = "Preparing GitHub Codespace for Chrome…"
                )
            }

            val outcome = executionRuntimeManager.openOrStartCodespace(
                owner = owner,
                repo = repo,
                branch = branch,
                onPhaseUpdate = { update ->
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            github = state.github.copy(
                                codespacePhaseLabel = update.phaseLabel,
                                codespaceSession = update.session ?: state.github.codespaceSession
                            )
                        )
                    }
                }
            )

            when (outcome) {
                is CodespaceStartOutcome.Ready -> {
                    val targetUrl = outcome.session.webUrl
                        .takeIf { GitHubApiClient.isTrustedCodespaceUrl(it) }
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            github = state.github.copy(
                                isStartingCodespace = false,
                                codespaceSession = outcome.session,
                                codespacePhaseLabel = ExecutionRuntimeManager.PHASE_CONTAINER_READY,
                                codespaceTimedOut = false,
                                codespaceError = if (targetUrl == null) "Blocked untrusted Codespace URL." else null,
                                externalCodespaceUrlToOpen = targetUrl
                            ),
                            statusMessage = if (targetUrl != null) {
                                "Opening Codespace in Chrome…"
                            } else {
                                "Blocked untrusted Codespace URL."
                            }
                        )
                    }
                }
                is CodespaceStartOutcome.TimedOut -> {
                    val fallbackUrl = (outcome.session ?: uiState.value.github.codespaceSession)
                        ?.webUrl
                        ?.takeIf { GitHubApiClient.isTrustedCodespaceUrl(it) }
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            github = state.github.copy(
                                isStartingCodespace = false,
                                codespaceSession = outcome.session ?: state.github.codespaceSession,
                                codespacePhaseLabel = ExecutionRuntimeManager.PHASE_TIMED_OUT,
                                codespaceTimedOut = true,
                                codespaceError = outcome.message,
                                externalCodespaceUrlToOpen = fallbackUrl
                            ),
                            statusMessage = if (fallbackUrl != null) {
                                "Opening Codespace in Chrome while container finishes booting…"
                            } else {
                                outcome.message
                            }
                        )
                    }
                }
                is CodespaceStartOutcome.Failed -> {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            github = state.github.copy(
                                isStartingCodespace = false,
                                codespaceSession = outcome.session ?: state.github.codespaceSession,
                                codespacePhaseLabel = null,
                                codespaceTimedOut = false,
                                codespaceError = outcome.message,
                                errorBanner = outcome.message
                            ),
                            statusMessage = outcome.message
                        )
                    }
                }
            }
        }
    }

    fun consumeExternalCodespaceUrl() {
        uiState.update { state ->
            state.copy(github = state.github.copy(externalCodespaceUrlToOpen = null))
        }
    }

    fun retryOpenCloudShell() {
        val last = lastCodespaceRequest
        if (last != null) {
            openCloudShellForRepo(last.first, last.second)
        } else {
            openCloudShell()
        }
    }

    fun dismissCloudShellSheet() {
        codespaceStartupJob?.cancel()
        codespaceStartupJob = null
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isStartingCodespace = false
                )
            )
        }
    }

    fun stopCodespace(codespaceName: String) {
        val cleanName = codespaceName.trim()
        if (cleanName.isEmpty()) return
        val expectedProjectId = uiState.value.activeProject?.id
        codespaceStartupJob?.cancel()
        codespaceStartupJob = null
        scope.launch {
            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(
                    github = state.github.copy(
                        isStartingCodespace = false,
                        isStoppingCodespace = true,
                        codespaceError = null
                    )
                )
            }
            executionRuntimeManager.stopCodespace(cleanName)
                .onSuccess {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            github = state.github.copy(
                                isStoppingCodespace = false,
                                codespaceSession = null,
                                codespacePhaseLabel = null,
                                codespaceTimedOut = false,
                                codespaceError = null
                            ),
                            statusMessage = "Stopped Codespace $cleanName"
                        )
                    }
                }
                .onFailure { err ->
                    val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Failed stopping Codespace."
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            github = state.github.copy(
                                isStoppingCodespace = false,
                                codespaceError = msg
                            ),
                            statusMessage = msg
                        )
                    }
                }
        }
    }
}

internal fun GitHubWorkflowRunDto.toSummary(): GitHubBuildRunSummary {
    val normalizedStatus = when {
        status.equals("completed", ignoreCase = true) && conclusion.equals("success", ignoreCase = true) -> "PASSED"
        status.equals("completed", ignoreCase = true) -> (conclusion ?: "FAILED").uppercase(Locale.US)
        else -> status.uppercase(Locale.US)
    }
    return GitHubBuildRunSummary(
        runId = id,
        runNumber = runNumber,
        workflowTitle = name.ifBlank { "GitHub Actions workflow" },
        taskLabel = "workflow #$runNumber",
        branch = headBranch.ifBlank { "main" },
        durationLabel = updatedAt.take(10).ifBlank { "recent" },
        statusLabel = normalizedStatus,
        isPassed = status.equals("completed", ignoreCase = true) && conclusion.equals("success", ignoreCase = true),
        isRunning = !status.equals("completed", ignoreCase = true)
    )
}

internal fun GitHubWorkflowRunDto.toLiveStatus(
    existingElapsedSec: Int = 0,
    cachedReport: WorkflowFailureLogReport? = null
): WorkflowLiveStatus {
    val preview = cachedReport?.logExcerpt
        ?.lineSequence()
        ?.filter { it.isNotBlank() }
        ?.take(6)
        ?.joinToString("\n")
        ?.takeIf { it.isNotBlank() }
    return WorkflowLiveStatus(
        runId = id,
        runNumber = runNumber,
        name = name.ifBlank { "GitHub Actions" },
        branch = headBranch.ifBlank { "main" },
        headSha = headSha,
        htmlUrl = htmlUrl,
        status = status.ifBlank { "queued" },
        conclusion = conclusion,
        elapsedSeconds = existingElapsedSec,
        failedJobName = cachedReport?.primaryFailedJobName,
        failedStepName = cachedReport?.primaryFailedStepName,
        failureLogsPreview = preview,
        failureReport = cachedReport,
        isFetchingFailureLogs = false
    )
}
