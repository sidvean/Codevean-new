package com.sidvean.codevean.feature.tools

import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.memory.UserMemoryProfile
import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.CopilotUsageReport
import com.sidvean.codevean.core.data.remote.GitHubPagesInfo
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.remote.GitHubWorkflowRunDto
import com.sidvean.codevean.core.data.remote.WorkflowFailureLogReport
import com.sidvean.codevean.core.data.runtime.ApkMetadata
import com.sidvean.codevean.core.data.runtime.BackgroundJobRecord
import com.sidvean.codevean.core.data.runtime.CodespaceSession
import com.sidvean.codevean.core.data.social.AdminLoginEvent
import com.sidvean.codevean.core.data.social.AdminReportItem
import com.sidvean.codevean.core.data.social.FounderServerHealthReport
import com.sidvean.codevean.feature.core.CoreModelOption
import com.sidvean.codevean.feature.projects.WorkspaceProject

sealed interface ToolsScreenState {
    data object Loading : ToolsScreenState
    data object Empty : ToolsScreenState
    data object Content : ToolsScreenState
    data class Error(
        val title: String,
        val message: String
    ) : ToolsScreenState
}

enum class IssueFilter(val label: String) {
    ALL("All"),
    OPEN("Open"),
    CLOSED("Closed")
}

data class ProjectIssueItem(
    val id: String,
    val projectId: String,
    val title: String,
    val filePath: String?,
    val lineNumber: Int?,
    val milestone: String,
    val isDone: Boolean,
    val updatedAt: Long,
    val remoteNumber: Int? = null,
    val remoteHtmlUrl: String? = null,
    val isRemoteGitHubIssue: Boolean = false
) {
    val fileLocationLabel: String?
        get() = filePath?.let { path ->
            val shortName = path.substringAfterLast('/')
            if (lineNumber != null && lineNumber > 0) "$shortName:$lineNumber" else shortName
        }
}

sealed interface ApiKeyTestState {
    data object Idle : ApiKeyTestState
    data object Testing : ApiKeyTestState
    data class Success(val modelsCount: Int) : ApiKeyTestState
    data class Failure(val message: String) : ApiKeyTestState
}

data class GitHubBuildRunSummary(
    val runId: Long? = null,
    val runNumber: Int = 0,
    val workflowTitle: String = "No GitHub Actions runs yet",
    val taskLabel: String = "assembleDebug",
    val branch: String = "main",
    val durationLabel: String = "—",
    val statusLabel: String = "NOT RUN",
    val isPassed: Boolean = false,
    val isRunning: Boolean = false
)

data class GitModifiedFileItem(
    val relativePath: String,
    val fileName: String,
    val statusBadge: String = "M",
    val summary: String = "Modified in local workspace",
    val isSelected: Boolean = true
)

