package com.sidvean.codevean.feature.core

import android.app.Activity
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sidvean.codevean.core.data.auth.AuthOutcome
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.local.ChatMessageDao
import com.sidvean.codevean.core.data.local.ChatMessageEntity
import com.sidvean.codevean.core.data.local.ChatMessageWithDiffs
import com.sidvean.codevean.core.data.local.ChatSessionDao
import com.sidvean.codevean.core.data.local.ChatSessionEntity
import com.sidvean.codevean.core.data.local.MessageDiffDao
import com.sidvean.codevean.core.data.preferences.CloudQuotaServerSnapshot
import com.sidvean.codevean.core.data.preferences.CodeveanCloudQuota
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiGenerateRequest
import com.sidvean.codevean.core.data.remote.GeminiGenerationConfig
import com.sidvean.codevean.core.data.remote.GeminiInlineData
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GeminiStreamEvent
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.remote.WorkflowFailureLogReport
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.di.WorkspaceFileChangeEvent
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.core.engine.AgentPromptBuilder
import com.sidvean.codevean.feature.projects.ProjectsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * Production UDF ViewModel for Core AI (M3 Pass 2).
 * Coordinates session persistence, SSE streaming via [AgentEngine], and delegates
 * delta batching ([CoreStreamDeltaBuffer]), gate approvals ([CoreGateCoordinator]),
 * provider/quota state ([CoreProviderQuotaManager]), and prompt enrichment
 * ([CoreContextPromptBuilder]) to focused cohesive modules.
 */
