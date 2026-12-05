package com.example.feature.core

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.data.local.ChatMessageDao
import com.example.core.data.local.ChatMessageEntity
import com.example.core.data.local.ChatSessionDao
import com.example.core.data.local.ChatSessionEntity
import com.example.core.data.preferences.CorePermissionMode
import com.example.core.data.preferences.SettingsRepository
import com.example.core.data.remote.AiProvider
import com.example.core.data.remote.GeminiApiException
import com.example.core.data.remote.GeminiContent
import com.example.core.data.remote.GeminiPart
import com.example.core.data.remote.MultiProviderAiClient
import com.example.core.data.security.SecretVault
import com.example.core.data.workspace.WorkspaceFileManager
import com.example.core.di.WorkspaceFileChangeEvent
import com.example.feature.projects.ProjectsRepository
import com.example.feature.weave.CodeDiagnosticsEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Production UDF ViewModel for Core AI (M3 Pass 2).
 * Wires live Gemini SSE streaming via [AgentEngine] + [GeminiApiClient],
 * Room session/message persistence, real `@file`/`@folder`/`@terminal` context injection,
 * 3-gate approval suspension, and shared workspace file-change broadcasts to Weave.
 */
class CoreViewModel(
    private val projectsRepository: ProjectsRepository,
    private val chatSessionDao: ChatSessionDao,
    private val chatMessageDao: ChatMessageDao,
    private val workspaceFileManager: WorkspaceFileManager,
    private val settingsRepository: SettingsRepository,
    private val secretVault: SecretVault,
    private val multiProviderAiClient: MultiProviderAiClient,
    private val agentEngine: AgentEngine,
    private val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent>
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        CoreUiState(screenState = CoreScreenState.Loading)
    )
    val uiState: StateFlow<CoreUiState> = _uiState.asStateFlow()

    private var streamingJob: Job? = null
    private var sessionsObserverJob: Job? = null
    private var lastSubmittedPrompt: String? = null
    private var observedProjectId: String? = null
    private var observedProvider: AiProvider? = null
    private var hasInitializedFirstThread: Boolean = false

    private val sessionAllowedCommands = mutableSetOf<String>()
    private val pendingWriteDeferreds = mutableMapOf<String, CompletableDeferred<WriteGateDecision>>()
    private val pendingExecuteDeferreds = mutableMapOf<String, CompletableDeferred<ExecuteGateDecision>>()

    init {
        observeWorkspaceAndSettings()
        refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = true)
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
                observedProvider = settings.selectedAiProvider

                _uiState.update { current ->
                    val candidateModels = if (providerChanged) {
                        settings.selectedAiProvider.fallbackModels()
                    } else {
                        current.availableModels
                    }
                    val syncedModel = candidateModels.firstOrNull { it.id == settings.selectedModelId }
                        ?: CoreModelOption(
                            id = settings.selectedModelId,
                            displayName = settings.selectedModelId,
                            contextWindowTokens = 200_000,
                            description = "Selected ${settings.selectedAiProvider.shortLabel} model"
                        )
                    current.copy(
                        activeWorkspaceId = project?.id,
                        activeWorkspacePath = project?.workspacePath,
                        workspaceName = name,
                        workspacePathLabel = sanitizedPath,
                        selectedProvider = settings.selectedAiProvider,
                        customBaseUrl = settings.customProviderBaseUrl,
                        availableModels = candidateModels,
                        permissionMode = settings.defaultPermissionMode,
                        selectedModel = syncedModel
                    )
                }

                if (providerChanged) {
                    refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = true)
                }

                val nextProjectId = project?.id
                if (nextProjectId != observedProjectId) {
                    observedProjectId = nextProjectId
                    hasInitializedFirstThread = false
                    sessionAllowedCommands.clear()
                    if (nextProjectId != null) {
                        observeProjectSessions(nextProjectId)
                    } else {
                        sessionsObserverJob?.cancel()
                        _uiState.update {
                            it.copy(
                                screenState = CoreScreenState.Empty,
                                threads = emptyList(),
                                activeThreadId = null,
                                activeMessages = emptyList(),
                                activeThreadTokenCount = 0
                            )
                        }
                    }
                }
            }
        }
    }

    private fun observeProjectSessions(projectId: String) {
        sessionsObserverJob?.cancel()
        sessionsObserverJob = viewModelScope.launch {
            chatSessionDao.observeByProject(projectId).collect { entities ->
                val currentActiveId = _uiState.value.activeThreadId
                val threads = entities.map { entity ->
                    val tokenSum = runCatching { chatMessageDao.sumTokensBySession(entity.id) }
                        .getOrDefault(0)
                    entity.toCoreThread(tokenCount = tokenSum)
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
        viewModelScope.launch {
            val entities = runCatching { chatMessageDao.getBySessionOnce(sessionId) }
                .getOrDefault(emptyList())
            val messages = entities.map { it.toCoreMessage() }
            val tokens = entities.sumOf { it.tokenCount }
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
                    activeReviewWriteId = messages.asReversed().firstNotNullOfOrNull { it.writeApproval?.id }
                )
            }
        }
    }

    fun syncActiveEditorContext(relativePath: String?, diagnosticMessage: String?) {
        _uiState.update { state ->
            state.copy(
                activeFilePath = relativePath,
                activeFileName = relativePath?.substringAfterLast('/') ?: state.activeFileName,
                activeDiagnosticMessage = diagnosticMessage
            )
        }
    }

    fun refreshLocalApiKeyStatus(fetchModelsIfKeyPresent: Boolean = false) {
        viewModelScope.launch {
            val provider = _uiState.value.selectedProvider
            val configured = AiProvider.entries
                .filter { secretVault.hasSecret(it.vaultKey) }
                .toSet()
            val hasKey = provider in configured
            val suffix = if (hasKey) secretVault.getMaskedSuffix(provider.vaultKey) else null
            _uiState.update {
                it.copy(
                    configuredProviders = configured,
                    hasLocalApiKey = hasKey,
                    maskedApiKeySuffix = suffix
                )
            }
            if (fetchModelsIfKeyPresent && hasKey) {
                refreshAvailableModels()
            }
        }
    }

    fun refreshAvailableModels() {
        viewModelScope.launch {
            val provider = _uiState.value.selectedProvider
            val customBaseUrl = _uiState.value.customBaseUrl
            _uiState.update { it.copy(isFetchingModels = true, modelsLoadError = null) }
            multiProviderAiClient.fetchAvailableModels(provider, customBaseUrl)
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
                        if (state.selectedProvider != provider) return@update state
                        val updatedSelected = options.firstOrNull { it.id == state.selectedModel.id }
                            ?: options.first()
                        state.copy(
                            availableModels = options,
                            selectedModel = updatedSelected,
                            isFetchingModels = false,
                            modelsLoadError = null
                        )
                    }
                }
                .onFailure { err ->
                    val msg = (err as? GeminiApiException)?.userMessage
                        ?: "Using default ${provider.shortLabel} model list."
                    _uiState.update { state ->
                        state.copy(
                            isFetchingModels = false,
                            modelsLoadError = msg
                        )
                    }
                }
        }
    }

    fun selectProvider(provider: AiProvider) {
        if (provider == _uiState.value.selectedProvider) return
        viewModelScope.launch {
            settingsRepository.setSelectedAiProvider(provider, resetModelToDefault = true)
        }
    }

    fun saveCustomBaseUrl(baseUrl: String) {
        val cleaned = baseUrl.trim().trimEnd('/')
        if (cleaned.isEmpty()) return
        viewModelScope.launch {
            settingsRepository.setCustomProviderBaseUrl(cleaned)
            _uiState.update {
                it.copy(
                    customBaseUrl = cleaned,
                    statusMessage = "Saved custom endpoint base URL."
                )
            }
            if (secretVault.hasSecret(AiProvider.CUSTOM_OPENAI.vaultKey)) {
                refreshAvailableModels()
            }
        }
    }

    fun saveLocalApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        val provider = _uiState.value.selectedProvider
        if (trimmed.length < 8) {
            _uiState.update { it.copy(statusMessage = "Enter a valid ${provider.displayName} API key (8+ chars).") }
            return
        }
        viewModelScope.launch {
            secretVault.putSecret(provider.vaultKey, trimmed)
            refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = true)
            _uiState.update { state ->
                val recoveredState = if (state.screenState is CoreScreenState.Error) {
                    if (state.activeMessages.isEmpty()) CoreScreenState.Empty else CoreScreenState.Content
                } else {
                    state.screenState
                }
                state.copy(
                    screenState = recoveredState,
                    inlineError = null,
                    statusMessage = "${provider.shortLabel} API key encrypted in Android Keystore."
                )
            }
        }
    }

    fun clearLocalApiKey() {
        val provider = _uiState.value.selectedProvider
        viewModelScope.launch {
            secretVault.removeSecret(provider.vaultKey)
            refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = false)
            _uiState.update {
                it.copy(
                    availableModels = provider.fallbackModels(),
                    statusMessage = "Removed local ${provider.shortLabel} API key."
                )
            }
        }
    }

    fun onComposerInputChanged(input: String) {
        _uiState.update { it.copy(composerInput = input) }
    }

    fun toggleAttachmentChipsRow() {
        _uiState.update { it.copy(showAttachmentChips = !it.showAttachmentChips) }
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
        _uiState.update { state ->
            state.copy(
                activeThreadId = null,
                activeMessages = emptyList(),
                activeThreadTokenCount = 0,
                screenState = CoreScreenState.Empty,
                inlineError = null,
                composerInput = "",
                selectedContextChips = emptySet(),
                activeReviewWriteId = null
            )
        }
    }

    fun selectThread(threadId: String) {
        stopStreaming()
        loadThreadFromRoom(threadId)
    }

    fun openModelPermissionsSheet() {
        val provider = _uiState.value.selectedProvider
        val hasKey = secretVault.hasSecret(provider.vaultKey)
        refreshLocalApiKeyStatus(
            fetchModelsIfKeyPresent = hasKey && _uiState.value.availableModels == provider.fallbackModels()
        )
        _uiState.update { it.copy(isModelSheetVisible = true) }
    }

    fun dismissModelPermissionsSheet() {
        _uiState.update { it.copy(isModelSheetVisible = false) }
    }

    fun selectModel(model: CoreModelOption) {
        viewModelScope.launch {
            settingsRepository.setSelectedModelId(model.id)
        }
        _uiState.update { it.copy(selectedModel = model) }
    }

    fun selectPermissionMode(mode: CorePermissionMode) {
        viewModelScope.launch {
            settingsRepository.setDefaultPermissionMode(mode)
        }
        _uiState.update { it.copy(permissionMode = mode) }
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
                customReviewWriteApproval = writeApproval,
                isReviewSideBySideOverride = null
            )
        }
    }

    fun toggleReviewDiffLayout(currentlySideBySide: Boolean) {
        _uiState.update { it.copy(isReviewSideBySideOverride = !currentlySideBySide) }
    }

    fun toggleInlineDiffExpanded(writeGateId: String) {
        updateWriteApprovalById(writeGateId) { current ->
            current.copy(isExpandedInline = !current.isExpandedInline)
        }
    }

    fun acceptWriteApproval(writeGateId: String, editedProposedLines: List<String>? = null) {
        val overrideContent = editedProposedLines?.joinToString("\n")
        val deferred = pendingWriteDeferreds.remove(writeGateId)
        if (deferred != null) {
            deferred.complete(WriteGateDecision.Accept(overrideContent))
            return
        }

        // Direct fallback if user accepts a pending write gate after stream paused or from Review/Learn
        val gate = findWriteApproval(writeGateId) ?: return
        val workspacePath = _uiState.value.activeWorkspacePath ?: return
        viewModelScope.launch {
            val targetFile = runCatching {
                workspaceFileManager.resolveConfinedFile(workspacePath, gate.filePath)
            }.getOrNull() ?: return@launch

            val finalContent = overrideContent ?: gate.proposedContent
            when (
                val result = UnifiedDiffEngine.applyPatchSafely(
                    file = targetFile,
                    expectedOriginalHash = gate.originalHash,
                    proposedContent = finalContent
                )
            ) {
                is PatchApplyResult.Applied -> {
                    val recomputed = UnifiedDiffEngine.generateDiff(gate.originalContent, finalContent)
                    updateWriteApprovalById(writeGateId) { current ->
                        current.copy(
                            proposedContent = finalContent,
                            beforeLines = recomputed.beforeLines,
                            proposedLines = recomputed.proposedLines,
                            unifiedLines = recomputed.unifiedLines,
                            status = WriteGateStatus.ACCEPTED
                        )
                    }
                    workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, gate.filePath))
                    _uiState.update { it.copy(statusMessage = "Patched ${gate.fileName} (${result.bytesWritten} bytes).") }
                }
                is PatchApplyResult.Conflict -> {
                    _uiState.update { it.copy(statusMessage = result.message) }
                }
                is PatchApplyResult.Failure -> {
                    _uiState.update { it.copy(statusMessage = result.message) }
                }
            }
        }
    }

    fun rejectWriteApproval(writeGateId: String) {
        val deferred = pendingWriteDeferreds.remove(writeGateId)
        if (deferred != null) {
            deferred.complete(WriteGateDecision.Reject)
            return
        }
        updateWriteApprovalById(writeGateId) { gate ->
            gate.copy(status = WriteGateStatus.REJECTED)
        }
        _uiState.update { it.copy(statusMessage = "Rejected proposed edit. File left unchanged on disk.") }
    }

    fun approveExecuteCommand(executeGateId: String, allowForSession: Boolean) {
        val decision = if (allowForSession) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            ExecuteGateDecision.RUN_ONCE
        }
        val deferred = pendingExecuteDeferreds.remove(executeGateId)
        if (deferred != null) {
            deferred.complete(decision)
            return
        }
        val status = if (allowForSession) {
            ExecuteGateStatus.ALLOWED_FOR_SESSION
        } else {
            ExecuteGateStatus.RAN_ONCE
        }
        updateExecuteApprovalById(executeGateId) { gate ->
            gate.copy(
                status = status,
                commandOutput = "Command approved (${gate.command}). Live local shell & Gradle execution bridges in Milestone 4 (M4)."
            )
        }
    }

    fun denyExecuteCommand(executeGateId: String) {
        val deferred = pendingExecuteDeferreds.remove(executeGateId)
        if (deferred != null) {
            deferred.complete(ExecuteGateDecision.DENY)
            return
        }
        updateExecuteApprovalById(executeGateId) { gate ->
            gate.copy(
                status = ExecuteGateStatus.DENIED,
                commandOutput = "Execution denied by user."
            )
        }
        _uiState.update { it.copy(statusMessage = "Blocked shell command execution.") }
    }

    fun openLearnModeForWriteGate(writeGateId: String? = null) {
        val gate = if (writeGateId != null) findWriteApproval(writeGateId) else _uiState.value.latestWriteApproval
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
        _uiState.update { it.copy(composerInput = prompt) }
        sendMessage()
    }

    fun dismissInlineError() {
        _uiState.update { it.copy(inlineError = null) }
    }

    fun sendMessage() {
        val rawPrompt = _uiState.value.composerInput.trim()
        if (rawPrompt.isEmpty() || _uiState.value.isStreaming) return

        val stateSnapshot = _uiState.value
        val selectedChips = stateSnapshot.selectedContextChips
        lastSubmittedPrompt = rawPrompt

        // Check active provider BYOK API key upfront without losing the user's draft prompt
        val activeProvider = stateSnapshot.selectedProvider
        if (!secretVault.hasSecret(activeProvider.vaultKey)) {
            val missing = GeminiApiException.MissingProviderApiKey(activeProvider.displayName)
            showRecoverableError(
                title = missing.userTitle,
                message = missing.userMessage,
                isKeyIssue = true,
                restoreDraft = rawPrompt
            )
            return
        }

        streamingJob?.cancel()
        streamingJob = viewModelScope.launch {
            val sessionId = ensureActiveSessionPersisted(rawPrompt, stateSnapshot)
            val userMsgId = "user_${UUID.randomUUID()}"
            val nowMs = System.currentTimeMillis()
            val userMessage = CoreMessage(
                id = userMsgId,
                role = CoreMessageRole.USER,
                text = rawPrompt,
                timestampLabel = formatTimeShort(nowMs),
                attachedContexts = selectedChips.map { it.tag }
            )

            // Build real context injection from active workspace for @file / @folder / @terminal
            val injectedPrompt = buildContextEnrichedPrompt(
                rawPrompt = rawPrompt,
                chips = selectedChips,
                workspacePath = stateSnapshot.activeWorkspacePath,
                activeFilePath = stateSnapshot.activeFilePath
            )

            // Build Gemini conversation history prior to this turn + current user turn
            val priorHistory = _uiState.value.activeMessages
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
                parts = listOf(GeminiPart(text = injectedPrompt))
            )

            val assistantMsgId = "ai_${UUID.randomUUID()}"
            val streamingPlaceholder = CoreMessage(
                id = assistantMsgId,
                role = CoreMessageRole.ASSISTANT,
                text = "",
                timestampLabel = formatTimeShort(nowMs),
                isStreaming = true
            )

            _uiState.update { state ->
                state.copy(
                    activeThreadId = sessionId,
                    activeMessages = state.activeMessages + userMessage + streamingPlaceholder,
                    composerInput = "",
                    selectedContextChips = emptySet(),
                    showAttachmentChips = false,
                    inlineError = null,
                    screenState = CoreScreenState.Content,
                    isStreaming = true
                )
            }

            // Persist user turn to Room if a project exists
            if (sessionId != null) {
                runCatching {
                    chatMessageDao.insert(
                        ChatMessageEntity(
                            id = userMsgId,
                            sessionId = sessionId,
                            role = ROLE_USER,
                            content = rawPrompt,
                            createdAt = nowMs,
                            tokenCount = estimateTokens(rawPrompt)
                        )
                    )
                    chatSessionDao.touch(sessionId, nowMs)
                }
            }

            try {
                val callbacks = object : AgentGateCallbacks {
                    override fun onTextDelta(accumulatedText: String) {
                        updateActiveMessage(assistantMsgId) { msg ->
                            msg.copy(text = accumulatedText, isStreaming = true)
                        }
                    }

                    override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) {
                        if (totalTokens > 0) {
                            _uiState.update { it.copy(activeThreadTokenCount = totalTokens) }
                        }
                    }

                    override fun onReadActivity(inspectedPaths: List<String>) {
                        updateActiveMessage(assistantMsgId) { msg ->
                            msg.copy(
                                readStatus = ReadStatusCardData(
                                    summary = "No files changed",
                                    inspectedPaths = inspectedPaths
                                )
                            )
                        }
                    }

                    override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) {
                        updateActiveMessage(assistantMsgId) { msg ->
                            msg.copy(writeApproval = writeApproval)
                        }
                        _uiState.update {
                            it.copy(
                                activeReviewWriteId = writeApproval.id,
                                statusMessage = resultMessage
                            )
                        }
                    }

                    override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision {
                        val deferred = CompletableDeferred<WriteGateDecision>()
                        pendingWriteDeferreds[writeApproval.id] = deferred
                        updateActiveMessage(assistantMsgId) { msg ->
                            msg.copy(writeApproval = writeApproval)
                        }
                        _uiState.update { it.copy(activeReviewWriteId = writeApproval.id) }
                        return try {
                            deferred.await()
                        } finally {
                            pendingWriteDeferreds.remove(writeApproval.id)
                        }
                    }

                    override fun onWriteResolved(
                        writeGateId: String,
                        status: WriteGateStatus,
                        updatedProposedContent: String?,
                        message: String
                    ) {
                        updateWriteApprovalById(writeGateId) { current ->
                            if (updatedProposedContent != null && updatedProposedContent != current.proposedContent) {
                                val recomputed = UnifiedDiffEngine.generateDiff(
                                    current.originalContent,
                                    updatedProposedContent
                                )
                                current.copy(
                                    proposedContent = updatedProposedContent,
                                    beforeLines = recomputed.beforeLines,
                                    proposedLines = recomputed.proposedLines,
                                    unifiedLines = recomputed.unifiedLines,
                                    status = status
                                )
                            } else {
                                current.copy(status = status)
                            }
                        }
                        _uiState.update { it.copy(statusMessage = message) }
                    }

                    override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision {
                        val deferred = CompletableDeferred<ExecuteGateDecision>()
                        pendingExecuteDeferreds[executeApproval.id] = deferred
                        updateActiveMessage(assistantMsgId) { msg ->
                            msg.copy(executeApproval = executeApproval)
                        }
                        return try {
                            deferred.await()
                        } finally {
                            pendingExecuteDeferreds.remove(executeApproval.id)
                        }
                    }

                    override fun onExecuteResolved(
                        executeGateId: String,
                        status: ExecuteGateStatus,
                        outputMessage: String
                    ) {
                        updateExecuteApprovalById(executeGateId) { current ->
                            current.copy(status = status, commandOutput = outputMessage)
                        }
                        _uiState.update { it.copy(statusMessage = outputMessage) }
                    }

                    override suspend fun onWorkspaceFilePatched(relativePath: String) {
                        val path = _uiState.value.activeWorkspacePath ?: return
                        workspaceFileChanges.emit(WorkspaceFileChangeEvent(path, relativePath))
                    }
                }

                val runResult = agentEngine.runAgentTurn(
                    provider = _uiState.value.selectedProvider,
                    modelId = _uiState.value.selectedModel.id,
                    customBaseUrl = _uiState.value.customBaseUrl,
                    workspaceName = _uiState.value.workspaceName,
                    workspacePath = _uiState.value.activeWorkspacePath,
                    permissionMode = _uiState.value.permissionMode,
                    conversationHistory = fullHistory,
                    sessionAllowedCommands = sessionAllowedCommands,
                    callbacks = callbacks
                )

                val finalText = runResult.finalText.ifBlank { "Done." }
                updateActiveMessage(assistantMsgId) { msg ->
                    msg.copy(text = finalText, isStreaming = false)
                }

                val finishedAt = System.currentTimeMillis()
                val recordedTokens = if (runResult.totalTokens > 0) {
                    runResult.totalTokens
                } else {
                    _uiState.value.activeThreadTokenCount + estimateTokens(finalText)
                }
                _uiState.update {
                    it.copy(
                        isStreaming = false,
                        activeThreadTokenCount = recordedTokens
                    )
                }

                if (sessionId != null) {
                    runCatching {
                        chatMessageDao.insert(
                            ChatMessageEntity(
                                id = assistantMsgId,
                                sessionId = sessionId,
                                role = ROLE_ASSISTANT,
                                content = finalText,
                                createdAt = finishedAt,
                                tokenCount = estimateTokens(finalText)
                            )
                        )
                        chatSessionDao.touch(sessionId, finishedAt)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (apiErr: GeminiApiException) {
                removeEmptyStreamingPlaceholder(assistantMsgId)
                showRecoverableError(
                    title = apiErr.userTitle,
                    message = apiErr.userMessage,
                    isKeyIssue = apiErr.isKeyIssue,
                    restoreDraft = rawPrompt
                )
            } catch (err: Exception) {
                removeEmptyStreamingPlaceholder(assistantMsgId)
                showRecoverableError(
                    title = "Core request interrupted",
                    message = err.message ?: "Unexpected error while streaming from Gemini.",
                    isKeyIssue = false,
                    restoreDraft = rawPrompt
                )
            } finally {
                _uiState.update { it.copy(isStreaming = false) }
            }
        }
    }

    fun retryAfterError() {
        val draft = _uiState.value.composerInput.trim().ifEmpty { lastSubmittedPrompt.orEmpty() }
        _uiState.update {
            it.copy(
                inlineError = null,
                screenState = if (it.activeMessages.isEmpty()) CoreScreenState.Empty else CoreScreenState.Content,
                composerInput = draft
            )
        }
        if (draft.isNotEmpty()) {
            sendMessage()
        }
    }

    fun stopStreaming() {
        streamingJob?.cancel()
        streamingJob = null
        pendingWriteDeferreds.values.forEach { it.cancel() }
        pendingWriteDeferreds.clear()
        pendingExecuteDeferreds.values.forEach { it.cancel() }
        pendingExecuteDeferreds.clear()

        _uiState.update { state ->
            val updatedMessages = state.activeMessages.map { msg ->
                if (msg.isStreaming) {
                    msg.copy(
                        text = if (msg.text.isBlank()) {
                            "Generation stopped."
                        } else {
                            "${msg.text}\n\n> [!ALERT] Stopped by user before completion."
                        },
                        isStreaming = false
                    )
                } else {
                    msg
                }
            }
            state.copy(
                activeMessages = updatedMessages,
                isStreaming = false
            )
        }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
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
        runCatching { chatSessionDao.insert(entity) }
        return newId
    }

    private suspend fun buildContextEnrichedPrompt(
        rawPrompt: String,
        chips: Set<ComposerContextChip>,
        workspacePath: String?,
        activeFilePath: String?
    ): String {
        if (chips.isEmpty() || workspacePath.isNullOrBlank()) return rawPrompt
        val blocks = mutableListOf<String>()

        if (ComposerContextChip.FILE in chips) {
            val targetPath = activeFilePath ?: runCatching {
                workspaceFileManager.listWorkspaceTree(workspacePath)
                    .firstOrNull { !it.isDirectory }
                    ?.relativePath
            }.getOrNull()

            if (!targetPath.isNullOrBlank()) {
                runCatching {
                    val content = workspaceFileManager.readFileText(workspacePath, targetPath)
                        .take(16_000)
                    blocks += "<attached_file path=\"$targetPath\">\n$content\n</attached_file>"
                }
            }
        }

        if (ComposerContextChip.FOLDER in chips) {
            runCatching {
                val tree = workspaceFileManager.listWorkspaceTree(workspacePath)
                    .take(80)
                    .joinToString("\n") { node ->
                        if (node.isDirectory) "${node.relativePath}/" else node.relativePath
                    }
                if (tree.isNotBlank()) {
                    blocks += "<attached_workspace_tree>\n$tree\n</attached_workspace_tree>"
                }
            }
        }

        if (ComposerContextChip.TERMINAL in chips) {
            runCatching {
                val nodes = workspaceFileManager.listWorkspaceTree(workspacePath)
                val fileContents = mutableMapOf<String, String>()
                nodes.filterNot { it.isDirectory }.take(15).forEach { node ->
                    runCatching {
                        fileContents[node.relativePath] =
                            workspaceFileManager.readFileText(workspacePath, node.relativePath)
                    }
                }
                val diagnostics = fileContents.flatMap { (path, content) ->
                    CodeDiagnosticsEngine.analyze(path, content)
                }
                val diagSummary = if (diagnostics.isEmpty()) {
                    "0 static diagnostics across ${fileContents.size} workspace files."
                } else {
                    diagnostics.take(20).joinToString("\n") { d ->
                        "${d.filePath}:${d.line}:${d.column} — ${d.message}"
                    }
                }
                blocks += "<attached_terminal_diagnostics>\n$diagSummary\n</attached_terminal_diagnostics>"
            }
        }

        if (blocks.isEmpty()) return rawPrompt
        return buildString {
            blocks.forEach { block ->
                appendLine(block)
                appendLine()
            }
            append(rawPrompt)
        }
    }

    private fun showRecoverableError(
        title: String,
        message: String,
        isKeyIssue: Boolean,
        restoreDraft: String
    ) {
        _uiState.update { state ->
            val keptDraft = state.composerInput.ifBlank { restoreDraft }
            if (state.activeMessages.isEmpty()) {
                state.copy(
                    screenState = CoreScreenState.Error(title, message, isKeyIssue),
                    inlineError = null,
                    composerInput = keptDraft,
                    isStreaming = false
                )
            } else {
                state.copy(
                    screenState = CoreScreenState.Content,
                    inlineError = CoreInlineError(title, message, isKeyIssue),
                    composerInput = keptDraft,
                    isStreaming = false
                )
            }
        }
    }

    private fun removeEmptyStreamingPlaceholder(messageId: String) {
        _uiState.update { state ->
            val cleaned = state.activeMessages.mapNotNull { msg ->
                if (msg.id == messageId && msg.text.isBlank() &&
                    msg.writeApproval == null && msg.executeApproval == null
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

    private fun updateWriteApprovalById(
        writeGateId: String,
        transform: (WriteApprovalData) -> WriteApprovalData
    ) {
        _uiState.update { state ->
            state.copy(
                activeMessages = state.activeMessages.map { msg ->
                    val gate = msg.writeApproval
                    if (gate != null && gate.id == writeGateId) {
                        msg.copy(writeApproval = transform(gate))
                    } else {
                        msg
                    }
                }
            )
        }
    }

    private fun updateExecuteApprovalById(
        executeGateId: String,
        transform: (ExecuteApprovalData) -> ExecuteApprovalData
    ) {
        _uiState.update { state ->
            state.copy(
                activeMessages = state.activeMessages.map { msg ->
                    val gate = msg.executeApproval
                    if (gate != null && gate.id == executeGateId) {
                        msg.copy(executeApproval = transform(gate))
                    } else {
                        msg
                    }
                }
            )
        }
    }

    private fun findWriteApproval(writeGateId: String): WriteApprovalData? =
        _uiState.value.activeMessages.firstNotNullOfOrNull { msg ->
            msg.writeApproval?.takeIf { it.id == writeGateId }
        }

    private fun ChatSessionEntity.toCoreThread(tokenCount: Int): CoreThread {
        val group = if (isSameCalendarDay(updatedAt, System.currentTimeMillis())) {
            ThreadGroup.TODAY
        } else {
            ThreadGroup.PAST_7_DAYS
        }
        return CoreThread(
            id = id,
            title = title,
            subtitle = formatRelativeTimestamp(updatedAt),
            group = group,
            tokenCount = tokenCount,
            modelId = modelId,
            updatedAtMs = updatedAt
        )
    }

    private fun ChatMessageEntity.toCoreMessage(): CoreMessage = CoreMessage(
        id = id,
        role = if (role == ROLE_USER) CoreMessageRole.USER else CoreMessageRole.ASSISTANT,
        text = content,
        timestampLabel = formatTimeShort(createdAt),
        isStreaming = false
    )

    private fun isSameCalendarDay(aMs: Long, bMs: Long): Boolean {
        val calA = Calendar.getInstance().apply { timeInMillis = aMs }
        val calB = Calendar.getInstance().apply { timeInMillis = bMs }
        return calA.get(Calendar.YEAR) == calB.get(Calendar.YEAR) &&
            calA.get(Calendar.DAY_OF_YEAR) == calB.get(Calendar.DAY_OF_YEAR)
    }

    private fun formatRelativeTimestamp(timestampMs: Long): String {
        val now = System.currentTimeMillis()
        val diffMin = ((now - timestampMs) / 60_000L).coerceAtLeast(0L)
        return when {
            diffMin < 1L -> "Just now"
            isSameCalendarDay(timestampMs, now) -> formatTimeShort(timestampMs)
            diffMin < 60L * 48L -> "Yesterday"
            else -> SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(timestampMs))
        }
    }

    private fun formatTimeShort(timestampMs: Long): String =
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestampMs))

    private fun estimateTokens(text: String): Int = (text.length / 4).coerceAtLeast(1)

    companion object {
        private const val ROLE_USER = "user"
        private const val ROLE_ASSISTANT = "assistant"
    }

    class Factory(
        private val projectsRepository: ProjectsRepository,
        private val chatSessionDao: ChatSessionDao,
        private val chatMessageDao: ChatMessageDao,
        private val workspaceFileManager: WorkspaceFileManager,
        private val settingsRepository: SettingsRepository,
        private val secretVault: SecretVault,
        private val multiProviderAiClient: MultiProviderAiClient,
        private val agentEngine: AgentEngine,
        private val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent>
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CoreViewModel(
                projectsRepository = projectsRepository,
                chatSessionDao = chatSessionDao,
                chatMessageDao = chatMessageDao,
                workspaceFileManager = workspaceFileManager,
                settingsRepository = settingsRepository,
                secretVault = secretVault,
                multiProviderAiClient = multiProviderAiClient,
                agentEngine = agentEngine,
                workspaceFileChanges = workspaceFileChanges
            ) as T
        }
    }
}
