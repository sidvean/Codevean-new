package com.sidvean.codevean.feature.tools

import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.auth.AuthMode
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.core.data.local.IssueDao
import com.sidvean.codevean.core.data.memory.UserMemoryStore
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.remote.WorkflowFailureLogReport
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.runtime.BackgroundJobClient
import com.sidvean.codevean.core.data.runtime.BackgroundJobHttpException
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
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.projects.WorkspaceProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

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
    private var customRunnerHealthJob: Job? = null
    private var backgroundJobsRefreshJob: Job? = null

    private val issuesCoordinator: ToolsIssuesCoordinator = ToolsIssuesCoordinator(
        scope = viewModelScope,
        uiState = _uiState,
        issueDao = issueDao,
        gitHubApiClient = gitHubApiClient,
        secretVault = secretVault,
        parseActiveOwnerRepo = ::parseActiveOwnerRepo
    )

    private val founderAdminCoordinator: FounderAdminCoordinator = FounderAdminCoordinator(
        appContext = appContext,
        scope = viewModelScope,
        uiState = _uiState,
        authRepository = authRepository,
        settingsRepository = settingsRepository,
        gitHubApiClient = gitHubApiClient,
        multiProviderAiClient = multiProviderAiClient,
        executionRuntimeManager = executionRuntimeManager,
        socialApiClient = socialApiClient
    )

    private val gitHubBuildsCoordinator: GitHubBuildsCoordinator = GitHubBuildsCoordinator(
        appContext = appContext,
        scope = viewModelScope,
        uiState = _uiState,
        gitHubApiClient = gitHubApiClient,
        secretVault = secretVault,
        executionRuntimeManager = executionRuntimeManager,
        parseActiveOwnerRepo = ::parseActiveOwnerRepo,
        onRefreshGitHubData = { gitHubSyncCoordinator.refreshGitHubData() }
    )

    private val gitHubSyncCoordinator: GitHubSyncCoordinator = GitHubSyncCoordinator(
        appContext = appContext,
        scope = viewModelScope,
        uiState = _uiState,
        projectsRepository = projectsRepository,
        settingsRepository = settingsRepository,
        secretVault = secretVault,
        gitHubApiClient = gitHubApiClient,
        authRepository = authRepository,
        workspaceFileManager = workspaceFileManager,
        workspaceCheckpointManager = workspaceCheckpointManager,
        workspaceFileChanges = workspaceFileChanges,
        userMemoryStore = userMemoryStore,
        parseActiveOwnerRepo = ::parseActiveOwnerRepo,
        onLoadWorkspaceFiles = { project, triggerRemoteRefresh ->
            loadWorkspaceFilesForTools(project, triggerRemoteRefresh)
        },
        onRefreshGitHubIssues = { issuesCoordinator.refreshGitHubIssues() },
        onWatchWorkflowRun = { runId -> gitHubBuildsCoordinator.watchWorkflowRun(runId) },
        onPrefetchFailedRunReport = { owner, repo, runDto ->
            gitHubBuildsCoordinator.prefetchFailedRunReport(owner, repo, runDto)
        },
        isWorkflowPollingActive = { gitHubBuildsCoordinator.isWorkflowPollingActive() },
        onOpenCloudShellForRepo = { slug, branch ->
            gitHubBuildsCoordinator.openCloudShellForRepo(slug, branch)
        }
    )

    private fun cancelWorkspaceScopedJobs() {
        workspaceFilesJob?.cancel()
        workspaceFilesJob = null
        workspaceFileScanDebounceJob?.cancel()
        workspaceFileScanDebounceJob = null
        gitHubSyncCoordinator.cancelWorkspaceJobs()
        gitHubBuildsCoordinator.cancelWorkspaceJobs()
        issuesCoordinator.cancelWorkspaceJobs()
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
                    changedKey == SecretVault.KEY_VAULT_RESET -> {
                        refreshGitHubTokenState()
                        refreshCustomRunnerTokenState()
                        val activeProvider = _uiState.value.selectedAiProvider
                        refreshApiKeyState(
                            fetchModelsIfKeyPresent = hasProviderCredential(activeProvider)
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
                    founderAdminCoordinator.cancelFounderServerHealthJob()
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
                        gitHubBuildsCoordinator.clearLastCodespaceRequest()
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
                            issuesCoordinator.observeProjectIssues(project.id)
                            loadWorkspaceFilesForTools(project)
                        }
                    }

                    if (project != null) {
                        gitHubBuildsCoordinator.flushPendingWorkflowRunIfReady()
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

            val (files, modifiedFiles, webTarget) = withContext(Dispatchers.IO) {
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
                val detectedTarget = GitHubSyncCoordinator.detectWebProjectPagesTarget(project.workspacePath)
                Triple(allFiles, computedModified, detectedTarget)
            }

            val remoteSlug = project.remoteSlug?.trim()?.takeIf { it.contains('/') }
            val displaySlug = remoteSlug
                ?: "local / ${project.name.lowercase(Locale.US).replace(" ", "-")}"

            _uiState.update { state ->
                if (state.activeProject?.id != project.id) return@update state
                val keepGitHubIssues = remoteSlug != null && secretVault.hasGitHubToken()
                val nextPagesState = if (webTarget.isWebProject) {
                    state.github.pages.copy(
                        isWebProject = true,
                        detectedPagesPath = webTarget.detectedPagesPath
                    )
                } else {
                    GitHubPagesUiState()
                }
                state.copy(
                    workspaceFiles = files,
                    isShowingGitHubIssues = if (triggerRemoteRefresh && !keepGitHubIssues) false else state.isShowingGitHubIssues,
                    issues = if (triggerRemoteRefresh && !keepGitHubIssues) issuesCoordinator.currentLocalRoomIssues() else state.issues,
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
                        isConflictBanner = if (triggerRemoteRefresh) false else state.github.isConflictBanner,
                        pages = nextPagesState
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

    fun toggleModifiedFileSelected(relativePath: String) =
        gitHubSyncCoordinator.toggleModifiedFileSelected(relativePath)

    fun setAllModifiedFilesSelected(selected: Boolean) =
        gitHubSyncCoordinator.setAllModifiedFilesSelected(selected)

    // -------------------------------------------------------------------------
    // AI Brain & API keys (Screen 15 — Gemini, OpenRouter, Claude, OpenAI, Custom)
    // -------------------------------------------------------------------------

    private fun customBaseUrlValidationMessage(): String = if (BuildConfig.DEBUG) {
        "Enter a valid HTTPS base URL (or http://localhost, 127.0.0.1, or 10.0.2.2)."
    } else {
        "Enter a valid HTTPS base URL (or http://localhost or 127.0.0.1)."
    }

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
    // Issues & milestones (Screen 12 — delegated to ToolsIssuesCoordinator)
    // -------------------------------------------------------------------------

    fun selectIssueFilter(filter: IssueFilter) = issuesCoordinator.selectIssueFilter(filter)

    fun openAddIssueSheet() = issuesCoordinator.openAddIssueSheet()

    fun dismissAddIssueSheet() = issuesCoordinator.dismissAddIssueSheet()

    fun onNewIssueTitleChanged(title: String) = issuesCoordinator.onNewIssueTitleChanged(title)

    fun onNewIssueFilePathChanged(path: String) = issuesCoordinator.onNewIssueFilePathChanged(path)

    fun onNewIssueLineNumberChanged(line: String) = issuesCoordinator.onNewIssueLineNumberChanged(line)

    fun onNewIssueMilestoneChanged(milestone: String) = issuesCoordinator.onNewIssueMilestoneChanged(milestone)

    fun refreshGitHubIssues() = issuesCoordinator.refreshGitHubIssues()

    fun submitNewIssue() = issuesCoordinator.submitNewIssue()

    fun toggleIssueDone(issue: ProjectIssueItem) = issuesCoordinator.toggleIssueDone(issue)

    fun deleteIssue(issueId: String) = issuesCoordinator.deleteIssue(issueId)

    // -------------------------------------------------------------------------
    // GitHub & builds (Screen 11 — delegated to GitHubSyncCoordinator & GitHubBuildsCoordinator)
    // -------------------------------------------------------------------------

    fun refreshGitHubTokenState() = gitHubSyncCoordinator.refreshGitHubTokenState()

    fun openGitHubTokenEditor() = gitHubSyncCoordinator.openGitHubTokenEditor()

    fun closeGitHubTokenEditor() = gitHubSyncCoordinator.closeGitHubTokenEditor()

    fun onGitHubTokenDraftChanged(input: String) = gitHubSyncCoordinator.onGitHubTokenDraftChanged(input)

    fun saveGitHubToken() = gitHubSyncCoordinator.saveGitHubToken()

    fun removeGitHubToken() = gitHubSyncCoordinator.removeGitHubToken()

    fun reconnectGitHub(activity: Activity) = gitHubSyncCoordinator.reconnectGitHub(activity)

    fun openRepoPicker() = gitHubSyncCoordinator.openRepoPicker()

    fun dismissRepoPicker() = gitHubSyncCoordinator.dismissRepoPicker()

    fun linkWorkspaceToRepo(repoDto: GitHubRepoDto) = gitHubSyncCoordinator.linkWorkspaceToRepo(repoDto)

    fun refreshGitHubData() = gitHubSyncCoordinator.refreshGitHubData()

    fun openBranchSelector() = gitHubSyncCoordinator.openBranchSelector()

    fun dismissBranchSelector() = gitHubSyncCoordinator.dismissBranchSelector()

    fun selectGitHubBranch(branch: String) = gitHubSyncCoordinator.selectGitHubBranch(branch)

    fun dismissPendingBranchSwitch() = gitHubSyncCoordinator.dismissPendingBranchSwitch()

    fun confirmPendingBranchSwitch() = gitHubSyncCoordinator.confirmPendingBranchSwitch()

    fun openCreateBranchSheet() = gitHubSyncCoordinator.openCreateBranchSheet()

    fun dismissCreateBranchSheet() = gitHubSyncCoordinator.dismissCreateBranchSheet()

    fun onCreateBranchNameChanged(input: String) = gitHubSyncCoordinator.onCreateBranchNameChanged(input)

    fun submitCreateBranch() = gitHubSyncCoordinator.submitCreateBranch()

    fun openCreatePrSheet() = gitHubSyncCoordinator.openCreatePrSheet()

    fun dismissCreatePrSheet() = gitHubSyncCoordinator.dismissCreatePrSheet()

    fun onCreatePrTitleChanged(input: String) = gitHubSyncCoordinator.onCreatePrTitleChanged(input)

    fun onCreatePrBodyChanged(input: String) = gitHubSyncCoordinator.onCreatePrBodyChanged(input)

    fun onCreatePrBaseBranchChanged(branch: String) = gitHubSyncCoordinator.onCreatePrBaseBranchChanged(branch)

    fun submitCreatePullRequest() = gitHubSyncCoordinator.submitCreatePullRequest()

    fun onSyncGitHubNow() = gitHubSyncCoordinator.refreshGitHubData()

    fun triggerGitHubActionsBuild() = gitHubBuildsCoordinator.triggerGitHubActionsBuild()

    fun watchWorkflowRun(runId: Long) = gitHubBuildsCoordinator.watchWorkflowRun(runId)

    fun stopWorkflowPolling() = gitHubBuildsCoordinator.stopWorkflowPolling()

    fun viewWorkflowFailureLogs(runId: Long? = null) = gitHubBuildsCoordinator.viewWorkflowFailureLogs(runId)

    fun dismissWorkflowFailureLogSheet() = gitHubBuildsCoordinator.dismissWorkflowFailureLogSheet()

    fun fixWorkflowFailureWithCore(
        runId: Long? = null,
        onReportReady: (WorkflowFailureLogReport) -> Unit
    ) = gitHubBuildsCoordinator.fixWorkflowFailureWithCore(runId, onReportReady)

    fun onDownloadBuildApkForRun(
        runId: Long,
        runNumber: Int,
        onApkReady: (File) -> Unit = {}
    ) = gitHubBuildsCoordinator.onDownloadBuildApkForRun(runId, runNumber, onApkReady)

    fun onDownloadBuildApk(onApkReady: (File) -> Unit = {}) =
        gitHubBuildsCoordinator.onDownloadBuildApk(onApkReady)

    fun onCommitMessageChanged(message: String) = gitHubSyncCoordinator.onCommitMessageChanged(message)

    fun onCommitAndPush() = gitHubSyncCoordinator.onCommitAndPush()

    fun publishWebAppToGitHubPages() = gitHubSyncCoordinator.publishWebAppToGitHubPages()

    fun openCreateRepoSheet() = gitHubSyncCoordinator.openCreateRepoSheet()

    fun dismissCreateRepoSheet() = gitHubSyncCoordinator.dismissCreateRepoSheet()

    fun onCreateRepoNameChanged(input: String) = gitHubSyncCoordinator.onCreateRepoNameChanged(input)

    fun onCreateRepoDescriptionChanged(input: String) =
        gitHubSyncCoordinator.onCreateRepoDescriptionChanged(input)

    fun onCreateRepoPrivateChanged(isPrivate: Boolean) =
        gitHubSyncCoordinator.onCreateRepoPrivateChanged(isPrivate)

    fun createAndPushGitHubRepo() = gitHubSyncCoordinator.createAndPushGitHubRepo()

    fun openPullPreviewSheet() = gitHubSyncCoordinator.openPullPreviewSheet()

    fun dismissPullPreviewSheet() = gitHubSyncCoordinator.dismissPullPreviewSheet()

    fun applyPulledChanges() = gitHubSyncCoordinator.applyPulledChanges()

    fun openCloudShell() = gitHubBuildsCoordinator.openCloudShell()

    fun consumeExternalCodespaceUrl() = gitHubBuildsCoordinator.consumeExternalCodespaceUrl()

    fun retryOpenCloudShell() = gitHubBuildsCoordinator.retryOpenCloudShell()

    fun dismissCloudShellSheet() = gitHubBuildsCoordinator.dismissCloudShellSheet()

    fun stopCodespace(codespaceName: String) = gitHubBuildsCoordinator.stopCodespace(codespaceName)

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

    suspend fun buildDiffReviewForFile(item: GitModifiedFileItem): WriteApprovalData? =
        gitHubSyncCoordinator.buildDiffReviewForFile(item)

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

    fun pingAzureServices() = founderAdminCoordinator.pingAzureServices()

    fun setReceiveNightlyCiBuilds(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setReceiveNightlyCiBuilds(enabled)
        }
    }

    fun onFounderOtaVersionTagChanged(tag: String) =
        founderAdminCoordinator.onFounderOtaVersionTagChanged(tag)

    fun onFounderOtaWhatsNewChanged(text: String) =
        founderAdminCoordinator.onFounderOtaWhatsNewChanged(text)

    fun onFounderOtaWhatsFixedChanged(text: String) =
        founderAdminCoordinator.onFounderOtaWhatsFixedChanged(text)

    fun requestConfirmPublishFounderOta() = founderAdminCoordinator.requestConfirmPublishFounderOta()

    fun dismissConfirmPublishFounderOta() = founderAdminCoordinator.dismissConfirmPublishFounderOta()

    fun draftFounderOtaWithCopilot() = founderAdminCoordinator.draftFounderOtaWithCopilot()

    fun publishFounderOtaUpdate() = founderAdminCoordinator.publishFounderOtaUpdate()

    fun refreshAdminLiveLogins(limit: Int = 50) = founderAdminCoordinator.refreshAdminLiveLogins(limit)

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

    fun refreshAdminReports(limit: Int = 50) = founderAdminCoordinator.refreshAdminReports(limit)

    fun dismissAdminReport(reportId: String) = founderAdminCoordinator.dismissAdminReport(reportId)

    fun deleteStoryAndResolveAdminReport(reportId: String, storyId: String) =
        founderAdminCoordinator.deleteStoryAndResolveAdminReport(reportId, storyId)

    fun onAdminAnnouncementTitleChanged(value: String) =
        founderAdminCoordinator.onAdminAnnouncementTitleChanged(value)

    fun onAdminAnnouncementMessageChanged(value: String) =
        founderAdminCoordinator.onAdminAnnouncementMessageChanged(value)

    fun onAdminAnnouncementCtaLabelChanged(value: String) =
        founderAdminCoordinator.onAdminAnnouncementCtaLabelChanged(value)

    fun onAdminAnnouncementCtaUrlChanged(value: String) =
        founderAdminCoordinator.onAdminAnnouncementCtaUrlChanged(value)

    fun publishFounderAnnouncement(onPublished: () -> Unit = {}) =
        founderAdminCoordinator.publishFounderAnnouncement(onPublished)

    fun clearFounderAnnouncement(onCleared: () -> Unit = {}) =
        founderAdminCoordinator.clearFounderAnnouncement(onCleared)

    fun refreshFounderServerHealth() = founderAdminCoordinator.refreshFounderServerHealth()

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

    fun setFounderServerAlertsEnabled(enabled: Boolean) =
        founderAdminCoordinator.setFounderServerAlertsEnabled(enabled)

    fun refreshNotificationPermissionState() {
        viewModelScope.launch {
            val granted = withContext(Dispatchers.IO) {
                CodeveanMessagingService.hasPostNotificationsPermission(appContext)
            }
            _uiState.update { it.copy(hasNotificationPermission = granted) }
        }
    }

    fun refreshBackgroundJobs(force: Boolean = false) {
        val currentState = _uiState.value
        if (!force && currentState.backgroundJobsUnsupported) {
            return
        }
        val configuredUrl = currentState.settings.customRunnerUrl.trim()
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
                    backgroundJobsError = null,
                    backgroundJobsUnsupported = if (force) false else it.backgroundJobsUnsupported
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

        internal fun parseFileReferenceFromIssueBody(body: String?): Pair<String?, Int?> =
            ToolsIssuesCoordinator.parseFileReferenceFromIssueBody(body)

        internal fun parseMilestoneFromIssueBody(body: String?): String? =
            ToolsIssuesCoordinator.parseMilestoneFromIssueBody(body)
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
