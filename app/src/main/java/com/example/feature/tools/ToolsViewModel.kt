package com.example.feature.tools

import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.data.auth.AuthMode
import com.example.core.data.auth.AuthProvider
import com.example.core.data.auth.AuthRepository
import com.example.core.data.local.IssueDao
import com.example.core.data.local.IssueEntity
import com.example.core.data.preferences.EditorThemeMode
import com.example.core.data.preferences.SettingsRepository
import com.example.core.data.remote.AiProvider
import com.example.core.data.remote.GeminiApiException
import com.example.core.data.remote.GitHubApiClient
import com.example.core.data.remote.GitHubApiException
import com.example.core.data.remote.GitHubRepoDto
import com.example.core.data.remote.GitHubWorkflowRunDto
import com.example.core.data.remote.MultiProviderAiClient
import com.example.core.data.runtime.AndroidBuildOutcome
import com.example.core.data.runtime.CodespaceStartOutcome
import com.example.core.data.runtime.ExecutionRuntimeManager
import com.example.core.data.security.SecretVault
import com.example.core.data.workspace.EditorFileLoadResult
import com.example.core.data.workspace.GitSyncBaselineStore
import com.example.core.data.workspace.WorkspaceCheckpointManager
import com.example.core.data.workspace.WorkspaceFileManager
import com.example.core.di.WorkspaceFileChangeEvent
import com.example.feature.core.CoreModelOption
import com.example.feature.core.UnifiedDiffEngine
import com.example.feature.core.WriteApprovalData
import com.example.feature.core.WriteGateStatus
import com.example.feature.projects.ProjectsRepository
import com.example.feature.projects.WorkspaceProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private val issueDao: IssueDao,
    private val workspaceFileManager: WorkspaceFileManager,
    private val workspaceCheckpointManager: WorkspaceCheckpointManager,
    private val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent>
) : ViewModel() {

    private val _uiState = MutableStateFlow(ToolsUiState(screenState = ToolsScreenState.Loading))
    val uiState: StateFlow<ToolsUiState> = _uiState.asStateFlow()

    private var observedProjectId: String? = null
    private var observedProvider: AiProvider? = null
    private var workspaceObservationJob: Job? = null
    private var workspaceFilesJob: Job? = null
    private var apiKeyRefreshJob: Job? = null
    private var fetchModelsJob: Job? = null
    private var gitHubRefreshJob: Job? = null
    private var issuesObserverJob: Job? = null
    private var codespaceStartupJob: Job? = null
    private var lastCodespaceRequest: Pair<String, String>? = null

    init {
        observeWorkspaceAndSettings()
        observeWorkspaceFileMutations()
        observeUnifiedAuthState()
        refreshApiKeyState(fetchModelsIfKeyPresent = true)
        refreshGitHubTokenState()
        refreshRuntimeCapabilities()
        refreshOfflineCacheSize()
    }

    private fun observeWorkspaceFileMutations() {
        viewModelScope.launch {
            workspaceFileChanges.collect { event ->
                val project = _uiState.value.activeProject ?: return@collect
                if (project.workspacePath == event.workspacePath) {
                    loadWorkspaceFilesForTools(project, triggerRemoteRefresh = false)
                }
            }
        }
    }

    private fun observeUnifiedAuthState() {
        viewModelScope.launch {
            authRepository.authState.collect { auth ->
                refreshGitHubTokenState()
                _uiState.update { state ->
                    state.copy(
                        github = state.github.copy(
                            gitHubUserLogin = auth.gitHubUsername ?: state.github.gitHubUserLogin.takeIf { auth.isGitHubConnected },
                            isReconnectingAuth = auth.isBusy,
                            isAuthExpired = if (auth.isGitHubConnected) false else state.github.isAuthExpired
                        )
                    )
                }
                if (auth.isGitHubConnected &&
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
                        val nextDraftModel = if (providerChanged || state.draftSelectedModelId == state.settings.selectedModelId) {
                            settings.selectedModelId
                        } else {
                            state.draftSelectedModelId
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
                            selectedAiProvider = settings.selectedAiProvider,
                            customBaseUrlInput = if (state.customBaseUrlInput == state.settings.customProviderBaseUrl || providerChanged) {
                                settings.customProviderBaseUrl
                            } else {
                                state.customBaseUrlInput
                            },
                            availableModels = nextModels,
                            draftSelectedModelId = nextDraftModel
                        )
                    }
                    if (providerChanged) {
                        refreshApiKeyState(fetchModelsIfKeyPresent = true)
                    }

                    val nextProjectId = project?.id
                    if (nextProjectId != observedProjectId) {
                        observedProjectId = nextProjectId
                        if (project != null) {
                            observeProjectIssues(project.id)
                            loadWorkspaceFilesForTools(project)
                        } else {
                            issuesObserverJob?.cancel()
                            _uiState.update {
                                it.copy(
                                    issues = emptyList(),
                                    workspaceFiles = emptyList()
                                )
                            }
                        }
                    }
                }
        }
    }

    private fun observeProjectIssues(projectId: String) {
        issuesObserverJob?.cancel()
        issuesObserverJob = viewModelScope.launch {
            issueDao.observeByProject(projectId).collect { entities ->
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
                        updatedAt = entity.updatedAt
                    )
                }
                _uiState.update { it.copy(issues = mapped) }
            }
        }
    }

    private fun loadWorkspaceFilesForTools(
        project: WorkspaceProject,
        triggerRemoteRefresh: Boolean = true
    ) {
        workspaceFilesJob?.cancel()
        workspaceFilesJob = viewModelScope.launch {
            val (files, modifiedFiles) = withContext(Dispatchers.IO) {
                val allFiles = runCatching {
                    workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        .filterNot { it.isDirectory }
                        .map { it.relativePath }
                }.getOrDefault(emptyList())

                val baselineMap = GitSyncBaselineStore.loadBaselineMap(appContext, project.id)
                val computedModified = mutableListOf<GitModifiedFileItem>()
                allFiles.forEach { relPath ->
                    val normalizedKey = relPath.replace('\\', '/').trimStart('/')
                    val currentText = when (
                        val load = workspaceFileManager.readEditorFileSafe(project.workspacePath, relPath)
                    ) {
                        is EditorFileLoadResult.Success -> load.text
                        else -> runCatching {
                            workspaceFileManager.readFileText(project.workspacePath, relPath)
                        }.getOrNull()
                    } ?: return@forEach

                    if (baselineMap == null) {
                        val lineCount = currentText.lines().size
                        computedModified += GitModifiedFileItem(
                            relativePath = relPath,
                            fileName = relPath.substringAfterLast('/'),
                            statusBadge = "A",
                            summary = "Untracked · $lineCount line(s) ready for commit"
                        )
                    } else {
                        val baseText = baselineMap[normalizedKey] ?: baselineMap[relPath]
                        if (baseText == null) {
                            val lineCount = currentText.lines().size
                            computedModified += GitModifiedFileItem(
                                relativePath = relPath,
                                fileName = relPath.substringAfterLast('/'),
                                statusBadge = "A",
                                summary = "Added in workspace (+$lineCount lines)"
                            )
                        } else if (baseText != currentText) {
                            val diff = UnifiedDiffEngine.generateDiff(baseText, currentText)
                            computedModified += GitModifiedFileItem(
                                relativePath = relPath,
                                fileName = relPath.substringAfterLast('/'),
                                statusBadge = "M",
                                summary = "Modified (+${diff.addedCount} / -${diff.removedCount} lines)"
                            )
                        }
                    }
                }
                allFiles to computedModified
            }

            val remoteSlug = project.remoteSlug?.trim()?.takeIf { it.contains('/') }
            val displaySlug = remoteSlug
                ?: "local / ${project.name.lowercase(Locale.US).replace(" ", "-")}"

            _uiState.update { state ->
                if (state.activeProject?.id != project.id) return@update state
                state.copy(
                    workspaceFiles = files,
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

            if (triggerRemoteRefresh && remoteSlug != null && secretVault.hasGitHubToken()) {
                refreshGitHubData()
            }
        }
    }

    // -------------------------------------------------------------------------
    // AI Brain & API keys (Screen 15 — Gemini, OpenRouter, Claude, OpenAI, Custom)
    // -------------------------------------------------------------------------

    fun selectAiProvider(provider: AiProvider) {
        if (provider == _uiState.value.selectedAiProvider) return
        viewModelScope.launch {
            settingsRepository.setSelectedAiProvider(provider, resetModelToDefault = true)
            _uiState.update {
                it.copy(
                    selectedAiProvider = provider,
                    availableModels = provider.fallbackModels(),
                    draftSelectedModelId = provider.defaultModelId,
                    customModelIdInput = "",
                    modelSearchQuery = "",
                    modelsError = null,
                    apiKeyEditorVisible = false,
                    apiKeyDraftInput = "",
                    apiKeyTestState = ApiKeyTestState.Idle
                )
            }
            refreshApiKeyState(fetchModelsIfKeyPresent = true)
        }
    }

    fun onCustomBaseUrlChanged(input: String) {
        _uiState.update { it.copy(customBaseUrlInput = input) }
    }

    fun onModelSearchQueryChanged(query: String) {
        _uiState.update { it.copy(modelSearchQuery = query) }
    }

    fun refreshApiKeyState(fetchModelsIfKeyPresent: Boolean = false) {
        apiKeyRefreshJob?.cancel()
        apiKeyRefreshJob = viewModelScope.launch {
            val provider = _uiState.value.selectedAiProvider
            val configured = AiProvider.entries
                .filter { secretVault.hasSecret(it.vaultKey) }
                .toSet()
            val hasKey = provider in configured
            val maskedDisplay = if (hasKey) {
                val raw = secretVault.getSecret(provider.vaultKey)?.trim().orEmpty()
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
                    maskedGeminiKeyDisplay = maskedDisplay
                )
            }
            if (fetchModelsIfKeyPresent && (hasKey || provider == AiProvider.CUSTOM_OPENAI)) {
                fetchAvailableModels()
            }
        }
    }

    fun fetchAvailableModels() {
        fetchModelsJob?.cancel()
        fetchModelsJob = viewModelScope.launch {
            val provider = _uiState.value.selectedAiProvider
            val baseUrl = _uiState.value.customBaseUrlInput.trim()
            if (provider.requiresCustomBaseUrl && baseUrl.isNotEmpty()) {
                settingsRepository.setCustomProviderBaseUrl(baseUrl)
            }
            _uiState.update { it.copy(isFetchingModels = true, modelsError = null) }
            multiProviderAiClient.fetchAvailableModels(provider, baseUrl)
                .onSuccess { descriptors ->
                    val options = descriptors.map { dto ->
                        CoreModelOption(
                            id = dto.id,
                            displayName = dto.displayName,
                            contextWindowTokens = dto.contextWindowTokens,
                            description = dto.description
                        )
                    }.ifEmpty { provider.fallbackModels() }
                    _uiState.update { state ->
                        if (state.selectedAiProvider != provider) return@update state
                        state.copy(
                            availableModels = options,
                            isFetchingModels = false,
                            modelsError = null
                        )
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
            it.copy(
                customModelIdInput = input,
                draftSelectedModelId = if (cleaned.isNotEmpty()) cleaned else it.settings.selectedModelId
            )
        }
    }

    fun saveSelectedModel() {
        val state = _uiState.value
        val provider = state.selectedAiProvider
        val targetModelId = state.customModelIdInput.trim().ifEmpty { state.draftSelectedModelId }
        if (targetModelId.isBlank()) {
            _uiState.update { it.copy(statusMessage = "Choose a model or enter a valid model ID.") }
            return
        }
        viewModelScope.launch {
            if (provider.requiresCustomBaseUrl && state.customBaseUrlInput.isNotBlank()) {
                settingsRepository.setCustomProviderBaseUrl(state.customBaseUrlInput)
            }
            settingsRepository.setSelectedAiProvider(provider, resetModelToDefault = false)
            settingsRepository.setSelectedModelId(targetModelId)
            val customAdded = if (state.availableModels.none { it.id == targetModelId }) {
                state.availableModels + CoreModelOption(
                    id = targetModelId,
                    displayName = targetModelId,
                    contextWindowTokens = 200_000,
                    description = "Custom ${provider.shortLabel} model ID"
                )
            } else {
                state.availableModels
            }
            _uiState.update {
                it.copy(
                    availableModels = customAdded,
                    draftSelectedModelId = targetModelId,
                    statusMessage = "Saved ${provider.shortLabel} model: $targetModelId"
                )
            }
        }
    }

    fun openApiKeyEditor() {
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
        val trimmed = _uiState.value.apiKeyDraftInput.trim()
        if (trimmed.length < 8) {
            _uiState.update { it.copy(statusMessage = "Enter a valid ${provider.displayName} API key (8+ characters).") }
            return
        }
        viewModelScope.launch {
            if (provider.requiresCustomBaseUrl && _uiState.value.customBaseUrlInput.isNotBlank()) {
                settingsRepository.setCustomProviderBaseUrl(_uiState.value.customBaseUrlInput)
            }
            secretVault.putSecret(provider.vaultKey, trimmed)
            _uiState.update {
                it.copy(
                    apiKeyEditorVisible = false,
                    apiKeyDraftInput = "",
                    apiKeyTestState = ApiKeyTestState.Idle,
                    statusMessage = "${provider.shortLabel} API key encrypted in Android Keystore."
                )
            }
            refreshApiKeyState(fetchModelsIfKeyPresent = true)
        }
    }

    fun removeGeminiApiKey() {
        val provider = _uiState.value.selectedAiProvider
        viewModelScope.launch {
            secretVault.removeSecret(provider.vaultKey)
            val configured = AiProvider.entries
                .filter { secretVault.hasSecret(it.vaultKey) }
                .toSet()
            _uiState.update {
                it.copy(
                    configuredAiProviders = configured,
                    hasGeminiApiKey = false,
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
        viewModelScope.launch {
            val provider = _uiState.value.selectedAiProvider
            val baseUrl = _uiState.value.customBaseUrlInput.trim()
            if (provider.requiresCustomBaseUrl && baseUrl.isNotEmpty()) {
                settingsRepository.setCustomProviderBaseUrl(baseUrl)
            }
            if (provider != AiProvider.CUSTOM_OPENAI && !secretVault.hasSecret(provider.vaultKey)) {
                _uiState.update {
                    it.copy(
                        apiKeyTestState = ApiKeyTestState.Failure("Save a ${provider.displayName} API key first.")
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(apiKeyTestState = ApiKeyTestState.Testing) }
            multiProviderAiClient.fetchAvailableModels(provider, baseUrl)
                .onSuccess { models ->
                    val mapped = models.map { dto ->
                        CoreModelOption(
                            id = dto.id,
                            displayName = dto.displayName,
                            contextWindowTokens = dto.contextWindowTokens,
                            description = dto.description
                        )
                    }.ifEmpty { provider.fallbackModels() }
                    _uiState.update { state ->
                        if (state.selectedAiProvider != provider) return@update state
                        state.copy(
                            availableModels = mapped,
                            apiKeyTestState = ApiKeyTestState.Success(models.size),
                            statusMessage = "Connected · ${models.size} ${provider.shortLabel} models available."
                        )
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
                newIssueTitle = "",
                newIssueFilePath = defaultFile,
                newIssueLineNumber = "1",
                newIssueMilestone = ToolsUiState.DEFAULT_MILESTONE_TITLE
            )
        }
    }

    fun dismissAddIssueSheet() {
        _uiState.update { it.copy(isAddIssueSheetVisible = false) }
    }

    fun onNewIssueTitleChanged(title: String) {
        _uiState.update { it.copy(newIssueTitle = title) }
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

    fun submitNewIssue() {
        val state = _uiState.value
        val projectId = state.activeProject?.id ?: return
        val title = state.newIssueTitle.trim()
        if (title.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "Enter an issue title first.") }
            return
        }
        val filePath = state.newIssueFilePath.trim().ifEmpty { null }
        val lineNumber = state.newIssueLineNumber.trim().toIntOrNull()?.takeIf { it > 0 }
        val milestone = state.newIssueMilestone.trim().ifEmpty { ToolsUiState.DEFAULT_MILESTONE_TITLE }
        val now = System.currentTimeMillis()

        viewModelScope.launch {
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
            _uiState.update {
                it.copy(
                    isAddIssueSheetVisible = false,
                    newIssueTitle = "",
                    statusMessage = "Saved issue to local Room checklist."
                )
            }
        }
    }

    fun toggleIssueDone(issue: ProjectIssueItem) {
        viewModelScope.launch {
            issueDao.setDone(
                issueId = issue.id,
                isDone = !issue.isDone,
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    fun deleteIssue(issueId: String) {
        viewModelScope.launch {
            issueDao.deleteById(issueId)
            _uiState.update { it.copy(statusMessage = "Removed issue.") }
        }
    }

    // -------------------------------------------------------------------------
    // GitHub & builds (Screen 11 — live GitHub REST API, Actions, Codespaces)
    // -------------------------------------------------------------------------

    fun refreshGitHubTokenState() {
        viewModelScope.launch {
            val hasToken = secretVault.hasGitHubToken()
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
            secretVault.saveGitHubToken(raw)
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
            val currentMode = authRepository.authState.value.mode
            val result: Result<Any?> = if (
                currentMode is AuthMode.SignedIn &&
                currentMode.primaryProvider == AuthProvider.GOOGLE
            ) {
                authRepository.linkGitHubToCurrentAccount(activity)
            } else {
                authRepository.signInWithGitHub(activity)
            }

            result.onSuccess {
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
            }.onFailure { err ->
                val message = authRepository.authState.value.errorMessage
                    ?: err.localizedMessage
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
        viewModelScope.launch {
            runCatching {
                projectsRepository.linkProjectToGitHub(
                    projectId = project.id,
                    remoteSlug = repoDto.fullName,
                    branch = repoDto.defaultBranch
                )
            }.onSuccess {
                _uiState.update { state ->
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
                refreshGitHubData()
                if (shouldLaunchCloudShell) {
                    openCloudShellForRepo(repoDto.fullName, repoDto.defaultBranch)
                }
            }.onFailure { err ->
                _uiState.update { state ->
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

            authRepository.syncGitHubConnectionState(usernameHint = user.login)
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
        }
    }

    fun openBranchSelector() {
        _uiState.update { it.copy(github = it.github.copy(isBranchSheetVisible = true)) }
    }

    fun dismissBranchSelector() {
        _uiState.update { it.copy(github = it.github.copy(isBranchSheetVisible = false)) }
    }

    fun selectGitHubBranch(branch: String) {
        val project = _uiState.value.activeProject
        viewModelScope.launch {
            if (project != null) {
                projectsRepository.updateProjectBranch(project.id, branch)
            }
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        currentBranch = branch,
                        isBranchSheetVisible = false,
                        syncStatusLabel = "Active branch · $branch",
                        latestBuild = it.github.latestBuild.copy(branch = branch)
                    ),
                    statusMessage = "Switched active branch to $branch"
                )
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
        val (owner, repo) = slugParts
        val branch = _uiState.value.github.currentBranch

        viewModelScope.launch {
            _uiState.update {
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
                    it.copy(github = it.github.copy(isTriggeringBuild = false, errorBanner = msg))
                }
                return@launch
            }
            val target = workflows.firstOrNull { it.state.equals("active", ignoreCase = true) }
            if (target == null) {
                _uiState.update {
                    it.copy(
                        github = it.github.copy(
                            isTriggeringBuild = false,
                            errorBanner = "No active workflow found in .github/workflows/ for $owner/$repo."
                        )
                    )
                }
                return@launch
            }
            gitHubApiClient.triggerWorkflowDispatch(owner, repo, target.id.toString(), branch)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            github = it.github.copy(isTriggeringBuild = false),
                            statusMessage = "Dispatched '${target.name}' on $branch."
                        )
                    }
                    refreshGitHubData()
                }
                .onFailure { err ->
                    val msg = (err as? GitHubApiException)?.userMessage ?: err.message ?: "Workflow dispatch failed."
                    _uiState.update {
                        it.copy(github = it.github.copy(isTriggeringBuild = false, errorBanner = msg))
                    }
                }
        }
    }

    fun onDownloadBuildApk(onApkReady: (File) -> Unit = {}) {
        if (_uiState.value.github.isDownloadingApk) return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            _uiState.update {
                it.copy(github = it.github.copy(errorBanner = "Link a GitHub repository first to download Actions APKs."))
            }
            return
        }
        val runId = _uiState.value.github.latestBuild.runId
        val runNumber = _uiState.value.github.latestBuild.runNumber
        if (runId == null) {
            _uiState.update {
                it.copy(github = it.github.copy(errorBanner = "Sync GitHub Actions first to locate a completed build run."))
            }
            return
        }

        val (owner, repo) = slugParts
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        isDownloadingApk = true,
                        errorBanner = null,
                        isConflictBanner = false
                    )
                )
            }
            val outcome = runCatching {
                executionRuntimeManager.downloadArtifactForRun(owner, repo, runId, runNumber)
            }.getOrElse { err ->
                AndroidBuildOutcome.BuildFailed(err.message ?: "Failed to download APK artifact.")
            }
            when (outcome) {
                is AndroidBuildOutcome.ApkReady -> {
                    _uiState.update { state ->
                        state.copy(
                            github = state.github.copy(
                                isDownloadingApk = false,
                                downloadedApkPath = outcome.apkFile.absolutePath,
                                downloadedApkMeta = outcome.metadata
                            ),
                            statusMessage = "Downloaded ${outcome.apkFile.name} (${outcome.metadata?.fileSizeLabel ?: "ready"})."
                        )
                    }
                    onApkReady(outcome.apkFile)
                }

                is AndroidBuildOutcome.BuildFailed -> {
                    _uiState.update { state ->
                        state.copy(
                            github = state.github.copy(
                                isDownloadingApk = false,
                                errorBanner = outcome.message
                            )
                        )
                    }
                }

                is AndroidBuildOutcome.NeedsSetup -> {
                    _uiState.update { state ->
                        state.copy(
                            github = state.github.copy(
                                isDownloadingApk = false,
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

        val filesToCommit = state.github.modifiedFiles
        if (filesToCommit.isEmpty()) {
            _uiState.update { it.copy(statusMessage = "No workspace files available to commit.") }
            return
        }

        val (owner, repo) = slugParts
        val branch = state.github.currentBranch

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        isPushing = true,
                        errorBanner = null,
                        isConflictBanner = false
                    )
                )
            }

            val payloadMap = withContext(Dispatchers.IO) {
                buildMap<String, ByteArray> {
                    filesToCommit.forEach { item ->
                        val text = runCatching {
                            workspaceFileManager.readFileText(project.workspacePath, item.relativePath)
                        }.getOrNull()
                        if (text != null) {
                            put(item.relativePath, text.toByteArray(Charsets.UTF_8))
                        }
                    }
                }
            }

            if (payloadMap.isEmpty()) {
                _uiState.update {
                    it.copy(
                        github = it.github.copy(
                            isPushing = false,
                            errorBanner = "Could not read local workspace files from disk."
                        )
                    )
                }
                return@launch
            }

            gitHubApiClient.commitAndPushFiles(
                owner = owner,
                repo = repo,
                branch = branch,
                message = msg,
                changedFiles = payloadMap
            ).onSuccess { result ->
                withContext(Dispatchers.IO) {
                    GitSyncBaselineStore.recordWorkspaceBaseline(
                        context = appContext,
                        projectId = project.id,
                        workspaceFileManager = workspaceFileManager,
                        workspacePath = project.workspacePath,
                        headSha = result.commitSha
                    )
                }
                val shortSha = result.commitSha.take(7)
                _uiState.update { current ->
                    current.copy(
                        github = current.github.copy(
                            isPushing = false,
                            modifiedFiles = emptyList(),
                            commitMessage = "Update workspace files from Codevean",
                            syncStatusLabel = "Pushed $shortSha to $owner/$repo ($branch)",
                            errorBanner = null,
                            isConflictBanner = false
                        ),
                        statusMessage = "Pushed ${result.filesCommitted} file(s) · commit $shortSha"
                    )
                }
                loadWorkspaceFilesForTools(project, triggerRemoteRefresh = false)
            }.onFailure { err ->
                val apiErr = err as? GitHubApiException
                val isEmptyRepo = apiErr is GitHubApiException.EmptyRepository
                val bannerText = if (isEmptyRepo) null else (apiErr?.userMessage ?: err.message ?: "Push failed.")
                val isExpired = (apiErr as? GitHubApiException.Unauthorized)?.httpCode == 401
                _uiState.update { current ->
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

        viewModelScope.launch {
            _uiState.update {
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
            val linkResult = runCatching {
                projectsRepository.linkProjectToGitHub(
                    projectId = project.id,
                    remoteSlug = createdRepo.fullName,
                    branch = branch
                )
            }
            if (linkResult.isFailure) {
                _uiState.update {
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

            val payloadMap = withContext(Dispatchers.IO) {
                val allPaths = runCatching {
                    workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        .filterNot { it.isDirectory }
                        .map { it.relativePath }
                }.getOrDefault(emptyList())
                buildMap<String, ByteArray> {
                    allPaths.forEach { relPath ->
                        val text = runCatching {
                            workspaceFileManager.readFileText(project.workspacePath, relPath)
                        }.getOrNull()
                        if (text != null) {
                            put(relPath, text.toByteArray(Charsets.UTF_8))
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
            loadWorkspaceFilesForTools(
                project = project.copy(remoteSlug = createdRepo.fullName, branch = branch),
                triggerRemoteRefresh = true
            )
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

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        isPullPreviewSheetVisible = true,
                        isLoadingPullPreview = true,
                        pullPreviewItems = emptyList(),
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
                if (headShaResult.isSuccess && headShaResult.getOrNull() == null) {
                    return@withContext Result.failure<List<RemotePullPreviewItem>>(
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
                        return@withContext Result.failure<List<RemotePullPreviewItem>>(
                            cloneOutcome.exceptionOrNull() ?: IllegalStateException("Failed to fetch remote branch.")
                        )
                    }

                    val canonicalTemp = tempDir.canonicalFile
                    val prefix = canonicalTemp.path + File.separator
                    val remoteItems = mutableListOf<RemotePullPreviewItem>()

                    canonicalTemp.walkTopDown()
                        .filter { it.isFile && it.length() <= 1_024 * 1_024L }
                        .forEach { remoteFile ->
                            val relPath = remoteFile.canonicalFile.path
                                .removePrefix(prefix)
                                .replace('\\', '/')
                                .trimStart('/')
                            if (relPath.isBlank() || relPath.startsWith(".git/")) return@forEach

                            val remoteBytes = runCatching { remoteFile.readBytes() }.getOrNull() ?: return@forEach
                            if (remoteBytes.take(4096).any { it == 0.toByte() }) return@forEach
                            val remoteText = remoteBytes.toString(Charsets.UTF_8)

                            val localText = runCatching {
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

                    Result.success(
                        remoteItems.sortedWith(
                            compareBy<RemotePullPreviewItem> { it.kind == RemotePullChangeKind.UNCHANGED }
                                .thenBy { it.relativePath.lowercase(Locale.US) }
                        )
                    )
                } finally {
                    runCatching { tempDir.deleteRecursively() }
                }
            }

            previewResult.onSuccess { items ->
                _uiState.update {
                    it.copy(
                        github = it.github.copy(
                            isLoadingPullPreview = false,
                            pullPreviewItems = items,
                            pullPreviewError = null
                        )
                    )
                }
            }.onFailure { err ->
                if (err is GitHubApiException.EmptyRepository) {
                    _uiState.update {
                        it.copy(
                            github = it.github.copy(
                                isPullPreviewSheetVisible = false,
                                isLoadingPullPreview = false,
                                pullPreviewItems = emptyList(),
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
                    it.copy(
                        github = it.github.copy(
                            isLoadingPullPreview = false,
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

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    github = it.github.copy(
                        isApplyingPull = true,
                        pullPreviewError = null
                    )
                )
            }

            runCatching {
                workspaceCheckpointManager.captureBeforeMutation(
                    projectId = project.id,
                    workspacePath = project.workspacePath,
                    label = "Before GitHub pull (${state.github.currentBranch})",
                    targetPaths = changedItems.map { it.relativePath }
                )
            }

            withContext(Dispatchers.IO) {
                changedItems.forEach { item ->
                    runCatching {
                        workspaceFileManager.writeFileText(
                            projectPath = project.workspacePath,
                            relativePath = item.relativePath,
                            content = item.remoteContent
                        )
                    }
                }
                GitSyncBaselineStore.recordWorkspaceBaseline(
                    context = appContext,
                    projectId = project.id,
                    workspaceFileManager = workspaceFileManager,
                    workspacePath = project.workspacePath
                )
            }

            changedItems.forEach { item ->
                workspaceFileChanges.tryEmit(
                    WorkspaceFileChangeEvent(
                        workspacePath = project.workspacePath,
                        relativePath = item.relativePath
                    )
                )
            }

            loadWorkspaceFilesForTools(project, triggerRemoteRefresh = false)
            _uiState.update { current ->
                current.copy(
                    github = current.github.copy(
                        isApplyingPull = false,
                        isPullPreviewSheetVisible = false,
                        pullPreviewItems = emptyList(),
                        errorBanner = null,
                        isConflictBanner = false,
                        syncStatusLabel = "Pulled ${changedItems.size} file(s) from ${current.github.currentBranch}"
                    ),
                    statusMessage = "Pulled ${changedItems.size} file(s) · pre-pull checkpoint saved"
                )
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

        codespaceStartupJob?.cancel()
        codespaceStartupJob = viewModelScope.launch {
            _uiState.update { state ->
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
                        isCloudShellSheetVisible = true,
                        errorBanner = null,
                        isConflictBanner = false
                    ),
                    statusMessage = null
                )
            }

            val outcome = executionRuntimeManager.openOrStartCodespace(
                owner = owner,
                repo = repo,
                branch = branch,
                onPhaseUpdate = { update ->
                    _uiState.update { state ->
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
                    _uiState.update { state ->
                        state.copy(
                            github = state.github.copy(
                                isStartingCodespace = false,
                                codespaceSession = outcome.session,
                                codespacePhaseLabel = ExecutionRuntimeManager.PHASE_CONTAINER_READY,
                                codespaceTimedOut = false,
                                codespaceError = null,
                                isCloudShellSheetVisible = true
                            ),
                            statusMessage = null
                        )
                    }
                }
                is CodespaceStartOutcome.TimedOut -> {
                    _uiState.update { state ->
                        state.copy(
                            github = state.github.copy(
                                isStartingCodespace = false,
                                codespaceSession = outcome.session ?: state.github.codespaceSession,
                                codespacePhaseLabel = ExecutionRuntimeManager.PHASE_TIMED_OUT,
                                codespaceTimedOut = true,
                                codespaceError = outcome.message,
                                isCloudShellSheetVisible = true
                            ),
                            statusMessage = outcome.message
                        )
                    }
                }
                is CodespaceStartOutcome.Failed -> {
                    _uiState.update { state ->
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
                    isCloudShellSheetVisible = false,
                    isStartingCodespace = false
                )
            )
        }
    }

    fun stopCodespace(codespaceName: String) {
        val cleanName = codespaceName.trim()
        if (cleanName.isEmpty()) return
        codespaceStartupJob?.cancel()
        codespaceStartupJob = null
        viewModelScope.launch {
            _uiState.update { state ->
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
                        state.copy(
                            github = state.github.copy(
                                isStoppingCodespace = false,
                                isCloudShellSheetVisible = false,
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
        _uiState.update {
            it.copy(
                isTermuxInstalled = executionRuntimeManager.isTermuxInstalled(),
                hasTermuxPermission = executionRuntimeManager.hasTermuxRunCommandPermission()
            )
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

    /**
     * Builds a real [WriteApprovalData] diff payload from the local file on disk so tapping a
     * modified file in [GitHubBuildsScreen] opens our existing [ReviewEditScreen] cleanly.
     */
    suspend fun buildDiffReviewForFile(item: GitModifiedFileItem): WriteApprovalData? {
        val project = _uiState.value.activeProject ?: return null
        val (beforeText, diskText) = withContext(Dispatchers.IO) {
            val current = runCatching {
                workspaceFileManager.readFileText(project.workspacePath, item.relativePath)
            }.getOrNull() ?: return@withContext null
            val baseline = GitSyncBaselineStore.loadBaselineFileContent(
                context = appContext,
                projectId = project.id,
                relativePath = item.relativePath
            ).orEmpty()
            baseline to current
        } ?: return null

        val diff = UnifiedDiffEngine.generateDiff(beforeText, diskText)
        return WriteApprovalData(
            id = "git_diff_${item.relativePath}",
            filePath = item.relativePath,
            fileName = item.fileName,
            shortSummary = "Working tree diff · ${item.relativePath}",
            hunkLabel = diff.hunkCountLabel,
            beforeLines = diff.beforeLines,
            proposedLines = diff.proposedLines,
            unifiedLines = diff.unifiedLines,
            originalContent = beforeText,
            proposedContent = diskText,
            originalHash = diff.originalHash,
            explanation = "Local working tree snapshot ready for commit on ${_uiState.value.github.currentBranch}.",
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

    fun setThemeMode(mode: EditorThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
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
                    runCatching { child.deleteRecursively() }
                }
                val after = computeDirectoryBytes(appContext.cacheDir)
                (before - after).coerceAtLeast(0L)
            }
            val remaining = withContext(Dispatchers.IO) {
                computeDirectoryBytes(appContext.cacheDir)
            }
            _uiState.update {
                it.copy(
                    isClearingCache = false,
                    cacheSizeLabel = formatBytes(remaining),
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

    class Factory(
        private val appContext: Context,
        private val projectsRepository: ProjectsRepository,
        private val settingsRepository: SettingsRepository,
        private val secretVault: SecretVault,
        private val multiProviderAiClient: MultiProviderAiClient,
        private val gitHubApiClient: GitHubApiClient,
        private val authRepository: AuthRepository,
        private val executionRuntimeManager: ExecutionRuntimeManager,
        private val issueDao: IssueDao,
        private val workspaceFileManager: WorkspaceFileManager,
        private val workspaceCheckpointManager: WorkspaceCheckpointManager,
        private val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent>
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
                issueDao = issueDao,
                workspaceFileManager = workspaceFileManager,
                workspaceCheckpointManager = workspaceCheckpointManager,
                workspaceFileChanges = workspaceFileChanges
            ) as T
        }
    }
}