data class GitHubPagesUiState(
    val isWebProject: Boolean = false,
    val detectedPagesPath: String = "/",
    val isLoading: Boolean = false,
    val isPublishing: Boolean = false,
    val info: GitHubPagesInfo? = null,
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

data class GitHubWorkspaceUiState(
    val repoSlug: String = "local / workspace",
    val isLinkedToGitHub: Boolean = false,
    val hasGitHubToken: Boolean = false,
    val maskedGitHubToken: String? = null,
    val gitHubUserLogin: String? = null,
    val isTokenEditorVisible: Boolean = false,
    val tokenDraftInput: String = "",
    val userRepos: List<GitHubRepoDto> = emptyList(),
    val isRepoPickerVisible: Boolean = false,
    val currentBranch: String = "main",
    val availableBranches: List<String> = listOf("main"),
    val syncStatusLabel: String = "Local workspace · link a GitHub repo to sync",
    val latestBuild: GitHubBuildRunSummary = GitHubBuildRunSummary(),
    val workflowRuns: List<GitHubWorkflowRunDto> = emptyList(),
    val modifiedFiles: List<GitModifiedFileItem> = emptyList(),
    val commitMessage: String = "Update workspace files from Codevean",
    val isBranchSheetVisible: Boolean = false,
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
    val isPushing: Boolean = false,
    val isTriggeringBuild: Boolean = false,
    val isDownloadingApk: Boolean = false,
    val downloadingApkRunId: Long? = null,
    val downloadedApkPath: String? = null,
    val downloadedApkMeta: ApkMetadata? = null,
    val errorBanner: String? = null,
    val isConflictBanner: Boolean = false,
    val isAuthExpired: Boolean = false,
    val isReconnectingAuth: Boolean = false,
    val codespaceSession: CodespaceSession? = null,
    val activeCodespaceRepoSlug: String? = null,
    val isStartingCodespace: Boolean = false,
    val isStoppingCodespace: Boolean = false,
    val codespacePhaseLabel: String? = null,
    val codespaceTimedOut: Boolean = false,
    val codespaceError: String? = null,
    val launchCloudShellAfterRepoLink: Boolean = false,
    val isCreateRepoSheetVisible: Boolean = false,
    val createRepoNameInput: String = "",
    val createRepoDescriptionInput: String = "",
    val createRepoIsPrivate: Boolean = true,
    val isCreatingRepo: Boolean = false,
    val createRepoError: String? = null,
    val isPullPreviewSheetVisible: Boolean = false,
    val isLoadingPullPreview: Boolean = false,
    val isApplyingPull: Boolean = false,
    val pullPreviewItems: List<RemotePullPreviewItem> = emptyList(),
    val pullPreviewHeadSha: String? = null,
    val pullPreviewError: String? = null,
    val isSwitchingBranch: Boolean = false,
    val pendingBranchSwitch: String? = null,
    val isCreateBranchSheetVisible: Boolean = false,
    val createBranchNameInput: String = "",
    val isCreatingBranch: Boolean = false,
    val createBranchError: String? = null,
    val isCreatePrSheetVisible: Boolean = false,
    val createPrTitleInput: String = "",
    val createPrBodyInput: String = "",
    val createPrBaseBranch: String = "main",
    val isCreatingPr: Boolean = false,
    val createPrError: String? = null,
    val lastCreatedPrUrl: String? = null,
    val externalCodespaceUrlToOpen: String? = null,
    val liveWorkflowStatus: WorkflowLiveStatus? = null,
    val failureReportsByRunId: Map<Long, WorkflowFailureLogReport> = emptyMap(),
    val activeFailureLogSheetReport: WorkflowFailureLogReport? = null,
    val isLoadingFailureLogsRunId: Long? = null,
    val pages: GitHubPagesUiState = GitHubPagesUiState()
) {
    val linkedRepo: String?
        get() = repoSlug.takeIf { isLinkedToGitHub }
}

data class WorkflowLiveStatus(
    val runId: Long,
    val runNumber: Int = 0,
    val name: String = "GitHub Actions",
    val branch: String = "main",
    val headSha: String = "",
    val htmlUrl: String = "",
    val status: String = "queued",
    val conclusion: String? = null,
    val elapsedSeconds: Int = 0,
    val failedJobName: String? = null,
    val failedStepName: String? = null,
    val failureLogsPreview: String? = null,
    val failureReport: WorkflowFailureLogReport? = null,
    val isFetchingFailureLogs: Boolean = false
) {
    val isCompleted: Boolean
        get() = status.equals("completed", ignoreCase = true)

    val isPassed: Boolean
        get() = isCompleted && conclusion.equals("success", ignoreCase = true)

    val isFailed: Boolean
        get() = isCompleted && !conclusion.equals("success", ignoreCase = true)

    val isRunningOrQueued: Boolean
        get() = !isCompleted
}

/**
 * Immutable UDF state for the Tools hub and all Batch 4 sub-screens
 * (AI Brain & API keys, GitHub & builds, Issues & milestones, App settings,
 * and Keyboard accessory bar settings).
 */
data class ToolsUiState(
    val screenState: ToolsScreenState = ToolsScreenState.Loading,
    val activeProject: WorkspaceProject? = null,
    val workspaceFiles: List<String> = emptyList(),
    val settings: CodeveanSettings = CodeveanSettings(),

    // AI Brain & API keys (Screen 15 — multi-provider BYOK)
    val selectedAiProvider: AiProvider = AiProvider.GITHUB_COPILOT,
    val configuredAiProviders: Set<AiProvider> = emptySet(),
    val customBaseUrlInput: String = AiProvider.CUSTOM_OPENAI.defaultBaseUrl,
    val customBaseUrlError: String? = null,
    val modelSearchQuery: String = "",
    val availableModels: List<CoreModelOption> = AiProvider.GITHUB_COPILOT.fallbackModels(),
    val draftSelectedModelId: String = CodeveanSettings.DEFAULT_MODEL_ID,
    val customModelIdInput: String = "",
    val isFetchingModels: Boolean = false,
    val modelsError: String? = null,
    val hasGeminiApiKey: Boolean = false,
    val hasGitHubOAuthToken: Boolean = false,
    val hasCopilotBridgeToken: Boolean = false,
    val copilotUsage: CopilotUsageReport? = null,
    val isLoadingCopilotUsage: Boolean = false,
    val copilotUsageError: String? = null,
    val maskedGeminiKeyDisplay: String? = null,
    val apiKeyEditorVisible: Boolean = false,
    val apiKeyDraftInput: String = "",
    val apiKeyTestState: ApiKeyTestState = ApiKeyTestState.Idle,

    // Issues & milestones (Screen 12 — live GitHub Issues when linked, local Room fallback offline)
    val issues: List<ProjectIssueItem> = emptyList(),
    val issueFilter: IssueFilter = IssueFilter.OPEN,
    val isSyncingIssues: Boolean = false,
    val isSubmittingIssue: Boolean = false,
    val inFlightIssueIds: Set<String> = emptySet(),
    val isShowingGitHubIssues: Boolean = false,
    val issuesSyncError: String? = null,
    val addIssueError: String? = null,
    val isAddIssueSheetVisible: Boolean = false,
    val newIssueTitle: String = "",
    val newIssueFilePath: String = "",
    val newIssueLineNumber: String = "",
    val newIssueMilestone: String = DEFAULT_MILESTONE_TITLE,

    // GitHub & builds (Screen 11)
    val github: GitHubWorkspaceUiState = GitHubWorkspaceUiState(),

    // Storage & offline engine (Screen 19)
    val cacheSizeLabel: String = "Calculating…",
    val isClearingCache: Boolean = false,

    // Custom Cloud Code Runner (Screen 19)
    val customRunnerUrlInput: String = "",
    val customRunnerTokenInput: String = "",
    val hasCustomRunnerToken: Boolean = false,
    val isTestingCustomRunner: Boolean = false,
    val isCustomRunnerHealthy: Boolean = false,
    val isCustomRunnerDraftHealthy: Boolean = false,
    val customRunnerHealthMessage: String? = null,
    val isCustomRunnerHealthError: Boolean = false,

    // Phase 5: Cloud-Agnostic Background Agent Jobs
    val backgroundJobs: List<BackgroundJobRecord> = emptyList(),
    val isLoadingBackgroundJobs: Boolean = false,
    val backgroundJobsError: String? = null,
    val backgroundJobsUnsupported: Boolean = false,
    val activeApprovalJobId: String? = null,
    val focusedBackgroundJobId: String? = null,
    val hasNotificationPermission: Boolean = true,

    // Runtime info sheet (Screen 10)
    val isRuntimeInfoSheetVisible: Boolean = false,
    val isTermuxInstalled: Boolean = false,
    val hasTermuxPermission: Boolean = false,

    // Local Core Memory profile & remembered facts
    val userMemory: UserMemoryProfile = UserMemoryProfile(),

    // Local Admin Tools diagnostics state
    val adminAzurePing: AdminAzurePingState = AdminAzurePingState(),
    val founderOta: FounderOtaPublisherState = FounderOtaPublisherState(),
    val adminLiveLogins: AdminLiveLoginsUiState = AdminLiveLoginsUiState(),
    val adminReports: AdminReportsUiState = AdminReportsUiState(),
    val adminAnnouncement: AdminAnnouncementUiState = AdminAnnouncementUiState(),
    val founderServerHealth: FounderServerHealthUiState = FounderServerHealthUiState(),

    val statusMessage: String? = null
) {
    val hasEffectiveCopilotCredential: Boolean
        get() = hasCopilotBridgeToken || hasGitHubOAuthToken

    val isCopilotUsingPrimaryGitHubToken: Boolean
        get() = !hasCopilotBridgeToken && hasGitHubOAuthToken

    val shouldShowBackgroundJobsCard: Boolean
        get() = backgroundJobs.isNotEmpty() ||
            (settings.developerModeEnabled &&
                settings.customRunnerUrl.isNotBlank() &&
                !backgroundJobsUnsupported)

    val openIssuesCount: Int
        get() = issues.count { !it.isDone }

    val doneIssuesCount: Int
        get() = issues.count { it.isDone }

    val milestoneProgressFraction: Float
        get() = if (issues.isEmpty()) 0f else doneIssuesCount.toFloat() / issues.size.toFloat()

    val filteredIssues: List<ProjectIssueItem>
        get() = when (issueFilter) {
            IssueFilter.ALL -> issues
            IssueFilter.OPEN -> issues.filter { !it.isDone }
            IssueFilter.CLOSED -> issues.filter { it.isDone }
        }

    val filteredAvailableModels: List<CoreModelOption>
        get() {
            val q = modelSearchQuery.trim()
            if (q.isEmpty()) return availableModels
            return availableModels.filter { model ->
                model.id.contains(q, ignoreCase = true) ||
                    model.displayName.contains(q, ignoreCase = true)
            }
        }

    val selectedModelDisplayName: String
        get() {
            val pool = if (selectedAiProvider == settings.selectedAiProvider) {
                availableModels
            } else {
                settings.selectedAiProvider.fallbackModels()
            }
            return pool.firstOrNull { it.id == settings.selectedModelId }?.displayName
                ?: settings.selectedAiProvider.fallbackModels()
                    .firstOrNull { it.id == settings.selectedModelId }?.displayName
                ?: settings.selectedModelId
        }

    companion object {
        const val DEFAULT_MILESTONE_TITLE = "Debug build ready"
    }
}

data class FounderOtaPublisherState(
    val versionTag: String = suggestNextVersionTag(BuildConfig.VERSION_NAME),
    val whatsNewText: String = "",
    val whatsFixedText: String = "",
    val isDraftingWithCopilot: Boolean = false,
    val isPublishing: Boolean = false,
    val isPublishConfirmVisible: Boolean = false,
    val statusMessage: String? = null,
    val isError: Boolean = false
) {
    val parsedWhatsNewItems: List<String>
        get() = parseNotesLines(whatsNewText)

    val parsedWhatsFixedItems: List<String>
        get() = parseNotesLines(whatsFixedText)

    companion object {
        fun suggestNextVersionTag(currentVersionName: String): String {
            val clean = currentVersionName.trim().removePrefix("v").removePrefix("V")
            val parts = clean.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
            return when {
                parts.size >= 3 -> {
                    val major = parts[0]
                    val minor = parts[1]
                    val patch = parts[2]
                    if (patch == 0) {
                        "v$major.${minor + 1}.0"
                    } else {
                        "v$major.$minor.${patch + 1}"
                    }
                }
                parts.size == 2 -> "v${parts[0]}.${parts[1] + 1}.0"
                parts.size == 1 -> "v${parts[0] + 1}.0.0"
                else -> "v1.6.0"
            }
        }

        fun normalizeVersionTag(rawTag: String, fallbackVersionName: String): String {
            val trimmed = rawTag.trim()
            if (trimmed.isEmpty()) return suggestNextVersionTag(fallbackVersionName)
            val withoutPrefix = trimmed.removePrefix("v").removePrefix("V").trim()
            return if (withoutPrefix.isEmpty()) {
                suggestNextVersionTag(fallbackVersionName)
            } else {
                "v$withoutPrefix"
            }
        }

        fun parseNotesLines(raw: String): List<String> =
            raw.lineSequence()
                .map { line ->
                    line.trim()
                        .removePrefix("-")
                        .removePrefix("*")
                        .removePrefix("•")
                        .trim()
                }
                .filter { it.isNotEmpty() }
                .distinct()
                .toList()
    }
}

data class AdminLiveLoginsUiState(
    val isLoading: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val events: List<AdminLoginEvent> = emptyList(),
    val errorMessage: String? = null,
    val lastRefreshedEpochMs: Long? = null
)

data class AdminReportsUiState(
    val isLoading: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val reports: List<AdminReportItem> = emptyList(),
    val busyReportIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val lastRefreshedEpochMs: Long? = null
)

data class AdminAnnouncementUiState(
    val title: String = "",
    val message: String = "",
    val ctaLabel: String = "",
    val ctaUrl: String = "",
    val isPublishing: Boolean = false,
    val isClearing: Boolean = false,
    val statusMessage: String? = null,
    val isError: Boolean = false
) {
    val isBusy: Boolean
        get() = isPublishing || isClearing
}

data class FounderServerHealthUiState(
    val isLoading: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val report: FounderServerHealthReport? = null,
    val errorMessage: String? = null
)
