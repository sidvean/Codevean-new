package com.sidvean.codevean.feature.tools

import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.auth.AuthMode
import com.sidvean.codevean.core.data.auth.AuthOutcome
import com.sidvean.codevean.core.data.auth.AuthProvider
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.core.data.auth.GitHubTokenSource
import com.sidvean.codevean.core.data.local.IssueDao
import com.sidvean.codevean.core.data.local.IssueEntity
import com.sidvean.codevean.core.data.memory.UserMemoryStore
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubIssueDto
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.remote.GitHubWorkflowRunDto
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.remote.WorkflowFailureLogReport
import com.sidvean.codevean.core.data.runtime.AndroidBuildOutcome
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.runtime.BackgroundJobClient
import com.sidvean.codevean.core.data.runtime.BackgroundJobHttpException
import com.sidvean.codevean.core.data.runtime.CodespaceStartOutcome
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.data.workspace.WorkingTreeChangeKind
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.di.WorkspaceFileChangeEvent
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.core.CoreModelOption
import com.sidvean.codevean.feature.core.UnifiedDiffEngine
import com.sidvean.codevean.feature.core.WriteApprovalData
import com.sidvean.codevean.feature.core.WriteGateStatus
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.projects.WorkspaceProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Production UDF ViewModel for the Tools hub and all Batch 4 sub-screens.
 * Wired to Room ([IssueDao]), DataStore ([SettingsRepository]), AndroidKeyStore ([SecretVault]),
 * live Gemini model discovery ([GeminiApiClient]), live GitHub REST / Actions / Codespaces
 * ([GitHubApiClient]), unified [AuthRepository], and [ExecutionRuntimeManager].
 */