class CoreViewModel(
    private val appContext: Context,
    private val projectsRepository: ProjectsRepository,
    private val chatSessionDao: ChatSessionDao,
    private val chatMessageDao: ChatMessageDao,
    private val workspaceFileManager: WorkspaceFileManager,
    private val workspaceCheckpointManager: WorkspaceCheckpointManager,
    private val settingsRepository: SettingsRepository,
    private val secretVault: SecretVault,
    private val multiProviderAiClient: MultiProviderAiClient,
    private val gitHubApiClient: GitHubApiClient,
    private val agentEngine: AgentEngine,
    private val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent>,
    private val authRepository: AuthRepository? = null,
    private val messageDiffDao: MessageDiffDao? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        CoreUiState(screenState = CoreScreenState.Loading)
    )
    val uiState: StateFlow<CoreUiState> = _uiState.asStateFlow()

    private val _composerInput = MutableStateFlow("")
    val composerInput: StateFlow<String> = _composerInput.asStateFlow()

    private var streamingJob: Job? = null
    private var milestoneSpecJob: Job? = null
    private var milestoneRunnerJob: Job? = null
    private val milestoneRunner = SequentialMilestoneRunner()
    private val milestoneContinuationStates = mutableMapOf<String, TurnContinuationState>()
    private var thinkingTimerJob: Job? = null
    private var activeStreamToken: String? = null
    private var activeStreamSessionId: String? = null
    private var activeStreamAssistantMsgId: String? = null
    private var sessionsObserverJob: Job? = null
    private var checkpointsObserverJob: Job? = null
    private var loadThreadJob: Job? = null
    private var lastSubmittedPrompt: String? = null
    private var observedProjectId: String? = null
    private var observedProvider: AiProvider? = null
    private var observedSettingsModelId: String? = null
    private var hasInitializedFirstThread: Boolean = false
    private val threadContinuationStates = mutableMapOf<String, TurnContinuationState>()
    private var pendingContinuationForNextSend: Boolean = false

    private val deltaBuffer = CoreStreamDeltaBuffer(scope = viewModelScope) { messageId, textToApply, thoughtToApply ->
        updateActiveMessage(messageId) { msg ->
            msg.copy(
                text = textToApply ?: msg.text,
                thoughtText = thoughtToApply ?: msg.thoughtText,
                isStreaming = if (textToApply != null) true else msg.isStreaming
            )
        }
    }

    private val gateCoordinator = CoreGateCoordinator(
        scope = viewModelScope,
        uiState = _uiState,
        projectsRepository = projectsRepository,
        workspaceFileManager = workspaceFileManager,
        workspaceCheckpointManager = workspaceCheckpointManager,
        workspaceFileChanges = workspaceFileChanges,
        onDiffStatusUpdated = { diffId, status ->
            val dao = messageDiffDao
            if (dao != null) {
                viewModelScope.launch(Dispatchers.IO) {
                    suspendRunCatching { dao.updateStatus(diffId, status.name) }
                }
            }
        }
    )

    private val providerQuotaManager = CoreProviderQuotaManager(
        scope = viewModelScope,
        uiState = _uiState,
        settingsRepository = settingsRepository,
        secretVault = secretVault,
        multiProviderAiClient = multiProviderAiClient
    )

    init {
        observeWorkspaceAndSettings()
        providerQuotaManager.observeCloudQuota()
        providerQuotaManager.observeSecretVaultChanges()
        providerQuotaManager.refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = true)
    }

    private fun observeWorkspaceAndSettings() {
        viewModelScope.launch {
            combine(
                projectsRepository.observeAllProjects(),
                settingsRepository.settingsFlow
            ) { projects, settings ->
                val activeProject = projects.firstOrNull { it.id == settings.activeWorkspaceId }
                    ?: projects.firstOrNull()
                Pair(activeProject, settings)
            }.collect { (project, settings) ->
                val name = project?.name ?: "No Workspace"
                val sanitizedPath = if (project != null) "~/${name.replace(" ", "")}" else "~/Workspace"
                val providerChanged = observedProvider != settings.selectedAiProvider
                val settingsModelChanged = observedSettingsModelId != settings.selectedModelId
                observedProvider = settings.selectedAiProvider
                observedSettingsModelId = settings.selectedModelId

                _uiState.update { current ->
                    val candidateModels = if (providerChanged) {
                        settings.selectedAiProvider.fallbackModels()
                    } else {
                        current.availableModels
                    }
                    val syncedModel = if (providerChanged || settingsModelChanged) {
                        candidateModels.firstOrNull { it.id == settings.selectedModelId }
                            ?: CoreModelOption(
                                id = settings.selectedModelId,
                                displayName = settings.selectedModelId,
                                contextWindowTokens = if (settings.selectedAiProvider == AiProvider.CODEVEAN_CLOUD) {
                                    AiProvider.CODEVEAN_CLOUD_CONTEXT_WINDOW_TOKENS
                                } else {
                                    200_000
                                },
                                description = "Selected ${settings.selectedAiProvider.shortLabel} model"
                            )
                    } else {
                        current.selectedModel
                    }
                    current.copy(
                        activeWorkspaceId = project?.id,
                        activeWorkspacePath = project?.workspacePath,
                        activeWorkspaceTemplate = project?.template?.label ?: "Local",
                        activeWorkspaceRemoteSlug = project?.remoteSlug,
                        activeWorkspaceBranch = project?.branch?.ifBlank { "main" } ?: "main",
                        workspaceName = name,
                        workspacePathLabel = sanitizedPath,
                        selectedProvider = settings.selectedAiProvider,
                        enabledExtraProviders = settings.coreEnabledExtraProviders,
                        customBaseUrl = settings.customProviderBaseUrl,
                        availableModels = candidateModels,
                        permissionMode = settings.defaultPermissionMode,
                        selectedModel = syncedModel,
                        aiEffortLevel = settings.aiEffortLevel,
                        showThinking = settings.showThinking
                    )
                }

                if (providerChanged) {
                    providerQuotaManager.refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = true)
                    if (settings.selectedAiProvider == AiProvider.GITHUB_COPILOT) {
                        providerQuotaManager.refreshCopilotUsage(force = false)
                    }
                }

                val nextProjectId = project?.id
                if (nextProjectId != observedProjectId) {
                    val wasInitialAttach = observedProjectId == null && !hasInitializedFirstThread
                    observedProjectId = nextProjectId
                    hasInitializedFirstThread = false
                    gateCoordinator.clearSessionAllowedCommands()
                    loadThreadJob?.cancel()
                    loadThreadJob = null
                    if (!wasInitialAttach) {
                        stopStreaming()
                        _uiState.update {
                            it.copy(
                                activeThreadId = null,
                                activeMessages = emptyList(),
                                activeThreadTokenCount = 0,
                                activeReviewWriteId = null,
                                customReviewWriteApproval = null,
                                isReviewSideBySideOverride = null,
                                learnState = LearnWalkthroughState(),
                                isCheckpointsSheetVisible = false,
                                inlineError = null
                            )
                        }
                    }
                    if (nextProjectId != null) {
                        observeProjectSessions(nextProjectId)
                        observeProjectCheckpoints(nextProjectId)
                    } else {
                        sessionsObserverJob?.cancel()
                        checkpointsObserverJob?.cancel()
                        _uiState.update {
                            it.copy(
                                screenState = CoreScreenState.Empty,
                                threads = emptyList(),
                                activeThreadId = null,
                                activeMessages = emptyList(),
                                activeThreadTokenCount = 0,
                                checkpoints = emptyList()
                            )
                        }
                    }
                }
            }
        }
    }

    private fun observeProjectCheckpoints(projectId: String) {
        checkpointsObserverJob?.cancel()
        checkpointsObserverJob = viewModelScope.launch {
            workspaceCheckpointManager.observeCheckpoints(projectId).collect { list ->
                _uiState.update { it.copy(checkpoints = list) }
            }
        }
    }

    private fun observeProjectSessions(projectId: String) {
        sessionsObserverJob?.cancel()
        sessionsObserverJob = viewModelScope.launch {
            chatSessionDao.observeByProject(projectId).collect { entities ->
                val currentActiveId = _uiState.value.activeThreadId
                val tokenSumsBySession = suspendRunCatching {
                    chatMessageDao.sumTokensByProject(projectId)
                        .associate { it.sessionId to it.totalTokens }
                }.getOrDefault(emptyMap())
                val threads = entities.map { entity ->
                    entity.toCoreThread(tokenCount = tokenSumsBySession[entity.id] ?: 0)
                }

                _uiState.update { state ->
                    val nextScreenState = when {
                        state.isStreaming -> CoreScreenState.Content
                        state.activeMessages.isNotEmpty() -> CoreScreenState.Content
                        threads.isEmpty() -> CoreScreenState.Empty
                        state.screenState is CoreScreenState.Loading -> CoreScreenState.Empty
                        else -> state.screenState
                    }
                    state.copy(
                        threads = threads,
                        screenState = nextScreenState
                    )
                }

                // Auto-select most recent persisted thread on cold start if one exists
                if (!hasInitializedFirstThread) {
                    hasInitializedFirstThread = true
                    val first = threads.firstOrNull()
                    if (first != null && currentActiveId == null) {
                        loadThreadFromRoom(first.id)
                    } else if (first == null) {
                        _uiState.update { it.copy(screenState = CoreScreenState.Empty) }
                    }
                }
            }
        }
    }

    private fun loadThreadFromRoom(sessionId: String) {
        loadThreadJob?.cancel()
        loadThreadJob = viewModelScope.launch {
            val loadedPairs = withContext(Dispatchers.IO) {
                val rows = suspendRunCatching { chatMessageDao.getWithDiffsBySessionOnce(sessionId) }
                    .getOrDefault(emptyList())
                rows.map { row ->
                    val restoredDiffs = row.diffs.map { diffEntity ->
                        MessageDiffStorageHelper.fromEntity(diffEntity, appContext.filesDir)
                    }
                    row.message.toCoreMessage(restoredDiffs) to row.message.tokenCount
                }
            }
            val messages = loadedPairs.map { it.first }
            val tokens = loadedPairs.sumOf { it.second }
            val session = _uiState.value.threads.firstOrNull { it.id == sessionId }
            val matchingModel = session?.modelId?.let { id ->
                _uiState.value.availableModels.firstOrNull { it.id == id }
            }

            _uiState.update { state ->
                state.copy(
                    activeThreadId = sessionId,
                    activeMessages = messages,
                    activeThreadTokenCount = tokens,
                    selectedModel = matchingModel ?: state.selectedModel,
                    screenState = if (messages.isEmpty()) CoreScreenState.Empty else CoreScreenState.Content,
                    inlineError = null,
                    activeReviewWriteId = messages.asReversed().firstNotNullOfOrNull { it.allWriteApprovals.lastOrNull()?.id },
                    customReviewWriteApproval = null
                )
            }
        }
    }

    fun syncActiveEditorContext(relativePath: String?, diagnosticMessage: String?) {
        _uiState.update { state ->
            state.copy(
                activeFilePath = relativePath,
                activeFileName = relativePath?.substringAfterLast('/').orEmpty(),
                activeDiagnosticMessage = diagnosticMessage
            )
        }
    }

    fun refreshLocalApiKeyStatus(fetchModelsIfKeyPresent: Boolean = false) =
        providerQuotaManager.refreshLocalApiKeyStatus(fetchModelsIfKeyPresent)

    fun refreshAvailableModels() =
        providerQuotaManager.refreshAvailableModels()

    fun refreshCopilotUsage(force: Boolean = false) =
        providerQuotaManager.refreshCopilotUsage(force)

    fun selectProvider(provider: AiProvider) {
        if (provider == _uiState.value.selectedProvider) return
        viewModelScope.launch {
            settingsRepository.setSelectedAiProvider(provider, resetModelToDefault = true)
        }
    }

    fun saveCustomBaseUrl(baseUrl: String) =
        providerQuotaManager.saveCustomBaseUrl(baseUrl)

    fun saveLocalApiKey(rawKey: String) =
        providerQuotaManager.saveLocalApiKey(rawKey)

    fun clearLocalApiKey() =
        providerQuotaManager.clearLocalApiKey()

    fun onComposerInputChanged(input: String) {
        _composerInput.value = input
    }

    fun toggleAttachmentChipsRow() {
        openAttachmentSheet()
    }

    fun openAttachmentSheet() {
        val ghConnected = secretVault.hasGitHubToken()
        _uiState.update {
            it.copy(
                isAttachmentSheetVisible = true,
                isGitHubConnected = ghConnected
            )
        }
    }

    fun dismissAttachmentSheet() {
        _uiState.update { it.copy(isAttachmentSheetVisible = false) }
    }

    fun loadGitHubReposForAttachment() {
        val ghConnected = secretVault.hasGitHubToken()
        if (!ghConnected) {
            _uiState.update {
                it.copy(
                    isGitHubConnected = false,
                    isLoadingGitHubRepos = false,
                    gitHubReposError = "Connect GitHub in Tools -> GitHub & builds first."
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isGitHubConnected = true,
                    isLoadingGitHubRepos = true,
                    gitHubReposError = null
                )
            }
            gitHubApiClient.listUserRepos()
                .onSuccess { repos ->
                    _uiState.update {
                        it.copy(
                            isLoadingGitHubRepos = false,
                            gitHubRepos = repos,
                            gitHubReposError = null
                        )
                    }
                }
                .onFailure { err ->
                    val message = (err as? GitHubApiException)?.userMessage
                        ?: err.message
                        ?: "Unable to load GitHub repositories."
                    _uiState.update {
                        it.copy(
                            isLoadingGitHubRepos = false,
                            gitHubReposError = message
                        )
                    }
                }
        }
    }

    fun attachImageUri(uri: Uri, fromCamera: Boolean) {
        val kind = if (fromCamera) CoreAttachmentKind.CAMERA else CoreAttachmentKind.PHOTO
        viewModelScope.launch {
            _uiState.update { it.copy(isAttachingItem = true) }
            CoreAttachmentProcessor.processImageUri(appContext, uri, kind)
                .onSuccess { attachment ->
                    _uiState.update { state ->
                        val updated = (state.pendingAttachments + attachment).takeLast(MAX_PENDING_ATTACHMENTS)
                        state.copy(
                            pendingAttachments = updated,
                            isAttachingItem = false,
                            statusMessage = "Attached ${attachment.displayName}"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isAttachingItem = false,
                            statusMessage = err.message ?: "Could not attach image."
                        )
                    }
                }
        }
    }

    fun attachDocumentUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAttachingItem = true) }
            CoreAttachmentProcessor.processDocumentUri(appContext, uri)
                .onSuccess { attachment ->
                    _uiState.update { state ->
                        val updated = (state.pendingAttachments + attachment).takeLast(MAX_PENDING_ATTACHMENTS)
                        state.copy(
                            pendingAttachments = updated,
                            isAttachingItem = false,
                            statusMessage = "Attached ${attachment.displayName}"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isAttachingItem = false,
                            statusMessage = err.message ?: "Could not read selected file."
                        )
                    }
                }
        }
    }

    fun attachGitHubRepo(repo: GitHubRepoDto) {
        val parts = repo.fullName.split('/')
        if (parts.size != 2) return
        val owner = parts[0]
        val repoName = parts[1]

        _uiState.update {
            it.copy(
                isAttachmentSheetVisible = false,
                isAttachingItem = true
            )
        }
        viewModelScope.launch {
            gitHubApiClient.fetchRepoContextSummary(
                owner = owner,
                repo = repoName,
                branch = repo.defaultBranch,
                description = repo.description,
                language = repo.language
            ).onSuccess { summary ->
                val attachment = ComposerAttachment(
                    id = "att_${UUID.randomUUID()}",
                    kind = CoreAttachmentKind.GITHUB_REPO,
                    displayName = repo.fullName,
                    subtitle = repo.defaultBranch,
                    mimeType = "text/plain",
                    textContent = summary
                )
                _uiState.update { state ->
                    val deduped = state.pendingAttachments.filterNot {
                        it.kind == CoreAttachmentKind.GITHUB_REPO && it.displayName == repo.fullName
                    }
                    state.copy(
                        pendingAttachments = (deduped + attachment).takeLast(MAX_PENDING_ATTACHMENTS),
                        isAttachingItem = false,
                        statusMessage = "Attached GitHub repo ${repo.fullName}"
                    )
                }
            }.onFailure { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Failed to fetch repository context."
                _uiState.update {
                    it.copy(
                        isAttachingItem = false,
                        statusMessage = msg
                    )
                }
            }
        }
    }

    fun removePendingAttachment(attachmentId: String) {
        _uiState.update { state ->
            state.copy(
                pendingAttachments = state.pendingAttachments.filterNot { it.id == attachmentId }
            )
        }
    }

    fun reportAttachmentStatus(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun toggleContextChip(chip: ComposerContextChip) {
        _uiState.update { state ->
            val updated = if (chip in state.selectedContextChips) {
                state.selectedContextChips - chip
            } else {
                state.selectedContextChips + chip
            }
            state.copy(selectedContextChips = updated)
        }
    }

    fun onDrawerSearchQueryChanged(query: String) {
        _uiState.update { it.copy(drawerSearchQuery = query) }
    }

    fun startNewChat() {
        stopStreaming()
        loadThreadJob?.cancel()
        loadThreadJob = null
        _composerInput.value = ""
        _uiState.update { state ->
            state.copy(
                activeThreadId = null,
                activeMessages = emptyList(),
                activeThreadTokenCount = 0,
                screenState = CoreScreenState.Empty,
                inlineError = null,
                editingUserMessageId = null,
                selectedContextChips = emptySet(),
                pendingAttachments = emptyList(),
                activeReviewWriteId = null,
                customReviewWriteApproval = null,
                isReviewSideBySideOverride = null,
                learnState = LearnWalkthroughState(),
                isCheckpointsSheetVisible = false,
                activePlanSteps = emptyList(),
                isGeneratingMilestoneSpec = false,
                editingMilestoneSpecId = null,
                activeMilestoneRunSpecId = null
            )
        }
    }

    fun selectThread(threadId: String) {
        stopStreaming()
        _uiState.update {
            it.copy(
                editingUserMessageId = null,
                activePlanSteps = emptyList(),
                editingMilestoneSpecId = null,
                activeMilestoneRunSpecId = null
            )
        }
        loadThreadFromRoom(threadId)
    }

    fun openModelPermissionsSheet() {
        val provider = _uiState.value.selectedProvider
        val hasKey = providerQuotaManager.hasProviderCredential(provider)
        providerQuotaManager.refreshLocalApiKeyStatus(
            fetchModelsIfKeyPresent = hasKey && _uiState.value.availableModels == provider.fallbackModels()
        )
        _uiState.update { it.copy(isModelSheetVisible = true) }
    }

    fun dismissModelPermissionsSheet() {
        _uiState.update {
            it.copy(
                isModelSheetVisible = false,
                pendingResumeAfterModelSwitch = false
            )
        }
    }

    fun selectModel(model: CoreModelOption) {
        viewModelScope.launch {
            settingsRepository.setSelectedModelId(model.id)
        }
        val shouldResume = _uiState.value.pendingResumeAfterModelSwitch
        _uiState.update {
            it.copy(
                selectedModel = model,
                isModelSheetVisible = if (shouldResume) false else it.isModelSheetVisible,
                pendingResumeAfterModelSwitch = false
            )
        }
        if (shouldResume) {
            retryAndResume()
        }
    }

    fun toggleAutoContinueEnabled() {
        val current = _uiState.value
        if (current.selectedProvider == AiProvider.CODEVEAN_CLOUD) {
            _uiState.update { it.copy(autoContinueEnabled = false) }
            return
        }
        _uiState.update { it.copy(autoContinueEnabled = !it.autoContinueEnabled) }
    }

    fun openModelPickerForResume() {
        _uiState.update { it.copy(pendingResumeAfterModelSwitch = true) }
        openModelPermissionsSheet()
    }

    fun retryAndResume() {
        recoverStaleStreamIfNeeded()
        val snapshot = _uiState.value
        if (snapshot.isStreaming || activeStreamToken != null) return
        val activeSpecId = snapshot.activeMilestoneRunSpecId
        if (activeSpecId != null) {
            val pausedSpec = findMilestoneSpec(activeSpecId)
            if (pausedSpec != null && pausedSpec.runState != MilestoneRunState.COMPLETED) {
                _uiState.update {
                    it.copy(
                        inlineError = null,
                        pendingPauseReason = null,
                        pendingResumeAfterModelSwitch = false
                    )
                }
                runMilestoneBuildInternal(activeSpecId)
                return
            }
        }
        val threadKey = snapshot.activeThreadId ?: "__ephemeral__"
        val preserved = threadContinuationStates[threadKey] ?: snapshot.pendingContinuationState
        if (preserved != null) {
            threadContinuationStates[threadKey] = preserved
            _uiState.update {
                it.copy(
                    inlineError = null,
                    pendingPauseReason = null,
                    pendingResumeAfterModelSwitch = false
                )
            }
            pendingContinuationForNextSend = true
            sendQuickPrompt(CONTINUE_AGENT_TURN_PROMPT)
        } else {
            retryAfterError()
        }
    }

    fun selectPermissionMode(mode: CorePermissionMode) {
        viewModelScope.launch {
            settingsRepository.setDefaultPermissionMode(mode)
        }
        _uiState.update { it.copy(permissionMode = mode) }
    }

    fun setAiEffortLevel(level: AiEffortLevel) {
        viewModelScope.launch {
            settingsRepository.setAiEffortLevel(level)
        }
        _uiState.update { it.copy(aiEffortLevel = level) }
    }

    fun setShowThinking(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowThinking(enabled)
        }
        _uiState.update { it.copy(showThinking = enabled) }
    }

    fun updateSplitRatio(deltaFraction: Float) {
        _uiState.update { state ->
            state.copy(splitRatio = (state.splitRatio + deltaFraction).coerceIn(0.28f, 0.74f))
        }
    }

    fun openReviewForWriteGate(writeGateId: String?) {
        _uiState.update { state ->
            state.copy(
                activeReviewWriteId = writeGateId ?: state.latestWriteApproval?.id,
                customReviewWriteApproval = null,
                isReviewSideBySideOverride = null
            )
        }
    }

    fun openReviewForCustomDiff(writeApproval: WriteApprovalData) {
        _uiState.update { state ->
            state.copy(
                activeReviewWriteId = writeApproval.id,
                customReviewWriteApproval = writeApproval,
                isReviewSideBySideOverride = null
            )
        }
    }

    fun toggleReviewDiffLayout(currentlySideBySide: Boolean) {
        _uiState.update { it.copy(isReviewSideBySideOverride = !currentlySideBySide) }
    }

    fun toggleInlineDiffExpanded(writeGateId: String) =
        gateCoordinator.toggleInlineDiffExpanded(writeGateId)

    fun acceptWriteApproval(writeGateId: String, editedProposedLines: List<String>? = null) =
        gateCoordinator.acceptWriteApproval(writeGateId, editedProposedLines)

    fun rejectWriteApproval(writeGateId: String) =
        gateCoordinator.rejectWriteApproval(writeGateId)

    fun approveExecuteCommand(executeGateId: String, allowForSession: Boolean) =
        gateCoordinator.approveExecuteCommand(executeGateId, allowForSession)

    fun denyExecuteCommand(executeGateId: String) =
        gateCoordinator.denyExecuteCommand(executeGateId)

    fun openLearnModeForWriteGate(writeGateId: String? = null) {
        val gate = if (writeGateId != null) {
            gateCoordinator.findWriteApproval(writeGateId)
        } else {
            _uiState.value.latestWriteApproval
        }
        val steps = if (gate != null) {
            listOf(
                LearnStep(
                    index = 0,
                    label = "STEP 01",
                    title = "Inspect ${gate.fileName}",
                    explanation = gate.explanation.ifBlank {
                        "Core inspected ${gate.filePath} and computed a ${gate.shortSummary} unified diff against the current file on disk."
                    }
                ),
                LearnStep(
                    index = 1,
                    label = "STEP 02",
                    title = "Review proposed hunk",
                    explanation = "Verify the exact lines added or removed before committing atomically to disk.",
                    diffLines = gate.unifiedLines.take(24)
                ),
                LearnStep(
                    index = 2,
                    label = "STEP 03",
                    title = "Confirm gate safety",
                    explanation = "UnifiedDiffEngine checks the SHA-256 hash of ${gate.fileName} before writing so external edits are never overwritten silently.",
                    checkpointQuiz = QuizSpec(
                        question = "What does UnifiedDiffEngine do if ${gate.fileName} changed on disk after Core proposed this edit?",
                        options = listOf(
                            "Overwrites the file silently",
                            "Aborts with a patch-conflict error without modifying disk",
                            "Deletes the file and recreates it"
                        ),
                        correctIndex = 1,
                        explanation = "applyPatchSafely compares the current SHA-256 hash against the proposal's expected hash and refuses to overwrite conflicting disk edits."
                    )
                )
            )
        } else {
            listOf(
                LearnStep(
                    index = 0,
                    label = "STEP 01",
                    title = "No pending diff yet",
                    explanation = "Ask Core to inspect or refactor a file in ${_uiState.value.workspaceName} to walk through its proposed diff step by step."
                )
            )
        }
        _uiState.update {
            it.copy(
                learnState = LearnWalkthroughState(
                    sourceWriteGateId = gate?.id,
                    isPauseEnabled = it.learnState.isPauseEnabled,
                    currentStepIndex = 0,
                    steps = steps
                )
            )
        }
    }

    fun toggleLearnPause(enabled: Boolean) {
        _uiState.update { state ->
            state.copy(learnState = state.learnState.copy(isPauseEnabled = enabled))
        }
    }

    fun nextLearnStep() {
        _uiState.update { state ->
            val maxIndex = (state.learnState.steps.size - 1).coerceAtLeast(0)
            val next = (state.learnState.currentStepIndex + 1).coerceAtMost(maxIndex)
            state.copy(learnState = state.learnState.copy(currentStepIndex = next))
        }
    }

    fun previousLearnStep() {
        _uiState.update { state ->
            val prev = (state.learnState.currentStepIndex - 1).coerceAtLeast(0)
            state.copy(learnState = state.learnState.copy(currentStepIndex = prev))
        }
    }

    fun selectLearnStep(index: Int) {
        _uiState.update { state ->
            val clamped = index.coerceIn(0, (state.learnState.steps.size - 1).coerceAtLeast(0))
            state.copy(learnState = state.learnState.copy(currentStepIndex = clamped))
        }
    }

    fun sendQuickPrompt(prompt: String) {
        _composerInput.value = prompt
        sendMessage()
    }

    /**
     * One-tap seamless continuation when an agent turn pauses at a milestone or time budget.
     */
    fun continueAgentTurn() {
        continueAgentTurnInternal(isAutoContinue = false)
    }

    private fun continueAgentTurnInternal(isAutoContinue: Boolean) {
        recoverStaleStreamIfNeeded()
        val stateSnapshot = _uiState.value
        if (stateSnapshot.isStreaming || activeStreamToken != null) return
        _uiState.update {
            it.copy(
                editingUserMessageId = null,
                inlineError = null,
                pendingPauseReason = null,
                pendingResumeAfterModelSwitch = false,
                autoContinueSegmentsUsed = if (isAutoContinue) {
                    it.autoContinueSegmentsUsed + 1
                } else {
                    0
                }
            )
        }
        pendingContinuationForNextSend = true
        sendQuickPrompt(CONTINUE_AGENT_TURN_PROMPT)
    }

    /**
     * One-tap cross-feature entry point from Weave (Problems tab, failed Run & Build, or editor text selection).
     */
    fun launchContextualPrompt(prompt: String, autoSend: Boolean = true) {
        _composerInput.value = prompt
        if (autoSend) {
            sendMessage()
        }
    }

    /**
     * Pre-populates and submits a structured diagnosis & fix request to Core for a failed
     * GitHub Actions workflow run ([report]). Never includes raw tokens or credentials.
     */
    fun diagnoseWorkflowFailure(
        report: WorkflowFailureLogReport,
        autoSend: Boolean = true
    ) {
        val prompt = buildWorkflowFailureDiagnosisPrompt(report)
        launchContextualPrompt(prompt = prompt, autoSend = autoSend)
    }

    fun openCheckpointsSheet() {
        _uiState.update { it.copy(isCheckpointsSheetVisible = true) }
    }

    fun dismissCheckpointsSheet() {
        _uiState.update { it.copy(isCheckpointsSheetVisible = false) }
    }

    fun restoreCheckpoint(checkpointId: String) {
        val workspacePath = _uiState.value.activeWorkspacePath ?: return
        val projectId = _uiState.value.activeWorkspaceId
        viewModelScope.launch {
            workspaceCheckpointManager.restoreCheckpoint(
                checkpointId = checkpointId,
                workspacePath = workspacePath,
                projectId = projectId
            ).onSuccess { restoredPaths ->
                restoredPaths.forEach { relPath ->
                    workspaceFileChanges.emit(WorkspaceFileChangeEvent(workspacePath, relPath))
                }
                _uiState.update {
                    it.copy(
                        isCheckpointsSheetVisible = false,
                        statusMessage = "Restored ${restoredPaths.size} file(s) from checkpoint."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusMessage = err.message ?: "Could not restore checkpoint.")
                }
            }
        }
    }

    fun deleteCheckpoint(checkpointId: String) {
        viewModelScope.launch {
            workspaceCheckpointManager.deleteCheckpoint(checkpointId)
            _uiState.update { it.copy(statusMessage = "Deleted checkpoint.") }
        }
    }

    fun dismissInlineError() {
        _uiState.update { it.copy(inlineError = null) }
    }

    fun startEditingUserMessage(userMessageId: String) {
        recoverStaleStreamIfNeeded()
        val state = _uiState.value
        if (state.isStreaming || activeStreamToken != null) return
        val target = state.activeMessages.firstOrNull {
            it.id == userMessageId && it.role == CoreMessageRole.USER
        } ?: return
        _composerInput.value = target.text
        _uiState.update {
            it.copy(
                editingUserMessageId = target.id,
                inlineError = null
            )
        }
    }

    fun cancelEditingUserMessage() {
        if (_uiState.value.editingUserMessageId != null) {
            _composerInput.value = ""
        }
        _uiState.update { state ->
            if (state.editingUserMessageId != null) {
                state.copy(editingUserMessageId = null)
            } else {
                state
            }
        }
    }

    /**
     * True in-place regeneration: removes the targeted assistant turn (and any subsequent turns
     * if regenerating an earlier message) from both UI state and Room while preserving the
     * preceding user prompt bubble, then streams a fresh assistant response in place.
     */
    fun regenerateAssistantMessage(assistantMessageId: String) {
        recoverStaleStreamIfNeeded()
        val stateSnapshot = _uiState.value
        if (stateSnapshot.isStreaming || activeStreamToken != null) return
        val messages = stateSnapshot.activeMessages
        val assistantIdx = messages.indexOfFirst {
            it.id == assistantMessageId && it.role == CoreMessageRole.ASSISTANT
        }
        if (assistantIdx < 0) return

        var userIdx = -1
        for (i in assistantIdx - 1 downTo 0) {
            if (messages[i].role == CoreMessageRole.USER) {
                userIdx = i
                break
            }
        }
        if (userIdx < 0) return

        val promptMessage = messages[userIdx]
        val promptText = promptMessage.text.trim()
        if (promptText.isEmpty()) return

        val removedIds = messages.subList(userIdx + 1, messages.size).map { it.id }
        val keptMessages = messages.subList(0, userIdx + 1)

        executePromptTurn(
            stateSnapshot = stateSnapshot,
            rawInput = promptText,
            attachments = emptyList(),
            selectedChips = emptySet(),
            reuseExistingUserMessage = promptMessage,
            preTruncatedMessages = keptMessages,
            removedMessageIds = removedIds
        )
    }

    fun sendMessage() {
        recoverStaleStreamIfNeeded()
        val stateSnapshot = _uiState.value
        val rawInput = _composerInput.value.trim()
        val attachments = stateSnapshot.pendingAttachments
        if ((rawInput.isEmpty() && attachments.isEmpty()) ||
            stateSnapshot.isStreaming ||
            activeStreamToken != null
        ) {
            return
        }

        val editingId = stateSnapshot.editingUserMessageId
        val editIdx = if (editingId != null) {
            stateSnapshot.activeMessages.indexOfFirst {
                it.id == editingId && it.role == CoreMessageRole.USER
            }
        } else {
            -1
        }

        val preTruncated = if (editIdx >= 0) {
            stateSnapshot.activeMessages.subList(0, editIdx)
        } else {
            null
        }
        val removedIds = if (editIdx >= 0) {
            stateSnapshot.activeMessages.subList(editIdx, stateSnapshot.activeMessages.size).map { it.id }
        } else {
            emptyList()
        }

        executePromptTurn(
            stateSnapshot = stateSnapshot,
            rawInput = rawInput,
            attachments = attachments,
            selectedChips = stateSnapshot.selectedContextChips,
            reuseExistingUserMessage = null,
            preTruncatedMessages = preTruncated,
            removedMessageIds = removedIds
        )
    }

    /**
     * Phase 15 "Make Prompt": runs ONE fast, tool-free LLM call grounded in the workspace file
     * list + active file + user's prompt to emit a 2–4 milestone build spec card inside Core.
     */
    fun generateMilestoneSpec() {
        val snapshot = _uiState.value
        val rawInput = _composerInput.value.trim()
        if (!shouldShowMakePromptPill(
                input = rawInput,
                isStreaming = snapshot.isStreaming,
                isGeneratingSpec = snapshot.isGeneratingMilestoneSpec,
                permissionMode = snapshot.permissionMode
            )
        ) {
            return
        }
        val activeProvider = snapshot.selectedProvider
        val hasCredential = providerQuotaManager.hasProviderCredential(activeProvider)
        if (!hasCredential && activeProvider != AiProvider.CODEVEAN_CLOUD) {
            _uiState.update {
                it.copy(
                    statusMessage = "Add a ${activeProvider.shortLabel} credential before planning milestones."
                )
            }
            return
        }

        _uiState.update { it.copy(isGeneratingMilestoneSpec = true, inlineError = null) }
        milestoneSpecJob?.cancel()
        milestoneSpecJob = viewModelScope.launch {
            var topFiles: List<String> = emptyList()
            try {
                val workspacePath = snapshot.activeWorkspacePath
                topFiles = if (!workspacePath.isNullOrBlank()) {
                    withContext(Dispatchers.IO) {
                        suspendRunCatching {
                            workspaceFileManager.listWorkspaceTree(workspacePath)
                                .filter { !it.isDirectory }
                                .map { it.relativePath }
                                .take(30)
                        }.getOrDefault(emptyList())
                    }
                } else {
                    emptyList()
                }

                val specPrompt = AgentPromptBuilder.buildMilestoneSpecPrompt(
                    rawUserPrompt = rawInput,
                    workspaceName = snapshot.workspaceName,
                    projectTemplate = snapshot.activeWorkspaceTemplate,
                    activeFilePath = snapshot.activeFilePath,
                    topWorkspaceFiles = topFiles
                )
                val sessionId = ensureActiveSessionPersisted(rawInput, snapshot)
                val collected = StringBuilder()
                val request = GeminiGenerateRequest(
                    contents = listOf(
                        GeminiContent(
                            role = "user",
                            parts = listOf(GeminiPart(text = specPrompt))
                        )
                    ),
                    tools = emptyList(),
                    generationConfig = GeminiGenerationConfig(
                        temperature = 0.2,
                        maxOutputTokens = 1500
                    )
                )

                multiProviderAiClient.streamGenerateContent(
                    provider = activeProvider,
                    modelId = snapshot.selectedModel.id,
                    requestPayload = request,
                    customBaseUrl = snapshot.customBaseUrl.takeIf { it.isNotBlank() },
                    enableThinking = false,
                    effortLevel = AiEffortLevel.STANDARD,
                    sessionId = sessionId
                ).collect { event ->
                    when (event) {
                        is GeminiStreamEvent.TextChunk -> collected.append(event.text)
                        else -> Unit
                    }
                }

                val spec = MilestoneSpecParser.parse(
                    rawText = collected.toString(),
                    rawUserPrompt = rawInput,
                    topWorkspaceFiles = topFiles
                )
                appendMilestoneSpecMessage(sessionId = sessionId, rawInput = rawInput, spec = spec)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                val sessionId = _uiState.value.activeThreadId
                val fallback = MilestoneSpecParser.buildFallbackSpec(
                    rawUserPrompt = rawInput,
                    topWorkspaceFiles = topFiles
                )
                appendMilestoneSpecMessage(sessionId = sessionId, rawInput = rawInput, spec = fallback)
                _uiState.update {
                    it.copy(
                        statusMessage = err.message?.take(90)
                            ?: "Created a safe 2-milestone fallback plan."
                    )
                }
            } finally {
                _uiState.update { it.copy(isGeneratingMilestoneSpec = false) }
                milestoneSpecJob = null
            }
        }
    }

    private suspend fun appendMilestoneSpecMessage(
        sessionId: String?,
        rawInput: String,
        spec: MilestoneSpec
    ) {
        val nowMs = System.currentTimeMillis()
        val userMsg = CoreMessage(
            id = "user_${UUID.randomUUID()}",
            role = CoreMessageRole.USER,
            text = rawInput,
            timestampLabel = formatTimeShort(nowMs)
        )
        val assistantMsg = CoreMessage(
            id = "ai_${UUID.randomUUID()}",
            role = CoreMessageRole.ASSISTANT,
            text = "Built a ${spec.milestones.size}-milestone plan: **${spec.title}**. Review or edit below, then tap **Start Build**.",
            timestampLabel = formatTimeShort(nowMs),
            milestoneSpec = spec
        )
        _composerInput.value = ""
        _uiState.update { state ->
            state.copy(
                activeThreadId = sessionId ?: state.activeThreadId,
                activeMessages = state.activeMessages + userMsg + assistantMsg,
                screenState = CoreScreenState.Content,
                activePlanSteps = spec.toCorePlanSteps(),
                isGeneratingMilestoneSpec = false
            )
        }
        if (sessionId != null) {
            suspendRunCatching {
                withContext(Dispatchers.IO) {
                    chatMessageDao.insert(
                        ChatMessageEntity(
                            id = userMsg.id,
                            sessionId = sessionId,
                            role = ROLE_USER,
                            content = rawInput,
                            createdAt = nowMs,
                            tokenCount = estimateTokens(rawInput)
                        )
                    )
                    chatMessageDao.insert(
                        ChatMessageEntity(
                            id = assistantMsg.id,
                            sessionId = sessionId,
                            role = ROLE_ASSISTANT,
                            content = assistantMsg.text,
                            createdAt = nowMs + 1L,
                            tokenCount = estimateTokens(assistantMsg.text)
                        )
                    )
                    chatSessionDao.touch(sessionId, nowMs + 1L)
                }
            }
        }
    }

    private fun findMilestoneSpec(specId: String): MilestoneSpec? =
        _uiState.value.activeMessages.firstNotNullOfOrNull { msg ->
            msg.milestoneSpec?.takeIf { it.id == specId }
        }

    private fun updateMilestoneSpecInUi(updated: MilestoneSpec, syncPlanCard: Boolean = true) {
        _uiState.update { state ->
            val updatedMessages = state.activeMessages.map { msg ->
                if (msg.milestoneSpec?.id == updated.id) {
                    msg.copy(milestoneSpec = updated)
                } else {
                    msg
                }
            }
            val nextPlanSteps = if (syncPlanCard &&
                (state.activeMilestoneRunSpecId == updated.id || state.activeMilestoneRunSpecId == null)
            ) {
                updated.toCorePlanSteps()
            } else {
                state.activePlanSteps
            }
            state.copy(
                activeMessages = updatedMessages,
                activePlanSteps = nextPlanSteps
            )
        }
    }

    fun openMilestoneEditor(specId: String) {
        if (findMilestoneSpec(specId) == null) return
        _uiState.update { it.copy(editingMilestoneSpecId = specId) }
    }

    fun dismissMilestoneEditor() {
        _uiState.update { it.copy(editingMilestoneSpecId = null) }
    }

    fun saveMilestoneEdits(specId: String, updatedMilestones: List<MilestoneItem>) {
        val current = findMilestoneSpec(specId) ?: return
        val cleaned = updatedMilestones
            .mapIndexed { idx, item ->
                item.copy(
                    id = item.id.ifBlank { "m${idx + 1}" },
                    title = item.title.trim().ifBlank { "Milestone ${idx + 1}" },
                    prompt = item.prompt.trim().ifBlank { item.title.trim() }
                )
            }
            .take(MILESTONE_SPEC_MAX_COUNT)
        if (cleaned.isEmpty()) return
        val nextIndex = current.currentMilestoneIndex.coerceIn(0, cleaned.lastIndex)
        val updatedSpec = current.copy(
            milestones = cleaned,
            currentMilestoneIndex = nextIndex
        )
        updateMilestoneSpecInUi(updatedSpec)
        _uiState.update { it.copy(editingMilestoneSpecId = null) }
    }

    fun dismissMilestoneSpec(specId: String) {
        if (_uiState.value.activeMilestoneRunSpecId == specId) {
            stopStreaming()
        }
        milestoneContinuationStates.remove(specId)
        _uiState.update { state ->
            val updatedMessages = state.activeMessages.map { msg ->
                if (msg.milestoneSpec?.id == specId) {
                    msg.copy(milestoneSpec = null)
                } else {
                    msg
                }
            }
            state.copy(
                activeMessages = updatedMessages,
                editingMilestoneSpecId = if (state.editingMilestoneSpecId == specId) null else state.editingMilestoneSpecId,
                activeMilestoneRunSpecId = if (state.activeMilestoneRunSpecId == specId) null else state.activeMilestoneRunSpecId,
                activePlanSteps = if (state.activeMilestoneRunSpecId == specId) emptyList() else state.activePlanSteps
            )
        }
    }

    fun startMilestoneBuild(specId: String) {
        val current = findMilestoneSpec(specId) ?: return
        val resetItems = current.milestones.map { it.copy(status = MilestoneItemStatus.PENDING) }
        val freshSpec = current.copy(
            milestones = resetItems,
            currentMilestoneIndex = 0,
            runState = MilestoneRunState.DRAFT,
            pauseMessage = null,
            failedVerificationCount = 0,
            isQuotaOrCapacityPause = false
        )
        milestoneContinuationStates.remove(specId)
        updateMilestoneSpecInUi(freshSpec, syncPlanCard = true)
        runMilestoneBuildInternal(specId)
    }

    fun runNextMilestone(specId: String) {
        runMilestoneBuildInternal(specId)
    }

    fun retryCurrentMilestone(specId: String) {
        runMilestoneBuildInternal(specId)
    }

    fun switchModelAndResumeMilestone(specId: String) {
        _uiState.update {
            it.copy(
                activeMilestoneRunSpecId = specId,
                pendingResumeAfterModelSwitch = true
            )
        }
        openModelPermissionsSheet()
    }

    private fun runMilestoneBuildInternal(specId: String) {
        recoverStaleStreamIfNeeded()
        val snapshot = _uiState.value
        if (snapshot.isStreaming || activeStreamToken != null) return
        val initialSpec = findMilestoneSpec(specId) ?: return
        if (initialSpec.milestones.isEmpty()) return

        _uiState.update {
            it.copy(
                activeMilestoneRunSpecId = specId,
                activePlanSteps = initialSpec.toCorePlanSteps(),
                inlineError = null,
                pendingPauseReason = null,
                pendingResumeAfterModelSwitch = false
            )
        }

        val activeProvider = snapshot.selectedProvider
        val initialContinuation = milestoneContinuationStates[specId]

        milestoneRunnerJob?.cancel()
        milestoneRunnerJob = viewModelScope.launch {
            try {
                milestoneRunner.run(
                    initialSpec = initialSpec,
                    provider = activeProvider,
                    initialContinuation = initialContinuation,
                    onSpecUpdated = { updated ->
                        updateMilestoneSpecInUi(updated, syncPlanCard = true)
                    },
                    executeMilestone = { spec, index, prompt, continuation ->
                        val outcome = executeSingleMilestoneTurn(
                            spec = spec,
                            index = index,
                            prompt = prompt,
                            continuation = continuation,
                            stateSnapshot = _uiState.value
                        )
                        when (outcome) {
                            is MilestoneTurnOutcome.Success -> {
                                milestoneContinuationStates[specId] = outcome.continuationState
                            }
                            is MilestoneTurnOutcome.Paused -> {
                                outcome.continuationState?.let {
                                    milestoneContinuationStates[specId] = it
                                }
                            }
                            is MilestoneTurnOutcome.Error -> {
                                outcome.continuationState?.let {
                                    milestoneContinuationStates[specId] = it
                                }
                            }
                            MilestoneTurnOutcome.Cancelled -> Unit
                        }
                        outcome
                    }
                )
            } finally {
                milestoneRunnerJob = null
            }
        }
    }

    private suspend fun executeSingleMilestoneTurn(
        spec: MilestoneSpec,
        index: Int,
        prompt: String,
        continuation: TurnContinuationState?,
        stateSnapshot: CoreUiState
    ): MilestoneTurnOutcome {
        val activeProvider = stateSnapshot.selectedProvider
        val sessionId = ensureActiveSessionPersisted(spec.title, stateSnapshot)
        val streamToken = "stream_ms_${UUID.randomUUID()}"
        val nowMs = System.currentTimeMillis()
        val createdAssistantMsgId = "ai_${UUID.randomUUID()}"
        activeStreamToken = streamToken
        activeStreamSessionId = sessionId
        activeStreamAssistantMsgId = createdAssistantMsgId

        val milestoneLabel = "Milestone ${index + 1}/${spec.milestones.size}: ${spec.milestones[index].title}"
        val streamingPlaceholder = CoreMessage(
            id = createdAssistantMsgId,
            role = CoreMessageRole.ASSISTANT,
            text = "",
            timestampLabel = formatTimeShort(nowMs),
            turnStartedAtMs = nowMs,
            isStreaming = true
        )

        val priorHistory = stateSnapshot.activeMessages
            .filter { !it.isStreaming && it.text.isNotBlank() && it.milestoneSpec == null }
            .takeLast(12)
            .map { msg ->
                GeminiContent(
                    role = if (msg.role == CoreMessageRole.USER) "user" else "model",
                    parts = listOf(GeminiPart(text = msg.text))
                )
            }
        val fullHistory = priorHistory + GeminiContent(
            role = "user",
            parts = listOf(GeminiPart(text = prompt))
        )

        _uiState.update { state ->
            state.copy(
                activeThreadId = sessionId ?: state.activeThreadId,
                activeMessages = state.activeMessages + streamingPlaceholder,
                screenState = CoreScreenState.Content,
                isStreaming = true,
                statusMessage = milestoneLabel
            )
        }

        val streamCloudAccountKey = if (activeProvider == AiProvider.CODEVEAN_CLOUD) {
            providerQuotaManager.cachedCloudAccountKey
        } else {
            CodeveanCloudQuota.DEFAULT_ACCOUNT_KEY
        }
        val streamWorkspaceId = stateSnapshot.activeWorkspaceId
        val streamWorkspacePath = stateSnapshot.activeWorkspacePath
        var serverSyncedCloudRequests = false

        val callbacks = object : AgentGateCallbacks {
            private fun isCurrentStream(): Boolean = activeStreamToken == streamToken

            override val usesIncrementalDeltas: Boolean get() = true

            override fun onThoughtDeltaChunk(delta: String) {
                if (!isCurrentStream()) return
                deltaBuffer.appendDelta(streamToken, createdAssistantMsgId, thoughtDelta = delta)
            }

            override fun onTextDeltaChunk(delta: String) {
                if (!isCurrentStream()) return
                deltaBuffer.appendDelta(streamToken, createdAssistantMsgId, textDelta = delta)
            }

            override fun onThoughtDelta(accumulatedThought: String) {
                if (!isCurrentStream()) return
                deltaBuffer.scheduleDeltaFlush(streamToken, createdAssistantMsgId, thought = accumulatedThought)
            }

            override fun onThinkingStateChanged(isThinking: Boolean, durationMs: Long) {
                if (!isCurrentStream()) return
                updateActiveMessage(createdAssistantMsgId) { msg ->
                    msg.copy(
                        isThinking = isThinking,
                        thinkingDurationMs = maxOf(msg.thinkingDurationMs, durationMs)
                    )
                }
            }

            override fun onTraceStepAdded(step: AgentTraceStep) {
                if (!isCurrentStream()) return
                deltaBuffer.flushPendingDeltas(streamToken)
                updateActiveMessage(createdAssistantMsgId) { msg ->
                    msg.copy(traceSteps = msg.traceSteps + step)
                }
            }

            override fun onTextDelta(accumulatedText: String) {
                if (!isCurrentStream()) return
                deltaBuffer.scheduleDeltaFlush(streamToken, createdAssistantMsgId, text = accumulatedText)
            }

            override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) {
                if (!isCurrentStream()) return
                if (totalTokens > 0) {
                    _uiState.update {
                        it.copy(activeThreadTokenCount = maxOf(it.activeThreadTokenCount, totalTokens))
                    }
                }
            }

            override fun onCloudQuotaSynced(snapshot: CloudQuotaServerSnapshot) {
                if (!isCurrentStream() || activeProvider != AiProvider.CODEVEAN_CLOUD) return
                serverSyncedCloudRequests = snapshot.usedRequests != null
                viewModelScope.launch(Dispatchers.IO) {
                    settingsRepository.recordCodeveanCloudUsage(
                        accountKey = streamCloudAccountKey,
                        tokensDelta = 0,
                        requestsDelta = 0,
                        serverSnapshot = snapshot
                    )
                }
            }

            override fun onReadActivity(inspectedPaths: List<String>) {
                if (!isCurrentStream()) return
                updateActiveMessage(createdAssistantMsgId) { msg ->
                    if (msg.traceSteps.isNotEmpty()) msg
                    else msg.copy(
                        readStatus = ReadStatusCardData(
                            summary = "No files changed",
                            inspectedPaths = inspectedPaths
                        )
                    )
                }
            }

            override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) {
                if (!isCurrentStream()) return
                deltaBuffer.flushPendingDeltas(streamToken)
                gateCoordinator.attachWriteApprovalToMessage(createdAssistantMsgId, writeApproval)
                _uiState.update { it.copy(statusMessage = resultMessage) }
            }

            override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision {
                if (!isCurrentStream()) return WriteGateDecision.Reject
                deltaBuffer.flushPendingDeltas(streamToken)
                return gateCoordinator.awaitWriteApproval(createdAssistantMsgId, writeApproval)
            }

            override fun onWriteResolved(
                writeGateId: String,
                status: WriteGateStatus,
                updatedProposedContent: String?,
                message: String
            ) = gateCoordinator.onWriteResolved(
                writeGateId = writeGateId,
                status = status,
                updatedProposedContent = updatedProposedContent,
                message = message,
                isCurrentStream = isCurrentStream()
            )

            override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision {
                if (!isCurrentStream()) return ExecuteGateDecision.DENY
                deltaBuffer.flushPendingDeltas(streamToken)
                return gateCoordinator.awaitExecuteApproval(createdAssistantMsgId, executeApproval)
            }

            override fun onExecuteResolved(
                executeGateId: String,
                status: ExecuteGateStatus,
                outputMessage: String
            ) = gateCoordinator.onExecuteResolved(
                executeGateId = executeGateId,
                status = status,
                outputMessage = outputMessage,
                isCurrentStream = isCurrentStream()
            )

            override suspend fun onBeforeWorkspaceWrite(relativePaths: List<String>, label: String) {
                if (!isCurrentStream()) return
                val projectId = streamWorkspaceId ?: return
                val path = streamWorkspacePath ?: return
                suspendRunCatching {
                    workspaceCheckpointManager.captureOrExtendTurnBaseline(
                        projectId = projectId,
                        workspacePath = path,
                        turnId = streamToken,
                        relativePaths = relativePaths,
                        label = label
                    )
                }
            }

            override suspend fun onWorkspaceFilePatched(relativePath: String) {
                if (!isCurrentStream()) return
                val path = streamWorkspacePath ?: return
                workspaceFileChanges.emit(WorkspaceFileChangeEvent(path, relativePath))
            }

            override fun onProjectRenamed(newName: String) {
                if (!isCurrentStream()) return
                _uiState.update { it.copy(workspaceName = newName) }
            }

            override fun onCheckpointsRestored(restoredPaths: List<String>) {
                if (!isCurrentStream()) return
                _uiState.update { it.copy(statusMessage = "Restored ${restoredPaths.size} file(s).") }
            }

            override fun onPlanUpdated(steps: List<CorePlanStep>) {
                // Keep milestone spec progress authoritative on CoreActivePlanCard during milestone builds.
            }
        }

        return try {
            val runResult = agentEngine.runAgentTurn(
                provider = activeProvider,
                modelId = stateSnapshot.selectedModel.id,
                customBaseUrl = stateSnapshot.customBaseUrl,
                enableThinking = stateSnapshot.showThinking,
                effortLevel = stateSnapshot.aiEffortLevel,
                workspaceName = stateSnapshot.workspaceName,
                workspacePath = streamWorkspacePath,
                permissionMode = stateSnapshot.permissionMode,
                conversationHistory = fullHistory,
                sessionAllowedCommands = gateCoordinator.sessionAllowedCommands,
                callbacks = callbacks,
                projectId = streamWorkspaceId,
                projectTemplate = stateSnapshot.activeWorkspaceTemplate,
                activeFilePath = stateSnapshot.activeFilePath,
                remoteSlug = stateSnapshot.activeWorkspaceRemoteSlug,
                branch = stateSnapshot.activeWorkspaceBranch,
                initialContinuationState = continuation,
                contextWindowTokens = stateSnapshot.selectedModel.contextWindowTokens,
                attachedFilePaths = emptyList(),
                sessionId = sessionId
            )

            deltaBuffer.flushPendingDeltas(streamToken)
            val finishedAt = System.currentTimeMillis()
            val finalText = finalizePartialMarkdown(
                rawText = runResult.finalText.ifBlank { "Completed $milestoneLabel." },
                appendMarker = null
            )
            var completedSnapshot: CoreMessage? = null
            _uiState.update { state ->
                val updatedMessages = state.activeMessages.map { msg ->
                    if (msg.id == createdAssistantMsgId) {
                        val workedMs = (finishedAt - msg.turnStartedAtMs).coerceAtLeast(1L)
                        msg.copy(
                            text = finalText,
                            workedDurationMs = maxOf(msg.workedDurationMs, workedMs),
                            isThinking = false,
                            isStreaming = false,
                            reachedMaxToolTurns = runResult.reachedMaxToolTurns,
                            pauseReason = runResult.pauseReason
                        ).also { completedSnapshot = it }
                    } else {
                        msg
                    }
                }
                state.copy(
                    activeMessages = updatedMessages,
                    isStreaming = false
                )
            }
            if (activeProvider == AiProvider.CODEVEAN_CLOUD) {
                val billedTokens = runResult.cumulativeTokens.takeIf { it > 0 }
                    ?: (estimateTokens(prompt) + estimateTokens(finalText)).coerceAtLeast(1)
                val billedRequests = if (serverSyncedCloudRequests) 0 else runResult.apiRequestCount.coerceAtLeast(1)
                withContext(Dispatchers.IO) {
                    settingsRepository.recordCodeveanCloudUsage(
                        accountKey = streamCloudAccountKey,
                        tokensDelta = billedTokens,
                        requestsDelta = billedRequests
                    )
                }
            }
            persistAssistantMessage(
                sessionId = sessionId,
                messageId = createdAssistantMsgId,
                content = finalText,
                timestampMs = finishedAt,
                messageSnapshot = completedSnapshot
            )

            val latestContinuation = runResult.continuationState ?: continuation ?: TurnContinuationState()
            when {
                runResult.trippedCircuitBreaker -> MilestoneTurnOutcome.Paused(
                    reason = runResult.pauseReason ?: TurnPauseReason.TURN_BUDGET_REACHED,
                    message = "Loop-guard paused Milestone ${index + 1}. Retry or switch model to continue.",
                    continuationState = latestContinuation,
                    trippedCircuitBreaker = true
                )
                runResult.pauseReason != null -> MilestoneTurnOutcome.Paused(
                    reason = runResult.pauseReason,
                    message = "Milestone ${index + 1} paused (${runResult.pauseReason.name.lowercase().replace('_', ' ')}). Tap Retry or Switch Model.",
                    continuationState = latestContinuation
                )
                else -> MilestoneTurnOutcome.Success(
                    verified = !runResult.madeWorkspaceEdits || runResult.verifiedAfterLastEdit,
                    continuationState = latestContinuation
                )
            }
        } catch (ce: CancellationException) {
            MilestoneTurnOutcome.Cancelled
        } catch (apiErr: GeminiApiException) {
            deltaBuffer.flushPendingDeltas(streamToken)
            updateActiveMessage(createdAssistantMsgId) { msg ->
                msg.copy(
                    text = msg.text.ifBlank { apiErr.userMessage },
                    isThinking = false,
                    isStreaming = false
                )
            }
            _uiState.update { it.copy(isStreaming = false) }
            val pauseReason = when {
                apiErr is GeminiApiException.RateLimited -> TurnPauseReason.RATE_LIMITED
                apiErr is GeminiApiException.ServerError && apiErr.httpCode == 503 -> TurnPauseReason.BRIDGE_BUSY
                else -> null
            }
            if (pauseReason != null) {
                MilestoneTurnOutcome.Paused(
                    reason = pauseReason,
                    message = apiErr.userMessage,
                    continuationState = continuation
                )
            } else {
                MilestoneTurnOutcome.Error(
                    message = apiErr.userMessage,
                    isQuotaOrCapacity = apiErr.isKeyIssue,
                    continuationState = continuation
                )
            }
        } catch (err: Exception) {
            deltaBuffer.flushPendingDeltas(streamToken)
            updateActiveMessage(createdAssistantMsgId) { msg ->
                msg.copy(
                    text = msg.text.ifBlank { err.message ?: "Milestone interrupted." },
                    isThinking = false,
                    isStreaming = false
                )
            }
            _uiState.update { it.copy(isStreaming = false) }
            MilestoneTurnOutcome.Error(
                message = err.message ?: "Milestone interrupted.",
                isQuotaOrCapacity = false,
                continuationState = continuation
            )
        } finally {
            if (!streamWorkspaceId.isNullOrBlank()) {
                withContext(NonCancellable) {
                    suspendRunCatching {
                        workspaceCheckpointManager.releaseTurnPin(streamWorkspaceId, streamToken)
                    }
                }
            }
            if (activeStreamToken == streamToken) {
                activeStreamToken = null
                activeStreamSessionId = null
                activeStreamAssistantMsgId = null
            }
        }
    }

    private fun executePromptTurn(
        stateSnapshot: CoreUiState,
        rawInput: String,
        attachments: List<ComposerAttachment>,
        selectedChips: Set<ComposerContextChip>,
        reuseExistingUserMessage: CoreMessage?,
        preTruncatedMessages: List<CoreMessage>?,
        removedMessageIds: List<String>
    ) {
        if ((rawInput.isEmpty() && attachments.isEmpty()) ||
            stateSnapshot.isStreaming ||
            activeStreamToken != null
        ) {
            return
        }

        val rawPrompt = rawInput.ifEmpty {
            when {
                attachments.any { it.kind == CoreAttachmentKind.CAMERA || it.kind == CoreAttachmentKind.PHOTO } ->
                    "Analyze the attached image(s)."
                attachments.any { it.kind == CoreAttachmentKind.GITHUB_REPO } ->
                    "Summarize and analyze the attached GitHub repository."
                else -> "Analyze the attached file(s)."
            }
        }
        lastSubmittedPrompt = rawPrompt

        val activeProvider = stateSnapshot.selectedProvider
        if (activeProvider != AiProvider.CUSTOM_OPENAI && !providerQuotaManager.hasProviderCredential(activeProvider)) {
            if (isGitHubBackedProvider(activeProvider)) {
                showRecoverableError(
                    title = GITHUB_SESSION_EXPIRED_TITLE,
                    message = GITHUB_SESSION_EXPIRED_MESSAGE,
                    isKeyIssue = false,
                    requiresGitHubReconnect = true,
                    restoreDraft = if (reuseExistingUserMessage != null) "" else rawInput,
                    restoreAttachments = attachments,
                    restoreContextChips = selectedChips
                )
            } else {
                val missing = GeminiApiException.MissingProviderApiKey(activeProvider.displayName)
                showRecoverableError(
                    title = missing.userTitle,
                    message = missing.userMessage,
                    isKeyIssue = true,
                    requiresGitHubReconnect = false,
                    restoreDraft = if (reuseExistingUserMessage != null) "" else rawInput,
                    restoreAttachments = attachments,
                    restoreContextChips = selectedChips
                )
            }
            return
        }

        val streamCloudAccountKey = if (activeProvider == AiProvider.CODEVEAN_CLOUD) {
            providerQuotaManager.cachedCloudAccountKey
        } else {
            CodeveanCloudQuota.DEFAULT_ACCOUNT_KEY
        }
        if (activeProvider == AiProvider.CODEVEAN_CLOUD) {
            val normalizedQuota = SettingsRepository.normalizeCloudQuotaForDayAndAccount(
                stored = stateSnapshot.cloudQuota,
                currentUtcDay = SettingsRepository.currentUtcDayString(),
                accountKey = streamCloudAccountKey,
                nextResetAtEpochMs = SettingsRepository.nextUtcMidnightEpochMs()
            )
            if (normalizedQuota.isExhausted) {
                val resetLabel = SettingsRepository.formatQuotaResetCountdown(normalizedQuota.resetAtEpochMs)
                showRecoverableError(
                    title = "Daily Cloud quota reached",
                    message = "Used ${normalizedQuota.usedTokens}/${normalizedQuota.tokenLimit} tokens " +
                        "(${normalizedQuota.usedRequests}/${normalizedQuota.requestLimit} requests) across your projects today ($resetLabel). " +
                        "Add your own Gemini, OpenRouter, or OpenAI key in AI Brain for unlimited BYOK.",
                    isKeyIssue = true,
                    restoreDraft = if (reuseExistingUserMessage != null) "" else rawInput,
                    restoreAttachments = attachments,
                    restoreContextChips = selectedChips
                )
                return
            }
        }

        val streamWorkspaceId = stateSnapshot.activeWorkspaceId
        val streamWorkspacePath = stateSnapshot.activeWorkspacePath
        val streamWorkspaceName = stateSnapshot.workspaceName
        val streamWorkspaceTemplate = stateSnapshot.activeWorkspaceTemplate
        val streamWorkspaceRemoteSlug = stateSnapshot.activeWorkspaceRemoteSlug
        val streamWorkspaceBranch = stateSnapshot.activeWorkspaceBranch
        val streamActiveFilePath = stateSnapshot.activeFilePath
        val streamModelId = stateSnapshot.selectedModel.id
        val streamCustomBaseUrl = stateSnapshot.customBaseUrl
        val streamShowThinking = stateSnapshot.showThinking
        val streamEffortLevel = stateSnapshot.aiEffortLevel
        val streamPermissionMode = stateSnapshot.permissionMode

        val streamToken = "stream_${UUID.randomUUID()}"
        activeStreamToken = streamToken
        val isContinuingTurn = pendingContinuationForNextSend || rawPrompt == CONTINUE_AGENT_TURN_PROMPT
        _uiState.update {
            it.copy(
                isStreaming = true,
                inlineError = null,
                editingUserMessageId = null,
                pendingPauseReason = null,
                pendingResumeAfterModelSwitch = false,
                pendingContinuationState = if (isContinuingTurn) it.pendingContinuationState else null,
                autoContinueSegmentsUsed = if (isContinuingTurn) it.autoContinueSegmentsUsed else 0,
                activePlanSteps = if (isContinuingTurn) it.activePlanSteps else emptyList()
            )
        }

        streamingJob?.cancel()
        streamingJob = viewModelScope.launch {
            var sessionId: String? = stateSnapshot.activeThreadId
            var assistantMsgId: String? = null
            var createdUserMsgId: String? = null
            var completedNormally = false
            var autoContinueAfterFinish = false
            try {
                sessionId = ensureActiveSessionPersisted(rawPrompt, stateSnapshot)
                currentCoroutineContext().ensureActive()

                if (sessionId != null && removedMessageIds.isNotEmpty()) {
                    removedMessageIds.forEach { oldId ->
                        suspendRunCatching { chatMessageDao.deleteById(oldId) }
                    }
                }

                val contextPayload = CoreContextPromptBuilder.buildContextEnrichedPrompt(
                    workspaceFileManager = workspaceFileManager,
                    rawPrompt = rawPrompt,
                    chips = selectedChips,
                    attachments = attachments,
                    workspacePath = stateSnapshot.activeWorkspacePath,
                    activeFilePath = stateSnapshot.activeFilePath
                )
                currentCoroutineContext().ensureActive()

                val nowMs = System.currentTimeMillis()
                val newUserMessage = if (reuseExistingUserMessage == null) {
                    val userMsgId = "user_${UUID.randomUUID()}"
                    createdUserMsgId = userMsgId
                    CoreMessage(
                        id = userMsgId,
                        role = CoreMessageRole.USER,
                        text = rawPrompt,
                        timestampLabel = formatTimeShort(nowMs),
                        attachedContexts = contextPayload.badges
                    )
                } else {
                    null
                }

                val currentUserParts = buildList {
                    add(GeminiPart(text = contextPayload.prompt))
                    attachments.forEach { attachment ->
                        val b64 = attachment.inlineDataBase64
                        val mime = attachment.inlineDataMimeType
                        if (!b64.isNullOrBlank() && !mime.isNullOrBlank()) {
                            add(
                                GeminiPart(
                                    inlineData = GeminiInlineData(
                                        mimeType = mime,
                                        data = b64
                                    )
                                )
                            )
                        }
                    }
                }

                val baseMessages = preTruncatedMessages ?: _uiState.value.activeMessages
                val historySource = if (reuseExistingUserMessage != null) {
                    baseMessages.dropLast(1)
                } else {
                    baseMessages
                }

                val priorHistory = historySource
                    .filter { !it.isStreaming && it.text.isNotBlank() }
                    .takeLast(18)
                    .map { msg ->
                        GeminiContent(
                            role = if (msg.role == CoreMessageRole.USER) "user" else "model",
                            parts = listOf(GeminiPart(text = msg.text))
                        )
                    }
                val fullHistory = priorHistory + GeminiContent(
                    role = "user",
                    parts = currentUserParts
                )

                val createdAssistantMsgId = "ai_${UUID.randomUUID()}"
                assistantMsgId = createdAssistantMsgId
                activeStreamSessionId = sessionId
                activeStreamAssistantMsgId = createdAssistantMsgId
                val turnStartedAtMs = System.currentTimeMillis()

                val streamingPlaceholder = CoreMessage(
                    id = createdAssistantMsgId,
                    role = CoreMessageRole.ASSISTANT,
                    text = "",
                    timestampLabel = formatTimeShort(nowMs),
                    turnStartedAtMs = turnStartedAtMs,
                    isStreaming = true
                )

                val updatedConversation = if (newUserMessage != null) {
                    baseMessages + newUserMessage + streamingPlaceholder
                } else {
                    baseMessages + streamingPlaceholder
                }

                if (reuseExistingUserMessage == null) {
                    _composerInput.value = ""
                }
                _uiState.update { state ->
                    state.copy(
                        activeThreadId = sessionId,
                        activeMessages = updatedConversation,
                        editingUserMessageId = null,
                        selectedContextChips = if (reuseExistingUserMessage != null) state.selectedContextChips else emptySet(),
                        pendingAttachments = if (reuseExistingUserMessage != null) state.pendingAttachments else emptyList(),
                        showAttachmentChips = false,
                        isAttachmentSheetVisible = false,
                        inlineError = null,
                        screenState = CoreScreenState.Content,
                        isStreaming = true,
                        statusMessage = contextPayload.truncationSummary ?: state.statusMessage
                    )
                }

                if (sessionId != null && newUserMessage != null) {
                    suspendRunCatching {
                        chatMessageDao.insert(
                            ChatMessageEntity(
                                id = newUserMessage.id,
                                sessionId = sessionId,
                                role = ROLE_USER,
                                content = rawPrompt,
                                createdAt = nowMs,
                                tokenCount = estimateTokens(rawPrompt),
                                attachmentsJson = CoreTraceSerializer.encodeAttachmentBadges(contextPayload.badges)
                            )
                        )
                        chatSessionDao.touch(sessionId, nowMs)
                    }
                }

                var serverSyncedCloudRequests = false
                val callbacks = object : AgentGateCallbacks {
                    private fun isCurrentStream(): Boolean = activeStreamToken == streamToken

                    override val usesIncrementalDeltas: Boolean get() = true

                    override fun onThoughtDeltaChunk(delta: String) {
                        if (!isCurrentStream()) return
                        deltaBuffer.appendDelta(
                            streamToken = streamToken,
                            messageId = createdAssistantMsgId,
                            thoughtDelta = delta
                        )
                    }

                    override fun onTextDeltaChunk(delta: String) {
                        if (!isCurrentStream()) return
                        deltaBuffer.appendDelta(
                            streamToken = streamToken,
                            messageId = createdAssistantMsgId,
                            textDelta = delta
                        )
                    }

                    override fun onThoughtDelta(accumulatedThought: String) {
                        if (!isCurrentStream()) return
                        deltaBuffer.scheduleDeltaFlush(
                            streamToken = streamToken,
                            messageId = createdAssistantMsgId,
                            thought = accumulatedThought
                        )
                    }

                    override fun onThinkingStateChanged(isThinking: Boolean, durationMs: Long) {
                        if (!isCurrentStream()) return
                        if (isThinking) {
                            val startWallMs = System.currentTimeMillis()
                            updateActiveMessage(createdAssistantMsgId) { msg ->
                                msg.copy(
                                    isThinking = true,
                                    thinkingDurationMs = maxOf(msg.thinkingDurationMs, durationMs)
                                )
                            }
                            thinkingTimerJob?.cancel()
                            thinkingTimerJob = viewModelScope.launch {
                                while (isActive && activeStreamToken == streamToken) {
                                    val liveElapsed = durationMs + (System.currentTimeMillis() - startWallMs).coerceAtLeast(0L)
                                    updateActiveMessage(createdAssistantMsgId) { msg ->
                                        if (msg.isThinking) {
                                            msg.copy(thinkingDurationMs = maxOf(msg.thinkingDurationMs, liveElapsed))
                                        } else {
                                            msg
                                        }
                                    }
                                    delay(250L)
                                }
                            }
                        } else {
                            deltaBuffer.flushPendingDeltas(streamToken)
                            thinkingTimerJob?.cancel()
                            thinkingTimerJob = null
                            updateActiveMessage(createdAssistantMsgId) { msg ->
                                msg.copy(
                                    isThinking = false,
                                    thinkingDurationMs = maxOf(msg.thinkingDurationMs, durationMs)
                                )
                            }
                        }
                    }

                    override fun onTraceStepAdded(step: AgentTraceStep) {
                        if (!isCurrentStream()) return
                        deltaBuffer.flushPendingDeltas(streamToken)
                        updateActiveMessage(createdAssistantMsgId) { msg ->
                            msg.copy(traceSteps = msg.traceSteps + step)
                        }
                    }

                    override fun onTextDelta(accumulatedText: String) {
                        if (!isCurrentStream()) return
                        deltaBuffer.scheduleDeltaFlush(
                            streamToken = streamToken,
                            messageId = createdAssistantMsgId,
                            text = accumulatedText
                        )
                    }

                    override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) {
                        if (!isCurrentStream()) return
                        if (totalTokens > 0) {
                            _uiState.update {
                                it.copy(activeThreadTokenCount = maxOf(it.activeThreadTokenCount, totalTokens))
                            }
                        }
                    }

                    override fun onCloudQuotaSynced(snapshot: CloudQuotaServerSnapshot) {
                        if (!isCurrentStream() || activeProvider != AiProvider.CODEVEAN_CLOUD) return
                        serverSyncedCloudRequests = snapshot.usedRequests != null
                        viewModelScope.launch(Dispatchers.IO) {
                            settingsRepository.recordCodeveanCloudUsage(
                                accountKey = streamCloudAccountKey,
                                tokensDelta = 0,
                                requestsDelta = 0,
                                serverSnapshot = snapshot
                            )
                        }
                    }

                    override fun onReadActivity(inspectedPaths: List<String>) {
                        if (!isCurrentStream()) return
                        val current = _uiState.value.activeMessages.firstOrNull { it.id == createdAssistantMsgId }
                        if (current != null && current.traceSteps.isNotEmpty()) return
                        updateActiveMessage(createdAssistantMsgId) { msg ->
                            if (msg.traceSteps.isNotEmpty()) {
                                msg
                            } else {
                                msg.copy(
                                    readStatus = ReadStatusCardData(
                                        summary = "No files changed",
                                        inspectedPaths = inspectedPaths
                                    )
                                )
                            }
                        }
                    }

                    override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) {
                        if (!isCurrentStream()) return
                        deltaBuffer.flushPendingDeltas(streamToken)
                        gateCoordinator.attachWriteApprovalToMessage(createdAssistantMsgId, writeApproval)
                        _uiState.update {
                            it.copy(
                                activeReviewWriteId = writeApproval.id,
                                statusMessage = resultMessage
                            )
                        }
                    }

                    override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision {
                        if (!isCurrentStream()) return WriteGateDecision.Reject
                        deltaBuffer.flushPendingDeltas(streamToken)
                        return gateCoordinator.awaitWriteApproval(createdAssistantMsgId, writeApproval)
                    }

                    override fun onWriteResolved(
                        writeGateId: String,
                        status: WriteGateStatus,
                        updatedProposedContent: String?,
                        message: String
                    ) = gateCoordinator.onWriteResolved(
                        writeGateId = writeGateId,
                        status = status,
                        updatedProposedContent = updatedProposedContent,
                        message = message,
                        isCurrentStream = isCurrentStream()
                    )

                    override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision {
                        if (!isCurrentStream()) return ExecuteGateDecision.DENY
                        deltaBuffer.flushPendingDeltas(streamToken)
                        return gateCoordinator.awaitExecuteApproval(createdAssistantMsgId, executeApproval)
                    }

                    override fun onExecuteResolved(
                        executeGateId: String,
                        status: ExecuteGateStatus,
                        outputMessage: String
                    ) = gateCoordinator.onExecuteResolved(
                        executeGateId = executeGateId,
                        status = status,
                        outputMessage = outputMessage,
                        isCurrentStream = isCurrentStream()
                    )

                    override suspend fun onBeforeWorkspaceWrite(relativePaths: List<String>, label: String) {
                        if (!isCurrentStream()) return
                        val projectId = streamWorkspaceId ?: return
                        val path = streamWorkspacePath ?: return
                        suspendRunCatching {
                            workspaceCheckpointManager.captureOrExtendTurnBaseline(
                                projectId = projectId,
                                workspacePath = path,
                                turnId = streamToken,
                                relativePaths = relativePaths,
                                label = label
                            )
                        }.getOrNull()?.getOrNull()?.skippedFilesWarning?.let { warning ->
                            _uiState.update { it.copy(statusMessage = warning) }
                        }
                    }

                    override suspend fun onWorkspaceFilePatched(relativePath: String) {
                        if (!isCurrentStream()) return
                        val path = streamWorkspacePath ?: return
                        workspaceFileChanges.emit(WorkspaceFileChangeEvent(path, relativePath))
                    }

                    override fun onProjectRenamed(newName: String) {
                        if (!isCurrentStream()) return
                        _uiState.update {
                            it.copy(
                                workspaceName = newName,
                                workspacePathLabel = "~/${newName.replace(" ", "")}",
                                statusMessage = "Renamed project to '$newName'."
                            )
                        }
                    }

                    override fun onCheckpointsRestored(restoredPaths: List<String>) {
                        if (!isCurrentStream()) return
                        _uiState.update {
                            it.copy(
                                statusMessage = "Restored ${restoredPaths.size} file(s) from checkpoint."
                            )
                        }
                    }

                    override fun onPlanUpdated(steps: List<CorePlanStep>) {
                        if (!isCurrentStream()) return
                        _uiState.update { it.copy(activePlanSteps = steps) }
                    }
                }

                val threadKey = sessionId ?: "__ephemeral__"
                val shouldPassContinuation = pendingContinuationForNextSend ||
                    rawPrompt == CONTINUE_AGENT_TURN_PROMPT
                pendingContinuationForNextSend = false
                val continuationToPass = if (shouldPassContinuation) {
                    threadContinuationStates[threadKey]
                } else {
                    null
                }
                val attachedFilePaths = attachments
                    .filter { it.kind == CoreAttachmentKind.FILE }
                    .mapNotNull { it.displayName.takeIf { name -> name.isNotBlank() } }
                val runResult = agentEngine.runAgentTurn(
                    provider = activeProvider,
                    modelId = streamModelId,
                    customBaseUrl = streamCustomBaseUrl,
                    enableThinking = streamShowThinking,
                    effortLevel = streamEffortLevel,
                    workspaceName = streamWorkspaceName,
                    workspacePath = streamWorkspacePath,
                    permissionMode = streamPermissionMode,
                    conversationHistory = fullHistory,
                    sessionAllowedCommands = gateCoordinator.sessionAllowedCommands,
                    callbacks = callbacks,
                    projectId = streamWorkspaceId,
                    projectTemplate = streamWorkspaceTemplate,
                    activeFilePath = streamActiveFilePath,
                    remoteSlug = streamWorkspaceRemoteSlug,
                    branch = streamWorkspaceBranch,
                    initialContinuationState = continuationToPass,
                    contextWindowTokens = stateSnapshot.selectedModel.contextWindowTokens,
                    attachedFilePaths = attachedFilePaths,
                    sessionId = sessionId
                )
                runResult.continuationState?.let { updatedContinuation ->
                    threadContinuationStates[threadKey] = updatedContinuation
                }

                if (activeStreamToken != streamToken) return@launch

                deltaBuffer.flushPendingDeltas(streamToken)
                thinkingTimerJob?.cancel()
                thinkingTimerJob = null
                val finalText = finalizePartialMarkdown(
                    rawText = runResult.finalText.ifBlank { "Done." },
                    appendMarker = null
                )
                val finishedAt = System.currentTimeMillis()
                var completedSnapshot: CoreMessage? = null
                _uiState.update { state ->
                    val updatedMessages = state.activeMessages.map { msg ->
                        if (msg.id == createdAssistantMsgId) {
                            val workedMs = if (msg.turnStartedAtMs > 0L) {
                                (finishedAt - msg.turnStartedAtMs).coerceAtLeast(1L)
                            } else {
                                msg.workedDurationMs
                            }
                            msg.copy(
                                text = finalText,
                                workedDurationMs = maxOf(msg.workedDurationMs, workedMs),
                                isThinking = false,
                                isStreaming = false,
                                reachedMaxToolTurns = runResult.reachedMaxToolTurns,
                                isTutorResponse = runResult.isTutorResponse,
                                pauseReason = runResult.pauseReason
                            ).also { completedSnapshot = it }
                        } else {
                            msg
                        }
                    }
                    val recordedTokens = if (runResult.totalTokens > 0) {
                        maxOf(state.activeThreadTokenCount, runResult.totalTokens)
                    } else {
                        state.activeThreadTokenCount + estimateTokens(finalText)
                    }
                    val nextSegmentsUsed = if (runResult.pauseReason == null && !runResult.reachedMaxToolTurns) {
                        0
                    } else {
                        state.autoContinueSegmentsUsed
                    }
                    state.copy(
                        activeMessages = updatedMessages,
                        isStreaming = false,
                        activeThreadTokenCount = recordedTokens,
                        pendingPauseReason = runResult.pauseReason,
                        pendingContinuationState = if (runResult.pauseReason != null) {
                            runResult.continuationState
                        } else {
                            state.pendingContinuationState
                        },
                        autoContinueSegmentsUsed = nextSegmentsUsed
                    )
                }
                if (activeProvider == AiProvider.CODEVEAN_CLOUD) {
                    val billedTokens = runResult.cumulativeTokens
                        .takeIf { it > 0 }
                        ?: (estimateTokens(contextPayload.prompt) + estimateTokens(finalText)).coerceAtLeast(1)
                    val billedRequests = if (serverSyncedCloudRequests) {
                        0
                    } else {
                        runResult.apiRequestCount.coerceAtLeast(1)
                    }
                    withContext(Dispatchers.IO) {
                        settingsRepository.recordCodeveanCloudUsage(
                            accountKey = streamCloudAccountKey,
                            tokensDelta = billedTokens,
                            requestsDelta = billedRequests
                        )
                    }
                } else if (activeProvider == AiProvider.GITHUB_COPILOT) {
                    providerQuotaManager.refreshCopilotUsageWithCooldown(
                        cooldownMs = CoreProviderQuotaManager.COPILOT_USAGE_POST_TURN_THROTTLE_MS,
                        showLoading = false
                    )
                }
                persistAssistantMessage(
                    sessionId = sessionId,
                    messageId = createdAssistantMsgId,
                    content = finalText,
                    timestampMs = finishedAt,
                    messageSnapshot = completedSnapshot
                )
                val latestUi = _uiState.value
                autoContinueAfterFinish = shouldAutoContinue(
                    autoContinueEnabled = latestUi.autoContinueEnabled,
                    provider = activeProvider,
                    pauseReason = runResult.pauseReason,
                    trippedCircuitBreaker = runResult.trippedCircuitBreaker,
                    activePlanSteps = runResult.continuationState?.activePlanSteps.orEmpty(),
                    segmentsUsed = latestUi.autoContinueSegmentsUsed
                )
                completedNormally = true
            } catch (timeoutErr: TimeoutCancellationException) {
                if (activeStreamToken == streamToken) {
                    deltaBuffer.flushPendingDeltas(streamToken)
                    handleStreamFailure(
                        userMsgId = createdUserMsgId,
                        assistantMsgId = assistantMsgId,
                        sessionId = sessionId,
                        title = "Core request timed out",
                        message = timeoutErr.message?.takeIf { it.isNotBlank() }
                            ?: "The AI request timed out before finishing. Check your connection and try again.",
                        isKeyIssue = false,
                        rawPrompt = rawPrompt,
                        attachments = attachments,
                        contextChips = selectedChips
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (apiErr: GeminiApiException) {
                if (activeProvider == AiProvider.CODEVEAN_CLOUD && apiErr is GeminiApiException.RateLimited) {
                    withContext(Dispatchers.IO) {
                        settingsRepository.markCodeveanCloudExhausted(
                            accountKey = streamCloudAccountKey,
                            serverSnapshot = apiErr.cloudQuotaSnapshot
                        )
                    }
                }
                val requiresGitHubReconnect = isCloudOrCopilot401(activeProvider, apiErr)
                if (requiresGitHubReconnect) {
                    authRepository?.reportGitHubAuthExpired()
                }
                val quotaPauseReason = when {
                    apiErr is GeminiApiException.RateLimited -> TurnPauseReason.RATE_LIMITED
                    apiErr is GeminiApiException.ServerError && apiErr.httpCode == 503 -> TurnPauseReason.BRIDGE_BUSY
                    else -> null
                }
                if (quotaPauseReason != null) {
                    val pauseThreadKey = sessionId ?: "__ephemeral__"
                    val currentSnapshot = _uiState.value
                    val preservedContinuation = threadContinuationStates[pauseThreadKey]
                        ?: currentSnapshot.pendingContinuationState
                        ?: TurnContinuationState(
                            modifiedPaths = assistantMsgId?.let { id ->
                                currentSnapshot.activeMessages.firstOrNull { it.id == id }
                                    ?.traceSteps
                                    ?.filterIsInstance<AgentTraceStep.ProposedEdit>()
                                    ?.filter { it.applied }
                                    ?.map { it.path }
                                    ?.toSet()
                            }.orEmpty(),
                            activePlanSteps = currentSnapshot.activePlanSteps,
                            nextMilestoneLabel = currentSnapshot.activePlanSteps.firstOrNull {
                                it.status == PlanStepStatus.IN_PROGRESS || it.status == PlanStepStatus.PENDING
                            }?.label
                        )
                    threadContinuationStates[pauseThreadKey] = preservedContinuation
                    _uiState.update {
                        it.copy(
                            pendingPauseReason = quotaPauseReason,
                            pendingContinuationState = preservedContinuation
                        )
                    }
                }
                if (activeStreamToken == streamToken) {
                    deltaBuffer.flushPendingDeltas(streamToken)
                    handleStreamFailure(
                        userMsgId = createdUserMsgId,
                        assistantMsgId = assistantMsgId,
                        sessionId = sessionId,
                        title = if (requiresGitHubReconnect) GITHUB_SESSION_EXPIRED_TITLE else apiErr.userTitle,
                        message = if (requiresGitHubReconnect) GITHUB_SESSION_EXPIRED_MESSAGE else apiErr.userMessage,
                        isKeyIssue = if (requiresGitHubReconnect) {
                            false
                        } else {
                            apiErr.isKeyIssue ||
                                (activeProvider == AiProvider.CODEVEAN_CLOUD && apiErr is GeminiApiException.RateLimited)
                        },
                        requiresGitHubReconnect = requiresGitHubReconnect,
                        isQuotaOrCapacityPause = quotaPauseReason != null,
                        pauseReason = quotaPauseReason,
                        rawPrompt = rawPrompt,
                        attachments = attachments,
                        contextChips = selectedChips
                    )
                }
            } catch (err: Exception) {
                if (err is CancellationException) throw err
                if (activeStreamToken == streamToken) {
                    deltaBuffer.flushPendingDeltas(streamToken)
                    val (errorTitle, errorMessage) = classifyStreamExceptionTitleAndMessage(err)
                    handleStreamFailure(
                        userMsgId = createdUserMsgId,
                        assistantMsgId = assistantMsgId,
                        sessionId = sessionId,
                        title = errorTitle,
                        message = errorMessage,
                        isKeyIssue = false,
                        rawPrompt = rawPrompt,
                        attachments = attachments,
                        contextChips = selectedChips
                    )
                }
            } finally {
                val projectIdForPin = streamWorkspaceId
                if (!projectIdForPin.isNullOrBlank()) {
                    withContext(NonCancellable) {
                        suspendRunCatching {
                            workspaceCheckpointManager.releaseTurnPin(projectIdForPin, streamToken)
                        }
                    }
                }
                if (activeStreamToken == streamToken) {
                    deltaBuffer.flushPendingDeltas(streamToken)
                    thinkingTimerJob?.cancel()
                    thinkingTimerJob = null
                    if (!completedNormally) {
                        gateCoordinator.cancelAndClearPendingGateDeferreds()
                    }
                    val finalizedAt = System.currentTimeMillis()
                    val targetAssistantId = assistantMsgId
                    activeStreamToken = null
                    activeStreamSessionId = null
                    activeStreamAssistantMsgId = null
                    streamingJob = null
                    _uiState.update { state ->
                        val updatedMessages = if (completedNormally) {
                            state.activeMessages
                        } else {
                            state.activeMessages.map { msg ->
                                if ((targetAssistantId != null && msg.id == targetAssistantId) ||
                                    msg.isStreaming || msg.isThinking
                                ) {
                                    val elapsedMs = if (msg.turnStartedAtMs > 0L) {
                                        (finalizedAt - msg.turnStartedAtMs).coerceAtLeast(1L)
                                    } else {
                                        msg.workedDurationMs
                                    }
                                    msg.copy(
                                        isStreaming = false,
                                        isThinking = false,
                                        workedDurationMs = maxOf(msg.workedDurationMs, elapsedMs)
                                    )
                                } else {
                                    msg
                                }
                            }
                        }
                        val reconciledPlanSteps = if (!completedNormally &&
                            state.activePlanSteps.any { it.status == PlanStepStatus.IN_PROGRESS }
                        ) {
                            state.activePlanSteps.map { step ->
                                if (step.status == PlanStepStatus.IN_PROGRESS) {
                                    step.copy(status = PlanStepStatus.FAILED)
                                } else {
                                    step
                                }
                            }
                        } else {
                            state.activePlanSteps
                        }
                        state.copy(
                            activeMessages = updatedMessages,
                            isStreaming = false,
                            activePlanSteps = reconciledPlanSteps
                        )
                    }
                    if (autoContinueAfterFinish) {
                        viewModelScope.launch {
                            continueAgentTurnInternal(isAutoContinue = true)
                        }
                    }
                }
            }
        }
    }

    override fun onCleared() {
        activeStreamToken?.let { deltaBuffer.flushPendingDeltas(it) }
        deltaBuffer.clear()
        thinkingTimerJob?.cancel()
        thinkingTimerJob = null
        streamingJob?.cancel()
        streamingJob = null
        providerQuotaManager.cancelJobs()
        sessionsObserverJob?.cancel()
        sessionsObserverJob = null
        checkpointsObserverJob?.cancel()
        checkpointsObserverJob = null
        loadThreadJob?.cancel()
        loadThreadJob = null
        activeStreamToken = null
        activeStreamSessionId = null
        activeStreamAssistantMsgId = null
        gateCoordinator.cancelAndClearPendingGateDeferreds()
        super.onCleared()
    }

    fun retryAfterError() {
        recoverStaleStreamIfNeeded()
        val snapshot = _uiState.value
        if (snapshot.isStreaming || activeStreamToken != null) return
        val draft = _composerInput.value.trim()
        val trailingUnansweredUser = snapshot.activeMessages.lastOrNull()
            ?.takeIf { it.role == CoreMessageRole.USER && it.text.isNotBlank() }

        if (draft.isEmpty() && trailingUnansweredUser != null) {
            _uiState.update {
                it.copy(
                    inlineError = null,
                    screenState = CoreScreenState.Content
                )
            }
            executePromptTurn(
                stateSnapshot = _uiState.value,
                rawInput = trailingUnansweredUser.text.trim(),
                attachments = emptyList(),
                selectedChips = emptySet(),
                reuseExistingUserMessage = trailingUnansweredUser,
                preTruncatedMessages = snapshot.activeMessages,
                removedMessageIds = emptyList()
            )
            return
        }

        val resolvedDraft = draft.ifEmpty { lastSubmittedPrompt.orEmpty() }
        _composerInput.value = resolvedDraft
        _uiState.update {
            it.copy(
                inlineError = null,
                screenState = if (it.activeMessages.isEmpty()) CoreScreenState.Empty else CoreScreenState.Content
            )
        }
        if (resolvedDraft.isNotEmpty()) {
            sendMessage()
        }
    }

    fun reconnectGitHubAndRetry(activity: Activity) {
        if (_uiState.value.isReconnectingGitHub) return
        val repo = authRepository
        if (repo == null) {
            _uiState.update {
                it.copy(statusMessage = "GitHub reconnect is unavailable in this session.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isReconnectingGitHub = true) }
            try {
                when (val outcome = repo.signInWithGitHub(activity)) {
                    is AuthOutcome.Success -> {
                        withContext(Dispatchers.IO) {
                            suspendRunCatching { secretVault.clearCopilotBridgeToken() }
                        }
                        refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = true)
                        _uiState.update {
                            it.copy(
                                isReconnectingGitHub = false,
                                statusMessage = "GitHub reconnected — retrying your prompt…"
                            )
                        }
                        retryAfterError()
                    }
                    AuthOutcome.Canceled -> {
                        _uiState.update { it.copy(isReconnectingGitHub = false) }
                    }
                    is AuthOutcome.Failure -> {
                        _uiState.update {
                            it.copy(
                                isReconnectingGitHub = false,
                                statusMessage = outcome.message
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(isReconnectingGitHub = false) }
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isReconnectingGitHub = false,
                        statusMessage = t.message ?: "Unable to reconnect GitHub right now."
                    )
                }
            }
        }
    }

    private fun recoverStaleStreamIfNeeded(): Boolean {
        val state = _uiState.value
        val job = streamingJob
        val hasLiveJob = job != null && job.isActive
        val hasStaleLock = state.isStreaming ||
            activeStreamToken != null ||
            activeStreamAssistantMsgId != null
        if (!hasStaleLock || hasLiveJob) return false

        deltaBuffer.clear()
        thinkingTimerJob?.cancel()
        thinkingTimerJob = null
        streamingJob = null
        activeStreamToken = null
        activeStreamSessionId = null
        activeStreamAssistantMsgId = null
        gateCoordinator.cancelAndClearPendingGateDeferreds()

        _uiState.update { current ->
            val updatedMessages = current.activeMessages.map { msg ->
                val resolvedWrites = msg.allWriteApprovals.map { gate ->
                    if (gate.status == WriteGateStatus.PENDING) {
                        gate.copy(status = WriteGateStatus.REJECTED, conflictMessage = null)
                    } else {
                        gate
                    }
                }
                val resolvedWrite = resolvedWrites.lastOrNull()
                val resolvedExecute = msg.executeApproval?.let { gate ->
                    if (gate.status == ExecuteGateStatus.PENDING) {
                        gate.copy(status = ExecuteGateStatus.DENIED, commandOutput = "Cancelled after stream interrupted.")
                    } else {
                        gate
                    }
                }
                if (msg.isStreaming || msg.isThinking) {
                    val finalized = if (msg.text.isBlank()) {
                        msg.text
                    } else {
                        finalizePartialMarkdown(rawText = msg.text, appendMarker = null)
                    }
                    val workedMs = if (msg.turnStartedAtMs > 0L) {
                        (System.currentTimeMillis() - msg.turnStartedAtMs).coerceAtLeast(1L)
                    } else {
                        msg.workedDurationMs
                    }
                    msg.copy(
                        text = finalized,
                        workedDurationMs = maxOf(msg.workedDurationMs, workedMs),
                        writeApproval = resolvedWrite,
                        writeApprovals = resolvedWrites,
                        executeApproval = resolvedExecute,
                        isThinking = false,
                        isStreaming = false
                    )
                } else if (resolvedWrites != msg.allWriteApprovals || resolvedExecute != msg.executeApproval) {
                    msg.copy(
                        writeApproval = resolvedWrite,
                        writeApprovals = resolvedWrites,
                        executeApproval = resolvedExecute
                    )
                } else {
                    msg
                }
            }
            current.copy(
                activeMessages = updatedMessages,
                isStreaming = false
            )
        }
        return true
    }

    internal fun simulateStaleStreamLockForTest(
        token: String? = "stale_token",
        assistantMsgId: String? = null,
        deadJob: Job? = null,
        pendingWriteGateId: String? = null,
        pendingExecuteGateId: String? = null
    ) {
        activeStreamToken = token
        activeStreamAssistantMsgId = assistantMsgId
        streamingJob = deadJob
        if (pendingWriteGateId != null) {
            gateCoordinator.addTestPendingWriteDeferred(pendingWriteGateId)
        }
        if (pendingExecuteGateId != null) {
            gateCoordinator.addTestPendingExecuteDeferred(pendingExecuteGateId)
        }
        _uiState.update { it.copy(isStreaming = true) }
    }

    internal fun activeStreamTokenForTest(): String? = activeStreamToken
    internal fun activeStreamAssistantMsgIdForTest(): String? = activeStreamAssistantMsgId
    internal fun hasPendingGateDeferredsForTest(): Boolean =
        gateCoordinator.hasPendingGateDeferreds()

    fun stopStreaming() {
        val stoppedToken = activeStreamToken
        val stoppedSessionId = activeStreamSessionId
        val stoppedAssistantMsgId = activeStreamAssistantMsgId

        if (stoppedToken != null) {
            deltaBuffer.flushPendingDeltas(stoppedToken)
        } else {
            deltaBuffer.clear()
        }

        activeStreamToken = null
        activeStreamSessionId = null
        activeStreamAssistantMsgId = null

        thinkingTimerJob?.cancel()
        thinkingTimerJob = null
        milestoneSpecJob?.cancel()
        milestoneSpecJob = null
        milestoneRunnerJob?.cancel()
        milestoneRunnerJob = null
        streamingJob?.cancel()
        streamingJob = null
        gateCoordinator.cancelAndClearPendingGateDeferreds()

        val activeSpecId = _uiState.value.activeMilestoneRunSpecId
        if (activeSpecId != null) {
            val runningSpec = findMilestoneSpec(activeSpecId)
            if (runningSpec != null && runningSpec.runState == MilestoneRunState.RUNNING) {
                val pausedItems = runningSpec.milestones.map { item ->
                    if (item.status == MilestoneItemStatus.IN_PROGRESS) {
                        item.copy(status = MilestoneItemStatus.PAUSED)
                    } else {
                        item
                    }
                }
                val pausedSpec = runningSpec.copy(
                    milestones = pausedItems,
                    runState = MilestoneRunState.PAUSED_BY_USER,
                    pauseMessage = "Paused at Milestone ${(runningSpec.currentMilestoneIndex + 1).coerceAtMost(runningSpec.milestones.size)}."
                )
                updateMilestoneSpecInUi(pausedSpec, syncPlanCard = true)
            }
        }

        val hadStreamingUiState = _uiState.value.isStreaming ||
            _uiState.value.isGeneratingMilestoneSpec ||
            stoppedAssistantMsgId != null ||
            _uiState.value.activeMessages.any { msg ->
                msg.isStreaming ||
                    msg.isThinking ||
                    msg.allWriteApprovals.any { it.status == WriteGateStatus.PENDING } ||
                    msg.executeApproval?.status == ExecuteGateStatus.PENDING
            }
        if (!hadStreamingUiState) {
            _uiState.update {
                if (it.isStreaming || it.isGeneratingMilestoneSpec) {
                    it.copy(isStreaming = false, isGeneratingMilestoneSpec = false)
                } else {
                    it
                }
            }
            return
        }

        val stoppedAt = System.currentTimeMillis()
        var capturedStoppedMessage: CoreMessage? = null
        _uiState.update { state ->
            val updatedMessages = state.activeMessages.map { msg ->
                val resolvedWrites = msg.allWriteApprovals.map { gate ->
                    if (gate.status == WriteGateStatus.PENDING) {
                        gate.copy(status = WriteGateStatus.REJECTED, conflictMessage = null)
                    } else {
                        gate
                    }
                }
                val resolvedWrite = resolvedWrites.lastOrNull()
                val resolvedExecute = msg.executeApproval?.let { gate ->
                    if (gate.status == ExecuteGateStatus.PENDING) {
                        gate.copy(status = ExecuteGateStatus.DENIED, commandOutput = "Cancelled when generation stopped.")
                    } else {
                        gate
                    }
                }
                val nextMsg = if (msg.isStreaming || msg.isThinking) {
                    val finalized = if (msg.text.isBlank() &&
                        resolvedWrite == null &&
                        resolvedExecute == null
                    ) {
                        "Generation stopped."
                    } else {
                        finalizePartialMarkdown(
                            rawText = msg.text,
                            appendMarker = STOPPED_BY_USER_MARKER
                        )
                    }
                    val workedMs = if (msg.turnStartedAtMs > 0L) {
                        (stoppedAt - msg.turnStartedAtMs).coerceAtLeast(1L)
                    } else {
                        msg.workedDurationMs
                    }
                    msg.copy(
                        text = finalized,
                        workedDurationMs = maxOf(msg.workedDurationMs, workedMs),
                        writeApproval = resolvedWrite,
                        writeApprovals = resolvedWrites,
                        executeApproval = resolvedExecute,
                        isThinking = false,
                        isStreaming = false
                    )
                } else if (resolvedWrites != msg.allWriteApprovals || resolvedExecute != msg.executeApproval) {
                    msg.copy(
                        writeApproval = resolvedWrite,
                        writeApprovals = resolvedWrites,
                        executeApproval = resolvedExecute
                    )
                } else {
                    msg
                }
                if (nextMsg.id == stoppedAssistantMsgId) {
                    capturedStoppedMessage = nextMsg
                }
                nextMsg
            }
            state.copy(
                activeMessages = updatedMessages,
                isStreaming = false
            )
        }

        val stoppedMessage = capturedStoppedMessage
        if (stoppedSessionId != null && stoppedAssistantMsgId != null && stoppedMessage != null) {
            viewModelScope.launch {
                persistAssistantMessage(
                    sessionId = stoppedSessionId,
                    messageId = stoppedAssistantMsgId,
                    content = stoppedMessage.text,
                    timestampMs = stoppedAt,
                    messageSnapshot = stoppedMessage
                )
            }
        }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private suspend fun persistAssistantMessage(
        sessionId: String?,
        messageId: String,
        content: String,
        timestampMs: Long,
        messageSnapshot: CoreMessage? = null
    ) {
        if (sessionId == null) return
        val currentMsg = messageSnapshot ?: _uiState.value.activeMessages.firstOrNull { it.id == messageId }
        val allDiffs = currentMsg?.allWriteApprovals.orEmpty()
        val hasPersistedMetadata = currentMsg != null && (
            currentMsg.thoughtText.isNotBlank() ||
                currentMsg.traceSteps.isNotEmpty() ||
                allDiffs.isNotEmpty() ||
                currentMsg.executeApproval != null
            )
        if (content.isBlank() && !hasPersistedMetadata) return
        val normalizedContent = content.ifBlank {
            allDiffs.lastOrNull()?.shortSummary
                ?: currentMsg?.executeApproval?.command
                ?: "Completed tool step."
        }
        suspendRunCatching {
            withContext(Dispatchers.IO) {
                chatMessageDao.insert(
                    ChatMessageEntity(
                        id = messageId,
                        sessionId = sessionId,
                        role = ROLE_ASSISTANT,
                        content = normalizedContent,
                        createdAt = timestampMs,
                        tokenCount = estimateTokens(normalizedContent),
                        thoughtText = currentMsg?.thoughtText.orEmpty(),
                        thinkingDurationMs = currentMsg?.thinkingDurationMs ?: 0L,
                        workedDurationMs = currentMsg?.workedDurationMs ?: 0L,
                        traceStepsJson = CoreTraceSerializer.encodeTraceSteps(currentMsg?.traceSteps.orEmpty())
                    )
                )
                val diffDao = messageDiffDao
                if (diffDao != null && allDiffs.isNotEmpty()) {
                    val diffEntities = allDiffs.map { diff ->
                        MessageDiffStorageHelper.toEntity(
                            messageId = messageId,
                            data = diff,
                            filesDir = appContext.filesDir
                        )
                    }
                    diffDao.insertAll(diffEntities)
                }
                chatSessionDao.touch(sessionId, timestampMs)
            }
        }
    }

    private suspend fun handleStreamFailure(
        userMsgId: String? = null,
        assistantMsgId: String?,
        sessionId: String?,
        title: String,
        message: String,
        isKeyIssue: Boolean,
        requiresGitHubReconnect: Boolean = false,
        isQuotaOrCapacityPause: Boolean = false,
        pauseReason: TurnPauseReason? = null,
        rawPrompt: String,
        attachments: List<ComposerAttachment>,
        contextChips: Set<ComposerContextChip> = emptySet()
    ) {
        thinkingTimerJob?.cancel()
        thinkingTimerJob = null
        val currentMsg = assistantMsgId?.let { id ->
            _uiState.value.activeMessages.firstOrNull { it.id == id }
        }
        val hasStreamedText = currentMsg != null && currentMsg.text.isNotBlank()
        val hasToolOrThoughtActivity = currentMsg != null && (
            currentMsg.thoughtText.isNotBlank() ||
                currentMsg.traceSteps.isNotEmpty() ||
                currentMsg.allWriteApprovals.isNotEmpty() ||
                currentMsg.executeApproval != null
            )

        if (hasStreamedText) {
            val failedAt = System.currentTimeMillis()
            val workedMs = if (currentMsg.turnStartedAtMs > 0L) {
                (failedAt - currentMsg.turnStartedAtMs).coerceAtLeast(1L)
            } else {
                currentMsg.workedDurationMs
            }
            val cleanedPartial = resolveStreamFailureText(currentMsg.text)
            val snapshot = currentMsg.copy(
                text = cleanedPartial,
                workedDurationMs = maxOf(currentMsg.workedDurationMs, workedMs),
                isThinking = false,
                isStreaming = false,
                pauseReason = pauseReason ?: currentMsg.pauseReason
            )
            updateActiveMessage(assistantMsgId) { snapshot }
            persistAssistantMessage(
                sessionId = sessionId,
                messageId = assistantMsgId,
                content = cleanedPartial,
                timestampMs = failedAt,
                messageSnapshot = snapshot
            )
            showRecoverableError(
                title = title,
                message = "$message Partial response preserved.",
                isKeyIssue = isKeyIssue,
                requiresGitHubReconnect = requiresGitHubReconnect,
                isQuotaOrCapacityPause = isQuotaOrCapacityPause,
                restoreDraft = "",
                restoreAttachments = emptyList(),
                restoreContextChips = emptySet()
            )
        } else if (hasToolOrThoughtActivity) {
            val failedAt = System.currentTimeMillis()
            val workedMs = if (currentMsg.turnStartedAtMs > 0L) {
                (failedAt - currentMsg.turnStartedAtMs).coerceAtLeast(1L)
            } else {
                currentMsg.workedDurationMs
            }
            val snapshot = currentMsg.copy(
                text = "",
                workedDurationMs = maxOf(currentMsg.workedDurationMs, workedMs),
                isThinking = false,
                isStreaming = false,
                pauseReason = pauseReason ?: currentMsg.pauseReason
            )
            updateActiveMessage(assistantMsgId) { snapshot }
            persistAssistantMessage(
                sessionId = sessionId,
                messageId = assistantMsgId,
                content = "",
                timestampMs = failedAt,
                messageSnapshot = snapshot
            )
            showRecoverableError(
                title = title,
                message = message,
                isKeyIssue = isKeyIssue,
                requiresGitHubReconnect = requiresGitHubReconnect,
                isQuotaOrCapacityPause = isQuotaOrCapacityPause,
                restoreDraft = "",
                restoreAttachments = emptyList(),
                restoreContextChips = emptySet()
            )
        } else {
            if (assistantMsgId != null) {
                removeEmptyStreamingPlaceholder(assistantMsgId)
            }
            if (userMsgId != null && !isQuotaOrCapacityPause) {
                _uiState.update { state ->
                    state.copy(activeMessages = state.activeMessages.filterNot { it.id == userMsgId })
                }
                if (sessionId != null) {
                    suspendRunCatching { chatMessageDao.deleteById(userMsgId) }
                }
            }
            showRecoverableError(
                title = title,
                message = message,
                isKeyIssue = isKeyIssue,
                requiresGitHubReconnect = requiresGitHubReconnect,
                isQuotaOrCapacityPause = isQuotaOrCapacityPause,
                restoreDraft = if (userMsgId != null && !isQuotaOrCapacityPause) rawPrompt else "",
                restoreAttachments = attachments,
                restoreContextChips = contextChips
            )
        }
    }

    private suspend fun ensureActiveSessionPersisted(
        firstPrompt: String,
        snapshot: CoreUiState
    ): String? {
        val existingId = snapshot.activeThreadId
        if (existingId != null) return existingId

        val projectId = snapshot.activeWorkspaceId ?: return null
        val newId = "session_${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        val title = firstPrompt
            .replace("\n", " ")
            .trim()
            .take(42)
            .ifEmpty { "New chat" }

        val entity = ChatSessionEntity(
            id = newId,
            projectId = projectId,
            title = title,
            modelId = snapshot.selectedModel.id,
            createdAt = now,
            updatedAt = now
        )
        suspendRunCatching { chatSessionDao.insert(entity) }
        return newId
    }

    private fun showRecoverableError(
        title: String,
        message: String,
        isKeyIssue: Boolean,
        requiresGitHubReconnect: Boolean = false,
        isQuotaOrCapacityPause: Boolean = false,
        restoreDraft: String,
        restoreAttachments: List<ComposerAttachment> = emptyList(),
        restoreContextChips: Set<ComposerContextChip> = emptySet()
    ) {
        val keptDraft = _composerInput.value.ifBlank { restoreDraft }
        _composerInput.value = keptDraft
        _uiState.update { state ->
            val keptAttachments = state.pendingAttachments.ifEmpty { restoreAttachments }
            val keptChips = state.selectedContextChips.ifEmpty { restoreContextChips }
            if (state.activeMessages.isEmpty()) {
                state.copy(
                    screenState = CoreScreenState.Error(title, message, isKeyIssue, requiresGitHubReconnect),
                    inlineError = null,
                    pendingAttachments = keptAttachments,
                    selectedContextChips = keptChips,
                    isStreaming = false
                )
            } else {
                state.copy(
                    screenState = CoreScreenState.Content,
                    inlineError = CoreInlineError(
                        title = title,
                        message = message,
                        isKeyIssue = isKeyIssue,
                        requiresGitHubReconnect = requiresGitHubReconnect,
                        isQuotaOrCapacityPause = isQuotaOrCapacityPause
                    ),
                    pendingAttachments = keptAttachments,
                    selectedContextChips = keptChips,
                    isStreaming = false
                )
            }
        }
    }

    private fun removeEmptyStreamingPlaceholder(messageId: String) {
        _uiState.update { state ->
            val cleaned = state.activeMessages.mapNotNull { msg ->
                if (msg.id == messageId && msg.text.isBlank() &&
                    msg.allWriteApprovals.isEmpty() && msg.executeApproval == null
                ) {
                    null
                } else if (msg.id == messageId) {
                    msg.copy(isStreaming = false)
                } else {
                    msg
                }
            }
            state.copy(activeMessages = cleaned)
        }
    }

    private fun updateActiveMessage(
        messageId: String,
        transform: (CoreMessage) -> CoreMessage
    ) {
        _uiState.update { state ->
            state.copy(
                activeMessages = state.activeMessages.map { msg ->
                    if (msg.id == messageId) transform(msg) else msg
                }
            )
        }
    }

    private fun ChatSessionEntity.toCoreThread(tokenCount: Int): CoreThread {
        val now = System.currentTimeMillis()
        val group = classifyThreadGroup(updatedAt, now)
        return CoreThread(
            id = id,
            title = title,
            subtitle = formatThreadTimestamp(updatedAt, now),
            group = group,
            tokenCount = tokenCount,
            modelId = modelId,
            updatedAtMs = updatedAt
        )
    }

    private fun ChatMessageEntity.toCoreMessage(
        restoredDiffs: List<WriteApprovalData> = emptyList()
    ): CoreMessage = CoreMessage(
        id = id,
        role = if (role == ROLE_USER) CoreMessageRole.USER else CoreMessageRole.ASSISTANT,
        text = content,
        timestampLabel = formatTimeShort(createdAt),
        attachedContexts = CoreTraceSerializer.decodeAttachmentBadges(attachmentsJson),
        thoughtText = thoughtText.orEmpty(),
        thinkingDurationMs = thinkingDurationMs,
        workedDurationMs = workedDurationMs,
        isThinking = false,
        traceSteps = CoreTraceSerializer.decodeTraceSteps(traceStepsJson),
        writeApproval = restoredDiffs.lastOrNull(),
        writeApprovals = restoredDiffs,
        isStreaming = false
    )

    private fun formatTimeShort(timestampMs: Long): String =
        CoreContextPromptBuilder.TIME_SHORT_FORMATTER.format(
            Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault())
        )

    private fun estimateTokens(text: String): Int = (text.length / 4).coerceAtLeast(1)

    companion object {
        private const val ROLE_USER = "user"
        private const val ROLE_ASSISTANT = "assistant"
        private const val MAX_PENDING_ATTACHMENTS = 5

        internal const val CONTINUE_AGENT_TURN_PROMPT = CoreContextPromptBuilder.CONTINUE_AGENT_TURN_PROMPT
        internal const val GITHUB_SESSION_EXPIRED_TITLE = CoreContextPromptBuilder.GITHUB_SESSION_EXPIRED_TITLE
        internal const val GITHUB_SESSION_EXPIRED_MESSAGE = CoreContextPromptBuilder.GITHUB_SESSION_EXPIRED_MESSAGE
        internal const val STOPPED_BY_USER_MARKER = CoreContextPromptBuilder.STOPPED_BY_USER_MARKER
        internal const val STREAM_INTERRUPTED_MARKER = CoreContextPromptBuilder.STREAM_INTERRUPTED_MARKER

        internal fun classifyThreadGroup(
            timestampMs: Long,
            nowMs: Long,
            zone: ZoneId = ZoneId.systemDefault()
        ): ThreadGroup = CoreContextPromptBuilder.classifyThreadGroup(timestampMs, nowMs, zone)

        internal fun formatThreadTimestamp(
            timestampMs: Long,
            nowMs: Long,
            zone: ZoneId = ZoneId.systemDefault()
        ): String = CoreContextPromptBuilder.formatThreadTimestamp(timestampMs, nowMs, zone)

        internal fun resolveEffectiveContextChips(
            rawPrompt: String,
            selectedChips: Set<ComposerContextChip>
        ): Set<ComposerContextChip> =
            CoreContextPromptBuilder.resolveEffectiveContextChips(rawPrompt, selectedChips)

        internal fun resolveStreamFailureText(currentText: String): String =
            CoreContextPromptBuilder.resolveStreamFailureText(currentText)

        fun finalizePartialMarkdown(
            rawText: String,
            appendMarker: String? = null
        ): String = CoreContextPromptBuilder.finalizePartialMarkdown(rawText, appendMarker)

        internal fun buildWorkflowFailureDiagnosisPrompt(
            report: WorkflowFailureLogReport
        ): String = CoreContextPromptBuilder.buildWorkflowFailureDiagnosisPrompt(report)

        internal fun isGitHubBackedProvider(provider: AiProvider): Boolean =
            CoreContextPromptBuilder.isGitHubBackedProvider(provider)

        internal fun classifyStreamExceptionTitleAndMessage(err: Throwable): Pair<String, String> =
            CoreContextPromptBuilder.classifyStreamExceptionTitleAndMessage(err)

        internal fun isCloudOrCopilot401(
            provider: AiProvider,
            error: GeminiApiException
        ): Boolean = CoreContextPromptBuilder.isCloudOrCopilot401(provider, error)

        internal const val MAX_AUTO_CONTINUE_SEGMENTS = 2

        internal fun shouldAutoContinue(
            autoContinueEnabled: Boolean,
            provider: AiProvider,
            pauseReason: TurnPauseReason?,
            trippedCircuitBreaker: Boolean,
            activePlanSteps: List<CorePlanStep>,
            segmentsUsed: Int
        ): Boolean {
            if (!autoContinueEnabled) return false
            if (provider == AiProvider.CODEVEAN_CLOUD) return false
            if (trippedCircuitBreaker) return false
            if (segmentsUsed >= MAX_AUTO_CONTINUE_SEGMENTS) return false
            val eligiblePause = pauseReason == TurnPauseReason.TURN_BUDGET_REACHED ||
                pauseReason == TurnPauseReason.OUTER_TIMEOUT_REACHED
            if (!eligiblePause) return false
            return activePlanSteps.any {
                it.status == PlanStepStatus.PENDING || it.status == PlanStepStatus.IN_PROGRESS
            }
        }
    }

    class Factory(
        private val appContext: Context,
        private val projectsRepository: ProjectsRepository,
        private val chatSessionDao: ChatSessionDao,
        private val chatMessageDao: ChatMessageDao,
        private val workspaceFileManager: WorkspaceFileManager,
        private val workspaceCheckpointManager: WorkspaceCheckpointManager,
        private val settingsRepository: SettingsRepository,
        private val secretVault: SecretVault,
        private val multiProviderAiClient: MultiProviderAiClient,
        private val gitHubApiClient: GitHubApiClient,
        private val agentEngine: AgentEngine,
        private val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent>,
        private val authRepository: AuthRepository? = null,
        private val messageDiffDao: MessageDiffDao? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CoreViewModel(
                appContext = appContext,
                projectsRepository = projectsRepository,
                chatSessionDao = chatSessionDao,
                chatMessageDao = chatMessageDao,
                workspaceFileManager = workspaceFileManager,
                workspaceCheckpointManager = workspaceCheckpointManager,
                settingsRepository = settingsRepository,
                secretVault = secretVault,
                multiProviderAiClient = multiProviderAiClient,
                gitHubApiClient = gitHubApiClient,
                agentEngine = agentEngine,
                workspaceFileChanges = workspaceFileChanges,
                authRepository = authRepository,
                messageDiffDao = messageDiffDao
            ) as T
        }
    }
}
