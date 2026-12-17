package com.sidvean.codevean.feature.core

import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.preferences.CodeveanCloudQuota
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale

/**
 * Handles provider credential status, model list fetching, Copilot quota polling,
 * cloud account quota synchronization, and BYOK/endpoint storage for `CoreViewModel`.
 */
internal class CoreProviderQuotaManager(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<CoreUiState>,
    private val settingsRepository: SettingsRepository,
    private val secretVault: SecretVault,
    private val multiProviderAiClient: MultiProviderAiClient
) {
    private var refreshModelsJob: Job? = null
    private var refreshCopilotUsageJob: Job? = null

    @Volatile
    var cachedCloudAccountKey: String = CodeveanCloudQuota.DEFAULT_ACCOUNT_KEY
        private set

    @Volatile
    var lastCopilotUsageAttemptAtMs: Long = 0L

    fun observeCloudQuota() {
        scope.launch {
            settingsRepository.cloudQuotaFlow.collect { quota ->
                uiState.update { it.copy(cloudQuota = quota) }
            }
        }
        scope.launch(Dispatchers.IO) {
            val accountKey = resolveCloudAccountKey()
            cachedCloudAccountKey = accountKey
            settingsRepository.syncCloudQuotaAccount(accountKey)
        }
    }

    suspend fun resolveCloudAccountKey(): String {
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

    fun observeSecretVaultChanges() {
        scope.launch {
            secretVault.vaultChanges.collect { changedKey ->
                val isVaultReset = changedKey == SecretVault.KEY_VAULT_RESET
                if (isVaultReset ||
                    changedKey == SecretVault.KEY_GITHUB_OAUTH_TOKEN ||
                    AiProvider.entries.any { it.vaultKey == changedKey }
                ) {
                    if (isVaultReset || changedKey == SecretVault.KEY_GITHUB_OAUTH_TOKEN) {
                        withContext(Dispatchers.IO) {
                            val accountKey = resolveCloudAccountKey()
                            cachedCloudAccountKey = accountKey
                            settingsRepository.syncCloudQuotaAccount(accountKey)
                        }
                    }
                    val activeProvider = uiState.value.selectedProvider
                    val affectsActiveProvider = isVaultReset ||
                        changedKey == activeProvider.vaultKey ||
                        (activeProvider == AiProvider.GITHUB_COPILOT && changedKey == SecretVault.KEY_GITHUB_OAUTH_TOKEN)
                    val fetchModels = affectsActiveProvider && hasProviderCredential(activeProvider)
                    refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = fetchModels)
                    if (activeProvider == AiProvider.GITHUB_COPILOT &&
                        (isVaultReset ||
                            changedKey == SecretVault.KEY_GITHUB_OAUTH_TOKEN ||
                            changedKey == SecretVault.KEY_COPILOT_BRIDGE_TOKEN)
                    ) {
                        lastCopilotUsageAttemptAtMs = 0L
                        refreshCopilotUsage(force = false)
                    }
                }
            }
        }
    }

    fun hasProviderCredential(provider: AiProvider): Boolean =
        secretVault.hasCredentialFor(provider)

    fun refreshLocalApiKeyStatus(fetchModelsIfKeyPresent: Boolean = false) {
        scope.launch {
            val provider = uiState.value.selectedProvider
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
            uiState.update {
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
        refreshModelsJob = scope.launch {
            val provider = uiState.value.selectedProvider
            if (provider == AiProvider.GITHUB_COPILOT) {
                val hasCopilotToken = withContext(Dispatchers.IO) { secretVault.hasCopilotCredential() }
                if (!hasCopilotToken) {
                    uiState.update { state ->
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
            val customBaseUrl = uiState.value.customBaseUrl
            uiState.update { it.copy(isFetchingModels = true, modelsLoadError = null) }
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
                    uiState.update { state ->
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
                    uiState.update { state ->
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
            showLoading = force || uiState.value.copilotUsage == null,
            force = force
        )
    }

    fun refreshCopilotUsageWithCooldown(
        cooldownMs: Long,
        showLoading: Boolean,
        force: Boolean = false
    ) {
        if (uiState.value.selectedProvider != AiProvider.GITHUB_COPILOT) return
        val now = System.currentTimeMillis()
        if (!force && lastCopilotUsageAttemptAtMs > 0L && (now - lastCopilotUsageAttemptAtMs) < cooldownMs) {
            return
        }
        if (!force && refreshCopilotUsageJob?.isActive == true) return
        if (force) {
            refreshCopilotUsageJob?.cancel()
        }
        refreshCopilotUsageJob = scope.launch {
            try {
                val hasCopilotToken = withContext(Dispatchers.IO) { secretVault.hasCopilotCredential() }
                if (!hasCopilotToken) {
                    uiState.update { state ->
                        state.copy(
                            copilotUsage = null,
                            isRefreshingCopilotUsage = false
                        )
                    }
                    return@launch
                }
                if (showLoading) {
                    uiState.update { it.copy(isRefreshingCopilotUsage = true) }
                }
                lastCopilotUsageAttemptAtMs = System.currentTimeMillis()
                multiProviderAiClient.fetchCopilotUsage()
                    .onSuccess { report ->
                        lastCopilotUsageAttemptAtMs = System.currentTimeMillis()
                        uiState.update { state ->
                            state.copy(
                                copilotUsage = report,
                                isRefreshingCopilotUsage = false
                            )
                        }
                    }
                    .onFailure {
                        uiState.update { it.copy(isRefreshingCopilotUsage = false) }
                    }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                uiState.update { it.copy(isRefreshingCopilotUsage = false) }
            }
        }
    }

    fun saveCustomBaseUrl(baseUrl: String) {
        val cleaned = baseUrl.trim().trimEnd('/')
        val validated = SettingsRepository.sanitizeCustomProviderBaseUrl(cleaned)
        if (validated == null) {
            uiState.update {
                it.copy(
                    statusMessage = if (BuildConfig.DEBUG) {
                        "Invalid base URL. Use an https:// endpoint (cleartext http:// is only allowed for localhost, 127.0.0.1, or 10.0.2.2)."
                    } else {
                        "Invalid base URL. Use an https:// endpoint (cleartext http:// is only allowed for localhost or 127.0.0.1)."
                    }
                )
            }
            return
        }
        scope.launch {
            settingsRepository.setCustomProviderBaseUrl(validated)
            uiState.update {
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
        val provider = uiState.value.selectedProvider
        if (provider == AiProvider.CODEVEAN_CLOUD || provider == AiProvider.GITHUB_COPILOT) return
        if (trimmed.length < 8) {
            uiState.update { it.copy(statusMessage = "Enter a valid ${provider.displayName} API key (8+ chars).") }
            return
        }
        scope.launch {
            secretVault.putSecret(provider.vaultKey, trimmed)
            refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = true)
            uiState.update { state ->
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
        val provider = uiState.value.selectedProvider
        // Never allow wiping KEY_GITHUB_OAUTH_TOKEN from the model sheet.
        if (provider == AiProvider.CODEVEAN_CLOUD) return
        scope.launch {
            secretVault.removeSecret(provider.vaultKey)
            val stillConnectedViaGitHub = provider == AiProvider.GITHUB_COPILOT &&
                withContext(Dispatchers.IO) { secretVault.hasCopilotCredential() }
            refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = stillConnectedViaGitHub)
            uiState.update {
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

    fun cancelJobs() {
        refreshModelsJob?.cancel()
        refreshModelsJob = null
        refreshCopilotUsageJob?.cancel()
        refreshCopilotUsageJob = null
    }

    companion object {
        private const val COPILOT_USAGE_COOLDOWN_MS = 5 * 60_000L
        const val COPILOT_USAGE_POST_TURN_THROTTLE_MS = 60_000L
    }
}