class ToolsViewModel(
    private val appContext: Context,
    private val projectsRepository: ProjectsRepository,
    private val settingsRepository: SettingsRepository,
    private val secretVault: SecretVault,
    private val multiProviderAiClient: MultiProviderAiClient,
    private val gitHubApiClient: GitHubApiClient,
    private val authRepository: AuthRepository,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val backgroundJobClient: BackgroundJobClient,
    private val issueDao: IssueDao,
    private val workspaceFileManager: WorkspaceFileManager,
    private val workspaceCheckpointManager: WorkspaceCheckpointManager,
    private val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent>,
    private val appUpdateManager: AppUpdateManager? = null,
    private val userMemoryStore: UserMemoryStore? = null,
    private val socialApiClient: com.sidvean.codevean.core.data.social.SocialApiClient? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(ToolsUiState(screenState = ToolsScreenState.Loading))
    val uiState: StateFlow<ToolsUiState> = _uiState.asStateFlow()

    private var observedProjectId: String? = null
    private var observedProvider: AiProvider? = null
    private var observedRunnerUrl: String? = null
    private var workspaceObservationJob: Job? = null
    private var workspaceFilesJob: Job? = null
    private var workspaceFileScanDebounceJob: Job? = null
    private var apiKeyRefreshJob: Job? = null
    private var apiKeyTestJob: Job? = null
    private var fetchModelsJob: Job? = null
    private var fetchCopilotUsageJob: Job? = null
    private var gitHubRefreshJob: Job? = null
    private var gitHubIssuesJob: Job? = null
    private var branchSwitchJob: Job? = null
    private var issuesObserverJob: Job? = null
    private var codespaceStartupJob: Job? = null
    private var customRunnerHealthJob: Job? = null
    private var adminAzurePingJob: Job? = null
    private var draftFounderOtaJob: Job? = null
    private var publishFounderOtaJob: Job? = null
    private var adminLiveLoginsJob: Job? = null
    private var adminReportsJob: Job? = null
    private var adminAnnouncementJob: Job? = null
    private var founderServerHealthJob: Job? = null
    private var backgroundJobsRefreshJob: Job? = null
    private var workflowPollingJob: Job? = null
    private var workflowFailureFetchJob: Job? = null
    private var pullPreviewJob: Job? = null
    private var applyPullJob: Job? = null
    private var commitPushJob: Job? = null
    private var createRepoJob: Job? = null
    private var createBranchJob: Job? = null
    private var createPrJob: Job? = null
    private var triggerBuildJob: Job? = null
    private var downloadApkJob: Job? = null
    private var prefetchFailureJob: Job? = null
    private var linkRepoJob: Job? = null
    private var issueSubmitJob: Job? = null
    private val issueActionJobs: MutableMap<String, Job> = mutableMapOf()
    private var pendingWorkflowRunIdToWatch: Long? = null
    private var lastCodespaceRequest: Pair<String, String>? = null
    private var latestLocalRoomIssues: List<ProjectIssueItem> = emptyList()

    private fun cancelWorkspaceScopedJobs() {
        workspaceFilesJob?.cancel()
        workspaceFilesJob = null
        workspaceFileScanDebounceJob?.cancel()
        workspaceFileScanDebounceJob = null
        gitHubRefreshJob?.cancel()
        gitHubRefreshJob = null
        gitHubIssuesJob?.cancel()
        gitHubIssuesJob = null
        branchSwitchJob?.cancel()
        branchSwitchJob = null
        issuesObserverJob?.cancel()
        issuesObserverJob = null
        codespaceStartupJob?.cancel()
        codespaceStartupJob = null
        workflowPollingJob?.cancel()
        workflowPollingJob = null
        workflowFailureFetchJob?.cancel()
        workflowFailureFetchJob = null
        pullPreviewJob?.cancel()
        pullPreviewJob = null
        applyPullJob?.cancel()
        applyPullJob = null
        commitPushJob?.cancel()
        commitPushJob = null
        createRepoJob?.cancel()
        createRepoJob = null
        createBranchJob?.cancel()
        createBranchJob = null
        createPrJob?.cancel()
        createPrJob = null
        triggerBuildJob?.cancel()
        triggerBuildJob = null
        downloadApkJob?.cancel()
        downloadApkJob = null
        prefetchFailureJob?.cancel()
        prefetchFailureJob = null
        linkRepoJob?.cancel()
        linkRepoJob = null
        issueSubmitJob?.cancel()
        issueSubmitJob = null
        issueActionJobs.values.forEach { it.cancel() }
        issueActionJobs.clear()
    }

    init {
        observeWorkspaceAndSettings()
        observeUserMemory()
        observeWorkspaceFileMutations()
        observeUnifiedAuthState()
        observeSecretVaultChanges()
        refreshApiKeyState(fetchModelsIfKeyPresent = true)
        refreshGitHubTokenState()
        refreshCustomRunnerTokenState()
        refreshRuntimeCapabilities()
        refreshNotificationPermissionState()
        refreshOfflineCacheSize()
    }

    private fun observeUserMemory() {
        val store = userMemoryStore ?: return
        viewModelScope.launch {
            store.profileFlow.collect { profile ->
                _uiState.update { it.copy(userMemory = profile) }
            }
        }
    }

    fun setUserMemoryEnabled(enabled: Boolean) {
        val store = userMemoryStore ?: return
        viewModelScope.launch {
            store.setEnabled(enabled)
        }
    }

    fun saveUserPreferredName(name: String) {
        val store = userMemoryStore ?: return
        viewModelScope.launch {
            store.setPreferredName(name)
            _uiState.update {
                it.copy(
                    statusMessage = if (name.trim().isEmpty()) {
                        "Preferred name cleared."
                    } else {
                        "Saved preferred name."
                    }
                )
            }
        }
    }

    fun deleteUserMemoryItem(id: String) {
        val store = userMemoryStore ?: return
        viewModelScope.launch {
            val removed = store.removeMemory(id)
            if (removed != null) {
                _uiState.update { it.copy(statusMessage = "Memory removed.") }
            }
        }
    }

    fun clearAllUserMemory() {
        val store = userMemoryStore ?: return
        viewModelScope.launch {
            store.clearAll()
            _uiState.update { it.copy(statusMessage = "Core Memory cleared.") }
        }
    }

    private fun observeSecretVaultChanges() {
        viewModelScope.launch {
            secretVault.vaultChanges.collect { changedKey ->
                when {
                    changedKey == SecretVault.KEY_GITHUB_OAUTH_TOKEN -> {
                        refreshGitHubTokenState()
                        val activeProvider = _uiState.value.selectedAiProvider
                        refreshApiKeyState(
                            fetchModelsIfKeyPresent = (activeProvider == AiProvider.CODEVEAN_CLOUD ||
                                activeProvider == AiProvider.GITHUB_COPILOT) &&
                                secretVault.hasGitHubToken()
                        )
                        if (secretVault.hasCopilotCredential()) {
                            fetchCopilotUsage()
                        } else {
                            fetchCopilotUsageJob?.cancel()
                            _uiState.update {
                                it.copy(
                                    copilotUsage = null,
                                    isLoadingCopilotUsage = false,
                                    copilotUsageError = null
                                )
                            }
                        }
                    }
                    changedKey == SecretVault.KEY_CUSTOM_RUNNER_TOKEN -> {
                        refreshCustomRunnerTokenState()
                    }
                    AiProvider.entries.any { it.vaultKey == changedKey } -> {
                        val activeProvider = _uiState.value.selectedAiProvider
                        val fetchModels = changedKey == activeProvider.vaultKey &&
                            hasProviderCredential(activeProvider)
                        refreshApiKeyState(fetchModelsIfKeyPresent = fetchModels)
                        if (changedKey == SecretVault.KEY_COPILOT_BRIDGE_TOKEN) {
                            if (secretVault.hasCopilotCredential()) {
                                fetchCopilotUsage()
                            } else {
                                fetchCopilotUsageJob?.cancel()
                                _uiState.update {
                                    it.copy(
                                        copilotUsage = null,
                                        isLoadingCopilotUsage = false,
                                        copilotUsageError = null
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun hasProviderCredential(provider: AiProvider): Boolean =
        secretVault.hasCredentialFor(provider)

    private fun observeWorkspaceFileMutations() {
        viewModelScope.launch {
            workspaceFileChanges.collect { event ->
                val project = _uiState.value.activeProject ?: return@collect
                if (project.workspacePath != event.workspacePath) return@collect
                val expectedProjectId = project.id
                workspaceFileScanDebounceJob?.cancel()
                workspaceFileScanDebounceJob = viewModelScope.launch {
                    delay(WORKSPACE_FILE_SCAN_DEBOUNCE_MS)
                    val current = _uiState.value.activeProject ?: return@launch
                    if (current.id == expectedProjectId && current.workspacePath == event.workspacePath) {
                        loadWorkspaceFilesForTools(current, triggerRemoteRefresh = false)
                    }
                }
            }
        }
    }

    private fun observeUnifiedAuthState() {
        viewModelScope.launch {
            authRepository.authState.collect { auth ->
                refreshGitHubTokenState()
                val isFounder = auth.isGitHubConnected &&
                    com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
                if (!isFounder) {
                    founderServerHealthJob?.cancel()
                }
                _uiState.update { state ->
                    state.copy(
                        founderServerHealth = if (isFounder) state.founderServerHealth else FounderServerHealthUiState(),
                        github = state.github.copy(
                            gitHubUserLogin = auth.gitHubUsername ?: state.github.gitHubUserLogin.takeIf { auth.isGitHubConnected },
                            isReconnectingAuth = auth.isBusy,
                            isAuthExpired = auth.gitHubHealth == GitHubConnectionHealth.EXPIRED
                        )
                    )
                }
                if (auth.isGitHubConnected &&
                    auth.gitHubHealth != GitHubConnectionHealth.EXPIRED &&
                    secretVault.hasGitHubToken() &&
                    _uiState.value.github.userRepos.isEmpty() &&
                    !_uiState.value.github.isLoading
                ) {
                    refreshGitHubData()
                }
            }
        }
    }

    fun observeWorkspaceAndSettings() {
        workspaceObservationJob?.cancel()
        workspaceObservationJob = viewModelScope.launch {
            _uiState.update { it.copy(screenState = ToolsScreenState.Loading) }
            combine(
                projectsRepository.observeAllProjects(),
                settingsRepository.settingsFlow
            ) { projects, settings ->
                val activeProject = projects.firstOrNull { it.id == settings.activeWorkspaceId }
                    ?: projects.firstOrNull()
                Pair(activeProject, settings)
            }
                .catch { err ->
                    _uiState.update {
                        it.copy(
                            screenState = ToolsScreenState.Error(
                                title = "Could not load Tools",
                                message = err.message ?: "Unable to read local workspace configuration."
                            )
                        )
                    }
                }
                .collect { (project, settings) ->
                    val providerChanged = observedProvider != settings.selectedAiProvider
                    observedProvider = settings.selectedAiProvider
                    _uiState.update { state ->
                        val nextSelectedProvider = if (providerChanged) {
                            settings.selectedAiProvider
                        } else {
                            state.selectedAiProvider
                        }
                        val nextDraftModel = when {
                            providerChanged -> settings.selectedModelId
                            nextSelectedProvider == settings.selectedAiProvider &&
                                state.draftSelectedModelId == state.settings.selectedModelId -> settings.selectedModelId
                            else -> state.draftSelectedModelId
                        }
                        val nextModels = if (providerChanged) {
                            settings.selectedAiProvider.fallbackModels()
                        } else {
                            state.availableModels
                        }
                        state.copy(
                            screenState = if (project == null) {
                                ToolsScreenState.Empty
                            } else {
                                ToolsScreenState.Content
                            },
                            activeProject = project,
                            settings = settings,
                            selectedAiProvider = nextSelectedProvider,
                            customBaseUrlInput = if (state.customBaseUrlInput == state.settings.customProviderBaseUrl || providerChanged) {
                                settings.customProviderBaseUrl
                            } else {
                                state.customBaseUrlInput
                            },
                            customRunnerUrlInput = if (
                                state.customRunnerUrlInput == visibleRunnerUrlForInput(state.settings.customRunnerUrl)
                            ) {
                                visibleRunnerUrlForInput(settings.customRunnerUrl)
                            } else {
                                state.customRunnerUrlInput
                            },
                            availableModels = nextModels,
                            draftSelectedModelId = nextDraftModel
                        )
                    }
                    if (providerChanged) {
                        refreshApiKeyState(fetchModelsIfKeyPresent = true)
                    }

                    val nextRunnerUrl = settings.customRunnerUrl.trim()
                    if (nextRunnerUrl != observedRunnerUrl) {
                        observedRunnerUrl = nextRunnerUrl
                        if (nextRunnerUrl.isNotEmpty()) {
                            _uiState.update { it.copy(backgroundJobsUnsupported = false) }
                            refreshBackgroundJobs()
                        } else {
                            _uiState.update {
                                it.copy(
                                    backgroundJobs = emptyList(),
                                    backgroundJobsError = null,
                                    backgroundJobsUnsupported = false,
                                    isLoadingBackgroundJobs = false
                                )
                            }
                        }
                    }

                    val nextProjectId = project?.id
                    if (nextProjectId != observedProjectId) {
                        observedProjectId = nextProjectId
                        cancelWorkspaceScopedJobs()
                        latestLocalRoomIssues = emptyList()
                        lastCodespaceRequest = null
                        _uiState.update { state ->
                            val preservedGitHub = state.github
                            state.copy(
                                issues = emptyList(),
                                workspaceFiles = emptyList(),
                                isSyncingIssues = false,
                                isSubmittingIssue = false,
                                inFlightIssueIds = emptySet(),
                                isShowingGitHubIssues = false,
                                issuesSyncError = null,
                                addIssueError = null,
                                isAddIssueSheetVisible = false,
                                newIssueTitle = "",
                                newIssueFilePath = "",
                                newIssueLineNumber = "",
                                newIssueMilestone = ToolsUiState.DEFAULT_MILESTONE_TITLE,
                                github = GitHubWorkspaceUiState(
                                    hasGitHubToken = preservedGitHub.hasGitHubToken,
                                    maskedGitHubToken = preservedGitHub.maskedGitHubToken,
                                    gitHubUserLogin = preservedGitHub.gitHubUserLogin,
                                    isTokenEditorVisible = preservedGitHub.isTokenEditorVisible,
                                    tokenDraftInput = preservedGitHub.tokenDraftInput,
                                    userRepos = preservedGitHub.userRepos,
                                    isAuthExpired = preservedGitHub.isAuthExpired,
                                    isReconnectingAuth = preservedGitHub.isReconnectingAuth
                                )
                            )
                        }
                        if (project != null) {
                            observeProjectIssues(project.id)
                            loadWorkspaceFilesForTools(project)
                        }
                    }

                    val pendingRunId = pendingWorkflowRunIdToWatch
                    if (project != null && pendingRunId != null && parseActiveOwnerRepo() != null) {
                        pendingWorkflowRunIdToWatch = null
                        watchWorkflowRun(pendingRunId)
                    }
                }
        }
    }

    private fun observeProjectIssues(projectId: String) {
        issuesObserverJob?.cancel()
        issuesObserverJob = viewModelScope.launch {
            issueDao.observeByProject(projectId).collect { entities ->
                if (_uiState.value.activeProject?.id != projectId) return@collect
                val mapped = entities.map { entity ->
                    ProjectIssueItem(
                        id = entity.id,
                        projectId = entity.projectId,
                        title = entity.title,
                        filePath = entity.filePath,
                        lineNumber = entity.lineNumber,
                        milestone = entity.milestone?.takeIf { it.isNotBlank() }
                            ?: ToolsUiState.DEFAULT_MILESTONE_TITLE,
                        isDone = entity.isDone,
                        updatedAt = entity.updatedAt,
                        isRemoteGitHubIssue = false
                    )
                }
                latestLocalRoomIssues = mapped
                _uiState.update { state ->
                    if (state.activeProject?.id != projectId) return@update state
                    if (state.isShowingGitHubIssues) state else state.copy(issues = mapped)
                }
            }
        }
    }

    private fun loadWorkspaceFilesForTools(
        project: WorkspaceProject,
        triggerRemoteRefresh: Boolean = true
    ) {
        workspaceFileScanDebounceJob?.cancel()
        workspaceFileScanDebounceJob = null
        workspaceFilesJob?.cancel()
        workspaceFilesJob = viewModelScope.launch {
            val previouslyDeselected = _uiState.value.github.modifiedFiles
                .filterNot { it.isSelected }
                .map { it.relativePath }
                .toSet()

            val (files, modifiedFiles) = withContext(Dispatchers.IO) {
                val allFiles = suspendRunCatching {
                    workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        .filterNot { it.isDirectory }
                        .map { it.relativePath }
                        .filterNot {
                            val norm = it.replace('\\', '/').trimStart('/')
                            norm.startsWith(".git/") || norm == ".git"
                        }
                }.getOrDefault(emptyList())

                val baselineMap = GitSyncBaselineStore.loadBaselineMap(appContext, project.id)
                val currentFilesMap = linkedMapOf<String, String>()
                allFiles.forEach { relPath ->
                    val normalizedKey = relPath.replace('\\', '/').trimStart('/')
                    val load = workspaceFileManager.readEditorFileSafe(project.workspacePath, relPath)
                    if (load is EditorFileLoadResult.Success &&
                        load.text.length <= GitSyncBaselineStore.MAX_BASELINE_TEXT_CHARS
                    ) {
                        currentFilesMap[normalizedKey] = load.text
                    }
                }

                val workingTreeChanges = GitSyncBaselineStore.computeWorkingTreeChanges(
                    baselineFiles = baselineMap,
                    currentFiles = currentFilesMap
                )

                val computedModified = workingTreeChanges.map { change ->
                    val summaryText = when (change.kind) {
                        WorkingTreeChangeKind.ADDED -> {
                            val lineCount = if (change.afterText.isEmpty()) 0 else change.afterText.lines().size
                            if (baselineMap == null) {
                                "Untracked · $lineCount line(s) ready for commit"
                            } else {
                                "Added in workspace (+$lineCount lines)"
                            }
                        }
                        WorkingTreeChangeKind.MODIFIED -> {
                            val diff = UnifiedDiffEngine.generateDiff(change.beforeText, change.afterText)
                            "Modified (+${diff.addedCount} / -${diff.removedCount} lines)"
                        }
                        WorkingTreeChangeKind.DELETED -> {
                            val lineCount = if (change.beforeText.isEmpty()) 0 else change.beforeText.lines().size
                            "Deleted from workspace (-$lineCount lines)"
                        }
                    }
                    GitModifiedFileItem(
                        relativePath = change.relativePath,
                        fileName = change.relativePath.substringAfterLast('/'),
                        statusBadge = change.kind.badge,
                        summary = summaryText,
                        isSelected = change.relativePath !in previouslyDeselected
                    )
                }
                allFiles to computedModified
            }

            val remoteSlug = project.remoteSlug?.trim()?.takeIf { it.contains('/') }
            val displaySlug = remoteSlug
                ?: "local / ${project.name.lowercase(Locale.US).replace(" ", "-")}"

            _uiState.update { state ->
                if (state.activeProject?.id != project.id) return@update state
                val keepGitHubIssues = remoteSlug != null && secretVault.hasGitHubToken()
                state.copy(
                    workspaceFiles = files,
                    isShowingGitHubIssues = if (triggerRemoteRefresh && !keepGitHubIssues) false else state.isShowingGitHubIssues,
                    issues = if (triggerRemoteRefresh && !keepGitHubIssues) latestLocalRoomIssues else state.issues,
                    issuesSyncError = if (triggerRemoteRefresh && !keepGitHubIssues) null else state.issuesSyncError,
                    github = state.github.copy(
                        repoSlug = displaySlug,
                        isLinkedToGitHub = remoteSlug != null,
                        currentBranch = project.branch.ifBlank { "main" },
                        availableBranches = if (triggerRemoteRefresh) {
                            listOf(project.branch.ifBlank { "main" }).distinct()
                        } else {
                            state.github.availableBranches
                        },
                        syncStatusLabel = if (!triggerRemoteRefresh) {
                            state.github.syncStatusLabel
                        } else if (remoteSlug != null) {
                            "Linked to $remoteSlug · tap Sync now"
                        } else {
                            "Local workspace · link a GitHub repo to sync & run Actions"
                        },
                        latestBuild = if (triggerRemoteRefresh) {
                            GitHubBuildRunSummary(
                                branch = project.branch.ifBlank { "main" },
                                workflowTitle = "${project.template.label} build"
                            )
                        } else {
                            state.github.latestBuild
                        },
                        modifiedFiles = modifiedFiles,
                        downloadedApkPath = if (triggerRemoteRefresh) null else state.github.downloadedApkPath,
                        downloadedApkMeta = if (triggerRemoteRefresh) null else state.github.downloadedApkMeta,
                        errorBanner = if (triggerRemoteRefresh) null else state.github.errorBanner,
                        isConflictBanner = if (triggerRemoteRefresh) false else state.github.isConflictBanner
                    )
                )
            }

            if (_uiState.value.activeProject?.id == project.id &&
                triggerRemoteRefresh &&
                remoteSlug != null &&
                secretVault.hasGitHubToken()
            ) {
                refreshGitHubData()
                refreshGitHubIssues()
            }
        }
    }

    fun toggleModifiedFileSelected(relativePath: String) {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    modifiedFiles = state.github.modifiedFiles.map { item ->
                        if (item.relativePath == relativePath) {
                            item.copy(isSelected = !item.isSelected)
                        } else {
                            item
                        }
                    }
                )
            )
        }
    }

    fun setAllModifiedFilesSelected(selected: Boolean) {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    modifiedFiles = state.github.modifiedFiles.map { it.copy(isSelected = selected) }
                )
            )
        }
    }

    // -------------------------------------------------------------------------
    // AI Brain & API keys (Screen 15 — Gemini, OpenRouter, Claude, OpenAI, Custom)
    // -------------------------------------------------------------------------

    private fun customBaseUrlValidationMessage(): String =
        "Enter a valid HTTPS base URL (or http://localhost, 127.0.0.1, or 10.0.2.2)."

    fun selectAiProvider(provider: AiProvider) {
        if (provider == _uiState.value.selectedAiProvider) return
        apiKeyTestJob?.cancel()
        apiKeyTestJob = null
        val persisted = _uiState.value.settings
        val nextDraftModel = if (provider == persisted.selectedAiProvider) {
            persisted.selectedModelId
        } else {
            provider.defaultModelId
        }
        _uiState.update {
            it.copy(
                selectedAiProvider = provider,
                availableModels = provider.fallbackModels(),
                draftSelectedModelId = nextDraftModel,
                customModelIdInput = "",
                modelSearchQuery = "",
                modelsError = null,
                customBaseUrlError = null,
                apiKeyEditorVisible = false,
                apiKeyDraftInput = "",
                apiKeyTestState = ApiKeyTestState.Idle
            )
        }
        refreshApiKeyState(fetchModelsIfKeyPresent = true)
    }

    fun onCustomBaseUrlChanged(input: String) {
        _uiState.update { it.copy(customBaseUrlInput = input, customBaseUrlError = null) }
    }

    fun saveCustomBaseUrl() {
        val sanitized = SettingsRepository.sanitizeCustomProviderBaseUrl(_uiState.value.customBaseUrlInput)
        if (sanitized == null) {
            _uiState.update {
                it.copy(
                    customBaseUrlError = customBaseUrlValidationMessage(),
                    statusMessage = "Invalid custom base URL."
                )
            }
            return
        }
        viewModelScope.launch {
            settingsRepository.setCustomProviderBaseUrl(sanitized)
            _uiState.update {
                it.copy(
                    customBaseUrlInput = sanitized,
                    customBaseUrlError = null,
                    modelsError = null,
                    statusMessage = "Saved custom base URL."
                )
            }
            if (_uiState.value.selectedAiProvider.requiresCustomBaseUrl) {
                fetchAvailableModels()
            }
        }
    }

    fun onModelSearchQueryChanged(query: String) {
        _uiState.update { it.copy(modelSearchQuery = query) }
    }

    fun setAiEffortLevel(level: AiEffortLevel) {
        viewModelScope.launch {
            settingsRepository.setAiEffortLevel(level)
        }
    }

    fun setShowThinking(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowThinking(enabled)
        }
    }

    fun setCoreExtraProviderEnabled(provider: AiProvider, enabled: Boolean) {
        if (provider == AiProvider.GITHUB_COPILOT) return
        viewModelScope.launch {
            settingsRepository.setCoreExtraProviderEnabled(provider, enabled)
            _uiState.update {
                it.copy(
                    statusMessage = if (enabled) {
                        "${provider.shortLabel} enabled in Core dropdown."
                    } else {
                        "${provider.shortLabel} hidden from Core dropdown."
                    }
                )
            }
        }
    }

    fun refreshApiKeyState(fetchModelsIfKeyPresent: Boolean = false) {
        apiKeyRefreshJob?.cancel()
        apiKeyRefreshJob = viewModelScope.launch {
            val provider = _uiState.value.selectedAiProvider
            val (hasGitHubOAuth, hasCopilotToken, configured) = withContext(Dispatchers.IO) {
                val oauthToken = secretVault.hasSecret(SecretVault.KEY_GITHUB_OAUTH_TOKEN)
                val copilotToken = secretVault.hasCopilotBridgeToken()
                val configuredSet = AiProvider.entries
                    .filter { hasProviderCredential(it) }
                    .toSet()
                Triple(oauthToken, copilotToken, configuredSet)
            }
            val hasEffectiveCopilot = hasCopilotToken || hasGitHubOAuth
            val hasKey = provider in configured
            val maskedDisplay = if (hasKey && provider != AiProvider.CODEVEAN_CLOUD) {
                val raw = if (provider == AiProvider.GITHUB_COPILOT) {
                    secretVault.getEffectiveCopilotToken().orEmpty()
                } else {
                    secretVault.getSecret(provider.vaultKey)?.trim().orEmpty()
                }
                val prefix = provider.maskedPrefixFor(raw)
                if (raw.length <= 4) {
                    "$prefix••••••••"
                } else {
                    val suffix = raw.takeLast(4)
                    "$prefix••••$suffix"
                }
            } else {
                null
            }
            _uiState.update { state ->
                if (state.selectedAiProvider != provider) return@update state
                state.copy(
                    configuredAiProviders = configured,
                    hasGeminiApiKey = hasKey,
                    hasGitHubOAuthToken = hasGitHubOAuth,
                    hasCopilotBridgeToken = hasCopilotToken,
                    copilotUsage = if (hasEffectiveCopilot) state.copilotUsage else null,
                    copilotUsageError = if (hasEffectiveCopilot) state.copilotUsageError else null,
                    isLoadingCopilotUsage = if (hasEffectiveCopilot) state.isLoadingCopilotUsage else false,
                    maskedGeminiKeyDisplay = maskedDisplay
                )
            }
            if (fetchModelsIfKeyPresent && (hasKey || provider == AiProvider.CUSTOM_OPENAI || provider == AiProvider.CODEVEAN_CLOUD)) {
                fetchAvailableModels()
            }
            if (fetchModelsIfKeyPresent && hasEffectiveCopilot &&
                (provider == AiProvider.GITHUB_COPILOT || _uiState.value.copilotUsage == null)
            ) {
                fetchCopilotUsage()
            }
        }
    }

    fun fetchCopilotUsage() {
        fetchCopilotUsageJob?.cancel()
        fetchCopilotUsageJob = viewModelScope.launch {
            val hasToken = withContext(Dispatchers.IO) { secretVault.hasCopilotCredential() }
            if (!hasToken) {
                _uiState.update {
                    it.copy(
                        hasCopilotBridgeToken = false,
                        copilotUsage = null,
                        isLoadingCopilotUsage = false,
                        copilotUsageError = null
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(isLoadingCopilotUsage = true, copilotUsageError = null) }
            multiProviderAiClient.fetchCopilotUsage()
                .onSuccess { report ->
                    _uiState.update { state ->
                        state.copy(
                            copilotUsage = report,
                            isLoadingCopilotUsage = false,
                            copilotUsageError = null
                        )
                    }
                }
                .onFailure { err ->
                    val msg = (err as? GeminiApiException)?.userMessage
                        ?: "Unable to load Copilot usage."
                    _uiState.update { state ->
                        state.copy(
                            isLoadingCopilotUsage = false,
                            copilotUsageError = msg
                        )
                    }
                }
        }
    }

    fun fetchAvailableModels() {
        fetchModelsJob?.cancel()
        fetchModelsJob = viewModelScope.launch {
            val provider = _uiState.value.selectedAiProvider
            if (provider == AiProvider.GITHUB_COPILOT) {
                val hasCopilotToken = withContext(Dispatchers.IO) { secretVault.hasCopilotCredential() }
                if (!hasCopilotToken) {
                    _uiState.update { state ->
                        if (state.selectedAiProvider != provider) return@update state
                        state.copy(
                            availableModels = provider.fallbackModels(),
                            isFetchingModels = false,
                            modelsError = null
                        )
                    }
                    return@launch
                }
            }
            val rawBaseUrl = _uiState.value.customBaseUrlInput.trim()
            val effectiveBaseUrl = if (provider.requiresCustomBaseUrl) {
                if (rawBaseUrl.isNotEmpty()) {
                    val validated = SettingsRepository.sanitizeCustomProviderBaseUrl(rawBaseUrl)
                    if (validated == null) {
                        _uiState.update {
                            it.copy(
                                isFetchingModels = false,
                                customBaseUrlError = customBaseUrlValidationMessage()
                            )
                        }
                        return@launch
                    }
                    settingsRepository.setCustomProviderBaseUrl(validated)
                    validated
                } else {
                    _uiState.value.settings.customProviderBaseUrl
                }
            } else {
                rawBaseUrl
            }
            _uiState.update { it.copy(isFetchingModels = true, modelsError = null, customBaseUrlError = null) }
            multiProviderAiClient.fetchAvailableModels(provider, effectiveBaseUrl)
                .onSuccess { descriptors ->
                    val options = descriptors.map { dto ->
                        CoreModelOption(
                            id = dto.id,
                            displayName = dto.displayName,
                            contextWindowTokens = dto.contextWindowTokens,
                            description = dto.description
                        )
                    }.ifEmpty { provider.fallbackModels() }

                    var reconciledPersistedModelId: String? = null
                    _uiState.update { state ->
                        if (state.selectedAiProvider != provider) return@update state
                        val nextDraft = if (provider == AiProvider.GITHUB_COPILOT) {
                            val resolved = AiProvider.resolveCopilotModelAfterLiveSync(
                                savedModelId = state.draftSelectedModelId,
                                liveModels = options
                            )
                            if (state.settings.selectedAiProvider == AiProvider.GITHUB_COPILOT) {
                                val resolvedPersisted = AiProvider.resolveCopilotModelAfterLiveSync(
                                    savedModelId = state.settings.selectedModelId,
                                    liveModels = options
                                )
                                if (resolvedPersisted != state.settings.selectedModelId) {
                                    reconciledPersistedModelId = resolvedPersisted
                                }
                            }
                            resolved
                        } else {
                            state.draftSelectedModelId
                        }
                        state.copy(
                            availableModels = options,
                            draftSelectedModelId = nextDraft,
                            isFetchingModels = false,
                            modelsError = null
                        )
                    }
                    reconciledPersistedModelId?.let { fallbackModelId ->
                        settingsRepository.setSelectedModelId(fallbackModelId)
                    }
                }
                .onFailure { err ->
                    val msg = (err as? GeminiApiException)?.userMessage
                        ?: "Showing default ${provider.shortLabel} models."
                    _uiState.update { state ->
                        if (state.selectedAiProvider != provider) return@update state
                        state.copy(
                            isFetchingModels = false,
                            modelsError = msg
                        )
                    }
                }
        }
    }

    fun selectDraftModel(modelId: String) {
        _uiState.update {
            it.copy(
                draftSelectedModelId = modelId,
                customModelIdInput = ""
            )
        }
    }

    fun onCustomModelIdChanged(input: String) {
        val cleaned = input.trim()
        _uiState.update {
            val fallbackDraft = if (it.selectedAiProvider == it.settings.selectedAiProvider) {
                it.settings.selectedModelId
            } else {
                it.selectedAiProvider.defaultModelId
            }
            it.copy(
                customModelIdInput = input,
                draftSelectedModelId = if (cleaned.isNotEmpty()) cleaned else fallbackDraft
            )
        }
    }

    fun saveSelectedModel() {
        val state = _uiState.value
        val provider = state.selectedAiProvider
        val targetModelId = if (provider == AiProvider.CODEVEAN_CLOUD) {
            state.draftSelectedModelId.trim().ifEmpty { provider.defaultModelId }
        } else {
            state.customModelIdInput.trim().ifEmpty { state.draftSelectedModelId }
        }
        if (targetModelId.isBlank()) {
            _uiState.update { it.copy(statusMessage = "Choose a model or enter a valid model ID.") }
            return
        }
        val validatedCustomBaseUrl = if (provider.requiresCustomBaseUrl) {
            val sanitized = SettingsRepository.sanitizeCustomProviderBaseUrl(state.customBaseUrlInput)
            if (sanitized == null) {
                _uiState.update {
                    it.copy(
                        customBaseUrlError = customBaseUrlValidationMessage(),
                        statusMessage = "Invalid custom base URL."
                    )
                }
                return
            }
            sanitized
        } else {
            null
        }
        viewModelScope.launch {
            if (validatedCustomBaseUrl != null) {
                settingsRepository.setCustomProviderBaseUrl(validatedCustomBaseUrl)
            }
            if (provider != AiProvider.GITHUB_COPILOT) {
                settingsRepository.setCoreExtraProviderEnabled(provider, true)
            }
            settingsRepository.setSelectedAiProvider(provider, resetModelToDefault = false)
            settingsRepository.setSelectedModelId(targetModelId)
            val customAdded = if (state.availableModels.none { it.id == targetModelId }) {
                state.availableModels + CoreModelOption(
                    id = targetModelId,
                    displayName = targetModelId,
                    contextWindowTokens = if (provider == AiProvider.CODEVEAN_CLOUD) {
                        AiProvider.CODEVEAN_CLOUD_CONTEXT_WINDOW_TOKENS
                    } else {
                        200_000
                    },
                    description = "Custom ${provider.shortLabel} model ID"
                )
            } else {
                state.availableModels
            }
            _uiState.update {
                it.copy(
                    availableModels = customAdded,
                    draftSelectedModelId = targetModelId,
                    customModelIdInput = "",
                    customBaseUrlInput = validatedCustomBaseUrl ?: it.customBaseUrlInput,
                    customBaseUrlError = null,
                    statusMessage = "Saved ${provider.shortLabel} model: $targetModelId"
                )
            }
        }
    }

    fun openApiKeyEditor() {
        val provider = _uiState.value.selectedAiProvider
        if (provider == AiProvider.CODEVEAN_CLOUD || provider == AiProvider.GITHUB_COPILOT) return
        _uiState.update {
            it.copy(
                apiKeyEditorVisible = true,
                apiKeyDraftInput = "",
                apiKeyTestState = ApiKeyTestState.Idle
            )
        }
    }

    fun closeApiKeyEditor() {
        _uiState.update {
            it.copy(
                apiKeyEditorVisible = false,
                apiKeyDraftInput = ""
            )
        }
    }

    fun onApiKeyDraftChanged(input: String) {
        _uiState.update { it.copy(apiKeyDraftInput = input) }
    }

    fun saveGeminiApiKey() {
        val provider = _uiState.value.selectedAiProvider
        if (provider == AiProvider.CODEVEAN_CLOUD || provider == AiProvider.GITHUB_COPILOT) return
        val trimmed = _uiState.value.apiKeyDraftInput.trim()
        if (trimmed.length < 8) {
            _uiState.update { it.copy(statusMessage = "Enter a valid ${provider.displayName} API key (8+ characters).") }
            return
        }
        val validatedCustomBaseUrl = if (provider.requiresCustomBaseUrl && _uiState.value.customBaseUrlInput.isNotBlank()) {
            val sanitized = SettingsRepository.sanitizeCustomProviderBaseUrl(_uiState.value.customBaseUrlInput)
            if (sanitized == null) {
                _uiState.update {
                    it.copy(
                        customBaseUrlError = customBaseUrlValidationMessage(),
                        statusMessage = "Invalid custom base URL."
                    )
                }
                return
            }
            sanitized
        } else {
            null
        }
        viewModelScope.launch {
            if (validatedCustomBaseUrl != null) {
                settingsRepository.setCustomProviderBaseUrl(validatedCustomBaseUrl)
            }
            secretVault.putSecret(provider.vaultKey, trimmed)
            _uiState.update {
                it.copy(
                    customBaseUrlInput = validatedCustomBaseUrl ?: it.customBaseUrlInput,
                    customBaseUrlError = null,
                    apiKeyEditorVisible = false,
                    apiKeyDraftInput = "",
                    apiKeyTestState = ApiKeyTestState.Idle,
                    statusMessage = "${provider.shortLabel} API key encrypted in Android Keystore."
                )
            }
            refreshApiKeyState(fetchModelsIfKeyPresent = true)
        }
    }

    fun disconnectCopilotBridge() {
        fetchCopilotUsageJob?.cancel()
        fetchCopilotUsageJob = null
        viewModelScope.launch {
            secretVault.clearCopilotBridgeToken()
            val (hasGitHubOAuth, configured) = withContext(Dispatchers.IO) {
                secretVault.hasSecret(SecretVault.KEY_GITHUB_OAUTH_TOKEN) to
                    AiProvider.entries.filter { hasProviderCredential(it) }.toSet()
            }
            val stillConnectedViaGitHub = hasGitHubOAuth
            _uiState.update { state ->
                val isViewingCopilot = state.selectedAiProvider == AiProvider.GITHUB_COPILOT
                state.copy(
                    configuredAiProviders = configured,
                    hasGeminiApiKey = if (isViewingCopilot) stillConnectedViaGitHub else state.hasGeminiApiKey,
                    hasGitHubOAuthToken = hasGitHubOAuth,
                    hasCopilotBridgeToken = false,
                    copilotUsage = if (stillConnectedViaGitHub) state.copilotUsage else null,
                    isLoadingCopilotUsage = false,
                    copilotUsageError = null,
                    maskedGeminiKeyDisplay = if (isViewingCopilot && !stillConnectedViaGitHub) null else state.maskedGeminiKeyDisplay,
                    apiKeyEditorVisible = false,
                    apiKeyDraftInput = "",
                    apiKeyTestState = if (isViewingCopilot) ApiKeyTestState.Idle else state.apiKeyTestState,
                    availableModels = if (isViewingCopilot && !stillConnectedViaGitHub) AiProvider.GITHUB_COPILOT.fallbackModels() else state.availableModels,
                    draftSelectedModelId = if (isViewingCopilot && !stillConnectedViaGitHub) AiProvider.GITHUB_COPILOT.defaultModelId else state.draftSelectedModelId,
                    modelsError = if (isViewingCopilot) null else state.modelsError,
                    statusMessage = if (stillConnectedViaGitHub) {
                        "Cleared dedicated Copilot token. Still connected via your GitHub account."
                    } else {
                        "Disconnected GitHub Copilot."
                    }
                )
            }
            if (stillConnectedViaGitHub) {
                refreshApiKeyState(fetchModelsIfKeyPresent = _uiState.value.selectedAiProvider == AiProvider.GITHUB_COPILOT)
                fetchCopilotUsage()
            }
        }
    }

    fun removeGeminiApiKey() {
        val provider = _uiState.value.selectedAiProvider
        // Never allow wiping KEY_GITHUB_OAUTH_TOKEN from AI Brain.
        if (provider == AiProvider.CODEVEAN_CLOUD) return
        if (provider == AiProvider.GITHUB_COPILOT) {
            disconnectCopilotBridge()
            return
        }
        viewModelScope.launch {
            secretVault.removeSecret(provider.vaultKey)
            val (hasGitHubOAuth, hasCopilotToken, configured) = withContext(Dispatchers.IO) {
                Triple(
                    secretVault.hasSecret(SecretVault.KEY_GITHUB_OAUTH_TOKEN),
                    secretVault.hasCopilotBridgeToken(),
                    AiProvider.entries.filter { hasProviderCredential(it) }.toSet()
                )
            }
            _uiState.update {
                it.copy(
                    configuredAiProviders = configured,
                    hasGeminiApiKey = false,
                    hasGitHubOAuthToken = hasGitHubOAuth,
                    hasCopilotBridgeToken = hasCopilotToken,
                    maskedGeminiKeyDisplay = null,
                    apiKeyEditorVisible = false,
                    apiKeyDraftInput = "",
                    apiKeyTestState = ApiKeyTestState.Idle,
                    availableModels = provider.fallbackModels(),
                    statusMessage = "Removed ${provider.shortLabel} API key from Android Keystore."
                )
            }
        }
    }

    fun testApiKeyConnection() {
        apiKeyTestJob?.cancel()
        apiKeyTestJob = viewModelScope.launch {
            val provider = _uiState.value.selectedAiProvider
            val rawBaseUrl = _uiState.value.customBaseUrlInput.trim()
            val effectiveBaseUrl = if (provider.requiresCustomBaseUrl) {
                val validated = SettingsRepository.sanitizeCustomProviderBaseUrl(rawBaseUrl)
                if (validated == null) {
                    _uiState.update {
                        it.copy(
                            customBaseUrlError = customBaseUrlValidationMessage(),
                            apiKeyTestState = ApiKeyTestState.Failure(customBaseUrlValidationMessage())
                        )
                    }
                    return@launch
                }
                settingsRepository.setCustomProviderBaseUrl(validated)
                validated
            } else {
                rawBaseUrl
            }
            if (provider != AiProvider.CUSTOM_OPENAI && !hasProviderCredential(provider)) {
                val missingMessage = if (provider == AiProvider.GITHUB_COPILOT) {
                    "Sign in with GitHub Copilot first."
                } else {
                    "Save a ${provider.displayName} API key first."
                }
                _uiState.update {
                    it.copy(
                        apiKeyTestState = ApiKeyTestState.Failure(missingMessage)
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(customBaseUrlError = null, apiKeyTestState = ApiKeyTestState.Testing) }
            multiProviderAiClient.fetchAvailableModels(provider, effectiveBaseUrl)
                .onSuccess { models ->
                    val mapped = models.map { dto ->
                        CoreModelOption(
                            id = dto.id,
                            displayName = dto.displayName,
                            contextWindowTokens = dto.contextWindowTokens,
                            description = dto.description
                        )
                    }.ifEmpty { provider.fallbackModels() }
                    var reconciledPersistedModelId: String? = null
                    _uiState.update { state ->
                        if (state.selectedAiProvider != provider) return@update state
                        val nextDraft = if (provider == AiProvider.GITHUB_COPILOT) {
                            val resolved = AiProvider.resolveCopilotModelAfterLiveSync(
                                savedModelId = state.draftSelectedModelId,
                                liveModels = mapped
                            )
                            if (state.settings.selectedAiProvider == AiProvider.GITHUB_COPILOT) {
                                val resolvedPersisted = AiProvider.resolveCopilotModelAfterLiveSync(
                                    savedModelId = state.settings.selectedModelId,
                                    liveModels = mapped
                                )
                                if (resolvedPersisted != state.settings.selectedModelId) {
                                    reconciledPersistedModelId = resolvedPersisted
                                }
                            }
                            resolved
                        } else {
                            state.draftSelectedModelId
                        }
                        state.copy(
                            availableModels = mapped,
                            draftSelectedModelId = nextDraft,
                            apiKeyTestState = ApiKeyTestState.Success(models.size),
                            statusMessage = "Connected · ${models.size} ${provider.shortLabel} models available."
                        )
                    }
                    reconciledPersistedModelId?.let { fallbackModelId ->
                        settingsRepository.setSelectedModelId(fallbackModelId)
                    }
                    if (provider == AiProvider.GITHUB_COPILOT) {
                        fetchCopilotUsage()
                    }
                }
                .onFailure { err ->
                    val message = (err as? GeminiApiException)?.userMessage
                        ?: "Connection failed. Check network or key permissions."
                    _uiState.update { state ->
                        if (state.selectedAiProvider != provider) return@update state
                        state.copy(apiKeyTestState = ApiKeyTestState.Failure(message))
                    }
                }
        }
    }

    // -------------------------------------------------------------------------
    // Issues & milestones (Screen 12 — Room backed)
    // -------------------------------------------------------------------------

    fun selectIssueFilter(filter: IssueFilter) {
        _uiState.update { it.copy(issueFilter = filter) }
    }

    fun openAddIssueSheet() {
        val defaultFile = _uiState.value.workspaceFiles.firstOrNull().orEmpty()
        _uiState.update {
            it.copy(
                isAddIssueSheetVisible = true,
                addIssueError = null,
                newIssueTitle = "",
                newIssueFilePath = defaultFile,
                newIssueLineNumber = "1",
                newIssueMilestone = ToolsUiState.DEFAULT_MILESTONE_TITLE
            )
        }
    }

    fun dismissAddIssueSheet() {
        if (_uiState.value.isSubmittingIssue) return
        _uiState.update { it.copy(isAddIssueSheetVisible = false, addIssueError = null) }
    }

    fun onNewIssueTitleChanged(title: String) {
        _uiState.update { it.copy(newIssueTitle = title, addIssueError = null) }
    }

    fun onNewIssueFilePathChanged(path: String) {
        _uiState.update { it.copy(newIssueFilePath = path) }
    }

    fun onNewIssueLineNumberChanged(line: String) {
        val digitsOnly = line.filter { it.isDigit() }.take(6)
        _uiState.update { it.copy(newIssueLineNumber = digitsOnly) }
    }

    fun onNewIssueMilestoneChanged(milestone: String) {
        _uiState.update { it.copy(newIssueMilestone = milestone) }
    }

    fun refreshGitHubIssues() {
        val project = _uiState.value.activeProject ?: return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null || !secretVault.hasGitHubToken()) {
            _uiState.update {
                it.copy(
                    isSyncingIssues = false,
                    isShowingGitHubIssues = false,
                    issuesSyncError = null,
                    issues = latestLocalRoomIssues
                )
            }
            return
        }
        val (owner, repo) = slugParts
        gitHubIssuesJob?.cancel()
        gitHubIssuesJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSyncingIssues = true,
                    issuesSyncError = null
                )
            }
            gitHubApiClient.listIssues(owner = owner, repo = repo, state = "all", perPage = 100)
                .onSuccess { remoteIssues ->
                    val mapped = remoteIssues.map { dto -> dto.toProjectIssueItem(project.id) }
                    _uiState.update { state ->
                        if (state.activeProject?.id != project.id) return@update state
                        state.copy(
                            issues = mapped,
                            isSyncingIssues = false,
                            isShowingGitHubIssues = true,
                            issuesSyncError = null
                        )
                    }
                }
                .onFailure { err ->
                    val msg = (err as? GitHubApiException)?.userMessage
                        ?: err.message
                        ?: "Could not sync GitHub Issues. Showing local checklist."
                    _uiState.update { state ->
                        if (state.activeProject?.id != project.id) return@update state
                        state.copy(
                            isSyncingIssues = false,
                            isShowingGitHubIssues = false,
                            issues = latestLocalRoomIssues,
                            issuesSyncError = msg
                        )
                    }
                }
        }
    }

    private fun GitHubIssueDto.toProjectIssueItem(
        projectId: String,
        fallbackMilestone: String? = null
    ): ProjectIssueItem {
        val (parsedPath, parsedLine) = parseFileReferenceFromIssueBody(body)
        val parsedMilestone = parseMilestoneFromIssueBody(body)
        return ProjectIssueItem(
            id = "gh_issue_$number",
            projectId = projectId,
            title = title,
            filePath = parsedPath,
            lineNumber = parsedLine,
            milestone = milestone?.title?.takeIf { it.isNotBlank() }
                ?: parsedMilestone
                ?: fallbackMilestone?.takeIf { it.isNotBlank() }
                ?: ToolsUiState.DEFAULT_MILESTONE_TITLE,
            isDone = state.equals("closed", ignoreCase = true),
            updatedAt = System.currentTimeMillis(),
            remoteNumber = number,
            remoteHtmlUrl = htmlUrl,
            isRemoteGitHubIssue = true
        )
    }

    fun submitNewIssue() {
        val state = _uiState.value
        if (state.isSubmittingIssue || issueSubmitJob?.isActive == true) return
        val projectId = state.activeProject?.id ?: return
        val title = state.newIssueTitle.trim()
        if (title.isEmpty()) {
            _uiState.update {
                it.copy(
                    addIssueError = "Enter an issue title first.",
                    statusMessage = "Enter an issue title first."
                )
            }
            return
        }
        val filePath = state.newIssueFilePath.trim().ifEmpty { null }
        val lineNumber = state.newIssueLineNumber.trim().toIntOrNull()?.takeIf { it > 0 }
        val milestone = state.newIssueMilestone.trim().ifEmpty { ToolsUiState.DEFAULT_MILESTONE_TITLE }
        val now = System.currentTimeMillis()
        val slugParts = parseActiveOwnerRepo()

        if (slugParts != null && secretVault.hasGitHubToken()) {
            val (owner, repo) = slugParts
            val issueBody = buildString {
                if (filePath != null) {
                    append("File: ")
                    append(filePath)
                    if (lineNumber != null) {
                        append(":")
                        append(lineNumber)
                    }
                    append("\n")
                }
                if (milestone.isNotBlank()) {
                    append("Milestone: ")
                    append(milestone)
                }
            }.trim()

            issueSubmitJob = viewModelScope.launch {
                _uiState.update { current ->
                    if (current.activeProject?.id != projectId) return@update current
                    current.copy(
                        isSubmittingIssue = true,
                        isSyncingIssues = true,
                        issuesSyncError = null,
                        addIssueError = null
                    )
                }
                try {
                    gitHubApiClient.createIssue(
                        owner = owner,
                        repo = repo,
                        title = title,
                        body = issueBody
                    ).onSuccess { created ->
                        val mapped = created.toProjectIssueItem(
                            projectId = projectId,
                            fallbackMilestone = milestone
                        )
                        _uiState.update { current ->
                            if (current.activeProject?.id != projectId) return@update current
                            current.copy(
                                issues = listOf(mapped) + current.issues.filterNot { it.id == mapped.id },
                                isSubmittingIssue = false,
                                isSyncingIssues = false,
                                isShowingGitHubIssues = true,
                                isAddIssueSheetVisible = false,
                                addIssueError = null,
                                newIssueTitle = "",
                                statusMessage = "Created GitHub issue #${created.number} on $owner/$repo."
                            )
                        }
                    }.onFailure { err ->
                        val msg = (err as? GitHubApiException)?.userMessage
                            ?: err.message
                            ?: "Could not create GitHub issue."
                        _uiState.update { current ->
                            if (current.activeProject?.id != projectId) return@update current
                            current.copy(
                                isSubmittingIssue = false,
                                isSyncingIssues = false,
                                issuesSyncError = msg,
                                addIssueError = msg,
                                statusMessage = msg
                            )
                        }
                    }
                } finally {
                    _uiState.update { current ->
                        if (current.activeProject?.id != projectId) return@update current
                        current.copy(isSubmittingIssue = false)
                    }
                }
            }
            return
        }

        issueSubmitJob = viewModelScope.launch {
            _uiState.update { current ->
                if (current.activeProject?.id != projectId) return@update current
                current.copy(isSubmittingIssue = true, addIssueError = null)
            }
            try {
                suspendRunCatching {
                    issueDao.insert(
                        IssueEntity(
                            id = "issue_${UUID.randomUUID()}",
                            projectId = projectId,
                            title = title,
                            filePath = filePath,
                            lineNumber = lineNumber,
                            milestone = milestone,
                            isDone = false,
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                }.onSuccess {
                    _uiState.update { current ->
                        if (current.activeProject?.id != projectId) return@update current
                        current.copy(
                            isSubmittingIssue = false,
                            isAddIssueSheetVisible = false,
                            addIssueError = null,
                            newIssueTitle = "",
                            statusMessage = "Saved issue to local Room checklist."
                        )
                    }
                }.onFailure { err ->
                    val msg = err.message ?: "Could not save issue."
                    _uiState.update { current ->
                        if (current.activeProject?.id != projectId) return@update current
                        current.copy(
                            isSubmittingIssue = false,
                            addIssueError = msg,
                            statusMessage = msg
                        )
                    }
                }
            } finally {
                _uiState.update { current ->
                    if (current.activeProject?.id != projectId) return@update current
                    current.copy(isSubmittingIssue = false)
                }
            }
        }
    }

    fun toggleIssueDone(issue: ProjectIssueItem) {
        if (issue.id in _uiState.value.inFlightIssueIds || issueActionJobs[issue.id]?.isActive == true) {
            return
        }
        val expectedProjectId = _uiState.value.activeProject?.id ?: return
        val slugParts = parseActiveOwnerRepo()
        if (issue.isRemoteGitHubIssue && issue.remoteNumber != null && slugParts != null && secretVault.hasGitHubToken()) {
            val (owner, repo) = slugParts
            val nextState = if (issue.isDone) "open" else "closed"
            val job = viewModelScope.launch {
                _uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(
                        isSyncingIssues = true,
                        inFlightIssueIds = current.inFlightIssueIds + issue.id
                    )
                }
                try {
                    gitHubApiClient.updateIssueState(
                        owner = owner,
                        repo = repo,
                        issueNumber = issue.remoteNumber,
                        state = nextState
                    ).onSuccess { updated ->
                        _uiState.update { current ->
                            if (current.activeProject?.id != expectedProjectId) return@update current
                            val nextInFlight = current.inFlightIssueIds - issue.id
                            current.copy(
                                isSyncingIssues = nextInFlight.isNotEmpty(),
                                inFlightIssueIds = nextInFlight,
                                issues = current.issues.map { item ->
                                    if (item.id == issue.id) {
                                        item.copy(isDone = updated.state.equals("closed", ignoreCase = true))
                                    } else {
                                        item
                                    }
                                },
                                statusMessage = if (nextState == "closed") {
                                    "Closed GitHub issue #${issue.remoteNumber}."
                                } else {
                                    "Reopened GitHub issue #${issue.remoteNumber}."
                                }
                            )
                        }
                    }.onFailure { err ->
                        val msg = (err as? GitHubApiException)?.userMessage
                            ?: err.message
                            ?: "Could not update GitHub issue #${issue.remoteNumber}."
                        _uiState.update { current ->
                            if (current.activeProject?.id != expectedProjectId) return@update current
                            val nextInFlight = current.inFlightIssueIds - issue.id
                            current.copy(
                                isSyncingIssues = nextInFlight.isNotEmpty(),
                                inFlightIssueIds = nextInFlight,
                                issuesSyncError = msg,
                                statusMessage = msg
                            )
                        }
                    }
                } finally {
                    issueActionJobs.remove(issue.id)
                    _uiState.update { current ->
                        if (current.activeProject?.id != expectedProjectId) return@update current
                        val nextInFlight = current.inFlightIssueIds - issue.id
                        current.copy(
                            inFlightIssueIds = nextInFlight,
                            isSyncingIssues = if (nextInFlight.isEmpty()) false else current.isSyncingIssues
                        )
                    }
                }
            }
            issueActionJobs[issue.id] = job
            return
        }
        val job = viewModelScope.launch {
            _uiState.update { current ->
                if (current.activeProject?.id != expectedProjectId) return@update current
                current.copy(inFlightIssueIds = current.inFlightIssueIds + issue.id)
            }
            try {
                issueDao.setDone(
                    issueId = issue.id,
                    isDone = !issue.isDone,
                    updatedAt = System.currentTimeMillis()
                )
            } finally {
                issueActionJobs.remove(issue.id)
                _uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(inFlightIssueIds = current.inFlightIssueIds - issue.id)
                }
            }
        }
        issueActionJobs[issue.id] = job
    }

    fun deleteIssue(issueId: String) {
        if (issueId in _uiState.value.inFlightIssueIds || issueActionJobs[issueId]?.isActive == true) {
            return
        }
        val expectedProjectId = _uiState.value.activeProject?.id ?: return
        val target = _uiState.value.issues.firstOrNull { it.id == issueId }
        if (target?.isRemoteGitHubIssue == true) {
            if (!target.isDone) {
                toggleIssueDone(target)
            } else {
                _uiState.update {
                    it.copy(statusMessage = "GitHub issues cannot be deleted via REST API; issue #${target.remoteNumber} is closed.")
                }
            }
            return
        }
        val job = viewModelScope.launch {
            _uiState.update { current ->
                if (current.activeProject?.id != expectedProjectId) return@update current
                current.copy(inFlightIssueIds = current.inFlightIssueIds + issueId)
            }
            try {
                issueDao.deleteById(issueId)
                _uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(statusMessage = "Removed issue.")
                }
            } finally {
                issueActionJobs.remove(issueId)
                _uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(inFlightIssueIds = current.inFlightIssueIds - issueId)
                }
            }
        }
        issueActionJobs[issueId] = job
    }

    // -------------------------------------------------------------------------
    // GitHub & builds (Screen 11 — live GitHub REST API, Actions, Codespaces)
    // -------------------------------------------------------------------------

    fun refreshGitHubTokenState() {
        viewModelScope.launch {
            val hasToken = withContext(Dispatchers.IO) { secretVault.hasGitHubToken() }
            val masked = if (hasToken) {
                val raw = secretVault.getGitHubToken()?.trim().orEmpty()
                val prefix = when {
                    raw.startsWith("github_pat_") -> "github_pat_"
                    raw.startsWith("ghp_") -> "ghp_"
                    raw.startsWith("gho_") -> "gho_"
                    else -> "pat_"
                }
                if (raw.length <= 4) {
                    "$prefix••••••••"
                } else {
                    val suffix = raw.takeLast(4)
                    "$prefix••••$suffix"
                }
            } else {
                null
            }
            _uiState.update { state ->
                state.copy(
                    github = state.github.copy(
                        hasGitHubToken = hasToken,
                        maskedGitHubToken = masked
                    )
                )
            }
        }
    }

    fun openGitHubTokenEditor() {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isTokenEditorVisible = true,
                    tokenDraftInput = "",
                    errorBanner = null,
                    isConflictBanner = false
                )
            )
        }
    }

    fun closeGitHubTokenEditor() {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isTokenEditorVisible = false,
                    tokenDraftInput = ""
                )
            )
        }
    }

    fun onGitHubTokenDraftChanged(input: String) {
        _uiState.update { state ->
            state.copy(github = state.github.copy(tokenDraftInput = input))
        }
    }

    fun saveGitHubToken() {
        val raw = _uiState.value.github.tokenDraftInput.trim()
        if (raw.length < 10) {
            _uiState.update {
                it.copy(statusMessage = "Enter a valid GitHub Personal Access Token (Fine-Grained PAT).")
            }
            return
        }
        viewModelScope.launch {
            secretVault.saveGitHubToken(raw, GitHubTokenSource.PAT)
            _uiState.update { state ->
                state.copy(
                    github = state.github.copy(
                        isTokenEditorVisible = false,
                        tokenDraftInput = "",
                        errorBanner = null,
                        isConflictBanner = false,
                        isAuthExpired = false
                    ),
                    statusMessage = "GitHub token encrypted in Android Keystore."
                )
            }
            authRepository.syncGitHubConnectionState()
            refreshGitHubTokenState()
            refreshGitHubData()
        }
    }

    fun removeGitHubToken() {
        viewModelScope.launch {
            secretVault.clearGitHubToken()
            authRepository.syncGitHubConnectionState()
            _uiState.update { state ->
                state.copy(
                    github = state.github.copy(
                        hasGitHubToken = false,
                        maskedGitHubToken = null,
                        gitHubUserLogin = null,
                        userRepos = emptyList(),
                        isTokenEditorVisible = false,
                        tokenDraftInput = "",
                        errorBanner = null,
                        isConflictBanner = false,
                        isAuthExpired = false
                    ),
                    statusMessage = "Removed GitHub token from Android Keystore."
                )
            }
        }
    }

    /**
     * One-tap GitHub OAuth reconnect for Screen 11 when a token expires (HTTP 401) or is absent.
     * Routes to account linking if currently signed in with Google, otherwise runs GitHub OAuth sign-in.
     */
    fun reconnectGitHub(activity: Activity) {
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    github = state.github.copy(
                        isReconnectingAuth = true,
                        errorBanner = null,
                        isConflictBanner = false
                    )
                )
            }
            try {
                val currentMode = authRepository.authState.value.mode
                val outcome: AuthOutcome<Any?> = if (
                    currentMode is AuthMode.SignedIn &&
                    currentMode.primaryProvider == AuthProvider.GOOGLE
                ) {
                    authRepository.linkGitHubToCurrentAccount(activity)
                } else {
                    authRepository.signInWithGitHub(activity)
                }

                when (outcome) {
                    is AuthOutcome.Success -> {
                        _uiState.update { state ->
                            state.copy(
                                github = state.github.copy(
                                    isReconnectingAuth = false,
                                    isAuthExpired = false,
                                    errorBanner = null
                                ),
                                statusMessage = "GitHub reconnected."
                            )
                        }
                        refreshGitHubTokenState()
                        refreshGitHubData()
                    }
                    is AuthOutcome.Canceled -> {
                        _uiState.update { state ->
                            state.copy(
                                github = state.github.copy(
                                    isReconnectingAuth = false
                                )
                            )
                        }
                    }
                    is AuthOutcome.Failure -> {
                        val message = authRepository.authState.value.errorMessage
                            ?: outcome.message.takeIf { it.isNotBlank() }
                            ?: "Could not reconnect GitHub. You can also update your Fine-Grained PAT below."
                        _uiState.update { state ->
                            state.copy(
                                github = state.github.copy(
                                    isReconnectingAuth = false,
                                    errorBanner = message
                                )
                            )
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                _uiState.update { state ->
                    state.copy(github = state.github.copy(isReconnectingAuth = false))
                }
                throw e
            }
        }
    }

    fun openRepoPicker() {
        _uiState.update { it.copy(github = it.github.copy(isRepoPickerVisible = true)) }
        if (_uiState.value.github.userRepos.isEmpty() && secretVault.hasGitHubToken()) {
            refreshGitHubData()
        }
    }

    fun dismissRepoPicker() {
        _uiState.update {
            it.copy(
                github = it.github.copy(
                    isRepoPickerVisible = false,
                    launchCloudShellAfterRepoLink = false
                )
            )
        }
    }

    fun linkWorkspaceToRepo(repoDto: GitHubRepoDto) {
        val project = _uiState.value.activeProject ?: return
        val shouldLaunchCloudShell = _uiState.value.github.launchCloudShellAfterRepoLink
        linkRepoJob?.cancel()
        linkRepoJob = viewModelScope.launch {
            suspendRunCatching {
                projectsRepository.linkProjectToGitHub(
                    projectId = project.id,
                    remoteSlug = repoDto.fullName,
                    branch = repoDto.defaultBranch
                )
            }.onSuccess {
                _uiState.update { state ->
                    if (state.activeProject?.id != project.id) return@update state
                    state.copy(
                        github = state.github.copy(
                            repoSlug = repoDto.fullName,
                            isLinkedToGitHub = true,
                            currentBranch = repoDto.defaultBranch,
                            isRepoPickerVisible = false,
                            launchCloudShellAfterRepoLink = false,
                            errorBanner = null,
                            isConflictBanner = false
                        ),
                        statusMessage = if (shouldLaunchCloudShell) {
                            "Linked ${repoDto.fullName} · starting Cloud Shell…"
                        } else {
                            "Linked workspace to ${repoDto.fullName}"
                        }
                    )
                }
                if (_uiState.value.activeProject?.id == project.id) {
                    refreshGitHubData()
                    if (shouldLaunchCloudShell) {
                        openCloudShellForRepo(repoDto.fullName, repoDto.defaultBranch)
                    }
                }
            }.onFailure { err ->
                _uiState.update { state ->
                    if (state.activeProject?.id != project.id) return@update state
                    state.copy(
                        github = state.github.copy(
                            isRepoPickerVisible = false,
                            launchCloudShellAfterRepoLink = false,
                            errorBanner = err.message ?: "Failed to link repository."
                        )
                    )
                }
            }
        }
    }

    fun refreshGitHubData() {
        val expectedProjectId = _uiState.value.activeProject?.id
        gitHubRefreshJob?.cancel()
        gitHubRefreshJob = viewModelScope.launch {
            refreshGitHubTokenState()
            if (!secretVault.hasGitHubToken()) {
                _uiState.update { state ->
                    state.copy(
                        github = state.github.copy(
                            isLoading = false,
                            isSyncing = false,
                            errorBanner = GitHubApiException.MissingToken.userMessage,
                            isConflictBanner = false
                        )
                    )
                }
                return@launch
            }

            _uiState.update { state ->
                state.copy(
                    github = state.github.copy(
                        isLoading = true,
                        isSyncing = true,
                        errorBanner = null,
                        isConflictBanner = false
                    )
                )
            }

            val userResult = gitHubApiClient.getAuthenticatedUser()
            val user = userResult.getOrElse { err ->
                val apiErr = err as? GitHubApiException
                val isExpired = apiErr is GitHubApiException.Unauthorized && apiErr.httpCode == 401
                val isOffline = apiErr is GitHubApiException.NetworkFailure
                when {
                    isExpired -> authRepository.reportGitHubAuthExpired()
                    isOffline -> authRepository.syncGitHubConnectionState(health = GitHubConnectionHealth.OFFLINE)
                    else -> authRepository.syncGitHubConnectionState(health = GitHubConnectionHealth.UNKNOWN)
                }
                val msg = apiErr?.userMessage ?: err.message ?: "GitHub authentication failed."
                _uiState.update { state ->
                    state.copy(
                        github = state.github.copy(
                            isLoading = false,
                            isSyncing = false,
                            errorBanner = msg,
                            isConflictBanner = false,
                            isAuthExpired = isExpired
                        )
                    )
                }
                return@launch
            }

            authRepository.syncGitHubConnectionState(
                usernameHint = user.login,
                health = GitHubConnectionHealth.VALID,
                scopes = user.scopes
            )
            userMemoryStore?.seedFromGitHub(name = user.name, login = user.login)
            val repos = gitHubApiClient.listUserRepos().getOrDefault(emptyList())
            val slugParts = parseActiveOwnerRepo()
            if (slugParts == null) {
                _uiState.update { state ->
                    state.copy(
                        github = state.github.copy(
                            gitHubUserLogin = user.login,
                            userRepos = repos,
                            isLoading = false,
                            isSyncing = false,
                            isAuthExpired = false,
                            syncStatusLabel = "@${user.login} connected · link a repository to sync"
                        )
                    )
                }
                return@launch
            }

            val (owner, repo) = slugParts
            val branchesResult = gitHubApiClient.listBranches(owner, repo)
            val runsResult = gitHubApiClient.listWorkflowRuns(owner, repo, perPage = 6)

            val fetchedBranches = branchesResult.getOrNull()
            val rawError = branchesResult.exceptionOrNull() ?: runsResult.exceptionOrNull()
            val isRemoteEmpty = (fetchedBranches != null && fetchedBranches.isEmpty()) ||
                rawError is GitHubApiException.EmptyRepository

            val branchNames = fetchedBranches?.map { it.name }
                ?.takeIf { it.isNotEmpty() }
                ?: listOf(_uiState.value.github.currentBranch.ifBlank { "main" })

            val runs = runsResult.getOrDefault(emptyList())
            val latestRun = runs.firstOrNull()
            val errorMsg = if (isRemoteEmpty) {
                null
            } else {
                rawError?.let {
                    (it as? GitHubApiException)?.userMessage ?: it.message
                }
            }
            val isAuthExpired = (rawError as? GitHubApiException.Unauthorized)?.httpCode == 401
            if (isAuthExpired) {
                authRepository.reportGitHubAuthExpired()
            }

            val resolvedBranch = if (_uiState.value.github.currentBranch in branchNames) {
                _uiState.value.github.currentBranch
            } else {
                branchNames.first()
            }

            if (!isRemoteEmpty) {
                val activeProjectId = _uiState.value.activeProject?.id
                if (activeProjectId != null && GitSyncBaselineStore.loadHeadSha(appContext, activeProjectId).isNullOrBlank()) {
                    val headSha = gitHubApiClient.fetchBranchHeadSha(owner, repo, resolvedBranch).getOrNull()
                    if (!headSha.isNullOrBlank()) {
                        GitSyncBaselineStore.saveHeadSha(appContext, activeProjectId, headSha)
                    }
                }
            }

            _uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                val cachedReport = latestRun?.id?.let { state.github.failureReportsByRunId[it] }
                val syncedLiveStatus = when {
                    workflowPollingJob?.isActive == true && state.github.liveWorkflowStatus != null ->
                        state.github.liveWorkflowStatus
                    latestRun != null ->
                        latestRun.toLiveStatus(
                            existingElapsedSec = state.github.liveWorkflowStatus
                                ?.takeIf { it.runId == latestRun.id }
                                ?.elapsedSeconds ?: 0,
                            cachedReport = cachedReport
                        )
                    else -> null
                }
                state.copy(
                    github = state.github.copy(
                        gitHubUserLogin = user.login,
                        userRepos = repos,
                        currentBranch = resolvedBranch,
                        availableBranches = branchNames,
                        workflowRuns = runs,
                        latestBuild = latestRun?.toSummary() ?: GitHubBuildRunSummary(
                            branch = resolvedBranch,
                            workflowTitle = "No GitHub Actions runs found",
                            statusLabel = "IDLE"
                        ),
                        liveWorkflowStatus = syncedLiveStatus,
                        syncStatusLabel = if (isRemoteEmpty) {
                            "Remote repository is empty — ready for initial push"
                        } else {
                            "Synced with origin/$resolvedBranch (@${user.login})"
                        },
                        isLoading = false,
                        isSyncing = false,
                        errorBanner = errorMsg,
                        isConflictBanner = false,
                        isAuthExpired = isAuthExpired
                    )
                )
            }
            if (_uiState.value.activeProject?.id != expectedProjectId) return@launch
            if (latestRun != null) {
                if (!latestRun.status.equals("completed", ignoreCase = true) &&
                    workflowPollingJob?.isActive != true
                ) {
                    watchWorkflowRun(latestRun.id)
                } else if (latestRun.status.equals("completed", ignoreCase = true) &&
                    !latestRun.conclusion.equals("success", ignoreCase = true) &&
                    _uiState.value.github.failureReportsByRunId[latestRun.id] == null
                ) {
                    prefetchFailedRunReport(owner, repo, latestRun)
                }
            }
            refreshGitHubIssues()
        }
    }

    fun openBranchSelector() {
        _uiState.update { it.copy(github = it.github.copy(isBranchSheetVisible = true)) }
    }

    fun dismissBranchSelector() {
        _uiState.update { it.copy(github = it.github.copy(isBranchSheetVisible = false)) }
    }

    fun selectGitHubBranch(branch: String) {
        val targetBranch = branch.trim()
        if (targetBranch.isEmpty()) return
        val state = _uiState.value
        val project = state.activeProject ?: return
        if (targetBranch == state.github.currentBranch) {
            dismissBranchSelector()
            return
        }

        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null || !secretVault.hasGitHubToken()) {
            viewModelScope.launch {
                projectsRepository.updateProjectBranch(project.id, targetBranch)
                _uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            currentBranch = targetBranch,
                            isBranchSheetVisible = false,
                            syncStatusLabel = "Active branch · $targetBranch",
                            latestBuild = current.github.latestBuild.copy(branch = targetBranch)
                        ),
                        statusMessage = "Switched active branch to $targetBranch"
                    )
                }
            }
            return
        }

        if (state.github.modifiedFiles.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        isBranchSheetVisible = false,
                        pendingBranchSwitch = targetBranch
                    )
                )
            }
            return
        }

        val (owner, repo) = slugParts
        performBranchCheckout(project, owner, repo, targetBranch)
    }

    fun dismissPendingBranchSwitch() {
        _uiState.update { it.copy(github = it.github.copy(pendingBranchSwitch = null)) }
    }

    fun confirmPendingBranchSwitch() {
        val state = _uiState.value
        val project = state.activeProject ?: return
        val targetBranch = state.github.pendingBranchSwitch ?: return
        val slugParts = parseActiveOwnerRepo() ?: return
        _uiState.update { it.copy(github = it.github.copy(pendingBranchSwitch = null)) }
        performBranchCheckout(project, slugParts.first, slugParts.second, targetBranch)
    }

    private fun performBranchCheckout(
        project: WorkspaceProject,
        owner: String,
        repo: String,
        targetBranch: String
    ) {
        branchSwitchJob?.cancel()
        branchSwitchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        isBranchSheetVisible = false,
                        isSwitchingBranch = true,
                        errorBanner = null,
                        isConflictBanner = false,
                        syncStatusLabel = "Checking out $targetBranch…"
                    )
                )
            }

            val checkoutResult = withContext(Dispatchers.IO) {
                suspendRunCatching {
                    val existingPaths = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        .filterNot { it.isDirectory }
                        .map { it.relativePath.replace('\\', '/').trimStart('/') }
                        .filterNot { it.startsWith(".git/") || it == ".git" }

                    if (existingPaths.isNotEmpty()) {
                        suspendRunCatching {
                            workspaceCheckpointManager.captureBeforeMutation(
                                projectId = project.id,
                                workspacePath = project.workspacePath,
                                label = "Before checkout ($targetBranch)",
                                targetPaths = existingPaths
                            )
                        }
                    }

                    val targetHeadSha = gitHubApiClient.fetchBranchHeadSha(
                        owner = owner,
                        repo = repo,
                        branch = targetBranch
                    ).getOrThrow()

                    val tempDir = File(appContext.cacheDir, "branch_checkout_${UUID.randomUUID()}")
                    try {
                        gitHubApiClient.downloadRepoZipball(
                            owner = owner,
                            repo = repo,
                            branch = targetBranch,
                            destDir = tempDir
                        ).getOrThrow()

                        val canonicalTemp = tempDir.canonicalFile
                        val prefix = canonicalTemp.path + File.separator
                        val incomingPaths = mutableSetOf<String>()

                        canonicalTemp.walkTopDown()
                            .filter { it.isFile }
                            .forEach { remoteFile ->
                                val relPath = remoteFile.canonicalFile.path
                                    .removePrefix(prefix)
                                    .replace('\\', '/')
                                    .trimStart('/')
                                if (relPath.isBlank() || relPath.startsWith(".git/") || relPath == ".git") {
                                    return@forEach
                                }
                                incomingPaths += relPath
                                val destFile = workspaceFileManager.resolveConfinedFile(
                                    projectPath = project.workspacePath,
                                    relativePath = relPath
                                )
                                destFile.parentFile?.mkdirs()
                                destFile.writeBytes(remoteFile.readBytes())
                            }

                        // Remove stale files from previous branch that do not exist on targetBranch
                        val stalePaths = existingPaths.filterNot { it in incomingPaths }
                        stalePaths.forEach { staleRel ->
                            suspendRunCatching {
                                workspaceFileManager.deleteWorkspaceEntry(project.workspacePath, staleRel)
                            }
                        }

                        projectsRepository.updateProjectBranch(project.id, targetBranch)
                        GitSyncBaselineStore.recordWorkspaceBaseline(
                            context = appContext,
                            projectId = project.id,
                            workspaceFileManager = workspaceFileManager,
                            workspacePath = project.workspacePath,
                            headSha = targetHeadSha
                        )
                        Pair(incomingPaths.size, (incomingPaths + stalePaths).toList())
                    } finally {
                        suspendRunCatching { tempDir.deleteRecursively() }
                    }
                }
            }

            checkoutResult.onSuccess { (fileCount, touchedPaths) ->
                touchedPaths.take(40).forEach { relPath ->
                    workspaceFileChanges.tryEmit(
                        WorkspaceFileChangeEvent(
                            workspacePath = project.workspacePath,
                            relativePath = relPath
                        )
                    )
                }
                _uiState.update { state ->
                    if (state.activeProject?.id != project.id) return@update state
                    state.copy(
                        github = state.github.copy(
                            currentBranch = targetBranch,
                            isSwitchingBranch = false,
                            syncStatusLabel = "Checked out $targetBranch ($fileCount files)",
                            latestBuild = state.github.latestBuild.copy(branch = targetBranch),
                            errorBanner = null,
                            isConflictBanner = false
                        ),
                        statusMessage = "Checked out $targetBranch · $fileCount file(s) synced"
                    )
                }
                if (_uiState.value.activeProject?.id == project.id) {
                    loadWorkspaceFilesForTools(
                        project = project.copy(branch = targetBranch),
                        triggerRemoteRefresh = true
                    )
                }
            }.onFailure { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Failed to check out branch $targetBranch."
                _uiState.update { state ->
                    if (state.activeProject?.id != project.id) return@update state
                    state.copy(
                        github = state.github.copy(
                            isSwitchingBranch = false,
                            errorBanner = msg
                        ),
                        statusMessage = msg
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Create Branch & Create Pull Request (Real GitHub Account Control)
    // -------------------------------------------------------------------------

    fun openCreateBranchSheet() {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isCreateBranchSheetVisible = true,
                    createBranchNameInput = "",
                    createBranchError = null
                )
            )
        }
    }

    fun dismissCreateBranchSheet() {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isCreateBranchSheetVisible = false,
                    createBranchError = null
                )
            )
        }
    }

    fun onCreateBranchNameChanged(input: String) {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createBranchNameInput = input,
                    createBranchError = null
                )
            )
        }
    }

    fun submitCreateBranch() {
        val state = _uiState.value
        if (state.github.isCreatingBranch) return
        val project = state.activeProject ?: return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null || !secretVault.hasGitHubToken()) {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        createBranchError = "Link a GitHub repository and configure a GitHub token first."
                    )
                )
            }
            return
        }
        val rawName = state.github.createBranchNameInput.trim()
        val validatedName = runCatching { GitHubApiClient.validateGitBranchName(rawName) }
            .getOrElse { err ->
                _uiState.update {
                    it.copy(github = it.github.copy(createBranchError = err.message ?: "Invalid branch name."))
                }
                return
            }

        val (owner, repo) = slugParts
        val sourceBranch = state.github.currentBranch.ifBlank { "main" }
        createBranchJob?.cancel()
        createBranchJob = viewModelScope.launch {
            _uiState.update {
                if (it.activeProject?.id != project.id) return@update it
                it.copy(
                    github = it.github.copy(
                        isCreatingBranch = true,
                        createBranchError = null
                    )
                )
            }
            gitHubApiClient.createBranch(
                owner = owner,
                repo = repo,
                newBranchName = validatedName,
                fromBranch = sourceBranch
            ).onSuccess { created ->
                projectsRepository.updateProjectBranch(project.id, created.name)
                _uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    val nextBranches = (current.github.availableBranches + created.name).distinct()
                    current.copy(
                        github = current.github.copy(
                            isCreatingBranch = false,
                            isCreateBranchSheetVisible = false,
                            createBranchNameInput = "",
                            createBranchError = null,
                            currentBranch = created.name,
                            availableBranches = nextBranches,
                            syncStatusLabel = "Created & switched to ${created.name}",
                            latestBuild = current.github.latestBuild.copy(branch = created.name)
                        ),
                        statusMessage = "Created branch ${created.name} from $sourceBranch"
                    )
                }
            }.onFailure { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not create branch."
                _uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            isCreatingBranch = false,
                            createBranchError = msg
                        )
                    )
                }
            }
        }
    }

    fun openCreatePrSheet() {
        val state = _uiState.value
        val currentBranch = state.github.currentBranch.ifBlank { "main" }
        val defaultBase = state.github.availableBranches
            .firstOrNull { it != currentBranch && (it == "main" || it == "master") }
            ?: state.github.availableBranches.firstOrNull { it != currentBranch }
            ?: "main"
        val suggestedTitle = currentBranch
            .substringAfterLast('/')
            .replace('-', ' ')
            .replace('_', ' ')
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
        _uiState.update { current ->
            current.copy(
                github = current.github.copy(
                    isCreatePrSheetVisible = true,
                    createPrTitleInput = current.github.createPrTitleInput.ifBlank { suggestedTitle },
                    createPrBaseBranch = defaultBase,
                    createPrError = null
                )
            )
        }
    }

    fun dismissCreatePrSheet() {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isCreatePrSheetVisible = false,
                    createPrError = null
                )
            )
        }
    }

    fun onCreatePrTitleChanged(input: String) {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createPrTitleInput = input,
                    createPrError = null
                )
            )
        }
    }

    fun onCreatePrBodyChanged(input: String) {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createPrBodyInput = input
                )
            )
        }
    }

    fun onCreatePrBaseBranchChanged(branch: String) {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createPrBaseBranch = branch.trim(),
                    createPrError = null
                )
            )
        }
    }

    fun submitCreatePullRequest() {
        val state = _uiState.value
        if (state.github.isCreatingPr) return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null || !secretVault.hasGitHubToken()) {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        createPrError = "Link a GitHub repository and configure a GitHub token first."
                    )
                )
            }
            return
        }
        val title = state.github.createPrTitleInput.trim()
        val head = state.github.currentBranch.trim()
        val base = state.github.createPrBaseBranch.trim()
        if (title.isEmpty()) {
            _uiState.update { it.copy(github = it.github.copy(createPrError = "Enter a pull request title.")) }
            return
        }
        if (base.isEmpty() || base == head) {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        createPrError = "Choose a base branch different from '$head' (create a feature branch first)."
                    )
                )
            }
            return
        }

        val expectedProjectId = state.activeProject?.id
        val (owner, repo) = slugParts
        createPrJob?.cancel()
        createPrJob = viewModelScope.launch {
            _uiState.update {
                if (it.activeProject?.id != expectedProjectId) return@update it
                it.copy(
                    github = it.github.copy(
                        isCreatingPr = true,
                        createPrError = null
                    )
                )
            }
            gitHubApiClient.createPullRequest(
                owner = owner,
                repo = repo,
                title = title,
                head = head,
                base = base,
                body = state.github.createPrBodyInput.trim()
            ).onSuccess { pr ->
                _uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(
                        github = current.github.copy(
                            isCreatingPr = false,
                            isCreatePrSheetVisible = false,
                            createPrTitleInput = "",
                            createPrBodyInput = "",
                            createPrError = null,
                            lastCreatedPrUrl = pr.htmlUrl,
                            syncStatusLabel = "Opened PR #${pr.number}: $head -> $base"
                        ),
                        statusMessage = "Created Pull Request #${pr.number} ($head -> $base)"
                    )
                }
            }.onFailure { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not create pull request."
                _uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(
                        github = current.github.copy(
                            isCreatingPr = false,
                            createPrError = msg
                        )
                    )
                }
            }
        }
    }

    fun onSyncGitHubNow() {
        refreshGitHubData()
    }

    fun triggerGitHubActionsBuild() {
        if (_uiState.value.github.isTriggeringBuild) return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        errorBanner = "Link this workspace to a GitHub repository first."
                    )
                )
            }
            return
        }
        val expectedProjectId = _uiState.value.activeProject?.id
        val (owner, repo) = slugParts
        val branch = _uiState.value.github.currentBranch

        triggerBuildJob?.cancel()
        triggerBuildJob = viewModelScope.launch {
            _uiState.update {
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
                _uiState.update {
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
                _uiState.update {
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
                ?: (_uiState.value.github.workflowRuns.maxOfOrNull { it.id } ?: 0L)

            gitHubApiClient.triggerWorkflowDispatch(owner, repo, target.id.toString(), branch)
                .onSuccess {
                    if (_uiState.value.activeProject?.id != expectedProjectId) return@onSuccess
                    _uiState.update {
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
                    _uiState.update {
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
        val branch = _uiState.value.github.currentBranch.ifBlank { "main" }
        startLiveWorkflowPolling(
            owner = owner,
            repo = repo,
            branch = branch,
            workflowId = null,
            workflowName = _uiState.value.github.liveWorkflowStatus?.name
                ?: _uiState.value.github.latestBuild.workflowTitle.ifBlank { "GitHub Actions" },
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
        val expectedProjectId = _uiState.value.activeProject?.id
        workflowPollingJob?.cancel()
        workflowPollingJob = viewModelScope.launch {
            val startedMs = System.currentTimeMillis()
            var latchedRunId: Long? = explicitRunId
            var lastNotifiedTransitionKey: String? = null

            if (explicitRunId == null) {
                _uiState.update { state ->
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
                if (_uiState.value.activeProject?.id != expectedProjectId || parseActiveOwnerRepo() != (owner to repo)) break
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

                if (_uiState.value.activeProject?.id != expectedProjectId || parseActiveOwnerRepo() != (owner to repo)) break

                if (runDto == null) {
                    _uiState.update { state ->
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
                val cachedFailureReport = _uiState.value.github.failureReportsByRunId[runDto.id]
                val nextLiveStatus = runDto.toLiveStatus(
                    existingElapsedSec = elapsedSec,
                    cachedReport = cachedFailureReport
                )

                _uiState.update { state ->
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
                        _uiState.update { state ->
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

                        if (_uiState.value.activeProject?.id != expectedProjectId || parseActiveOwnerRepo() != (owner to repo)) break

                        _uiState.update { state ->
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

    private fun prefetchFailedRunReport(
        owner: String,
        repo: String,
        runDto: GitHubWorkflowRunDto
    ) {
        if (_uiState.value.github.failureReportsByRunId.containsKey(runDto.id)) return
        val expectedProjectId = _uiState.value.activeProject?.id
        prefetchFailureJob?.cancel()
        prefetchFailureJob = viewModelScope.launch {
            val report = gitHubApiClient.fetchFailedWorkflowLogs(
                owner = owner,
                repo = repo,
                runId = runDto.id,
                runHint = runDto
            ).getOrNull() ?: return@launch

            if (_uiState.value.activeProject?.id != expectedProjectId || parseActiveOwnerRepo() != (owner to repo)) return@launch

            _uiState.update { state ->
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
            ?: _uiState.value.github.liveWorkflowStatus?.runId?.takeIf { it > 0L }
            ?: _uiState.value.github.latestBuild.runId
            ?: return

        val cached = _uiState.value.github.failureReportsByRunId[targetRunId]
        if (cached != null) {
            _uiState.update { state ->
                state.copy(
                    github = state.github.copy(activeFailureLogSheetReport = cached)
                )
            }
            return
        }

        val expectedProjectId = _uiState.value.activeProject?.id
        val slugParts = parseActiveOwnerRepo() ?: return
        val (owner, repo) = slugParts
        val runHint = _uiState.value.github.workflowRuns.firstOrNull { it.id == targetRunId }

        workflowFailureFetchJob?.cancel()
        workflowFailureFetchJob = viewModelScope.launch {
            _uiState.update { state ->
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
                _uiState.update { state ->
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
                _uiState.update { state ->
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
        _uiState.update { state ->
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
            ?: _uiState.value.github.liveWorkflowStatus?.runId?.takeIf { it > 0L }
            ?: _uiState.value.github.latestBuild.runId
            ?: return

        val cached = _uiState.value.github.failureReportsByRunId[targetRunId]
        if (cached != null) {
            _uiState.update { state ->
                state.copy(
                    github = state.github.copy(activeFailureLogSheetReport = null)
                )
            }
            onReportReady(cached)
            return
        }

        val expectedProjectId = _uiState.value.activeProject?.id
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            _uiState.update {
                it.copy(statusMessage = "Link this workspace to a GitHub repository first.")
            }
            return
        }
        val (owner, repo) = slugParts
        val runHint = _uiState.value.github.workflowRuns.firstOrNull { it.id == targetRunId }

        workflowFailureFetchJob?.cancel()
        workflowFailureFetchJob = viewModelScope.launch {
            _uiState.update { state ->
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
                if (_uiState.value.activeProject?.id != expectedProjectId) return@onSuccess
                _uiState.update { state ->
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
                if (_uiState.value.activeProject?.id == expectedProjectId) {
                    onReportReady(report)
                }
            }.onFailure { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not fetch workflow logs for Core."
                _uiState.update { state ->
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
        if (_uiState.value.github.isDownloadingApk) return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            _uiState.update {
                it.copy(github = it.github.copy(errorBanner = "Link a GitHub repository first to download Actions APKs."))
            }
            return
        }
        val latestBuild = _uiState.value.github.latestBuild
        val fallbackSuccessfulRun = _uiState.value.github.workflowRuns.firstOrNull { run ->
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
            _uiState.update {
                it.copy(github = it.github.copy(errorBanner = "Sync GitHub Actions first to locate a completed build run."))
            }
            return
        }

        val expectedProjectId = _uiState.value.activeProject?.id
        val (owner, repo) = slugParts
        downloadApkJob?.cancel()
        downloadApkJob = viewModelScope.launch {
            _uiState.update {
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
                    _uiState.update { state ->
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
                    if (_uiState.value.activeProject?.id == expectedProjectId) {
                        onApkReady(outcome.apkFile)
                    }
                }

                is AndroidBuildOutcome.StillRunning -> {
                    _uiState.update { state ->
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
                    _uiState.update { state ->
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
                    _uiState.update { state ->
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

    fun onCommitMessageChanged(message: String) {
        _uiState.update { it.copy(github = it.github.copy(commitMessage = message)) }
    }

    fun onCommitAndPush() {
        val state = _uiState.value
        if (state.github.isPushing) return
        val project = state.activeProject ?: return
        val msg = state.github.commitMessage.trim()
        if (msg.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "Enter a commit message first.") }
            return
        }
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        errorBanner = "Link this workspace to a GitHub repository before pushing."
                    )
                )
            }
            return
        }

        val selectedChanges = state.github.modifiedFiles.filter { it.isSelected }
        if (selectedChanges.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "Select at least one changed file to commit.") }
            return
        }

        val (owner, repo) = slugParts
        val branch = state.github.currentBranch

        commitPushJob?.cancel()
        commitPushJob = viewModelScope.launch {
            _uiState.update {
                if (it.activeProject?.id != project.id) return@update it
                it.copy(
                    github = it.github.copy(
                        isPushing = true,
                        errorBanner = null,
                        isConflictBanner = false
                    )
                )
            }

            val deletedPaths = selectedChanges
                .filter { it.statusBadge == WorkingTreeChangeKind.DELETED.badge }
                .map { it.relativePath.replace('\\', '/').trimStart('/') }
                .toSet()

            val payloadMap = withContext(Dispatchers.IO) {
                buildMap<String, ByteArray> {
                    selectedChanges
                        .filter { it.statusBadge != WorkingTreeChangeKind.DELETED.badge }
                        .forEach { item ->
                            val bytes = suspendRunCatching {
                                val file = workspaceFileManager.resolveConfinedFile(
                                    projectPath = project.workspacePath,
                                    relativePath = item.relativePath
                                )
                                if (file.isFile) {
                                    file.readBytes()
                                } else {
                                    workspaceFileManager.readFileText(project.workspacePath, item.relativePath)
                                        .toByteArray(Charsets.UTF_8)
                                }
                            }.getOrNull()
                            if (bytes != null) {
                                put(item.relativePath.replace('\\', '/').trimStart('/'), bytes)
                            }
                        }
                }
            }

            if (payloadMap.isEmpty() && deletedPaths.isEmpty()) {
                _uiState.update {
                    if (it.activeProject?.id != project.id) return@update it
                    it.copy(
                        github = it.github.copy(
                            isPushing = false,
                            errorBanner = "Could not read local workspace files from disk."
                        )
                    )
                }
                return@launch
            }

            val savedSettings = suspendRunCatching { settingsRepository.settingsFlow.first() }.getOrNull()
            val currentAuth = authRepository.authState.value
            val signedIn = currentAuth.mode as? AuthMode.SignedIn
            val resolvedAuthorName = savedSettings?.gitAuthorName?.takeIf { it.isNotBlank() }
                ?: signedIn?.displayName
                ?: currentAuth.gitHubUsername
            val resolvedAuthorEmail = savedSettings?.gitAuthorEmail?.takeIf { it.isNotBlank() }
                ?: signedIn?.email

            gitHubApiClient.commitAndPushFiles(
                owner = owner,
                repo = repo,
                branch = branch,
                message = msg,
                changedFiles = payloadMap,
                deletedFiles = deletedPaths,
                authorName = resolvedAuthorName,
                authorEmail = resolvedAuthorEmail
            ).onSuccess { result ->
                withContext(Dispatchers.IO) {
                    val committedTextFiles = linkedMapOf<String, String>()
                    payloadMap.keys.forEach { relPath ->
                        val load = workspaceFileManager.readEditorFileSafe(project.workspacePath, relPath)
                        if (load is EditorFileLoadResult.Success &&
                            load.text.length <= GitSyncBaselineStore.MAX_BASELINE_TEXT_CHARS
                        ) {
                            committedTextFiles[relPath] = load.text
                        }
                    }
                    GitSyncBaselineStore.applyCommittedDelta(
                        context = appContext,
                        projectId = project.id,
                        committedTextFiles = committedTextFiles,
                        deletedPaths = deletedPaths,
                        headSha = result.commitSha
                    )
                }
                val shortSha = result.commitSha.take(7)
                _uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            isPushing = false,
                            commitMessage = "Update workspace files from Codevean",
                            syncStatusLabel = "Pushed $shortSha to $owner/$repo ($branch)",
                            errorBanner = null,
                            isConflictBanner = false
                        ),
                        statusMessage = "Pushed ${result.filesCommitted} change(s) · commit $shortSha"
                    )
                }
                if (_uiState.value.activeProject?.id == project.id) {
                    loadWorkspaceFilesForTools(project, triggerRemoteRefresh = false)
                }
            }.onFailure { err ->
                val apiErr = err as? GitHubApiException
                val isEmptyRepo = apiErr is GitHubApiException.EmptyRepository
                val bannerText = if (isEmptyRepo) null else (apiErr?.userMessage ?: err.message ?: "Push failed.")
                val isExpired = (apiErr as? GitHubApiException.Unauthorized)?.httpCode == 401
                if (isExpired) {
                    authRepository.reportGitHubAuthExpired()
                }
                _uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            isPushing = false,
                            syncStatusLabel = if (isEmptyRepo) {
                                "Remote repository is empty — ready for initial push"
                            } else {
                                current.github.syncStatusLabel
                            },
                            errorBanner = bannerText,
                            isConflictBanner = apiErr?.isConflict == true && !isEmptyRepo,
                            isAuthExpired = isExpired
                        ),
                        statusMessage = if (isEmptyRepo) {
                            "Remote repository is empty — ready for initial push"
                        } else {
                            current.statusMessage
                        }
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Phase 4: Create & Push New GitHub Repo + Two-Way Pull & Preview
    // -------------------------------------------------------------------------

    fun openCreateRepoSheet() {
        val project = _uiState.value.activeProject
        val suggestedName = project?.name
            ?.lowercase(Locale.US)
            ?.replace(Regex("[^a-z0-9._-]"), "-")
            ?.trim('-')
            ?.ifBlank { "codevean-project" }
            ?: "codevean-project"
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isCreateRepoSheetVisible = true,
                    createRepoNameInput = state.github.createRepoNameInput.ifBlank { suggestedName },
                    createRepoDescriptionInput = state.github.createRepoDescriptionInput.ifBlank {
                        "Built on Android with Codevean"
                    },
                    createRepoError = null
                )
            )
        }
    }

    fun dismissCreateRepoSheet() {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isCreateRepoSheetVisible = false,
                    createRepoError = null
                )
            )
        }
    }

    fun onCreateRepoNameChanged(input: String) {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createRepoNameInput = input,
                    createRepoError = null
                )
            )
        }
    }

    fun onCreateRepoDescriptionChanged(input: String) {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createRepoDescriptionInput = input
                )
            )
        }
    }

    fun onCreateRepoPrivateChanged(isPrivate: Boolean) {
        _uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createRepoIsPrivate = isPrivate
                )
            )
        }
    }

    fun createAndPushGitHubRepo() {
        val state = _uiState.value
        if (state.github.isCreatingRepo) return
        val project = state.activeProject ?: return
        val repoName = state.github.createRepoNameInput.trim()
        if (repoName.isEmpty()) {
            _uiState.update {
                it.copy(github = it.github.copy(createRepoError = "Enter a repository name."))
            }
            return
        }
        if (!secretVault.hasGitHubToken()) {
            _uiState.update {
                it.copy(github = it.github.copy(createRepoError = GitHubApiException.MissingToken.userMessage))
            }
            return
        }

        createRepoJob?.cancel()
        createRepoJob = viewModelScope.launch {
            _uiState.update {
                if (it.activeProject?.id != project.id) return@update it
                it.copy(
                    github = it.github.copy(
                        isCreatingRepo = true,
                        createRepoError = null
                    )
                )
            }

            val createdRepo = gitHubApiClient.createRepository(
                name = repoName,
                description = state.github.createRepoDescriptionInput.trim(),
                isPrivate = state.github.createRepoIsPrivate
            ).getOrElse { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not create GitHub repository."
                _uiState.update {
                    if (it.activeProject?.id != project.id) return@update it
                    it.copy(
                        github = it.github.copy(
                            isCreatingRepo = false,
                            createRepoError = msg
                        )
                    )
                }
                return@launch
            }

            val branch = createdRepo.defaultBranch.ifBlank { "main" }
            val linkResult = suspendRunCatching {
                projectsRepository.linkProjectToGitHub(
                    projectId = project.id,
                    remoteSlug = createdRepo.fullName,
                    branch = branch
                )
            }
            if (linkResult.isFailure) {
                _uiState.update {
                    if (it.activeProject?.id != project.id) return@update it
                    it.copy(
                        github = it.github.copy(
                            isCreatingRepo = false,
                            createRepoError = linkResult.exceptionOrNull()?.message
                                ?: "Created repository on GitHub, but failed to update local project link."
                        )
                    )
                }
                return@launch
            }

            val slugParts = createdRepo.fullName.split('/').filter { it.isNotBlank() }
            val owner = slugParts.getOrNull(0).orEmpty()
            val repo = slugParts.getOrNull(1).orEmpty()

            // Poll briefly for the auto_init default branch HEAD SHA and save it as the workspace's
            // initial local sync baseline so immediate push succeeds without forcing a pull first.
            val initialHeadSha = if (owner.isNotBlank() && repo.isNotBlank()) {
                gitHubApiClient.fetchBranchHeadSha(
                    owner = owner,
                    repo = repo,
                    branch = branch,
                    maxAttempts = 4,
                    retryDelayMs = 350L
                ).getOrNull()
            } else {
                null
            }
            if (!initialHeadSha.isNullOrBlank()) {
                GitSyncBaselineStore.saveHeadSha(
                    context = appContext,
                    projectId = project.id,
                    headSha = initialHeadSha
                )
            }

            val ignoredPushDirs = setOf(
                ".git",
                ".gradle",
                "build",
                "node_modules",
                ".idea",
                "__pycache__",
                ".cxx",
                "dist",
                ".next"
            )
            val payloadMap = withContext(Dispatchers.IO) {
                val allPaths = suspendRunCatching {
                    workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        .filterNot { it.isDirectory }
                        .map { it.relativePath.replace('\\', '/').trimStart('/') }
                        .filter { rel ->
                            rel.isNotEmpty() &&
                                rel.split('/').dropLast(1).none { seg ->
                                    seg.lowercase(Locale.US) in ignoredPushDirs
                                } &&
                                rel != ".git"
                        }
                }.getOrDefault(emptyList())
                buildMap<String, ByteArray> {
                    allPaths.forEach { relPath ->
                        val bytes = suspendRunCatching {
                            val confined = workspaceFileManager.resolveConfinedFile(
                                projectPath = project.workspacePath,
                                relativePath = relPath
                            )
                            if (confined.isFile) confined.readBytes() else null
                        }.getOrNull()
                        if (bytes != null) {
                            put(relPath, bytes)
                        }
                    }
                }
            }

            var pushedCount = 0
            var pushFailedMessage: String? = null
            if (owner.isNotBlank() && repo.isNotBlank() && payloadMap.isNotEmpty()) {
                gitHubApiClient.commitAndPushFiles(
                    owner = owner,
                    repo = repo,
                    branch = branch,
                    message = "Initial commit from Codevean",
                    changedFiles = payloadMap
                ).onSuccess { res ->
                    pushedCount = res.filesCommitted
                    withContext(Dispatchers.IO) {
                        GitSyncBaselineStore.recordWorkspaceBaseline(
                            context = appContext,
                            projectId = project.id,
                            workspaceFileManager = workspaceFileManager,
                            workspacePath = project.workspacePath,
                            headSha = res.commitSha
                        )
                    }
                }.onFailure { err ->
                    pushFailedMessage = (err as? GitHubApiException)?.userMessage
                        ?: err.message
                        ?: "Initial push failed."
                }
            } else if (!initialHeadSha.isNullOrBlank()) {
                withContext(Dispatchers.IO) {
                    GitSyncBaselineStore.recordWorkspaceBaseline(
                        context = appContext,
                        projectId = project.id,
                        workspaceFileManager = workspaceFileManager,
                        workspacePath = project.workspacePath,
                        headSha = initialHeadSha
                    )
                }
            }

            _uiState.update { current ->
                if (current.activeProject?.id != project.id) return@update current
                current.copy(
                    github = current.github.copy(
                        repoSlug = createdRepo.fullName,
                        isLinkedToGitHub = true,
                        currentBranch = branch,
                        isCreatingRepo = false,
                        isCreateRepoSheetVisible = false,
                        createRepoError = null,
                        errorBanner = pushFailedMessage,
                        isConflictBanner = false,
                        modifiedFiles = if (pushedCount > 0) emptyList() else current.github.modifiedFiles,
                        syncStatusLabel = when {
                            pushedCount > 0 -> "Created & pushed ${createdRepo.fullName} ($branch)"
                            pushFailedMessage != null -> "Created ${createdRepo.fullName} · initial push failed"
                            else -> "Created & linked ${createdRepo.fullName} ($branch)"
                        }
                    ),
                    statusMessage = when {
                        pushedCount > 0 -> "Created ${createdRepo.fullName} & pushed $pushedCount file(s)"
                        pushFailedMessage != null -> "Created ${createdRepo.fullName}, but initial push failed: $pushFailedMessage"
                        else -> "Created & linked ${createdRepo.fullName}"
                    }
                )
            }
            if (_uiState.value.activeProject?.id == project.id) {
                loadWorkspaceFilesForTools(
                    project = project.copy(remoteSlug = createdRepo.fullName, branch = branch),
                    triggerRemoteRefresh = true
                )
            }
        }
    }

    fun openPullPreviewSheet() {
        val project = _uiState.value.activeProject ?: return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        errorBanner = "Link this workspace to a GitHub repository before pulling."
                    )
                )
            }
            return
        }
        val (owner, repo) = slugParts
        val branch = _uiState.value.github.currentBranch.ifBlank { "main" }

        pullPreviewJob?.cancel()
        pullPreviewJob = viewModelScope.launch {
            _uiState.update {
                if (it.activeProject?.id != project.id) return@update it
                it.copy(
                    github = it.github.copy(
                        isPullPreviewSheetVisible = true,
                        isLoadingPullPreview = true,
                        pullPreviewItems = emptyList(),
                        pullPreviewHeadSha = null,
                        pullPreviewError = null
                    )
                )
            }

            val previewResult = withContext(Dispatchers.IO) {
                val headShaResult = gitHubApiClient.fetchBranchHeadSha(
                    owner = owner,
                    repo = repo,
                    branch = branch
                )
                val fetchedHeadSha = headShaResult.getOrNull()
                if (headShaResult.isSuccess && fetchedHeadSha == null) {
                    return@withContext Result.failure<Pair<String?, List<RemotePullPreviewItem>>>(
                        GitHubApiException.EmptyRepository()
                    )
                }

                val tempDir = File(appContext.cacheDir, "pull_preview_${UUID.randomUUID()}")
                try {
                    val cloneOutcome = gitHubApiClient.downloadRepoZipball(
                        owner = owner,
                        repo = repo,
                        branch = branch,
                        destDir = tempDir
                    )
                    if (cloneOutcome.isFailure) {
                        return@withContext Result.failure<Pair<String?, List<RemotePullPreviewItem>>>(
                            cloneOutcome.exceptionOrNull() ?: IllegalStateException("Failed to fetch remote branch.")
                        )
                    }

                    val canonicalTemp = tempDir.canonicalFile
                    val prefix = canonicalTemp.path + File.separator
                    val remoteItems = mutableListOf<RemotePullPreviewItem>()
                    val remoteRelativePaths = mutableSetOf<String>()

                    canonicalTemp.walkTopDown()
                        .filter { it.isFile }
                        .forEach { remoteFile ->
                            val relPath = remoteFile.canonicalFile.path
                                .removePrefix(prefix)
                                .replace('\\', '/')
                                .trimStart('/')
                            if (relPath.isBlank() || relPath.startsWith(".git/") || relPath == ".git") return@forEach
                            remoteRelativePaths += relPath

                            if (remoteFile.length() > 1_024 * 1_024L) return@forEach
                            val remoteBytes = suspendRunCatching { remoteFile.readBytes() }.getOrNull() ?: return@forEach
                            if (remoteBytes.take(4096).any { it == 0.toByte() }) return@forEach
                            val remoteText = remoteBytes.toString(Charsets.UTF_8)

                            val localText = suspendRunCatching {
                                workspaceFileManager.readFileText(project.workspacePath, relPath)
                            }.getOrNull()

                            val kind: RemotePullChangeKind
                            val added: Int
                            val removed: Int
                            if (localText == null) {
                                kind = RemotePullChangeKind.ADDED
                                added = remoteText.lines().size
                                removed = 0
                            } else if (localText == remoteText) {
                                kind = RemotePullChangeKind.UNCHANGED
                                added = 0
                                removed = 0
                            } else {
                                kind = RemotePullChangeKind.MODIFIED
                                val diff = UnifiedDiffEngine.generateDiff(localText, remoteText)
                                added = diff.addedCount
                                removed = diff.removedCount
                            }

                            remoteItems += RemotePullPreviewItem(
                                relativePath = relPath,
                                kind = kind,
                                remoteContent = remoteText,
                                localContent = localText,
                                addedLines = added,
                                removedLines = removed
                            )
                        }

                    val baselineMap = GitSyncBaselineStore.loadBaselineMap(appContext, project.id)
                    baselineMap.orEmpty().forEach { (rawBasePath, baseText) ->
                        val basePath = rawBasePath.replace('\\', '/').trimStart('/')
                        if (basePath.isBlank() || basePath.startsWith(".git/") || basePath == ".git") return@forEach
                        if (basePath !in remoteRelativePaths) {
                            val localFile = suspendRunCatching {
                                workspaceFileManager.resolveConfinedFile(project.workspacePath, basePath)
                            }.getOrNull()
                            if (localFile != null && localFile.exists() && localFile.isFile) {
                                val localText = suspendRunCatching {
                                    workspaceFileManager.readFileText(project.workspacePath, basePath)
                                }.getOrNull()
                                val removedLines = (localText ?: baseText).let { text ->
                                    if (text.isEmpty()) 0 else text.lines().size
                                }
                                remoteItems += RemotePullPreviewItem(
                                    relativePath = basePath,
                                    kind = RemotePullChangeKind.DELETED,
                                    remoteContent = "",
                                    localContent = localText,
                                    addedLines = 0,
                                    removedLines = removedLines
                                )
                            }
                        }
                    }

                    Result.success(
                        fetchedHeadSha to remoteItems.sortedWith(
                            compareBy<RemotePullPreviewItem> { it.kind == RemotePullChangeKind.UNCHANGED }
                                .thenBy { it.relativePath.lowercase(Locale.US) }
                        )
                    )
                } finally {
                    suspendRunCatching { tempDir.deleteRecursively() }
                }
            }

            previewResult.onSuccess { (fetchedHeadSha, items) ->
                _uiState.update {
                    if (it.activeProject?.id != project.id) return@update it
                    it.copy(
                        github = it.github.copy(
                            isLoadingPullPreview = false,
                            pullPreviewItems = items,
                            pullPreviewHeadSha = fetchedHeadSha,
                            pullPreviewError = null
                        )
                    )
                }
            }.onFailure { err ->
                if (err is GitHubApiException.EmptyRepository) {
                    _uiState.update {
                        if (it.activeProject?.id != project.id) return@update it
                        it.copy(
                            github = it.github.copy(
                                isPullPreviewSheetVisible = false,
                                isLoadingPullPreview = false,
                                pullPreviewItems = emptyList(),
                                pullPreviewHeadSha = null,
                                pullPreviewError = null,
                                errorBanner = null,
                                isConflictBanner = false,
                                syncStatusLabel = "Remote repository is empty — ready for initial push"
                            ),
                            statusMessage = "Remote repository is empty — ready for initial push"
                        )
                    }
                    return@onFailure
                }
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not compare remote branch."
                _uiState.update {
                    if (it.activeProject?.id != project.id) return@update it
                    it.copy(
                        github = it.github.copy(
                            isLoadingPullPreview = false,
                            pullPreviewHeadSha = null,
                            pullPreviewError = msg
                        )
                    )
                }
            }
        }
    }

    fun dismissPullPreviewSheet() {
        _uiState.update {
            it.copy(
                github = it.github.copy(
                    isPullPreviewSheetVisible = false,
                    isLoadingPullPreview = false,
                    isApplyingPull = false,
                    pullPreviewHeadSha = null,
                    pullPreviewError = null
                )
            )
        }
    }

    fun applyPulledChanges() {
        val state = _uiState.value
        if (state.github.isApplyingPull) return
        val project = state.activeProject ?: return
        val changedItems = state.github.pullPreviewItems.filter {
            it.kind != RemotePullChangeKind.UNCHANGED
        }
        if (changedItems.isEmpty()) {
            dismissPullPreviewSheet()
            return
        }
        val fetchedHeadSha = state.github.pullPreviewHeadSha

        applyPullJob?.cancel()
        applyPullJob = viewModelScope.launch {
            _uiState.update {
                if (it.activeProject?.id != project.id) return@update it
                it.copy(
                    github = it.github.copy(
                        isApplyingPull = true,
                        pullPreviewError = null
                    )
                )
            }

            suspendRunCatching {
                workspaceCheckpointManager.captureBeforeMutation(
                    projectId = project.id,
                    workspacePath = project.workspacePath,
                    label = "Before GitHub pull (${state.github.currentBranch})",
                    targetPaths = changedItems.map { it.relativePath }
                )
            }

            val (succeededItems, failedItems) = withContext(Dispatchers.IO) {
                val succeeded = mutableListOf<RemotePullPreviewItem>()
                val failed = mutableListOf<Pair<RemotePullPreviewItem, String>>()

                changedItems.forEach { item ->
                    val opResult = suspendRunCatching {
                        if (item.kind == RemotePullChangeKind.DELETED) {
                            val deleted = workspaceFileManager.deleteWorkspaceEntry(
                                projectPath = project.workspacePath,
                                relativePath = item.relativePath
                            )
                            val stillExists = suspendRunCatching {
                                workspaceFileManager.resolveConfinedFile(
                                    projectPath = project.workspacePath,
                                    relativePath = item.relativePath
                                ).exists()
                            }.getOrDefault(false)
                            if (!deleted || stillExists) {
                                error("Could not delete '${item.relativePath}'.")
                            }
                        } else {
                            workspaceFileManager.writeFileText(
                                projectPath = project.workspacePath,
                                relativePath = item.relativePath,
                                content = item.remoteContent
                            )
                        }
                    }
                    opResult.fold(
                        onSuccess = { succeeded += item },
                        onFailure = { err ->
                            failed += item to (err.message ?: "I/O error")
                        }
                    )
                }

                val syncedTextFiles = linkedMapOf<String, String>()
                val syncedDeletedPaths = linkedSetOf<String>()
                succeeded.forEach { item ->
                    if (item.kind == RemotePullChangeKind.DELETED) {
                        syncedDeletedPaths += item.relativePath
                    } else if (item.remoteContent.length <= GitSyncBaselineStore.MAX_BASELINE_TEXT_CHARS) {
                        syncedTextFiles[item.relativePath] = item.remoteContent
                    }
                }
                if (succeeded.isNotEmpty() || (failed.isEmpty() && !fetchedHeadSha.isNullOrBlank())) {
                    GitSyncBaselineStore.applyCommittedDelta(
                        context = appContext,
                        projectId = project.id,
                        committedTextFiles = syncedTextFiles,
                        deletedPaths = syncedDeletedPaths,
                        headSha = if (failed.isEmpty()) fetchedHeadSha else null
                    )
                }
                succeeded to failed
            }

            succeededItems.forEach { item ->
                workspaceFileChanges.tryEmit(
                    WorkspaceFileChangeEvent(
                        workspacePath = project.workspacePath,
                        relativePath = item.relativePath
                    )
                )
            }

            if (_uiState.value.activeProject?.id == project.id) {
                loadWorkspaceFilesForTools(project, triggerRemoteRefresh = false)
            }
            if (failedItems.isEmpty()) {
                _uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            isApplyingPull = false,
                            isPullPreviewSheetVisible = false,
                            pullPreviewItems = emptyList(),
                            pullPreviewHeadSha = null,
                            pullPreviewError = null,
                            errorBanner = null,
                            isConflictBanner = false,
                            syncStatusLabel = "Pulled ${succeededItems.size} file(s) from ${current.github.currentBranch}"
                        ),
                        statusMessage = "Pulled ${succeededItems.size} file(s) · pre-pull checkpoint saved"
                    )
                }
            } else {
                val failedSummary = failedItems.take(3).joinToString(", ") { (item, _) -> item.relativePath }
                val moreSuffix = if (failedItems.size > 3) " (+${failedItems.size - 3} more)" else ""
                val errorMsg = "Failed to apply ${failedItems.size} file(s): $failedSummary$moreSuffix. Failed files were not marked as synced."
                _uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            isApplyingPull = false,
                            pullPreviewItems = failedItems.map { it.first },
                            pullPreviewError = errorMsg,
                            errorBanner = errorMsg
                        ),
                        statusMessage = errorMsg
                    )
                }
            }
        }
    }

    fun openCloudShell() {
        if (!secretVault.hasGitHubToken()) {
            _uiState.update {
                it.copy(
                    isRuntimeInfoSheetVisible = false,
                    statusMessage = "Sign in with GitHub (or add a GitHub PAT in Tools -> GitHub & builds) to launch Cloud Shell."
                )
            }
            return
        }

        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            _uiState.update { state ->
                state.copy(
                    isRuntimeInfoSheetVisible = false,
                    github = state.github.copy(
                        isRepoPickerVisible = true,
                        launchCloudShellAfterRepoLink = true
                    ),
                    statusMessage = "Select a GitHub repository to launch Cloud Shell."
                )
            }
            if (_uiState.value.github.userRepos.isEmpty()) {
                refreshGitHubData()
            }
            return
        }
        val (owner, repo) = slugParts
        val branch = _uiState.value.github.currentBranch
        openCloudShellForRepo("$owner/$repo", branch)
    }

    private fun openCloudShellForRepo(slug: String, branch: String) {
        val parts = slug.trim().split('/').filter { it.isNotBlank() }
        if (parts.size != 2) return
        val (owner, repo) = parts[0] to parts[1]
        val normalizedSlug = "$owner/$repo"
        lastCodespaceRequest = normalizedSlug to branch

        val expectedProjectId = _uiState.value.activeProject?.id
        codespaceStartupJob?.cancel()
        codespaceStartupJob = viewModelScope.launch {
            _uiState.update { state ->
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
                    _uiState.update { state ->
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
                    _uiState.update { state ->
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
                    val fallbackUrl = (outcome.session ?: _uiState.value.github.codespaceSession)
                        ?.webUrl
                        ?.takeIf { GitHubApiClient.isTrustedCodespaceUrl(it) }
                    _uiState.update { state ->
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
                    _uiState.update { state ->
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
        _uiState.update { state ->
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
        _uiState.update { state ->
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
        val expectedProjectId = _uiState.value.activeProject?.id
        codespaceStartupJob?.cancel()
        codespaceStartupJob = null
        viewModelScope.launch {
            _uiState.update { state ->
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
                    _uiState.update { state ->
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
                    _uiState.update { state ->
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

    fun refreshRuntimeCapabilities() {
        viewModelScope.launch {
            val (termuxInstalled, termuxPerm) = withContext(Dispatchers.IO) {
                executionRuntimeManager.isTermuxInstalled() to
                    executionRuntimeManager.hasTermuxRunCommandPermission()
            }
            _uiState.update {
                it.copy(
                    isTermuxInstalled = termuxInstalled,
                    hasTermuxPermission = termuxPerm
                )
            }
        }
    }

    private fun parseActiveOwnerRepo(): Pair<String, String>? {
        val raw = _uiState.value.activeProject?.remoteSlug
            ?: _uiState.value.github.repoSlug.takeIf { _uiState.value.github.isLinkedToGitHub }
            ?: return null
        val parts = raw.trim().split('/').filter { it.isNotBlank() }
        return if (parts.size == 2) parts[0] to parts[1] else null
    }

    private fun GitHubWorkflowRunDto.toSummary(): GitHubBuildRunSummary {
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

    private fun GitHubWorkflowRunDto.toLiveStatus(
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

    /**
     * Builds a real [WriteApprovalData] diff payload comparing [GitSyncBaselineStore] vs local disk
     * for Added (`A`), Modified (`M`), and Deleted (`D`) working-tree entries.
     */
    suspend fun buildDiffReviewForFile(item: GitModifiedFileItem): WriteApprovalData? {
        val project = _uiState.value.activeProject ?: return null
        val (beforeText, afterText) = withContext(Dispatchers.IO) {
            val baseline = GitSyncBaselineStore.loadBaselineFileContent(
                context = appContext,
                projectId = project.id,
                relativePath = item.relativePath
            )
            if (item.statusBadge == WorkingTreeChangeKind.DELETED.badge) {
                val baseText = baseline ?: return@withContext null
                baseText to ""
            } else {
                val current = suspendRunCatching {
                    workspaceFileManager.readFileText(project.workspacePath, item.relativePath)
                }.getOrNull() ?: return@withContext null
                (baseline ?: "") to current
            }
        } ?: return null

        val diff = UnifiedDiffEngine.generateDiff(beforeText, afterText)
        val summaryPrefix = when (item.statusBadge) {
            WorkingTreeChangeKind.ADDED.badge -> "Added in workspace"
            WorkingTreeChangeKind.DELETED.badge -> "Deleted from workspace"
            else -> "Working tree diff"
        }
        return WriteApprovalData(
            id = "git_diff_${item.relativePath}",
            filePath = item.relativePath,
            fileName = item.fileName,
            shortSummary = "$summaryPrefix · ${item.relativePath}",
            hunkLabel = diff.hunkCountLabel,
            beforeLines = diff.beforeLines,
            proposedLines = diff.proposedLines,
            unifiedLines = diff.unifiedLines,
            originalContent = beforeText,
            proposedContent = afterText,
            originalHash = diff.originalHash,
            explanation = "Real working tree diff against sync baseline on ${_uiState.value.github.currentBranch}.",
            status = WriteGateStatus.ACCEPTED
        )
    }

    // -------------------------------------------------------------------------
    // App Settings (Screen 19) & Keyboard Accessory Settings (Screen 26)
    // -------------------------------------------------------------------------

    fun setEditorFontSize(sizeSp: Int) {
        viewModelScope.launch { settingsRepository.setEditorFontSize(sizeSp) }
    }

    fun setTabWidth(width: Int) {
        viewModelScope.launch { settingsRepository.setTabWidth(width) }
    }

    fun setWordWrap(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setWordWrap(enabled) }
    }

    fun setAutoSave(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoSave(enabled) }
    }

    fun setThemeFamily(family: ThemeFamily) {
        viewModelScope.launch { settingsRepository.setThemeFamily(family) }
    }

    fun setThemeSurfaceMode(surfaceMode: ThemeSurfaceMode) {
        viewModelScope.launch { settingsRepository.setThemeSurfaceMode(surfaceMode) }
    }

    fun setAccessoryPairedSymbols(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAccessoryPairedSymbols(enabled) }
    }

    fun setAccessoryQuickOperators(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAccessoryQuickOperators(enabled) }
    }

    fun setAccessoryTabKey(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAccessoryTabKey(enabled) }
    }

    fun setAccessoryUndoRedo(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAccessoryUndoRedo(enabled) }
    }

    fun setAccessoryCursorControls(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAccessoryCursorControls(enabled) }
    }

    fun setAccessoryExtraSymbols(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAccessoryExtraSymbols(enabled) }
    }

    private fun refreshCustomRunnerTokenState() {
        viewModelScope.launch {
            val hasToken = withContext(Dispatchers.IO) { secretVault.hasCustomRunnerToken() }
            _uiState.update { it.copy(hasCustomRunnerToken = hasToken) }
        }
    }

    fun onCustomRunnerUrlChanged(url: String) {
        _uiState.update {
            it.copy(
                customRunnerUrlInput = url,
                isCustomRunnerDraftHealthy = false,
                customRunnerHealthMessage = null,
                isCustomRunnerHealthError = false
            )
        }
    }

    fun onCustomRunnerTokenChanged(token: String) {
        _uiState.update {
            it.copy(
                customRunnerTokenInput = token,
                isCustomRunnerDraftHealthy = false
            )
        }
    }

    private fun visibleRunnerUrlForInput(persistedUrl: String): String {
        val trimmed = persistedUrl.trim()
        return if (ExecutionRuntimeManager.isDefaultCloudRunnerUrl(trimmed)) "" else trimmed
    }

    fun resetCustomRunnerDraft() {
        customRunnerHealthJob?.cancel()
        customRunnerHealthJob = null
        _uiState.update {
            it.copy(
                customRunnerUrlInput = visibleRunnerUrlForInput(it.settings.customRunnerUrl),
                customRunnerTokenInput = "",
                isTestingCustomRunner = false,
                isCustomRunnerDraftHealthy = it.isCustomRunnerHealthy,
                isCustomRunnerHealthError = false,
                customRunnerHealthMessage = if (it.isCustomRunnerHealthy) it.customRunnerHealthMessage else null
            )
        }
    }

    fun saveCustomRunnerConfig() {
        val currentState = _uiState.value
        val previousPersistedUrl = currentState.settings.customRunnerUrl.trim()
        val rawUrl = currentState.customRunnerUrlInput.trim()
        val rawToken = currentState.customRunnerTokenInput.trim()

        val normalizedUrl = if (rawUrl.isEmpty()) {
            if (ExecutionRuntimeManager.isDefaultCloudRunnerUrl(previousPersistedUrl) && rawToken.isNotEmpty()) {
                previousPersistedUrl
            } else {
                ""
            }
        } else {
            ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(rawUrl).fold(
                onSuccess = { it.normalizedBaseString },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isCustomRunnerDraftHealthy = false,
                            customRunnerHealthMessage = err.message ?: "Invalid Cloud Runner URL.",
                            isCustomRunnerHealthError = true
                        )
                    }
                    return
                }
            )
        }

        if (authRepository.authState.value.mode !is AuthMode.SignedIn &&
            ExecutionRuntimeManager.isDefaultCloudRunnerUrl(normalizedUrl)
        ) {
            _uiState.update {
                it.copy(
                    isCustomRunnerDraftHealthy = false,
                    customRunnerHealthMessage = ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
                    isCustomRunnerHealthError = true
                )
            }
            return
        }

        viewModelScope.launch {
            settingsRepository.setCustomRunnerUrl(normalizedUrl)
            if (rawToken.isNotEmpty()) {
                secretVault.saveCustomRunnerToken(rawToken)
            }
            val hasToken = withContext(Dispatchers.IO) { secretVault.hasCustomRunnerToken() }
            val message = when {
                normalizedUrl.isEmpty() -> "Cloud runner cleared. Termux fallback active."
                rawToken.isNotEmpty() -> "Cloud runner URL and encrypted token saved."
                else -> "Cloud runner URL saved."
            }
            _uiState.update {
                val persistedHealthy = when {
                    normalizedUrl.isEmpty() -> false
                    it.isCustomRunnerDraftHealthy -> true
                    normalizedUrl != previousPersistedUrl || rawToken.isNotEmpty() -> false
                    else -> it.isCustomRunnerHealthy
                }
                it.copy(
                    customRunnerUrlInput = visibleRunnerUrlForInput(normalizedUrl),
                    customRunnerTokenInput = "",
                    hasCustomRunnerToken = hasToken,
                    isCustomRunnerHealthy = persistedHealthy,
                    isCustomRunnerDraftHealthy = persistedHealthy,
                    customRunnerHealthMessage = message,
                    isCustomRunnerHealthError = false,
                    backgroundJobsUnsupported = false,
                    statusMessage = message
                )
            }
        }
    }

    fun clearCustomRunnerConfig() {
        customRunnerHealthJob?.cancel()
        viewModelScope.launch {
            settingsRepository.setCustomRunnerUrl("")
            secretVault.clearCustomRunnerToken()
            _uiState.update {
                it.copy(
                    customRunnerUrlInput = "",
                    customRunnerTokenInput = "",
                    hasCustomRunnerToken = false,
                    isTestingCustomRunner = false,
                    isCustomRunnerHealthy = false,
                    isCustomRunnerDraftHealthy = false,
                    customRunnerHealthMessage = null,
                    isCustomRunnerHealthError = false,
                    backgroundJobsUnsupported = false,
                    statusMessage = "Custom runner cleared."
                )
            }
        }
    }

    fun clearCustomRunnerToken() {
        viewModelScope.launch {
            secretVault.clearCustomRunnerToken()
            _uiState.update {
                it.copy(
                    customRunnerTokenInput = "",
                    hasCustomRunnerToken = false,
                    isCustomRunnerHealthy = false,
                    isCustomRunnerDraftHealthy = false,
                    statusMessage = "Cloud runner token cleared."
                )
            }
        }
    }

    fun testCustomRunnerHealth() {
        val currentState = _uiState.value
        val persistedUrl = currentState.settings.customRunnerUrl.trim()
        val rawUrl = currentState.customRunnerUrlInput.trim()
            .ifEmpty { persistedUrl }
        if (rawUrl.isEmpty()) {
            _uiState.update {
                it.copy(
                    isCustomRunnerDraftHealthy = false,
                    customRunnerHealthMessage = "Enter a Cloud Runner URL first.",
                    isCustomRunnerHealthError = true
                )
            }
            return
        }
        if (authRepository.authState.value.mode !is AuthMode.SignedIn &&
            ExecutionRuntimeManager.isCodeveanCloudRunnerTarget(rawUrl)
        ) {
            _uiState.update {
                it.copy(
                    isTestingCustomRunner = false,
                    isCustomRunnerDraftHealthy = false,
                    customRunnerHealthMessage = ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
                    isCustomRunnerHealthError = true
                )
            }
            return
        }

        val tokenOverride = currentState.customRunnerTokenInput.trim().takeIf { it.isNotEmpty() }
        val normalizedTestUrl = ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(rawUrl)
            .getOrNull()?.normalizedBaseString ?: rawUrl
        val isTestingPersistedConfig = persistedUrl.isNotEmpty() &&
            normalizedTestUrl == persistedUrl &&
            tokenOverride == null

        customRunnerHealthJob?.cancel()
        customRunnerHealthJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTestingCustomRunner = true,
                    customRunnerHealthMessage = ExecutionRuntimeManager.STATUS_WAKING_CLOUD_RUNNER,
                    isCustomRunnerHealthError = false
                )
            }
            val result = executionRuntimeManager.testCustomRunnerHealth(
                rawUrl = rawUrl,
                bearerTokenOverride = tokenOverride
            )
            result.fold(
                onSuccess = { okMessage ->
                    _uiState.update {
                        it.copy(
                            isTestingCustomRunner = false,
                            isCustomRunnerDraftHealthy = true,
                            isCustomRunnerHealthy = if (isTestingPersistedConfig) true else it.isCustomRunnerHealthy,
                            customRunnerHealthMessage = okMessage,
                            isCustomRunnerHealthError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isTestingCustomRunner = false,
                            isCustomRunnerDraftHealthy = false,
                            isCustomRunnerHealthy = if (isTestingPersistedConfig) false else it.isCustomRunnerHealthy,
                            customRunnerHealthMessage = err.message ?: "Cloud runner health check failed.",
                            isCustomRunnerHealthError = true
                        )
                    }
                }
            )
        }
    }

    fun pingAzureServices() {
        val copilotHealthUrl = AdminDiagnosticsHelper.resolveCopilotBridgeHealthUrl()
        val configuredRunnerUrl = _uiState.value.settings.customRunnerUrl
        val runnerHealthUrl = AdminDiagnosticsHelper.resolveCloudRunnerHealthUrl(
            configuredRunnerUrl = configuredRunnerUrl
        )
        val signedInGitHubUsername = authRepository.authState.value.gitHubUsername
        val isFounder = com.sidvean.codevean.feature.profile.ProfileIdentityPolicy
            .isFounderAccount(signedInGitHubUsername)
        adminAzurePingJob?.cancel()
        adminAzurePingJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    adminAzurePing = AdminAzurePingState(
                        isPinging = true,
                        copilotStatus = AdminEndpointPingStatus.Pinging,
                        runnerStatus = AdminEndpointPingStatus.Pinging,
                        runnerTelemetry = if (isFounder) {
                            AdminRunnerTelemetryState.Loading
                        } else {
                            AdminRunnerTelemetryState.Idle
                        }
                    )
                )
            }
            val copilotDeferred = async {
                executionRuntimeManager.pingServiceHealth(copilotHealthUrl)
            }
            val runnerDeferred = async {
                executionRuntimeManager.pingServiceHealth(runnerHealthUrl)
            }
            val telemetryDeferred = if (isFounder) {
                async {
                    val token = withContext(Dispatchers.IO) { secretVault.getGitHubToken() }
                    executionRuntimeManager.fetchRunnerAdminStatus(
                        runnerBaseUrl = configuredRunnerUrl,
                        githubToken = token,
                        isFounderAccount = true
                    )
                }
            } else {
                null
            }
            val copilotStatus = copilotDeferred.await()
            val runnerStatus = runnerDeferred.await()
            val runnerTelemetry = telemetryDeferred?.await() ?: AdminRunnerTelemetryState.Idle
            _uiState.update {
                it.copy(
                    adminAzurePing = AdminAzurePingState(
                        isPinging = false,
                        copilotStatus = copilotStatus,
                        runnerStatus = runnerStatus,
                        runnerTelemetry = runnerTelemetry
                    )
                )
            }
        }
    }

    fun setReceiveNightlyCiBuilds(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setReceiveNightlyCiBuilds(enabled)
        }
    }

    fun onFounderOtaVersionTagChanged(tag: String) {
        _uiState.update { state ->
            state.copy(
                founderOta = state.founderOta.copy(
                    versionTag = tag.take(32),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun onFounderOtaWhatsNewChanged(text: String) {
        _uiState.update { state ->
            state.copy(
                founderOta = state.founderOta.copy(
                    whatsNewText = text.take(1_500),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun onFounderOtaWhatsFixedChanged(text: String) {
        _uiState.update { state ->
            state.copy(
                founderOta = state.founderOta.copy(
                    whatsFixedText = text.take(1_500),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun requestConfirmPublishFounderOta() {
        val signedIn = authRepository.authState.value.gitHubUsername
        if (!com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)) {
            return
        }
        val state = _uiState.value.founderOta
        if (state.isPublishing || state.isDraftingWithCopilot) return
        _uiState.update {
            it.copy(
                founderOta = it.founderOta.copy(
                    isPublishConfirmVisible = true,
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun dismissConfirmPublishFounderOta() {
        _uiState.update {
            it.copy(founderOta = it.founderOta.copy(isPublishConfirmVisible = false))
        }
    }

    fun draftFounderOtaWithCopilot() {
        val signedIn = authRepository.authState.value.gitHubUsername
        if (!com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)) {
            return
        }
        val slug = BuildConfig.UPDATE_REPO.trim().trim('/')
        val owner = slug.substringBefore('/', "").trim()
        val repo = slug.substringAfter('/', "").trim()
        if (owner.isEmpty() || repo.isEmpty()) {
            _uiState.update {
                it.copy(
                    founderOta = it.founderOta.copy(
                        statusMessage = "Update repository is not configured.",
                        isError = true
                    )
                )
            }
            return
        }
        val normalizedTag = FounderOtaPublisherState.normalizeVersionTag(
            rawTag = _uiState.value.founderOta.versionTag,
            fallbackVersionName = BuildConfig.VERSION_NAME
        )

        draftFounderOtaJob?.cancel()
        draftFounderOtaJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    founderOta = it.founderOta.copy(
                        versionTag = normalizedTag,
                        isDraftingWithCopilot = true,
                        statusMessage = null,
                        isError = false
                    )
                )
            }

            val commitsResult = gitHubApiClient.listRecentCommits(
                owner = owner,
                repo = repo,
                perPage = 10
            )
            val commits = commitsResult.getOrElse { err ->
                _uiState.update {
                    it.copy(
                        founderOta = it.founderOta.copy(
                            isDraftingWithCopilot = false,
                            statusMessage = err.message ?: "Unable to fetch recent commits.",
                            isError = true
                        )
                    )
                }
                return@launch
            }

            val filteredMessages = GitHubApiClient.filterUserFacingCommitMessages(
                commits.map { it.message }
            )
            if (filteredMessages.isEmpty()) {
                _uiState.update {
                    it.copy(
                        founderOta = it.founderOta.copy(
                            isDraftingWithCopilot = false,
                            whatsFixedText = it.founderOta.whatsFixedText.ifBlank {
                                "General performance and stability improvements."
                            },
                            statusMessage = "No feature commits found — added default stability summary.",
                            isError = false
                        )
                    )
                }
                return@launch
            }

            val copilotResult = multiProviderAiClient.draftReleaseNotesWithCopilot(
                commitMessages = filteredMessages,
                versionTag = normalizedTag,
                bridgeBaseUrl = BuildConfig.DEFAULT_COPILOT_BRIDGE_URL
            )
            copilotResult.fold(
                onSuccess = { drafted ->
                    _uiState.update {
                        it.copy(
                            founderOta = it.founderOta.copy(
                                isDraftingWithCopilot = false,
                                whatsNewText = drafted.whatsNew.joinToString("\n"),
                                whatsFixedText = drafted.whatsFixed.joinToString("\n"),
                                statusMessage = "Copilot drafted release notes — review & edit before publishing.",
                                isError = false
                            )
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            founderOta = it.founderOta.copy(
                                isDraftingWithCopilot = false,
                                statusMessage = err.message ?: "Unable to draft release notes with Copilot.",
                                isError = true
                            )
                        )
                    }
                }
            )
        }
    }

    fun publishFounderOtaUpdate() {
        val signedIn = authRepository.authState.value.gitHubUsername
        if (!com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)) {
            return
        }
        val slug = BuildConfig.UPDATE_REPO.trim().trim('/')
        val owner = slug.substringBefore('/', "").trim()
        val repo = slug.substringAfter('/', "").trim()
        if (owner.isEmpty() || repo.isEmpty()) {
            _uiState.update {
                it.copy(
                    founderOta = it.founderOta.copy(
                        isPublishConfirmVisible = false,
                        statusMessage = "Update repository is not configured.",
                        isError = true
                    )
                )
            }
            return
        }

        val currentOta = _uiState.value.founderOta
        val normalizedTag = FounderOtaPublisherState.normalizeVersionTag(
            rawTag = currentOta.versionTag,
            fallbackVersionName = BuildConfig.VERSION_NAME
        )
        val whatsNewItems = currentOta.parsedWhatsNewItems
        val whatsFixedItems = currentOta.parsedWhatsFixedItems.ifEmpty {
            if (whatsNewItems.isEmpty()) listOf("General performance and stability improvements.") else emptyList()
        }

        publishFounderOtaJob?.cancel()
        publishFounderOtaJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    founderOta = it.founderOta.copy(
                        versionTag = normalizedTag,
                        isPublishConfirmVisible = false,
                        isPublishing = true,
                        statusMessage = null,
                        isError = false
                    )
                )
            }

            val dispatchInputs = buildMap {
                put("publish_ota", "true")
                put("release_tag", normalizedTag)
                put("whats_new", whatsNewItems.joinToString("\n"))
                put("whats_fixed", whatsFixedItems.joinToString("\n"))
            }

            val result = gitHubApiClient.triggerWorkflowDispatch(
                owner = owner,
                repo = repo,
                workflowId = FOUNDER_OTA_WORKFLOW_FILE,
                ref = "main",
                inputs = dispatchInputs
            )
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            founderOta = it.founderOta.copy(
                                isPublishing = false,
                                statusMessage = "Update $normalizedTag queued — will go live in ~3 min",
                                isError = false
                            )
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            founderOta = it.founderOta.copy(
                                isPublishing = false,
                                statusMessage = err.message ?: "Unable to queue OTA release.",
                                isError = true
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Founder-only loader for `GET /admin/logins?limit=50`.
     * Strictly checks [ProfileIdentityPolicy.isFounderAccount] before dispatching any request.
     */
    fun refreshAdminLiveLogins(limit: Int = 50) {
        val signedIn = authRepository.authState.value.gitHubUsername
        val isFounder = com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)
        if (!isFounder) {
            _uiState.update {
                it.copy(
                    adminLiveLogins = AdminLiveLoginsUiState(
                        isLoading = false,
                        hasLoadedOnce = true,
                        events = emptyList(),
                        errorMessage = "Users list is restricted to the Founder account."
                    )
                )
            }
            return
        }

        val client = socialApiClient
        if (client == null) {
            _uiState.update {
                it.copy(
                    adminLiveLogins = it.adminLiveLogins.copy(
                        isLoading = false,
                        hasLoadedOnce = true,
                        errorMessage = "Social API client is unavailable."
                    )
                )
            }
            return
        }

        adminLiveLoginsJob?.cancel()
        adminLiveLoginsJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    adminLiveLogins = it.adminLiveLogins.copy(
                        isLoading = true,
                        errorMessage = null
                    )
                )
            }
            val result = client.getAdminLoginEvents(limit = limit)
            result.fold(
                onSuccess = { events ->
                    val dedupedSorted = com.sidvean.codevean.core.data.social.deduplicateAdminLoginUsers(events)
                    _uiState.update {
                        it.copy(
                            adminLiveLogins = AdminLiveLoginsUiState(
                                isLoading = false,
                                hasLoadedOnce = true,
                                events = dedupedSorted,
                                errorMessage = null,
                                lastRefreshedEpochMs = System.currentTimeMillis()
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val safeMessage = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to load users."
                    )
                    _uiState.update {
                        it.copy(
                            adminLiveLogins = it.adminLiveLogins.copy(
                                isLoading = false,
                                hasLoadedOnce = true,
                                errorMessage = safeMessage
                            )
                        )
                    }
                }
            )
        }
    }

    fun setHasSeenStarHint(seen: Boolean = true) {
        viewModelScope.launch {
            settingsRepository.setHasSeenStarHint(seen)
        }
    }

    fun resetFeatureSpotlights() {
        viewModelScope.launch {
            settingsRepository.resetFeatureSpotlights()
        }
    }

    /**
     * Founder-only loader for `GET /admin/reports?limit=50`.
     */
    fun refreshAdminReports(limit: Int = 50) {
        val signedIn = authRepository.authState.value.gitHubUsername
        val isFounder = com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)
        if (!isFounder) {
            _uiState.update {
                it.copy(
                    adminReports = AdminReportsUiState(
                        isLoading = false,
                        hasLoadedOnce = true,
                        reports = emptyList(),
                        errorMessage = "Reports inbox is restricted to the Founder account."
                    )
                )
            }
            return
        }
        val client = socialApiClient
        if (client == null) {
            _uiState.update {
                it.copy(
                    adminReports = it.adminReports.copy(
                        isLoading = false,
                        hasLoadedOnce = true,
                        errorMessage = "Social API client is unavailable."
                    )
                )
            }
            return
        }

        adminReportsJob?.cancel()
        adminReportsJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    adminReports = it.adminReports.copy(
                        isLoading = true,
                        errorMessage = null,
                        statusMessage = null
                    )
                )
            }
            client.getAdminReports(limit = limit).fold(
                onSuccess = { reports ->
                    val sorted = reports.sortedWith(
                        compareBy<com.sidvean.codevean.core.data.social.AdminReportItem> { it.isResolved }
                            .thenByDescending { it.createdAtEpochMs }
                    )
                    _uiState.update {
                        it.copy(
                            adminReports = AdminReportsUiState(
                                isLoading = false,
                                hasLoadedOnce = true,
                                reports = sorted,
                                errorMessage = null,
                                lastRefreshedEpochMs = System.currentTimeMillis()
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val safeMessage = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to load moderation reports."
                    )
                    _uiState.update {
                        it.copy(
                            adminReports = it.adminReports.copy(
                                isLoading = false,
                                hasLoadedOnce = true,
                                errorMessage = safeMessage
                            )
                        )
                    }
                }
            )
        }
    }

    fun dismissAdminReport(reportId: String) {
        val signedIn = authRepository.authState.value.gitHubUsername
        if (!com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)) return
        val client = socialApiClient ?: return
        val cleanId = reportId.trim()
        if (cleanId.isEmpty() || cleanId in _uiState.value.adminReports.busyReportIds) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    adminReports = it.adminReports.copy(
                        busyReportIds = it.adminReports.busyReportIds + cleanId,
                        errorMessage = null,
                        statusMessage = null
                    )
                )
            }
            client.resolveAdminReport(cleanId).fold(
                onSuccess = {
                    _uiState.update { state ->
                        val updated = state.adminReports.reports.map { report ->
                            if (report.id == cleanId) report.copy(status = "resolved") else report
                        }
                        state.copy(
                            adminReports = state.adminReports.copy(
                                reports = updated,
                                busyReportIds = state.adminReports.busyReportIds - cleanId,
                                statusMessage = "Report dismissed."
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val safeMessage = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to resolve report."
                    )
                    _uiState.update { state ->
                        state.copy(
                            adminReports = state.adminReports.copy(
                                busyReportIds = state.adminReports.busyReportIds - cleanId,
                                errorMessage = safeMessage
                            )
                        )
                    }
                }
            )
        }
    }

    fun deleteStoryAndResolveAdminReport(reportId: String, storyId: String) {
        val signedIn = authRepository.authState.value.gitHubUsername
        if (!com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)) return
        val client = socialApiClient ?: return
        val cleanReportId = reportId.trim()
        val cleanStoryId = storyId.trim()
        if (cleanReportId.isEmpty() || cleanStoryId.isEmpty()) return
        if (cleanReportId in _uiState.value.adminReports.busyReportIds) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    adminReports = it.adminReports.copy(
                        busyReportIds = it.adminReports.busyReportIds + cleanReportId,
                        errorMessage = null,
                        statusMessage = null
                    )
                )
            }
            val deleteResult = client.adminDeleteStory(cleanStoryId)
            val deleteErr = deleteResult.exceptionOrNull()
            // Proceed to resolve if story deleted OR already gone (404).
            val isDeletedOrGone = deleteResult.isSuccess ||
                (deleteErr as? com.sidvean.codevean.core.data.social.SocialApiException)?.isNotFound404 == true
            if (!isDeletedOrGone) {
                val safeMessage = AdminDiagnosticsHelper.redactSensitiveTokens(
                    deleteErr?.message?.takeIf { it.isNotBlank() } ?: "Unable to delete reported story."
                )
                _uiState.update { state ->
                    state.copy(
                        adminReports = state.adminReports.copy(
                            busyReportIds = state.adminReports.busyReportIds - cleanReportId,
                            errorMessage = safeMessage
                        )
                    )
                }
                return@launch
            }
            client.resolveAdminReport(cleanReportId).fold(
                onSuccess = {
                    _uiState.update { state ->
                        val updated = state.adminReports.reports.map { report ->
                            if (report.id == cleanReportId) report.copy(status = "resolved") else report
                        }
                        state.copy(
                            adminReports = state.adminReports.copy(
                                reports = updated,
                                busyReportIds = state.adminReports.busyReportIds - cleanReportId,
                                statusMessage = "Story deleted and report resolved."
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val safeMessage = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Story deleted, but resolving report failed."
                    )
                    _uiState.update { state ->
                        state.copy(
                            adminReports = state.adminReports.copy(
                                busyReportIds = state.adminReports.busyReportIds - cleanReportId,
                                errorMessage = safeMessage
                            )
                        )
                    }
                }
            )
        }
    }

    fun onAdminAnnouncementTitleChanged(value: String) {
        _uiState.update {
            it.copy(
                adminAnnouncement = it.adminAnnouncement.copy(
                    title = value.take(80),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun onAdminAnnouncementMessageChanged(value: String) {
        _uiState.update {
            it.copy(
                adminAnnouncement = it.adminAnnouncement.copy(
                    message = value.take(280),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun onAdminAnnouncementCtaLabelChanged(value: String) {
        _uiState.update {
            it.copy(
                adminAnnouncement = it.adminAnnouncement.copy(
                    ctaLabel = value.take(36),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun onAdminAnnouncementCtaUrlChanged(value: String) {
        _uiState.update {
            it.copy(
                adminAnnouncement = it.adminAnnouncement.copy(
                    ctaUrl = value.take(256),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    /**
     * Founder-only broadcast of a new Main Page announcement (`POST /admin/announcements`).
     * Strictly checks [ProfileIdentityPolicy.isFounderAccount] and validates optional `https://` CTA URL.
     */
    fun publishFounderAnnouncement(onPublished: () -> Unit = {}) {
        val signedIn = authRepository.authState.value.gitHubUsername
        val isFounder = com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)
        if (!isFounder) {
            _uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        isPublishing = false,
                        statusMessage = "Announcements are restricted to the Founder account.",
                        isError = true
                    )
                )
            }
            return
        }

        val draft = _uiState.value.adminAnnouncement
        if (draft.isBusy) return
        val cleanTitle = draft.title.trim()
        val cleanMessage = draft.message.trim()
        val cleanCtaLabel = draft.ctaLabel.trim()
        val rawCtaUrl = draft.ctaUrl.trim()

        if (cleanTitle.isEmpty()) {
            _uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        statusMessage = "Enter a headline before broadcasting.",
                        isError = true
                    )
                )
            }
            return
        }
        if (cleanMessage.isEmpty()) {
            _uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        statusMessage = "Enter a message before broadcasting.",
                        isError = true
                    )
                )
            }
            return
        }
        val safeCtaUrl = if (rawCtaUrl.isEmpty()) {
            ""
        } else {
            com.sidvean.codevean.core.data.social.SocialAnnouncement.sanitizeSafeHttpsUrl(rawCtaUrl)
                ?: run {
                    _uiState.update {
                        it.copy(
                            adminAnnouncement = it.adminAnnouncement.copy(
                                statusMessage = "Action link must start with https://",
                                isError = true
                            )
                        )
                    }
                    return
                }
        }
        if (cleanCtaLabel.isNotEmpty() && safeCtaUrl.isEmpty()) {
            _uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        statusMessage = "Add an https:// link for the action button or clear the label.",
                        isError = true
                    )
                )
            }
            return
        }
        val effectiveCtaLabel = if (safeCtaUrl.isNotEmpty() && cleanCtaLabel.isEmpty()) {
            "Open"
        } else {
            cleanCtaLabel
        }

        val client = socialApiClient
        if (client == null) {
            _uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        statusMessage = "Social API client is unavailable.",
                        isError = true
                    )
                )
            }
            return
        }

        adminAnnouncementJob?.cancel()
        adminAnnouncementJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        isPublishing = true,
                        statusMessage = null,
                        isError = false
                    )
                )
            }
            val result = client.publishAnnouncement(
                title = cleanTitle,
                message = cleanMessage,
                ctaLabel = effectiveCtaLabel,
                ctaUrl = safeCtaUrl
            )
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            adminAnnouncement = AdminAnnouncementUiState(
                                statusMessage = "Announcement live on Main Page.",
                                isError = false
                            )
                        )
                    }
                    onPublished()
                },
                onFailure = { err ->
                    val safeMsg = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to broadcast announcement."
                    )
                    _uiState.update {
                        it.copy(
                            adminAnnouncement = it.adminAnnouncement.copy(
                                isPublishing = false,
                                statusMessage = safeMsg,
                                isError = true
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Founder-only clear of the currently active announcement (`DELETE /admin/announcements/latest`).
     */
    fun clearFounderAnnouncement(onCleared: () -> Unit = {}) {
        val signedIn = authRepository.authState.value.gitHubUsername
        val isFounder = com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)
        if (!isFounder) {
            _uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        isClearing = false,
                        statusMessage = "Announcements are restricted to the Founder account.",
                        isError = true
                    )
                )
            }
            return
        }
        if (_uiState.value.adminAnnouncement.isBusy) return

        val client = socialApiClient
        if (client == null) {
            _uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        statusMessage = "Social API client is unavailable.",
                        isError = true
                    )
                )
            }
            return
        }

        adminAnnouncementJob?.cancel()
        adminAnnouncementJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        isClearing = true,
                        statusMessage = null,
                        isError = false
                    )
                )
            }
            val result = client.clearAnnouncement()
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            adminAnnouncement = it.adminAnnouncement.copy(
                                isClearing = false,
                                statusMessage = "Active announcement cleared.",
                                isError = false
                            )
                        )
                    }
                    onCleared()
                },
                onFailure = { err ->
                    val safeMsg = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to clear active announcement."
                    )
                    _uiState.update {
                        it.copy(
                            adminAnnouncement = it.adminAnnouncement.copy(
                                isClearing = false,
                                statusMessage = safeMsg,
                                isError = true
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Founder-only loader for `GET /admin/system-health` + Bridge/Social/Runner `/health` probes.
     * Strictly gated to connected `@sidvean` so normal or signed-out users never trigger checks.
     */
    fun refreshFounderServerHealth() {
        val auth = authRepository.authState.value
        val isFounder = auth.isGitHubConnected &&
            com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        if (!isFounder) {
            founderServerHealthJob?.cancel()
            _uiState.update { it.copy(founderServerHealth = FounderServerHealthUiState()) }
            return
        }
        val client = socialApiClient
        if (client == null) {
            _uiState.update {
                it.copy(
                    founderServerHealth = it.founderServerHealth.copy(
                        isLoading = false,
                        hasLoadedOnce = true,
                        errorMessage = "Social API client is unavailable."
                    )
                )
            }
            return
        }

        founderServerHealthJob?.cancel()
        founderServerHealthJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    founderServerHealth = it.founderServerHealth.copy(
                        isLoading = true,
                        errorMessage = null
                    )
                )
            }
            runCatching { client.fetchFounderServerHealthReport() }.fold(
                onSuccess = { report ->
                    _uiState.update {
                        it.copy(
                            founderServerHealth = FounderServerHealthUiState(
                                isLoading = false,
                                hasLoadedOnce = true,
                                report = report,
                                errorMessage = report.systemHealthError
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val safeMsg = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to probe server health."
                    )
                    _uiState.update {
                        it.copy(
                            founderServerHealth = it.founderServerHealth.copy(
                                isLoading = false,
                                hasLoadedOnce = true,
                                errorMessage = safeMsg
                            )
                        )
                    }
                }
            )
        }
    }

    fun setPreferOfflineRunner(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setPreferOfflineRunner(enabled)
        }
    }

    fun setDeveloperModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDeveloperModeEnabled(enabled)
        }
    }

    fun setFounderServerAlertsEnabled(enabled: Boolean) {
        val auth = authRepository.authState.value
        val isFounder = auth.isGitHubConnected &&
            com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        if (!isFounder) {
            com.sidvean.codevean.core.data.runtime.ServerHealthScheduler.cancel(appContext)
            return
        }
        viewModelScope.launch {
            settingsRepository.setFounderServerAlertsEnabled(enabled)
            com.sidvean.codevean.core.data.runtime.ServerHealthScheduler.sync(
                context = appContext,
                isFounderAccount = true,
                alertsEnabled = enabled
            )
        }
    }

    fun refreshNotificationPermissionState() {
        viewModelScope.launch {
            val granted = withContext(Dispatchers.IO) {
                CodeveanMessagingService.hasPostNotificationsPermission(appContext)
            }
            _uiState.update { it.copy(hasNotificationPermission = granted) }
        }
    }

    fun refreshBackgroundJobs() {
        val configuredUrl = _uiState.value.settings.customRunnerUrl.trim()
        if (configuredUrl.isEmpty()) {
            _uiState.update {
                it.copy(
                    backgroundJobs = emptyList(),
                    isLoadingBackgroundJobs = false,
                    backgroundJobsError = null,
                    backgroundJobsUnsupported = false
                )
            }
            return
        }

        backgroundJobsRefreshJob?.cancel()
        backgroundJobsRefreshJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingBackgroundJobs = true,
                    backgroundJobsError = null
                )
            }
            val result = backgroundJobClient.listJobs()
            result.fold(
                onSuccess = { jobs ->
                    _uiState.update {
                        it.copy(
                            backgroundJobs = jobs,
                            isLoadingBackgroundJobs = false,
                            backgroundJobsError = null,
                            backgroundJobsUnsupported = false
                        )
                    }
                },
                onFailure = { err ->
                    val isNotFound = (err as? BackgroundJobHttpException)?.statusCode == 404
                    _uiState.update {
                        if (isNotFound) {
                            it.copy(
                                backgroundJobs = emptyList(),
                                isLoadingBackgroundJobs = false,
                                backgroundJobsError = null,
                                backgroundJobsUnsupported = true
                            )
                        } else {
                            it.copy(
                                isLoadingBackgroundJobs = false,
                                backgroundJobsError = err.message ?: "Unable to fetch background jobs.",
                                backgroundJobsUnsupported = false
                            )
                        }
                    }
                }
            )
        }
    }

    fun focusBackgroundJob(jobId: String) {
        val cleanId = jobId.trim()
        if (cleanId.isEmpty()) {
            refreshBackgroundJobs()
            return
        }
        _uiState.update { it.copy(focusedBackgroundJobId = cleanId) }
        val configuredUrl = _uiState.value.settings.customRunnerUrl.trim()
        if (configuredUrl.isEmpty()) {
            refreshBackgroundJobs()
            return
        }
        backgroundJobsRefreshJob?.cancel()
        backgroundJobsRefreshJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingBackgroundJobs = true,
                    backgroundJobsError = null
                )
            }
            val singleJob = backgroundJobClient.getJob(cleanId).getOrNull()
            val listResult = backgroundJobClient.listJobs()
            listResult.fold(
                onSuccess = { jobs ->
                    val merged = buildList {
                        val target = jobs.firstOrNull { it.jobId == cleanId } ?: singleJob
                        if (target != null) add(target)
                        jobs.forEach { job ->
                            if (job.jobId != cleanId) add(job)
                        }
                    }
                    _uiState.update {
                        it.copy(
                            backgroundJobs = merged,
                            isLoadingBackgroundJobs = false,
                            backgroundJobsError = null,
                            backgroundJobsUnsupported = false
                        )
                    }
                },
                onFailure = { err ->
                    val isNotFound = (err as? BackgroundJobHttpException)?.statusCode == 404
                    _uiState.update { state ->
                        if (isNotFound && singleJob == null) {
                            state.copy(
                                backgroundJobs = emptyList(),
                                isLoadingBackgroundJobs = false,
                                backgroundJobsError = null,
                                backgroundJobsUnsupported = true
                            )
                        } else {
                            val fallbackJobs = if (singleJob != null) {
                                listOf(singleJob) + state.backgroundJobs.filterNot { it.jobId == singleJob.jobId }
                            } else {
                                state.backgroundJobs
                            }
                            state.copy(
                                backgroundJobs = fallbackJobs,
                                isLoadingBackgroundJobs = false,
                                backgroundJobsError = if (singleJob != null) null else (err.message ?: "Unable to fetch background job $cleanId."),
                                backgroundJobsUnsupported = false
                            )
                        }
                    }
                }
            )
        }
    }

    fun respondToBackgroundJobApproval(jobId: String, approved: Boolean) {
        val cleanId = jobId.trim()
        if (cleanId.isEmpty() || _uiState.value.activeApprovalJobId == cleanId) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    activeApprovalJobId = cleanId,
                    backgroundJobsError = null
                )
            }
            val result = backgroundJobClient.respondToJobApproval(
                jobId = cleanId,
                approved = approved
            )
            result.fold(
                onSuccess = { updated ->
                    _uiState.update { state ->
                        val replaced = state.backgroundJobs.any { it.jobId == updated.jobId }
                        val nextJobs = if (replaced) {
                            state.backgroundJobs.map { if (it.jobId == updated.jobId) updated else it }
                        } else {
                            listOf(updated) + state.backgroundJobs
                        }
                        state.copy(
                            backgroundJobs = nextJobs,
                            activeApprovalJobId = null,
                            statusMessage = if (approved) {
                                "Approved background job."
                            } else {
                                "Rejected background job."
                            }
                        )
                    }
                },
                onFailure = { err ->
                    val msg = err.message ?: "Unable to submit background job approval."
                    _uiState.update {
                        it.copy(
                            activeApprovalJobId = null,
                            backgroundJobsError = msg,
                            statusMessage = msg
                        )
                    }
                }
            )
        }
    }

    fun refreshOfflineCacheSize() {
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                computeDirectoryBytes(appContext.cacheDir)
            }
            _uiState.update { it.copy(cacheSizeLabel = formatBytes(bytes)) }
        }
    }

    /**
     * Safely clears only [Context.getCacheDir] temporary files — never touches user workspaces in filesDir.
     */
    fun clearOfflineEngineCache() {
        viewModelScope.launch {
            _uiState.update { it.copy(isClearingCache = true) }
            val freedBytes = withContext(Dispatchers.IO) {
                val before = computeDirectoryBytes(appContext.cacheDir)
                appContext.cacheDir.listFiles()?.forEach { child ->
                    suspendRunCatching { child.deleteRecursively() }
                }
                val after = computeDirectoryBytes(appContext.cacheDir)
                (before - after).coerceAtLeast(0L)
            }
            val remaining = withContext(Dispatchers.IO) {
                computeDirectoryBytes(appContext.cacheDir)
            }
            appUpdateManager?.clearCachedUpdateState()
            _uiState.update {
                it.copy(
                    isClearingCache = false,
                    cacheSizeLabel = formatBytes(remaining),
                    github = it.github.copy(
                        downloadedApkPath = null,
                        downloadedApkMeta = null
                    ),
                    statusMessage = "Cleared ${formatBytes(freedBytes)} from cache. Project files preserved."
                )
            }
        }
    }

    fun showRuntimeInfoSheet() {
        refreshRuntimeCapabilities()
        _uiState.update { it.copy(isRuntimeInfoSheetVisible = true) }
    }

    fun dismissRuntimeInfoSheet() {
        _uiState.update { it.copy(isRuntimeInfoSheetVisible = false) }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun computeDirectoryBytes(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { file ->
            if (file.isFile) {
                total += file.length()
            }
        }
        return total
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }

    companion object {
        private const val WORKSPACE_FILE_SCAN_DEBOUNCE_MS = 160L
        private const val FOUNDER_OTA_WORKFLOW_FILE = "release-apk.yml"

        internal fun parseFileReferenceFromIssueBody(body: String?): Pair<String?, Int?> {
            if (body.isNullOrBlank()) return null to null
            val match = Regex("""(?im)^File:\s*`?([^\s:`]+)`?(?::(\d+))?`?""").find(body)
                ?: return null to null
            val path = match.groupValues.getOrNull(1)?.trim()?.trim('`')?.takeIf { it.isNotEmpty() }
            val line = match.groupValues.getOrNull(2)?.toIntOrNull()?.takeIf { it > 0 }
            return path to line
        }

        internal fun parseMilestoneFromIssueBody(body: String?): String? {
            if (body.isNullOrBlank()) return null
            val match = Regex("""(?im)^Milestone:\s*(.+)$""").find(body)
                ?: return null
            return match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    class Factory(
        private val appContext: Context,
        private val projectsRepository: ProjectsRepository,
        private val settingsRepository: SettingsRepository,
        private val secretVault: SecretVault,
        private val multiProviderAiClient: MultiProviderAiClient,
        private val gitHubApiClient: GitHubApiClient,
        private val authRepository: AuthRepository,
        private val executionRuntimeManager: ExecutionRuntimeManager,
        private val backgroundJobClient: BackgroundJobClient,
        private val issueDao: IssueDao,
        private val workspaceFileManager: WorkspaceFileManager,
        private val workspaceCheckpointManager: WorkspaceCheckpointManager,
        private val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent>,
        private val appUpdateManager: AppUpdateManager? = null,
        private val userMemoryStore: UserMemoryStore? = null,
        private val socialApiClient: com.sidvean.codevean.core.data.social.SocialApiClient? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ToolsViewModel(
                appContext = appContext,
                projectsRepository = projectsRepository,
                settingsRepository = settingsRepository,
                secretVault = secretVault,
                multiProviderAiClient = multiProviderAiClient,
                gitHubApiClient = gitHubApiClient,
                authRepository = authRepository,
                executionRuntimeManager = executionRuntimeManager,
                backgroundJobClient = backgroundJobClient,
                issueDao = issueDao,
                workspaceFileManager = workspaceFileManager,
                workspaceCheckpointManager = workspaceCheckpointManager,
                workspaceFileChanges = workspaceFileChanges,
                appUpdateManager = appUpdateManager,
                userMemoryStore = userMemoryStore,
                socialApiClient = socialApiClient
            ) as T
        }
    }
}
