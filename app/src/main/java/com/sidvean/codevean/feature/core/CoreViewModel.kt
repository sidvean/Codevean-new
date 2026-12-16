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
import com.sidvean.codevean.core.data.local.ChatSessionDao
import com.sidvean.codevean.core.data.local.ChatSessionEntity
import com.sidvean.codevean.core.data.preferences.CloudQuotaServerSnapshot
import com.sidvean.codevean.core.data.preferences.CodeveanCloudQuota
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiInlineData
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.di.WorkspaceFileChangeEvent
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.weave.CodeDiagnosticsEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Production UDF ViewModel for Core AI (M3 Pass 2).
 * Wires live Gemini SSE streaming via [AgentEngine] + [GeminiApiClient],
 * Room session/message persistence, real `@file`/`@folder`/`@terminal` context injection,
 * camera/photo/file/GitHub repo attachments, 3-gate approval suspension, and shared workspace file-change broadcasts to Weave.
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
    private val authRepository: AuthRepository? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        CoreUiState(screenState = CoreScreenState.Loading)
    )
    val uiState: StateFlow<CoreUiState> = _uiState.asStateFlow()

    private var streamingJob: Job? = null
    private var thinkingTimerJob: Job? = null
    private var deltaFlushJob: Job? = null
    private var refreshModelsJob: Job? = null
    private var refreshCopilotUsageJob: Job? = null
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

    private val deltaLock = Any()
    private var pendingDeltaStreamToken: String? = null
    private var pendingDeltaMessageId: String? = null
    private var pendingTextDelta: String? = null
    private var pendingThoughtDelta: String? = null

    private val sessionAllowedCommands: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val pendingWriteDeferreds = ConcurrentHashMap<String, CompletableDeferred<WriteGateDecision>>()
    private val pendingExecuteDeferreds = ConcurrentHashMap<String, CompletableDeferred<ExecuteGateDecision>>()
    private val resolvingWriteGateIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val resolvingExecuteGateIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    init {
        observeWorkspaceAndSettings()
        observeCloudQuota()
        observeSecretVaultChanges()
        refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = true)
    }

    @Volatile
    private var cachedCloudAccountKey: String = CodeveanCloudQuota.DEFAULT_ACCOUNT_KEY

    @Volatile
    private var lastCopilotUsageAttemptAtMs: Long = 0L

    private fun observeCloudQuota() {
        viewModelScope.launch {
            settingsRepository.cloudQuotaFlow.collect { quota ->
                _uiState.update { it.copy(cloudQuota = quota) }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val accountKey = resolveCloudAccountKey()
            cachedCloudAccountKey = accountKey
            settingsRepository.syncCloudQuotaAccount(accountKey)
        }
    }

    private suspend fun resolveCloudAccountKey(): String {
        val firebaseUid = runCatching {
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        if (firebaseUid != null) {
            return "uid_$firebaseUid"
        }
        val ghToken = suspendRunCatching { secretVault.getGitHubToken() }.getOrNull()?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (ghToken != null) {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(ghToken.toByteArray(Charsets.UTF_8))
            val prefix = digest.take(8).joinToString("") { "%02x".format(Locale.US, it) }
            return "gh_$prefix"
        }
        return CodeveanCloudQuota.DEFAULT_ACCOUNT_KEY
    }

    private fun observeSecretVaultChanges() {
        viewModelScope.launch {
            secretVault.vaultChanges.collect { changedKey ->
                if (changedKey == SecretVault.KEY_GITHUB_OAUTH_TOKEN ||
                    AiProvider.entries.any { it.vaultKey == changedKey }
                ) {
                    if (changedKey == SecretVault.KEY_GITHUB_OAUTH_TOKEN) {
                        withContext(Dispatchers.IO) {
                            val accountKey = resolveCloudAccountKey()
                            cachedCloudAccountKey = accountKey
                            settingsRepository.syncCloudQuotaAccount(accountKey)
                        }
                    }
                    val activeProvider = _uiState.value.selectedProvider
                    val affectsActiveProvider = changedKey == activeProvider.vaultKey ||
                        (activeProvider == AiProvider.GITHUB_COPILOT && changedKey == SecretVault.KEY_GITHUB_OAUTH_TOKEN)
                    val fetchModels = affectsActiveProvider && hasProviderCredential(activeProvider)
                    refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = fetchModels)
                    if (activeProvider == AiProvider.GITHUB_COPILOT &&
                        (changedKey == SecretVault.KEY_GITHUB_OAUTH_TOKEN ||
                            changedKey == SecretVault.KEY_COPILOT_BRIDGE_TOKEN)
                    ) {
                        lastCopilotUsageAttemptAtMs = 0L
                        refreshCopilotUsage(force = false)
                    }
                }
            }
        }
    }

    private fun hasProviderCredential(provider: AiProvider): Boolean =
        secretVault.hasCredentialFor(provider)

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
                    refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = true)
                    if (settings.selectedAiProvider == AiProvider.GITHUB_COPILOT) {
                        refreshCopilotUsage(force = false)
                    }
                }

                val nextProjectId = project?.id
                if (nextProjectId != observedProjectId) {
                    val wasInitialAttach = observedProjectId == null && !hasInitializedFirstThread
                    observedProjectId = nextProjectId
                    hasInitializedFirstThread = false
                    sessionAllowedCommands.clear()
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
            val entities = suspendRunCatching { chatMessageDao.getBySessionOnce(sessionId) }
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
                    activeReviewWriteId = messages.asReversed().firstNotNullOfOrNull { it.writeApproval?.id },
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

    fun refreshLocalApiKeyStatus(fetchModelsIfKeyPresent: Boolean = false) {
        viewModelScope.launch {
            val provider = _uiState.value.selectedProvider
            val (configured, hasDedicatedCopilot) = withContext(Dispatchers.IO) {
                AiProvider.entries
                    .filter { hasProviderCredential(it) }
                    .toSet() to secretVault.hasCopilotBridgeToken()
            }
            val hasKey = provider in configured
            val suffix = if (hasKey && provider != AiProvider.CODEVEAN_CLOUD) {
                if (provider == AiProvider.GITHUB_COPILOT) {
                    val token = secretVault.getEffectiveCopilotToken().orEmpty()
                    if (token.length >= 4) token.takeLast(4) else null
                } else {
                    secretVault.getMaskedSuffix(provider.vaultKey)
                }
            } else {
                null
            }
            _uiState.update {
                it.copy(
                    configuredProviders = configured,
                    hasLocalApiKey = hasKey,
                    hasDedicatedCopilotToken = hasDedicatedCopilot,
                    maskedApiKeySuffix = suffix
                )
            }
            if (fetchModelsIfKeyPresent && (hasKey || provider == AiProvider.CUSTOM_OPENAI || provider == AiProvider.CODEVEAN_CLOUD)) {
                refreshAvailableModels()
            }
        }
    }

    fun refreshAvailableModels() {
        refreshModelsJob?.cancel()
        refreshModelsJob = viewModelScope.launch {
            val provider = _uiState.value.selectedProvider
            if (provider == AiProvider.GITHUB_COPILOT) {
                val hasCopilotToken = withContext(Dispatchers.IO) { secretVault.hasCopilotCredential() }
                if (!hasCopilotToken) {
                    _uiState.update { state ->
                        if (state.selectedProvider != provider) return@update state
                        state.copy(
                            availableModels = provider.fallbackModels(),
                            isFetchingModels = false,
                            modelsLoadError = null
                        )
                    }
                    return@launch
                }
            }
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

                    var reconciledPersistedModelId: String? = null
                    _uiState.update { state ->
                        if (state.selectedProvider != provider) return@update state
                        val updatedSelected = if (provider == AiProvider.GITHUB_COPILOT) {
                            val resolvedId = AiProvider.resolveCopilotModelAfterLiveSync(
                                savedModelId = state.selectedModel.id,
                                liveModels = options
                            )
                            if (resolvedId != state.selectedModel.id) {
                                reconciledPersistedModelId = resolvedId
                            }
                            options.firstOrNull { it.id == resolvedId } ?: options.first()
                        } else {
                            options.firstOrNull { it.id == state.selectedModel.id }
                                ?: options.first()
                        }
                        state.copy(
                            availableModels = options,
                            selectedModel = updatedSelected,
                            isFetchingModels = false,
                            modelsLoadError = null
                        )
                    }
                    reconciledPersistedModelId?.let { fallbackModelId ->
                        settingsRepository.setSelectedModelId(fallbackModelId)
                    }
                }
                .onFailure { err ->
                    val msg = (err as? GeminiApiException)?.userMessage
                        ?: "Using default ${provider.shortLabel} model list."
                    _uiState.update { state ->
                        if (state.selectedProvider != provider) return@update state
                        state.copy(
                            isFetchingModels = false,
                            modelsLoadError = msg
                        )
                    }
                }
        }
    }

    fun refreshCopilotUsage(force: Boolean = false) {
        refreshCopilotUsageWithCooldown(
            cooldownMs = if (force) 0L else COPILOT_USAGE_COOLDOWN_MS,
            showLoading = force || _uiState.value.copilotUsage == null,
            force = force
        )
    }

    private fun refreshCopilotUsageWithCooldown(
        cooldownMs: Long,
        showLoading: Boolean,
        force: Boolean = false
    ) {
        if (_uiState.value.selectedProvider != AiProvider.GITHUB_COPILOT) return
        val now = System.currentTimeMillis()
        if (!force && lastCopilotUsageAttemptAtMs > 0L && (now - lastCopilotUsageAttemptAtMs) < cooldownMs) {
            return
        }
        if (!force && refreshCopilotUsageJob?.isActive == true) return
        if (force) {
            refreshCopilotUsageJob?.cancel()
        }
        refreshCopilotUsageJob = viewModelScope.launch {
            try {
                val hasCopilotToken = withContext(Dispatchers.IO) { secretVault.hasCopilotCredential() }
                if (!hasCopilotToken) {
                    _uiState.update { state ->
                        state.copy(
                            copilotUsage = null,
                            isRefreshingCopilotUsage = false
                        )
                    }
                    return@launch
                }
                if (showLoading) {
                    _uiState.update { it.copy(isRefreshingCopilotUsage = true) }
                }
                lastCopilotUsageAttemptAtMs = System.currentTimeMillis()
                multiProviderAiClient.fetchCopilotUsage()
                    .onSuccess { report ->
                        lastCopilotUsageAttemptAtMs = System.currentTimeMillis()
                        _uiState.update { state ->
                            state.copy(
                                copilotUsage = report,
                                isRefreshingCopilotUsage = false
                            )
                        }
                    }
                    .onFailure {
                        _uiState.update { it.copy(isRefreshingCopilotUsage = false) }
                    }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                _uiState.update { it.copy(isRefreshingCopilotUsage = false) }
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
        val validated = SettingsRepository.sanitizeCustomProviderBaseUrl(cleaned)
        if (validated == null) {
            _uiState.update {
                it.copy(
                    statusMessage = "Invalid base URL. Use an https:// endpoint (cleartext http:// is only allowed for localhost, 127.0.0.1, or 10.0.2.2)."
                )
            }
            return
        }
        viewModelScope.launch {
            settingsRepository.setCustomProviderBaseUrl(validated)
            _uiState.update {
                it.copy(
                    customBaseUrl = validated,
                    statusMessage = "Saved custom endpoint base URL."
                )
            }
            refreshAvailableModels()
        }
    }

    fun saveLocalApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        val provider = _uiState.value.selectedProvider
        if (provider == AiProvider.CODEVEAN_CLOUD || provider == AiProvider.GITHUB_COPILOT) return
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
        // Never allow wiping KEY_GITHUB_OAUTH_TOKEN from the model sheet.
        if (provider == AiProvider.CODEVEAN_CLOUD) return
        viewModelScope.launch {
            secretVault.removeSecret(provider.vaultKey)
            val stillConnectedViaGitHub = provider == AiProvider.GITHUB_COPILOT &&
                withContext(Dispatchers.IO) { secretVault.hasCopilotCredential() }
            refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = stillConnectedViaGitHub)
            _uiState.update {
                it.copy(
                    availableModels = if (stillConnectedViaGitHub) it.availableModels else provider.fallbackModels(),
                    statusMessage = when {
                        provider == AiProvider.GITHUB_COPILOT && stillConnectedViaGitHub ->
                            "Cleared dedicated Copilot token. Still connected via your GitHub account."
                        provider == AiProvider.GITHUB_COPILOT ->
                            "Disconnected GitHub Copilot."
                        else ->
                            "Removed local ${provider.shortLabel} API key."
                    }
                )
            }
        }
    }

    fun onComposerInputChanged(input: String) {
        _uiState.update { it.copy(composerInput = input) }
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
        _uiState.update { state ->
            state.copy(
                activeThreadId = null,
                activeMessages = emptyList(),
                activeThreadTokenCount = 0,
                screenState = CoreScreenState.Empty,
                inlineError = null,
                composerInput = "",
                editingUserMessageId = null,
                selectedContextChips = emptySet(),
                pendingAttachments = emptyList(),
                activeReviewWriteId = null,
                customReviewWriteApproval = null,
                isReviewSideBySideOverride = null,
                learnState = LearnWalkthroughState(),
                isCheckpointsSheetVisible = false,
                activePlanSteps = emptyList()
            )
        }
    }

    fun selectThread(threadId: String) {
        stopStreaming()
        _uiState.update { it.copy(editingUserMessageId = null, activePlanSteps = emptyList()) }
        loadThreadFromRoom(threadId)
    }

    fun openModelPermissionsSheet() {
        val provider = _uiState.value.selectedProvider
        val hasKey = hasProviderCredential(provider)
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

    fun toggleInlineDiffExpanded(writeGateId: String) {
        updateWriteApprovalById(writeGateId) { current ->
            current.copy(isExpandedInline = !current.isExpandedInline)
        }
    }

    fun acceptWriteApproval(writeGateId: String, editedProposedLines: List<String>? = null) {
        if (!resolvingWriteGateIds.add(writeGateId)) return
        val overrideContent = editedProposedLines?.joinToString("\n")
        val deferred = pendingWriteDeferreds.remove(writeGateId)
        if (deferred != null) {
            if (!deferred.complete(WriteGateDecision.Accept(overrideContent))) {
                resolvingWriteGateIds.remove(writeGateId)
            }
            return
        }

        // Direct fallback if user accepts a pending write gate after stream paused or from Review/Learn
        val gate = findWriteApproval(writeGateId)
        if (gate == null || gate.status != WriteGateStatus.PENDING) {
            resolvingWriteGateIds.remove(writeGateId)
            return
        }
        val workspacePath = _uiState.value.activeWorkspacePath
        if (workspacePath == null) {
            resolvingWriteGateIds.remove(writeGateId)
            return
        }
        viewModelScope.launch {
            try {
                val projectId = _uiState.value.activeWorkspaceId
                if (writeGateId.startsWith("write_replace_") || writeGateId.startsWith("write_issue_")) {
                    val errMsg = if (writeGateId.startsWith("write_replace_")) {
                        "This workspace replace action can only be applied while its Core session is active. Re-run your prompt to apply it."
                    } else {
                        "This issue tracker update can only be applied while its Core session is active. Re-run your prompt to apply it."
                    }
                    updateWriteApprovalById(writeGateId) { current ->
                        current.copy(
                            status = WriteGateStatus.CONFLICT,
                            conflictMessage = errMsg,
                            isExpandedInline = true
                        )
                    }
                    _uiState.update { it.copy(statusMessage = errMsg) }
                    return@launch
                }

                if (writeGateId.startsWith("write_del_")) {
                    val targetFile = withContext(Dispatchers.IO) {
                        suspendRunCatching { workspaceFileManager.resolveConfinedFile(workspacePath, gate.filePath) }.getOrNull()
                    }
                    if (targetFile == null) {
                        val errMsg = "Could not resolve target path '${gate.filePath}' inside the active workspace."
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                status = WriteGateStatus.CONFLICT,
                                conflictMessage = errMsg,
                                isExpandedInline = true
                            )
                        }
                        _uiState.update { it.copy(statusMessage = errMsg) }
                        return@launch
                    }
                    if (gate.originalHash.isNotEmpty() && targetFile.exists() && targetFile.isFile) {
                        val diskHash = withContext(Dispatchers.IO) { UnifiedDiffEngine.sha256Hex(targetFile) }
                        if (diskHash != gate.originalHash) {
                            val errMsg = "File '${gate.filePath}' changed on disk since deletion was proposed."
                            updateWriteApprovalById(writeGateId) { current ->
                                current.copy(
                                    status = WriteGateStatus.CONFLICT,
                                    conflictMessage = errMsg,
                                    isExpandedInline = true
                                )
                            }
                            _uiState.update { it.copy(statusMessage = errMsg) }
                            return@launch
                        }
                    }
                    if (!projectId.isNullOrBlank()) {
                        suspendRunCatching {
                            workspaceCheckpointManager.captureBeforeMutation(
                                projectId = projectId,
                                workspacePath = workspacePath,
                                relativePaths = listOf(gate.filePath),
                                label = "Core delete: ${gate.fileName}"
                            )
                        }
                    }
                    val deleted = withContext(Dispatchers.IO) {
                        suspendRunCatching { workspaceFileManager.deleteWorkspaceEntry(workspacePath, gate.filePath) }.isSuccess
                    }
                    if (deleted) {
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(status = WriteGateStatus.ACCEPTED, conflictMessage = null)
                        }
                        workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, gate.filePath))
                        _uiState.update { it.copy(statusMessage = "Deleted ${gate.fileName}.") }
                    } else {
                        val errMsg = "Failed to delete '${gate.filePath}'."
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                status = WriteGateStatus.CONFLICT,
                                conflictMessage = errMsg,
                                isExpandedInline = true
                            )
                        }
                        _uiState.update { it.copy(statusMessage = errMsg) }
                    }
                    return@launch
                }

                if (writeGateId.startsWith("write_ren_")) {
                    val oldPath = gate.originalContent
                    val newPath = overrideContent ?: gate.proposedContent
                    val renameResult = withContext(Dispatchers.IO) {
                        suspendRunCatching {
                            val sourceFile = workspaceFileManager.resolveConfinedFile(workspacePath, oldPath)
                            val destFile = workspaceFileManager.resolveConfinedFile(workspacePath, newPath)
                            require(sourceFile.exists()) { "Source '$oldPath' does not exist." }
                            require(!destFile.exists()) { "Destination '$newPath' already exists." }
                            if (!projectId.isNullOrBlank()) {
                                workspaceCheckpointManager.captureBeforeMutation(
                                    projectId = projectId,
                                    workspacePath = workspacePath,
                                    relativePaths = listOf(oldPath, newPath),
                                    label = "Core rename: ${oldPath.substringAfterLast('/')} -> ${newPath.substringAfterLast('/')}"
                                )
                            }
                            destFile.parentFile?.mkdirs()
                            check(sourceFile.renameTo(destFile)) { "Could not rename '$oldPath' to '$newPath'." }
                        }
                    }
                    renameResult.onSuccess {
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                proposedContent = newPath,
                                status = WriteGateStatus.ACCEPTED,
                                conflictMessage = null
                            )
                        }
                        workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, newPath))
                        _uiState.update { it.copy(statusMessage = "Renamed to $newPath.") }
                    }.onFailure { err ->
                        val errMsg = err.message ?: "Rename failed."
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                status = WriteGateStatus.CONFLICT,
                                conflictMessage = errMsg,
                                isExpandedInline = true
                            )
                        }
                        _uiState.update { it.copy(statusMessage = errMsg) }
                    }
                    return@launch
                }

                if (writeGateId.startsWith("write_proj_ren_")) {
                    val newName = (overrideContent ?: gate.proposedContent).trim()
                    if (projectId.isNullOrBlank() || newName.isEmpty()) {
                        val errMsg = "Cannot rename project: missing active project or name."
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                status = WriteGateStatus.CONFLICT,
                                conflictMessage = errMsg,
                                isExpandedInline = true
                            )
                        }
                        _uiState.update { it.copy(statusMessage = errMsg) }
                        return@launch
                    }
                    val renameResult = suspendRunCatching {
                        projectsRepository.renameProject(projectId, newName)
                    }
                    renameResult.onSuccess {
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                proposedContent = newName,
                                status = WriteGateStatus.ACCEPTED,
                                conflictMessage = null
                            )
                        }
                        _uiState.update {
                            it.copy(
                                workspaceName = newName,
                                workspacePathLabel = "~/${newName.replace(" ", "")}",
                                statusMessage = "Renamed project to '$newName'."
                            )
                        }
                    }.onFailure { err ->
                        val errMsg = err.message ?: "Project rename failed."
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                status = WriteGateStatus.CONFLICT,
                                conflictMessage = errMsg,
                                isExpandedInline = true
                            )
                        }
                        _uiState.update { it.copy(statusMessage = errMsg) }
                    }
                    return@launch
                }

                if (writeGateId.startsWith("write_mkdir_")) {
                    val folderPath = (overrideContent ?: gate.proposedContent).trim().replace('\\', '/').trim('/')
                    val mkdirResult = suspendRunCatching {
                        workspaceFileManager.createWorkspaceFolder(workspacePath, folderPath)
                    }
                    mkdirResult.onSuccess { created ->
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                proposedContent = created.relativePath,
                                status = WriteGateStatus.ACCEPTED,
                                conflictMessage = null
                            )
                        }
                        workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, created.relativePath))
                        _uiState.update { it.copy(statusMessage = "Created folder ${created.relativePath}/.") }
                    }.onFailure { err ->
                        val errMsg = err.message ?: "Failed to create folder '$folderPath'."
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                status = WriteGateStatus.CONFLICT,
                                conflictMessage = errMsg,
                                isExpandedInline = true
                            )
                        }
                        _uiState.update { it.copy(statusMessage = errMsg) }
                    }
                    return@launch
                }

                if (writeGateId.startsWith("write_chk_restore_")) {
                    val checkpointId = gate.originalContent.trim()
                    if (projectId.isNullOrBlank() || checkpointId.isEmpty()) {
                        val errMsg = "Cannot restore checkpoint: missing active project or checkpoint ID."
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                status = WriteGateStatus.CONFLICT,
                                conflictMessage = errMsg,
                                isExpandedInline = true
                            )
                        }
                        _uiState.update { it.copy(statusMessage = errMsg) }
                        return@launch
                    }
                    val restoreResult = workspaceCheckpointManager.restoreCheckpoint(
                        checkpointId = checkpointId,
                        workspacePath = workspacePath,
                        projectId = projectId
                    )
                    restoreResult.onSuccess { restoredPaths ->
                        restoredPaths.forEach { relPath ->
                            workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, relPath))
                        }
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(status = WriteGateStatus.ACCEPTED, conflictMessage = null)
                        }
                        _uiState.update {
                            it.copy(statusMessage = "Restored ${restoredPaths.size} file(s) from checkpoint.")
                        }
                    }.onFailure { err ->
                        val errMsg = err.message ?: "Failed to restore checkpoint."
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                status = WriteGateStatus.CONFLICT,
                                conflictMessage = errMsg,
                                isExpandedInline = true
                            )
                        }
                        _uiState.update { it.copy(statusMessage = errMsg) }
                    }
                    return@launch
                }

                val targetFile = withContext(Dispatchers.IO) {
                    suspendRunCatching {
                        workspaceFileManager.resolveConfinedFile(workspacePath, gate.filePath)
                    }.getOrNull()
                }
                if (targetFile == null) {
                    val errMsg = "Could not resolve target path '${gate.filePath}' inside the active workspace."
                    updateWriteApprovalById(writeGateId) { current ->
                        current.copy(
                            status = WriteGateStatus.CONFLICT,
                            conflictMessage = errMsg,
                            isExpandedInline = true
                        )
                    }
                    _uiState.update { it.copy(statusMessage = errMsg) }
                    return@launch
                }

                val finalContent = overrideContent ?: gate.proposedContent
                if (!projectId.isNullOrBlank()) {
                    suspendRunCatching {
                        workspaceCheckpointManager.captureBeforeMutation(
                            projectId = projectId,
                            workspacePath = workspacePath,
                            relativePaths = listOf(gate.filePath),
                            label = "Core edit: ${gate.fileName}"
                        )
                    }
                }
                when (
                    val result = UnifiedDiffEngine.applyPatchSafely(
                        file = targetFile,
                        expectedOriginalHash = gate.originalHash,
                        proposedContent = finalContent,
                        expectedExisted = gate.originalFileExisted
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
                                status = WriteGateStatus.ACCEPTED,
                                conflictMessage = null
                            )
                        }
                        workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, gate.filePath))
                        _uiState.update { it.copy(statusMessage = "Patched ${gate.fileName} (${result.bytesWritten} bytes).") }
                    }
                    is PatchApplyResult.Conflict -> {
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                status = WriteGateStatus.CONFLICT,
                                conflictMessage = result.message,
                                isExpandedInline = true
                            )
                        }
                        _uiState.update { it.copy(statusMessage = result.message) }
                    }
                    is PatchApplyResult.Failure -> {
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                status = WriteGateStatus.CONFLICT,
                                conflictMessage = result.message,
                                isExpandedInline = true
                            )
                        }
                        _uiState.update { it.copy(statusMessage = result.message) }
                    }
                }
            } finally {
                resolvingWriteGateIds.remove(writeGateId)
            }
        }
    }

    fun rejectWriteApproval(writeGateId: String) {
        if (!resolvingWriteGateIds.add(writeGateId)) return
        val deferred = pendingWriteDeferreds.remove(writeGateId)
        if (deferred != null) {
            if (!deferred.complete(WriteGateDecision.Reject)) {
                resolvingWriteGateIds.remove(writeGateId)
            }
            return
        }
        try {
            val gate = findWriteApproval(writeGateId) ?: return
            if (gate.status != WriteGateStatus.PENDING) return
            // Strictly no-op on disk: update gate UI status only without writing or broadcasting file changes.
            updateWriteApprovalById(writeGateId) { current ->
                current.copy(status = WriteGateStatus.REJECTED, conflictMessage = null)
            }
            _uiState.update { it.copy(statusMessage = "Rejected proposed edit. File left unchanged on disk.") }
        } finally {
            resolvingWriteGateIds.remove(writeGateId)
        }
    }

    fun approveExecuteCommand(executeGateId: String, allowForSession: Boolean) {
        val currentGate = findExecuteApproval(executeGateId)
        if (currentGate != null && currentGate.status != ExecuteGateStatus.PENDING) return
        if (!resolvingExecuteGateIds.add(executeGateId)) return
        val decision = if (allowForSession) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            ExecuteGateDecision.RUN_ONCE
        }
        val deferred = pendingExecuteDeferreds.remove(executeGateId)
        if (deferred != null) {
            updateExecuteApprovalById(executeGateId) { gate ->
                if (gate.status == ExecuteGateStatus.PENDING) {
                    gate.copy(status = ExecuteGateStatus.RUNNING)
                } else {
                    gate
                }
            }
            if (!deferred.complete(decision)) {
                resolvingExecuteGateIds.remove(executeGateId)
            }
            return
        }
        try {
            val status = if (allowForSession) {
                ExecuteGateStatus.ALLOWED_FOR_SESSION
            } else {
                ExecuteGateStatus.RAN_ONCE
            }
            updateExecuteApprovalById(executeGateId) { gate ->
                if (gate.status != ExecuteGateStatus.PENDING) return@updateExecuteApprovalById gate
                if (allowForSession && gate.command.isNotBlank()) {
                    sessionAllowedCommands += gate.command
                }
                gate.copy(
                    status = status,
                    commandOutput = "Command approved (${gate.command}). Run it via Termux or GitHub Codespaces in Tools."
                )
            }
        } finally {
            resolvingExecuteGateIds.remove(executeGateId)
        }
    }

    fun denyExecuteCommand(executeGateId: String) {
        val currentGate = findExecuteApproval(executeGateId)
        if (currentGate != null && currentGate.status != ExecuteGateStatus.PENDING) return
        if (!resolvingExecuteGateIds.add(executeGateId)) return
        val deferred = pendingExecuteDeferreds.remove(executeGateId)
        if (deferred != null) {
            if (!deferred.complete(ExecuteGateDecision.DENY)) {
                resolvingExecuteGateIds.remove(executeGateId)
            }
            return
        }
        try {
            updateExecuteApprovalById(executeGateId) { gate ->
                if (gate.status != ExecuteGateStatus.PENDING) return@updateExecuteApprovalById gate
                gate.copy(
                    status = ExecuteGateStatus.DENIED,
                    commandOutput = "Execution denied by user."
                )
            }
            _uiState.update { it.copy(statusMessage = "Blocked shell command execution.") }
        } finally {
            resolvingExecuteGateIds.remove(executeGateId)
        }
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

    /**
     * One-tap seamless continuation when an agent turn reaches `maxToolTurns`.
     */
    fun continueAgentTurn() {
        recoverStaleStreamIfNeeded()
        val stateSnapshot = _uiState.value
        if (stateSnapshot.isStreaming || activeStreamToken != null) return
        _uiState.update {
            it.copy(
                editingUserMessageId = null,
                inlineError = null
            )
        }
        sendQuickPrompt(CONTINUE_AGENT_TURN_PROMPT)
    }

    /**
     * One-tap cross-feature entry point from Weave (Problems tab, failed Run & Build, or editor text selection).
     */
    fun launchContextualPrompt(prompt: String, autoSend: Boolean = true) {
        _uiState.update { it.copy(composerInput = prompt) }
        if (autoSend) {
            sendMessage()
        }
    }

    /**
     * Pre-populates and submits a structured diagnosis & fix request to Core for a failed
     * GitHub Actions workflow run ([report]). Never includes raw tokens or credentials.
     */
    fun diagnoseWorkflowFailure(
        report: com.sidvean.codevean.core.data.remote.WorkflowFailureLogReport,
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
        _uiState.update {
            it.copy(
                composerInput = target.text,
                editingUserMessageId = target.id,
                inlineError = null
            )
        }
    }

    fun cancelEditingUserMessage() {
        _uiState.update { state ->
            if (state.editingUserMessageId != null) {
                state.copy(editingUserMessageId = null, composerInput = "")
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
        // Watchdog/recovery guard: if UI or stream token claims streaming is active but the
        // backing coroutine job is missing or no longer active, self-heal so the composer never locks.
        recoverStaleStreamIfNeeded()
        val stateSnapshot = _uiState.value
        val rawInput = stateSnapshot.composerInput.trim()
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

        // Check active provider credential upfront without losing the user's draft prompt, attachments, or context chips
        val activeProvider = stateSnapshot.selectedProvider
        if (activeProvider != AiProvider.CUSTOM_OPENAI && !hasProviderCredential(activeProvider)) {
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

        // Enforce account-wide daily Codevean Cloud quota across all projects before hitting Cloudflare
        val streamCloudAccountKey = if (activeProvider == AiProvider.CODEVEAN_CLOUD) {
            cachedCloudAccountKey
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

        // Capture workspace & settings context for this stream so switching workspaces never corrupts callbacks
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

        // Lock stream immediately before any suspending setup so rapid double-taps cannot duplicate turns
        val streamToken = "stream_${UUID.randomUUID()}"
        activeStreamToken = streamToken
        _uiState.update { it.copy(isStreaming = true, inlineError = null, editingUserMessageId = null) }

        streamingJob?.cancel()
        streamingJob = viewModelScope.launch {
            var sessionId: String? = stateSnapshot.activeThreadId
            var assistantMsgId: String? = null
            var createdUserMsgId: String? = null
            try {
                sessionId = ensureActiveSessionPersisted(rawPrompt, stateSnapshot)
                currentCoroutineContext().ensureActive()

                // Remove replaced turns from Room when regenerating or editing a previous user turn
                if (sessionId != null && removedMessageIds.isNotEmpty()) {
                    removedMessageIds.forEach { oldId ->
                        suspendRunCatching { chatMessageDao.deleteById(oldId) }
                    }
                }

                // Build bounded context injection from active workspace + device files + GitHub repos
                val contextPayload = buildContextEnrichedPrompt(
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

                // Build multimodal user parts (text + inline images/PDFs)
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

                // Build Gemini conversation history prior to this turn + current user turn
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

                _uiState.update { state ->
                    state.copy(
                        activeThreadId = sessionId,
                        activeMessages = updatedConversation,
                        composerInput = if (reuseExistingUserMessage != null) state.composerInput else "",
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

                // Persist new user turn to Room if a project exists (skipped when reusing an existing turn)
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

                    override fun onThoughtDelta(accumulatedThought: String) {
                        if (!isCurrentStream()) return
                        scheduleDeltaFlush(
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
                            flushPendingDeltas(streamToken)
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
                        flushPendingDeltas(streamToken)
                        updateActiveMessage(createdAssistantMsgId) { msg ->
                            msg.copy(traceSteps = msg.traceSteps + step)
                        }
                    }

                    override fun onTextDelta(accumulatedText: String) {
                        if (!isCurrentStream()) return
                        scheduleDeltaFlush(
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
                        updateActiveMessage(createdAssistantMsgId) { msg ->
                            msg.copy(
                                readStatus = ReadStatusCardData(
                                    summary = "No files changed",
                                    inspectedPaths = inspectedPaths
                                )
                            )
                        }
                    }

                    override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) {
                        if (!isCurrentStream()) return
                        flushPendingDeltas(streamToken)
                        attachWriteApprovalToMessage(createdAssistantMsgId, writeApproval)
                        _uiState.update {
                            it.copy(
                                activeReviewWriteId = writeApproval.id,
                                statusMessage = resultMessage
                            )
                        }
                    }

                    override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision {
                        if (!isCurrentStream()) return WriteGateDecision.Reject
                        flushPendingDeltas(streamToken)
                        val deferred = CompletableDeferred<WriteGateDecision>()
                        pendingWriteDeferreds[writeApproval.id] = deferred
                        attachWriteApprovalToMessage(createdAssistantMsgId, writeApproval)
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
                        resolvingWriteGateIds.remove(writeGateId)
                        if (!isCurrentStream()) return
                        updateWriteApprovalById(writeGateId) { current ->
                            val conflictMsg = if (status == WriteGateStatus.CONFLICT) message else null
                            val expandCard = if (status == WriteGateStatus.CONFLICT) true else current.isExpandedInline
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
                                    status = status,
                                    conflictMessage = conflictMsg,
                                    isExpandedInline = expandCard
                                )
                            } else {
                                current.copy(
                                    status = status,
                                    conflictMessage = conflictMsg,
                                    isExpandedInline = expandCard
                                )
                            }
                        }
                        _uiState.update { it.copy(statusMessage = message) }
                    }

                    override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision {
                        if (!isCurrentStream()) return ExecuteGateDecision.DENY
                        flushPendingDeltas(streamToken)
                        val deferred = CompletableDeferred<ExecuteGateDecision>()
                        pendingExecuteDeferreds[executeApproval.id] = deferred
                        attachExecuteApprovalToMessage(createdAssistantMsgId, executeApproval)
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
                        resolvingExecuteGateIds.remove(executeGateId)
                        if (!isCurrentStream()) return
                        updateExecuteApprovalById(executeGateId) { current ->
                            current.copy(status = status, commandOutput = outputMessage)
                        }
                        _uiState.update { it.copy(statusMessage = outputMessage) }
                    }

                    override suspend fun onBeforeWorkspaceWrite(relativePaths: List<String>, label: String) {
                        if (!isCurrentStream()) return
                        val projectId = streamWorkspaceId ?: return
                        val path = streamWorkspacePath ?: return
                        suspendRunCatching {
                            workspaceCheckpointManager.captureBeforeMutation(
                                projectId = projectId,
                                workspacePath = path,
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
                    sessionAllowedCommands = sessionAllowedCommands,
                    callbacks = callbacks,
                    projectId = streamWorkspaceId,
                    projectTemplate = streamWorkspaceTemplate,
                    activeFilePath = streamActiveFilePath,
                    remoteSlug = streamWorkspaceRemoteSlug,
                    branch = streamWorkspaceBranch
                )

                if (activeStreamToken != streamToken) return@launch

                flushPendingDeltas(streamToken)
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
                                reachedMaxToolTurns = runResult.reachedMaxToolTurns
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
                    state.copy(
                        activeMessages = updatedMessages,
                        isStreaming = false,
                        activeThreadTokenCount = recordedTokens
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
                    refreshCopilotUsageWithCooldown(
                        cooldownMs = COPILOT_USAGE_POST_TURN_THROTTLE_MS,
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
                if (activeStreamToken == streamToken) {
                    flushPendingDeltas(streamToken)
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
                        rawPrompt = rawPrompt,
                        attachments = attachments,
                        contextChips = selectedChips
                    )
                }
            } catch (err: Exception) {
                if (err is CancellationException) throw err
                if (activeStreamToken == streamToken) {
                    flushPendingDeltas(streamToken)
                    handleStreamFailure(
                        userMsgId = createdUserMsgId,
                        assistantMsgId = assistantMsgId,
                        sessionId = sessionId,
                        title = "Core request interrupted",
                        message = err.message ?: "Connection dropped while streaming response.",
                        isKeyIssue = false,
                        rawPrompt = rawPrompt,
                        attachments = attachments,
                        contextChips = selectedChips
                    )
                }
            } finally {
                if (activeStreamToken == streamToken) {
                    flushPendingDeltas(streamToken)
                    thinkingTimerJob?.cancel()
                    thinkingTimerJob = null
                    activeStreamToken = null
                    activeStreamSessionId = null
                    activeStreamAssistantMsgId = null
                    streamingJob = null
                    _uiState.update { it.copy(isStreaming = false) }
                }
            }
        }
    }

    fun retryAfterError() {
        recoverStaleStreamIfNeeded()
        val snapshot = _uiState.value
        if (snapshot.isStreaming || activeStreamToken != null) return
        val draft = snapshot.composerInput.trim()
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
        _uiState.update {
            it.copy(
                inlineError = null,
                screenState = if (it.activeMessages.isEmpty()) CoreScreenState.Empty else CoreScreenState.Content,
                composerInput = resolvedDraft
            )
        }
        if (resolvedDraft.isNotEmpty()) {
            sendMessage()
        }
    }

    /**
     * Launches GitHub OAuth sign-in directly in place from a Cloud/Copilot 401 error card,
     * clears any stale Copilot bridge token on success, refreshes credentials, and automatically
     * retries the failed prompt.
     */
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
                            // Clear any stale dedicated Copilot bridge token so Copilot immediately
                            // authenticates with the newly issued GitHub OAuth token.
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

    /**
     * Self-healing watchdog guard: resets stale stream state if `isStreaming` or `activeStreamToken`
     * is still set when `streamingJob` is null or no longer active.
     */
    private fun recoverStaleStreamIfNeeded(): Boolean {
        val state = _uiState.value
        val job = streamingJob
        val hasLiveJob = job != null && job.isActive
        val hasStaleLock = state.isStreaming ||
            activeStreamToken != null ||
            activeStreamAssistantMsgId != null
        if (!hasStaleLock || hasLiveJob) return false

        clearPendingDeltaBuffer()
        thinkingTimerJob?.cancel()
        thinkingTimerJob = null
        streamingJob = null
        activeStreamToken = null
        activeStreamSessionId = null
        activeStreamAssistantMsgId = null
        cancelAndClearPendingGateDeferreds()

        _uiState.update { current ->
            val updatedMessages = current.activeMessages.map { msg ->
                val resolvedWrite = msg.writeApproval?.let { gate ->
                    if (gate.status == WriteGateStatus.PENDING) {
                        gate.copy(status = WriteGateStatus.REJECTED, conflictMessage = null)
                    } else {
                        gate
                    }
                }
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
                        executeApproval = resolvedExecute,
                        isThinking = false,
                        isStreaming = false
                    )
                } else if (resolvedWrite != msg.writeApproval || resolvedExecute != msg.executeApproval) {
                    msg.copy(
                        writeApproval = resolvedWrite,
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

    private fun clearPendingDeltaBuffer() {
        synchronized(deltaLock) {
            deltaFlushJob?.cancel()
            deltaFlushJob = null
            pendingDeltaStreamToken = null
            pendingDeltaMessageId = null
            pendingTextDelta = null
            pendingThoughtDelta = null
        }
    }

    private fun cancelAndClearPendingGateDeferreds() {
        pendingWriteDeferreds.values.forEach { it.cancel() }
        pendingWriteDeferreds.clear()
        pendingExecuteDeferreds.values.forEach { it.cancel() }
        pendingExecuteDeferreds.clear()
        resolvingWriteGateIds.clear()
        resolvingExecuteGateIds.clear()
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
            pendingWriteDeferreds[pendingWriteGateId] = CompletableDeferred()
        }
        if (pendingExecuteGateId != null) {
            pendingExecuteDeferreds[pendingExecuteGateId] = CompletableDeferred()
        }
        _uiState.update { it.copy(isStreaming = true) }
    }

    internal fun activeStreamTokenForTest(): String? = activeStreamToken
    internal fun activeStreamAssistantMsgIdForTest(): String? = activeStreamAssistantMsgId
    internal fun hasPendingGateDeferredsForTest(): Boolean =
        pendingWriteDeferreds.isNotEmpty() || pendingExecuteDeferreds.isNotEmpty()

    fun stopStreaming() {
        val stoppedToken = activeStreamToken
        val stoppedSessionId = activeStreamSessionId
        val stoppedAssistantMsgId = activeStreamAssistantMsgId

        if (stoppedToken != null) {
            flushPendingDeltas(stoppedToken)
        } else {
            clearPendingDeltaBuffer()
        }

        // Always reset stream tokens, cancel active jobs, and clear all pending gate deferreds immediately.
        activeStreamToken = null
        activeStreamSessionId = null
        activeStreamAssistantMsgId = null

        thinkingTimerJob?.cancel()
        thinkingTimerJob = null
        streamingJob?.cancel()
        streamingJob = null
        cancelAndClearPendingGateDeferreds()

        val hadStreamingUiState = _uiState.value.isStreaming ||
            stoppedAssistantMsgId != null ||
            _uiState.value.activeMessages.any { msg ->
                msg.isStreaming ||
                    msg.isThinking ||
                    msg.writeApproval?.status == WriteGateStatus.PENDING ||
                    msg.executeApproval?.status == ExecuteGateStatus.PENDING
            }
        if (!hadStreamingUiState) {
            _uiState.update { if (it.isStreaming) it.copy(isStreaming = false) else it }
            return
        }

        val stoppedAt = System.currentTimeMillis()
        var capturedStoppedMessage: CoreMessage? = null
        _uiState.update { state ->
            val updatedMessages = state.activeMessages.map { msg ->
                val resolvedWrite = msg.writeApproval?.let { gate ->
                    if (gate.status == WriteGateStatus.PENDING) {
                        gate.copy(status = WriteGateStatus.REJECTED, conflictMessage = null)
                    } else {
                        gate
                    }
                }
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
                        executeApproval = resolvedExecute,
                        isThinking = false,
                        isStreaming = false
                    )
                } else if (resolvedWrite != msg.writeApproval || resolvedExecute != msg.executeApproval) {
                    msg.copy(
                        writeApproval = resolvedWrite,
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

    private fun scheduleDeltaFlush(
        streamToken: String,
        messageId: String,
        text: String? = null,
        thought: String? = null
    ) {
        synchronized(deltaLock) {
            pendingDeltaStreamToken = streamToken
            pendingDeltaMessageId = messageId
            if (text != null) pendingTextDelta = text
            if (thought != null) pendingThoughtDelta = thought
            if (deltaFlushJob?.isActive != true) {
                deltaFlushJob = viewModelScope.launch {
                    delay(DELTA_THROTTLE_MS)
                    flushPendingDeltas(streamToken)
                }
            }
        }
    }

    private fun flushPendingDeltas(expectedStreamToken: String? = null) {
        val messageId: String?
        val textToApply: String?
        val thoughtToApply: String?
        synchronized(deltaLock) {
            if (expectedStreamToken != null &&
                pendingDeltaStreamToken != null &&
                pendingDeltaStreamToken != expectedStreamToken
            ) {
                return
            }
            deltaFlushJob?.cancel()
            deltaFlushJob = null
            messageId = pendingDeltaMessageId
            textToApply = pendingTextDelta
            thoughtToApply = pendingThoughtDelta
            pendingDeltaStreamToken = null
            pendingDeltaMessageId = null
            pendingTextDelta = null
            pendingThoughtDelta = null
        }
        if (messageId != null && (textToApply != null || thoughtToApply != null)) {
            updateActiveMessage(messageId) { msg ->
                msg.copy(
                    text = textToApply ?: msg.text,
                    thoughtText = thoughtToApply ?: msg.thoughtText,
                    isStreaming = if (textToApply != null) true else msg.isStreaming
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
        val hasPersistedMetadata = currentMsg != null && (
            currentMsg.thoughtText.isNotBlank() ||
                currentMsg.traceSteps.isNotEmpty() ||
                currentMsg.writeApproval != null ||
                currentMsg.executeApproval != null
            )
        if (content.isBlank() && !hasPersistedMetadata) return
        val normalizedContent = content.ifBlank {
            currentMsg?.writeApproval?.shortSummary
                ?: currentMsg?.executeApproval?.command
                ?: "Completed tool step."
        }
        suspendRunCatching {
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
            chatSessionDao.touch(sessionId, timestampMs)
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
                currentMsg.writeApproval != null ||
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
                isStreaming = false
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
                restoreDraft = "",
                restoreAttachments = emptyList(),
                restoreContextChips = emptySet()
            )
        } else if (hasToolOrThoughtActivity) {
            // Tool-only turn with zero streamed assistant text: preserve tool/thought cards cleanly
            // without injecting the misleading "Partial response preserved." alert banner.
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
                isStreaming = false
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
                restoreDraft = "",
                restoreAttachments = emptyList(),
                restoreContextChips = emptySet()
            )
        } else {
            if (assistantMsgId != null) {
                removeEmptyStreamingPlaceholder(assistantMsgId)
            }
            if (userMsgId != null) {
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
                restoreDraft = if (userMsgId != null) rawPrompt else "",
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

    private data class ContextInjectionPayload(
        val prompt: String,
        val badges: List<String>,
        val truncationSummary: String?
    )

    private suspend fun buildContextEnrichedPrompt(
        rawPrompt: String,
        chips: Set<ComposerContextChip>,
        attachments: List<ComposerAttachment>,
        workspacePath: String?,
        activeFilePath: String?
    ): ContextInjectionPayload {
        val blocks = mutableListOf<String>()
        val badges = mutableListOf<String>()
        val truncatedSources = mutableListOf<String>()

        val effectiveChips = resolveEffectiveContextChips(
            rawPrompt = rawPrompt,
            selectedChips = chips
        )

        if (effectiveChips.isNotEmpty() && !workspacePath.isNullOrBlank()) {
            if (ComposerContextChip.FILE in effectiveChips) {
                val targetPath = activeFilePath?.takeIf { it.isNotBlank() } ?: suspendRunCatching {
                    workspaceFileManager.listWorkspaceTree(workspacePath)
                        .firstOrNull { !it.isDirectory }
                        ?.relativePath
                }.getOrNull()

                var fileTruncated = false
                if (!targetPath.isNullOrBlank()) {
                    when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, targetPath)) {
                        is EditorFileLoadResult.Success -> {
                            val bounded = CoreContextBudget.truncate(
                                rawText = load.text,
                                maxLines = CoreContextBudget.MAX_FILE_CONTEXT_LINES,
                                maxChars = CoreContextBudget.MAX_FILE_CONTEXT_CHARS,
                                unitLabel = "lines"
                            )
                            fileTruncated = bounded.wasTruncated
                            if (fileTruncated) {
                                truncatedSources += "@file (${bounded.includedLines}/${bounded.totalLines} lines)"
                            }
                            blocks += "<attached_file path=\"$targetPath\" truncated=\"${bounded.wasTruncated}\">\n${bounded.content}\n</attached_file>"
                        }
                        is EditorFileLoadResult.TooLarge -> {
                            fileTruncated = true
                            val kb = (load.sizeBytes / 1024L).coerceAtLeast(1L)
                            truncatedSources += "@file (skipped >1 MB)"
                            blocks += "<attached_file path=\"$targetPath\" skipped=\"too_large\">\n[File skipped: $kb KB exceeds 1 MB context cap]\n</attached_file>"
                        }
                        is EditorFileLoadResult.BinaryOrInvalidUtf8 -> {
                            truncatedSources += "@file (binary skipped)"
                            blocks += "<attached_file path=\"$targetPath\" skipped=\"binary\">\n[File skipped: binary or non-UTF-8 content]\n</attached_file>"
                        }
                        is EditorFileLoadResult.Error -> Unit
                    }
                }
                val fileBadge = if (!targetPath.isNullOrBlank()) {
                    "${ComposerContextChip.FILE.tag}:$targetPath"
                } else {
                    ComposerContextChip.FILE.tag
                }
                badges += if (fileTruncated) "$fileBadge (truncated)" else fileBadge
            }

            if (ComposerContextChip.FOLDER in effectiveChips) {
                var folderTruncated = false
                suspendRunCatching {
                    val allEntries = workspaceFileManager.listWorkspaceTree(workspacePath)
                        .map { node ->
                            if (node.isDirectory) "${node.relativePath}/" else node.relativePath
                        }
                    if (allEntries.isNotEmpty()) {
                        val bounded = CoreContextBudget.truncate(
                            rawText = allEntries.joinToString("\n"),
                            maxLines = CoreContextBudget.MAX_FOLDER_ENTRIES,
                            maxChars = CoreContextBudget.MAX_FOLDER_CHARS,
                            unitLabel = "entries"
                        )
                        folderTruncated = bounded.wasTruncated
                        if (folderTruncated) {
                            truncatedSources += "@folder (${bounded.includedLines}/${bounded.totalLines} entries)"
                        }
                        blocks += "<attached_workspace_tree truncated=\"${bounded.wasTruncated}\">\n${bounded.content}\n</attached_workspace_tree>"
                    }
                }
                badges += if (folderTruncated) "${ComposerContextChip.FOLDER.tag} (truncated)" else ComposerContextChip.FOLDER.tag
            }

            if (ComposerContextChip.TERMINAL in effectiveChips) {
                var terminalTruncated = false
                suspendRunCatching {
                    val nodes = workspaceFileManager.listWorkspaceTree(workspacePath)
                    val fileContents = mutableMapOf<String, String>()
                    nodes.filterNot { it.isDirectory }.take(MAX_DIAGNOSTIC_SCAN_FILES).forEach { node ->
                        val load = workspaceFileManager.readEditorFileSafe(workspacePath, node.relativePath)
                        if (load is EditorFileLoadResult.Success) {
                            fileContents[node.relativePath] = load.text
                        }
                    }
                    val diagnostics = fileContents.flatMap { (path, content) ->
                        CodeDiagnosticsEngine.analyze(path, content)
                    }
                    val rawDiag = if (diagnostics.isEmpty()) {
                        "0 static diagnostics across ${fileContents.size} workspace files."
                    } else {
                        diagnostics.joinToString("\n") { d ->
                            "${d.filePath}:${d.line}:${d.column} — ${d.message}"
                        }
                    }
                    val bounded = CoreContextBudget.truncate(
                        rawText = rawDiag,
                        maxLines = CoreContextBudget.MAX_TERMINAL_DIAGNOSTIC_LINES,
                        maxChars = CoreContextBudget.MAX_TERMINAL_CHARS,
                        unitLabel = "diagnostics"
                    )
                    terminalTruncated = bounded.wasTruncated
                    if (terminalTruncated) {
                        truncatedSources += "@terminal (${bounded.includedLines}/${bounded.totalLines} lines)"
                    }
                    blocks += "<attached_terminal_diagnostics truncated=\"${bounded.wasTruncated}\">\n${bounded.content}\n</attached_terminal_diagnostics>"
                }
                badges += if (terminalTruncated) "${ComposerContextChip.TERMINAL.tag} (truncated)" else ComposerContextChip.TERMINAL.tag
            }
        } else if (effectiveChips.isNotEmpty()) {
            badges += effectiveChips.map { it.tag }
        }

        attachments.forEach { attachment ->
            when (attachment.kind) {
                CoreAttachmentKind.FILE -> {
                    val text = attachment.textContent
                    if (!text.isNullOrBlank()) {
                        val bounded = CoreContextBudget.truncate(
                            rawText = text,
                            maxLines = CoreContextBudget.MAX_FILE_CONTEXT_LINES,
                            maxChars = CoreContextBudget.MAX_FILE_CONTEXT_CHARS,
                            unitLabel = "lines"
                        )
                        if (bounded.wasTruncated) {
                            truncatedSources += "${attachment.displayName} (truncated)"
                        }
                        badges += if (bounded.wasTruncated) "${attachment.badgeTag} (truncated)" else attachment.badgeTag
                        blocks += "<attached_device_file name=\"${attachment.displayName}\" truncated=\"${bounded.wasTruncated}\">\n${bounded.content}\n</attached_device_file>"
                    } else if (!attachment.inlineDataBase64.isNullOrBlank()) {
                        badges += attachment.badgeTag
                        blocks += "<attached_binary_file name=\"${attachment.displayName}\" mime=\"${attachment.inlineDataMimeType}\" />"
                    }
                }
                CoreAttachmentKind.GITHUB_REPO -> {
                    val summary = attachment.textContent
                    if (!summary.isNullOrBlank()) {
                        val bounded = CoreContextBudget.truncate(
                            rawText = summary,
                            maxLines = CoreContextBudget.MAX_FILE_CONTEXT_LINES,
                            maxChars = CoreContextBudget.MAX_FILE_CONTEXT_CHARS,
                            unitLabel = "lines"
                        )
                        if (bounded.wasTruncated) {
                            truncatedSources += "${attachment.displayName} (truncated)"
                        }
                        badges += if (bounded.wasTruncated) "${attachment.badgeTag} (truncated)" else attachment.badgeTag
                        blocks += "<attached_github_repo name=\"${attachment.displayName}\" truncated=\"${bounded.wasTruncated}\">\n${bounded.content}\n</attached_github_repo>"
                    }
                }
                CoreAttachmentKind.CAMERA,
                CoreAttachmentKind.PHOTO -> {
                    badges += attachment.badgeTag
                    blocks += "<attached_image name=\"${attachment.displayName}\" source=\"${attachment.kind.name.lowercase()}\" />"
                }
            }
        }

        val prompt = if (blocks.isEmpty()) {
            rawPrompt
        } else {
            buildString {
                blocks.forEach { block ->
                    appendLine(block)
                    appendLine()
                }
                append(rawPrompt)
            }
        }
        val summary = if (truncatedSources.isNotEmpty()) {
            "Context capped to protect quota: ${truncatedSources.joinToString(", ")}"
        } else {
            null
        }
        return ContextInjectionPayload(
            prompt = prompt,
            badges = badges,
            truncationSummary = summary
        )
    }

    private fun showRecoverableError(
        title: String,
        message: String,
        isKeyIssue: Boolean,
        requiresGitHubReconnect: Boolean = false,
        restoreDraft: String,
        restoreAttachments: List<ComposerAttachment> = emptyList(),
        restoreContextChips: Set<ComposerContextChip> = emptySet()
    ) {
        _uiState.update { state ->
            val keptDraft = state.composerInput.ifBlank { restoreDraft }
            val keptAttachments = state.pendingAttachments.ifEmpty { restoreAttachments }
            val keptChips = state.selectedContextChips.ifEmpty { restoreContextChips }
            if (state.activeMessages.isEmpty()) {
                state.copy(
                    screenState = CoreScreenState.Error(title, message, isKeyIssue, requiresGitHubReconnect),
                    inlineError = null,
                    composerInput = keptDraft,
                    pendingAttachments = keptAttachments,
                    selectedContextChips = keptChips,
                    isStreaming = false
                )
            } else {
                state.copy(
                    screenState = CoreScreenState.Content,
                    inlineError = CoreInlineError(title, message, isKeyIssue, requiresGitHubReconnect),
                    composerInput = keptDraft,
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

    private fun attachWriteApprovalToMessage(
        messageId: String,
        writeApproval: WriteApprovalData
    ) {
        _uiState.update { state ->
            val updated = mutableListOf<CoreMessage>()
            for (msg in state.activeMessages) {
                if (msg.id == messageId) {
                    val existing = msg.writeApproval
                    if (existing != null && existing.id != writeApproval.id) {
                        updated += CoreMessage(
                            id = "${msg.id}_write_${existing.id}",
                            role = CoreMessageRole.ASSISTANT,
                            text = "",
                            timestampLabel = msg.timestampLabel,
                            writeApproval = existing,
                            isStreaming = false
                        )
                    }
                    updated += msg.copy(
                        writeApproval = writeApproval,
                        traceSteps = enrichTraceStepsWithWriteApproval(msg.traceSteps, writeApproval)
                    )
                } else {
                    updated += msg
                }
            }
            state.copy(activeMessages = updated)
        }
    }

    private fun enrichTraceStepsWithWriteApproval(
        steps: List<AgentTraceStep>,
        writeApproval: WriteApprovalData
    ): List<AgentTraceStep> {
        if (steps.isEmpty()) return steps
        val targetIdx = steps.indexOfLast { step ->
            step is AgentTraceStep.ProposedEdit &&
                (step.writeGateId == writeApproval.id ||
                    step.path.equals(writeApproval.filePath, ignoreCase = true) ||
                    step.path.substringAfterLast('/').equals(writeApproval.fileName, ignoreCase = true))
        }
        if (targetIdx < 0) return steps
        val target = steps[targetIdx] as AgentTraceStep.ProposedEdit
        val enriched = target.copy(
            applied = writeApproval.status == WriteGateStatus.ACCEPTED,
            isCreated = !writeApproval.originalFileExisted,
            writeGateId = writeApproval.id,
            unifiedLines = writeApproval.unifiedLines
        )
        return steps.toMutableList().also { it[targetIdx] = enriched }
    }

    private fun attachExecuteApprovalToMessage(
        messageId: String,
        executeApproval: ExecuteApprovalData
    ) {
        _uiState.update { state ->
            val updated = mutableListOf<CoreMessage>()
            for (msg in state.activeMessages) {
                if (msg.id == messageId) {
                    val existing = msg.executeApproval
                    if (existing != null && existing.id != executeApproval.id) {
                        updated += CoreMessage(
                            id = "${msg.id}_exec_${existing.id}",
                            role = CoreMessageRole.ASSISTANT,
                            text = "",
                            timestampLabel = msg.timestampLabel,
                            executeApproval = existing,
                            isStreaming = false
                        )
                    }
                    updated += msg.copy(executeApproval = executeApproval)
                } else {
                    updated += msg
                }
            }
            state.copy(activeMessages = updated)
        }
    }

    private fun updateWriteApprovalById(
        writeGateId: String,
        transform: (WriteApprovalData) -> WriteApprovalData
    ) {
        _uiState.update { state ->
            val updatedCustom = state.customReviewWriteApproval?.let { custom ->
                if (custom.id == writeGateId) transform(custom) else custom
            }
            state.copy(
                customReviewWriteApproval = updatedCustom,
                activeMessages = state.activeMessages.map { msg ->
                    val gate = msg.writeApproval
                    if (gate != null && gate.id == writeGateId) {
                        val nextGate = transform(gate)
                        msg.copy(
                            writeApproval = nextGate,
                            traceSteps = enrichTraceStepsWithWriteApproval(msg.traceSteps, nextGate)
                        )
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
        _uiState.value.customReviewWriteApproval?.takeIf { it.id == writeGateId }
            ?: _uiState.value.activeMessages.firstNotNullOfOrNull { msg ->
                msg.writeApproval?.takeIf { it.id == writeGateId }
            }

    private fun findExecuteApproval(executeGateId: String): ExecuteApprovalData? =
        _uiState.value.activeMessages.firstNotNullOfOrNull { msg ->
            msg.executeApproval?.takeIf { it.id == executeGateId }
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

    private fun ChatMessageEntity.toCoreMessage(): CoreMessage = CoreMessage(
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
        isStreaming = false
    )

    private fun formatTimeShort(timestampMs: Long): String =
        TIME_SHORT_FORMATTER.format(Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault()))

    private fun estimateTokens(text: String): Int = (text.length / 4).coerceAtLeast(1)

    companion object {
        private const val ROLE_USER = "user"
        private const val ROLE_ASSISTANT = "assistant"
        private const val MAX_PENDING_ATTACHMENTS = 5
        private const val MAX_DIAGNOSTIC_SCAN_FILES = 15
        private const val DELTA_THROTTLE_MS = 70L
        private const val COPILOT_USAGE_COOLDOWN_MS = 5 * 60_000L
        private const val COPILOT_USAGE_POST_TURN_THROTTLE_MS = 60_000L
        private val TIME_SHORT_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
        private val WEEKDAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE")
        private val MONTH_DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")

        internal fun classifyThreadGroup(
            timestampMs: Long,
            nowMs: Long,
            zone: ZoneId = ZoneId.systemDefault()
        ): ThreadGroup {
            val date = Instant.ofEpochMilli(timestampMs).atZone(zone).toLocalDate()
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            return when {
                date == today -> ThreadGroup.TODAY
                !date.isBefore(today.minusDays(7)) -> ThreadGroup.PAST_7_DAYS
                else -> ThreadGroup.OLDER
            }
        }

        internal fun formatThreadTimestamp(
            timestampMs: Long,
            nowMs: Long,
            zone: ZoneId = ZoneId.systemDefault()
        ): String {
            val diffMin = ((nowMs - timestampMs) / 60_000L).coerceAtLeast(0L)
            val zoned = Instant.ofEpochMilli(timestampMs).atZone(zone)
            val date = zoned.toLocalDate()
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            return when {
                diffMin < 1L -> "Just now"
                date == today -> TIME_SHORT_FORMATTER.format(zoned)
                date == today.minusDays(1) -> "Yesterday"
                !date.isBefore(today.minusDays(7)) -> WEEKDAY_FORMATTER.format(zoned)
                else -> MONTH_DAY_FORMATTER.format(zoned)
            }
        }

        internal const val STOPPED_BY_USER_MARKER = "> [!ALERT] Stopped by user before completion."
        internal const val STREAM_INTERRUPTED_MARKER = "> [!ALERT] Connection interrupted. Partial response preserved."

        private val UNBOUND_FILE_TOKEN_REGEX = Regex("(^|\\s)@file(?=\\s|$|[.,!?;:])", RegexOption.IGNORE_CASE)
        private val UNBOUND_FOLDER_TOKEN_REGEX = Regex("(^|\\s)@folder(?=\\s|$|[.,!?;:])", RegexOption.IGNORE_CASE)
        private val UNBOUND_TERMINAL_TOKEN_REGEX = Regex("(^|\\s)@terminal(?=\\s|$|[.,!?;:])", RegexOption.IGNORE_CASE)

        /**
         * Combines explicitly selected composer context chips with any unbound inline
         * `@file`, `@folder`, or `@terminal` tokens typed directly in the prompt so they
         * auto-resolve against the active Weave editor file and workspace file tree.
         */
        internal fun resolveEffectiveContextChips(
            rawPrompt: String,
            selectedChips: Set<ComposerContextChip>
        ): Set<ComposerContextChip> {
            val resolved = selectedChips.toMutableSet()
            if (UNBOUND_FILE_TOKEN_REGEX.containsMatchIn(rawPrompt)) {
                resolved += ComposerContextChip.FILE
            }
            if (UNBOUND_FOLDER_TOKEN_REGEX.containsMatchIn(rawPrompt)) {
                resolved += ComposerContextChip.FOLDER
            }
            if (UNBOUND_TERMINAL_TOKEN_REGEX.containsMatchIn(rawPrompt)) {
                resolved += ComposerContextChip.TERMINAL
            }
            return resolved
        }

        /**
         * Returns the finalized partial text for a stream failure, or empty string when
         * zero assistant text was streamed (e.g., a tool-call-only turn) so we never
         * inject `ALERT: Connection interrupted. Partial response preserved.` on empty text.
         */
        internal fun resolveStreamFailureText(currentText: String): String {
            if (currentText.isBlank()) return ""
            return finalizePartialMarkdown(
                rawText = currentText,
                appendMarker = STREAM_INTERRUPTED_MARKER
            )
        }

        /**
         * Safely finalizes partial Markdown from an aborted or network-dropped SSE stream:
         * - Closes any dangling unclosed fenced code block (```) or display math fence ($$)
         *   so `CoreBlockRenderer` renders cleanly after streaming stops.
         * - Appends [appendMarker] idempotently (never duplicating if already present).
         */
        fun finalizePartialMarkdown(
            rawText: String,
            appendMarker: String? = null
        ): String {
            var cleaned = rawText.trimEnd()
            if (cleaned.isEmpty()) {
                return appendMarker.orEmpty()
            }

            // Detect unclosed fenced code blocks (lines starting with ```)
            val lines = cleaned.replace("\r\n", "\n").split("\n")
            var inCodeFence = false
            var inMathFence = false
            for (line in lines) {
                val trimmed = line.trim()
                if (!inMathFence && trimmed.startsWith("```")) {
                    inCodeFence = !inCodeFence
                } else if (!inCodeFence && trimmed == "$$") {
                    inMathFence = !inMathFence
                } else if (!inCodeFence && trimmed.startsWith("$$") && trimmed.endsWith("$$") && trimmed.length > 4) {
                    // Single-line display math $$...$$ is self-closing
                } else if (!inCodeFence && (trimmed.startsWith("$$") || trimmed.endsWith("$$"))) {
                    inMathFence = !inMathFence
                }
            }

            if (inCodeFence) {
                cleaned = "$cleaned\n```"
            }
            if (inMathFence) {
                cleaned = "$cleaned\n$$"
            }

            if (!appendMarker.isNullOrBlank() && !cleaned.endsWith(appendMarker)) {
                cleaned = "$cleaned\n\n$appendMarker"
            }
            return cleaned
        }

        internal fun buildWorkflowFailureDiagnosisPrompt(
            report: com.sidvean.codevean.core.data.remote.WorkflowFailureLogReport
        ): String {
            val safeExcerpt = GitHubApiClient.redactSensitiveTokens(report.logExcerpt)
                .take(6_000)
                .ifBlank { "No log excerpt available. Call get_build_logs(run_id=${report.runId}) to inspect." }
            val runLabel = if (report.runNumber > 0) {
                "Run #${report.runNumber} (ID ${report.runId})"
            } else {
                "Run ID ${report.runId}"
            }
            val shaSuffix = report.headSha.takeIf { it.isNotBlank() }?.let { " · commit `${it.take(10)}`" }.orEmpty()
            val failedStepsSummary = if (report.failedJobs.isNotEmpty()) {
                report.failedJobs.joinToString("; ") { job ->
                    val steps = job.failedStepNames.joinToString(", ").ifBlank { job.conclusion ?: "failure" }
                    "${job.jobName} -> [$steps]"
                }
            } else {
                listOfNotNull(report.primaryFailedJobName, report.primaryFailedStepName)
                    .joinToString(" -> ")
                    .ifBlank { "conclusion=${report.conclusion ?: "failure"}" }
            }

            val extractedFiles = com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
                .extractErrorFileReferences(errorText = safeExcerpt)

            return buildString {
                appendLine("GitHub Actions workflow **${report.workflowName}** failed on `${report.owner}/${report.repo}` ($runLabel, branch `${report.branch}`$shaSuffix).")
                appendLine("Failed job / step: **$failedStepsSummary**")
                if (extractedFiles.isNotEmpty()) {
                    appendLine()
                    appendLine("Referenced file(s) from failure logs:")
                    extractedFiles.forEach { hint ->
                        val lineSuffix = hint.line?.let { " (line $it)" }.orEmpty()
                        appendLine("- `${hint.path}`$lineSuffix")
                    }
                }
                appendLine()
                appendLine("Extracted failure logs:")
                appendLine("```text")
                appendLine(safeExcerpt)
                appendLine("```")
                appendLine()
                if (extractedFiles.size == 1) {
                    val only = extractedFiles.first()
                    append("Open `${only.path}` immediately on Turn 1 with `read_file` (do not scan the entire workspace), identify the root cause, and apply targeted edits (`patch_file`) to fix it.")
                } else if (extractedFiles.size > 1) {
                    val paths = extractedFiles.joinToString(", ") { "`${it.path}`" }
                    append("Open $paths immediately on Turn 1 with `read_files` (do not scan the entire workspace), identify the root cause, and apply targeted edits (`patch_file`) to fix it.")
                } else {
                    append("Please inspect the referenced files in this workspace (`read_file` / `read_files` / `search_files`), identify the root cause of the build failure, and propose targeted edits (`patch_file` / `propose_edit`) to fix it.")
                }
            }
        }

        internal const val CONTINUE_AGENT_TURN_PROMPT =
            "Continue from where you stopped and finish the remaining edits without re-reading already inspected files."
        internal const val GITHUB_SESSION_EXPIRED_TITLE = "GitHub session expired"
        internal const val GITHUB_SESSION_EXPIRED_MESSAGE =
            "Your GitHub session expired — tap below to reconnect."

        internal fun isGitHubBackedProvider(provider: AiProvider): Boolean =
            provider == AiProvider.CODEVEAN_CLOUD || provider == AiProvider.GITHUB_COPILOT

        internal fun isCloudOrCopilot401(
            provider: AiProvider,
            error: GeminiApiException
        ): Boolean = isGitHubBackedProvider(provider) &&
            error is GeminiApiException.InvalidApiKey &&
            (error.httpCode == 401 || error.httpCode == 403)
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
        private val authRepository: AuthRepository? = null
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
                authRepository = authRepository
            ) as T
        }
    }
}
