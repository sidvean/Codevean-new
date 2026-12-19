package com.sidvean.codevean.core.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private val Context.codeveanSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "codevean_settings"
)

enum class ThemeFamily {
    DEFAULT,
    PAPER
}

enum class ThemeSurfaceMode {
    TRUE_DARK,
    DARK,
    WHITE
}

enum class CorePermissionMode {
    DEFAULT,
    AUTO_EDIT,
    PLAN_READ_ONLY,
    LEARN;

    val isReadOnlyLocked: Boolean
        get() = this == PLAN_READ_ONLY || this == LEARN
}

data class CodeveanSettings(
    val editorFontSizeSp: Int = DEFAULT_FONT_SIZE_SP,
    val tabWidth: Int = DEFAULT_TAB_WIDTH,
    val wordWrap: Boolean = DEFAULT_WORD_WRAP,
    val autoSave: Boolean = DEFAULT_AUTO_SAVE,
    val themeFamily: ThemeFamily = ThemeFamily.DEFAULT,
    val themeSurfaceMode: ThemeSurfaceMode = ThemeSurfaceMode.TRUE_DARK,
    val defaultPermissionMode: CorePermissionMode = CorePermissionMode.DEFAULT,
    val selectedAiProvider: AiProvider = AiProvider.GITHUB_COPILOT,
    val coreEnabledExtraProviders: Set<AiProvider> = emptySet(),
    val customProviderBaseUrl: String = AiProvider.CUSTOM_OPENAI.defaultBaseUrl,
    val selectedModelId: String = DEFAULT_MODEL_ID,
    val aiEffortLevel: AiEffortLevel = AiEffortLevel.STANDARD,
    val showThinking: Boolean = DEFAULT_SHOW_THINKING,
    val activeWorkspaceId: String? = null,
    val accessoryPairedSymbols: Boolean = true,
    val accessoryQuickOperators: Boolean = true,
    val accessoryTabKey: Boolean = true,
    val accessoryUndoRedo: Boolean = true,
    val accessoryCursorControls: Boolean = true,
    val accessoryExtraSymbols: Boolean = false,
    val firebaseSyncEnabled: Boolean = false,
    val customRunnerUrl: String = "",
    val customRunnerExplicitlyDisabled: Boolean = false,
    val gitAuthorName: String = "",
    val gitAuthorEmail: String = "",
    val profileCustomAvatarPath: String = "",
    val profileDisplayName: String = "",
    val profileHandle: String = "",
    val profileBio: String = "",
    val profileLanguages: Set<String> = emptySet(),
    val profilePinnedRepos: Set<String> = emptySet(),
    val receiveNightlyCiBuilds: Boolean = false,
    val dismissedUpdateVersionCode: Int = 0,
    val lastNotifiedVersionCode: Int = 0,
    val dismissedAnnouncementId: String? = null,
    val hasSeenStarHint: Boolean = false,
    val founderServerAlertsEnabled: Boolean = true,
    val terminalFontSizeSp: Int = DEFAULT_TERMINAL_FONT_SIZE_SP,
    val preferOfflineRunner: Boolean = true,
    val developerModeEnabled: Boolean = false
) {
    companion object {
        const val DEFAULT_FONT_SIZE_SP = 14
        const val DEFAULT_TERMINAL_FONT_SIZE_SP = 15
        const val DEFAULT_TAB_WIDTH = 2
        const val DEFAULT_WORD_WRAP = true
        const val DEFAULT_AUTO_SAVE = true
        const val DEFAULT_SHOW_THINKING = true
        const val DEFAULT_MODEL_ID = AiProvider.COPILOT_AUTO_MODEL_ID
    }
}

/**
 * Optional server-authoritative quota snapshot parsed from Cloudflare Worker response headers
 * (`X-Codevean-Tokens-Used`, `X-Codevean-Tokens-Limit`, `X-Codevean-Requests-Used`,
 * `X-Codevean-Requests-Limit`, `X-Codevean-Reset-At`, or standard `X-RateLimit-*` headers).
 */
data class CloudQuotaServerSnapshot(
    val usedTokens: Int? = null,
    val tokenLimit: Int? = null,
    val usedRequests: Int? = null,
    val requestLimit: Int? = null,
    val resetAtEpochMs: Long? = null
) {
    val hasAnyMetric: Boolean
        get() = usedTokens != null ||
            tokenLimit != null ||
            usedRequests != null ||
            requestLimit != null ||
            resetAtEpochMs != null
}

/**
 * Account-wide daily quota for Codevean Cloud (Beta) shared across ALL projects/workspaces
 * on the same account so one user cannot exhaust the shared free API tier.
 */
data class CodeveanCloudQuota(
    val utcDay: String = SettingsRepository.currentUtcDayString(),
    val accountKey: String = DEFAULT_ACCOUNT_KEY,
    val usedTokens: Int = 0,
    val tokenLimit: Int = DEFAULT_DAILY_TOKEN_LIMIT,
    val usedRequests: Int = 0,
    val requestLimit: Int = DEFAULT_DAILY_REQUEST_LIMIT,
    val resetAtEpochMs: Long = SettingsRepository.nextUtcMidnightEpochMs(),
    val isServerSynced: Boolean = false
) {
    val remainingTokens: Int
        get() = (tokenLimit - usedTokens).coerceAtLeast(0)

    val remainingRequests: Int
        get() = (requestLimit - usedRequests).coerceAtLeast(0)

    val tokenUsageFraction: Float
        get() = if (tokenLimit <= 0) 0f else (usedTokens.toFloat() / tokenLimit.toFloat()).coerceIn(0f, 1f)

    val requestUsageFraction: Float
        get() = if (requestLimit <= 0) 0f else (usedRequests.toFloat() / requestLimit.toFloat()).coerceIn(0f, 1f)

    val effectiveUsageFraction: Float
        get() = maxOf(tokenUsageFraction, requestUsageFraction)

    val effectiveUsagePercent: Int
        get() = (effectiveUsageFraction * 100f).toInt().coerceIn(0, 100)

    val isTokenLimitReached: Boolean
        get() = tokenLimit > 0 && usedTokens >= tokenLimit

    val isRequestLimitReached: Boolean
        get() = requestLimit > 0 && usedRequests >= requestLimit

    val isExhausted: Boolean
        get() = isTokenLimitReached || isRequestLimitReached

    companion object {
        const val DEFAULT_DAILY_TOKEN_LIMIT: Int = 40_000
        const val DEFAULT_DAILY_REQUEST_LIMIT: Int = 25
        const val DEFAULT_ACCOUNT_KEY: String = "default"
    }
}

/**
 * DataStore Preferences repository storing Codevean editor, appearance, model,
 * keyboard accessory bar, and workspace preferences.
 */
class SettingsRepository(context: Context) {

    private val dataStore: DataStore<Preferences> = context.applicationContext.codeveanSettingsDataStore

    private object Keys {
        val EDITOR_FONT_SIZE = intPreferencesKey("editor_font_size_sp")
        val TAB_WIDTH = intPreferencesKey("tab_width")
        val WORD_WRAP = booleanPreferencesKey("word_wrap")
        val AUTO_SAVE = booleanPreferencesKey("auto_save")
        val LEGACY_THEME_MODE = stringPreferencesKey("theme_mode")
        val THEME_FAMILY = stringPreferencesKey("theme_family")
        val THEME_SURFACE_MODE = stringPreferencesKey("theme_surface_mode")
        val PERMISSION_MODE = stringPreferencesKey("default_permission_mode")
        val SELECTED_AI_PROVIDER = stringPreferencesKey("selected_ai_provider")
        val CORE_ENABLED_EXTRA_PROVIDERS = stringSetPreferencesKey("core_enabled_extra_providers")
        val CUSTOM_PROVIDER_BASE_URL = stringPreferencesKey("custom_provider_base_url")
        val SELECTED_MODEL_ID = stringPreferencesKey("selected_model_id")
        val AI_EFFORT_LEVEL = stringPreferencesKey("ai_effort_level")
        val SHOW_THINKING = booleanPreferencesKey("show_thinking")
        val ACTIVE_WORKSPACE_ID = stringPreferencesKey("active_workspace_id")
        val ACCESSORY_PAIRED_SYMBOLS = booleanPreferencesKey("accessory_paired_symbols")
        val ACCESSORY_QUICK_OPERATORS = booleanPreferencesKey("accessory_quick_operators")
        val ACCESSORY_TAB_KEY = booleanPreferencesKey("accessory_tab_key")
        val ACCESSORY_UNDO_REDO = booleanPreferencesKey("accessory_undo_redo")
        val ACCESSORY_CURSOR_CONTROLS = booleanPreferencesKey("accessory_cursor_controls")
        val ACCESSORY_EXTRA_SYMBOLS = booleanPreferencesKey("accessory_extra_symbols")
        val FIREBASE_SYNC_ENABLED = booleanPreferencesKey("firebase_sync_enabled")
        val CUSTOM_RUNNER_URL = stringPreferencesKey("custom_runner_url")
        val CUSTOM_RUNNER_EXPLICITLY_DISABLED = booleanPreferencesKey("custom_runner_explicitly_disabled")
        val GIT_AUTHOR_NAME = stringPreferencesKey("git_author_name")
        val GIT_AUTHOR_EMAIL = stringPreferencesKey("git_author_email")
        val CLOUD_QUOTA_DAY = stringPreferencesKey("cloud_quota_utc_day")
        val CLOUD_QUOTA_ACCOUNT = stringPreferencesKey("cloud_quota_account_key")
        val CLOUD_QUOTA_USED_TOKENS = intPreferencesKey("cloud_quota_used_tokens")
        val CLOUD_QUOTA_TOKEN_LIMIT = intPreferencesKey("cloud_quota_token_limit")
        val CLOUD_QUOTA_USED_REQUESTS = intPreferencesKey("cloud_quota_used_requests")
        val CLOUD_QUOTA_REQUEST_LIMIT = intPreferencesKey("cloud_quota_request_limit")
        val CLOUD_QUOTA_RESET_AT_MS = longPreferencesKey("cloud_quota_reset_at_ms")
        val CLOUD_QUOTA_SERVER_SYNCED = booleanPreferencesKey("cloud_quota_server_synced")
        val HAS_COMPLETED_ONBOARDING = booleanPreferencesKey("has_completed_onboarding")
        val PROFILE_CUSTOM_AVATAR_PATH = stringPreferencesKey("profile_custom_avatar_path")
        val PROFILE_DISPLAY_NAME = stringPreferencesKey("profile_display_name")
        val PROFILE_HANDLE = stringPreferencesKey("profile_handle")
        val PROFILE_BIO = stringPreferencesKey("profile_bio")
        val PROFILE_LANGUAGES = stringSetPreferencesKey("profile_languages")
        val PROFILE_PINNED_REPOS = stringSetPreferencesKey("profile_pinned_repos")
        val RECEIVE_NIGHTLY_CI_BUILDS = booleanPreferencesKey("receive_nightly_ci_builds")
        val DISMISSED_UPDATE_VERSION_CODE = intPreferencesKey("dismissed_update_version_code")
        val LAST_NOTIFIED_VERSION_CODE = intPreferencesKey("last_notified_version_code")
        val DISMISSED_ANNOUNCEMENT_ID = stringPreferencesKey("dismissed_announcement_id")
        val HAS_SEEN_STAR_HINT = booleanPreferencesKey("has_seen_star_hint")
        val HAS_SEEN_WORKSPACE_SPOTLIGHT = booleanPreferencesKey("has_seen_workspace_spotlight")
        val HAS_SEEN_SOCIAL_SPOTLIGHT = booleanPreferencesKey("has_seen_social_spotlight")
        val COPILOT_AUTH_STATE_NONCE = stringPreferencesKey("copilot_auth_state_nonce")
        val COPILOT_AUTH_STATE_EXPIRES_AT_MS = longPreferencesKey("copilot_auth_state_expires_at_ms")
        val FOUNDER_SERVER_ALERTS_ENABLED = booleanPreferencesKey("founder_server_alerts_enabled")
        val TERMINAL_FONT_SIZE = intPreferencesKey("terminal_font_size_sp")
        val PREFER_OFFLINE_RUNNER = booleanPreferencesKey("prefer_offline_runner")
        val DEVELOPER_MODE_ENABLED = booleanPreferencesKey("developer_mode_enabled")
    }

    val settingsFlow: Flow<CodeveanSettings> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val provider = AiProvider.fromNameOrDefault(prefs[Keys.SELECTED_AI_PROVIDER])
            val storedModelId = prefs[Keys.SELECTED_MODEL_ID]?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedModelId = storedModelId
                ?.takeIf { isModelCompatibleWithProvider(it, provider) }
                ?: provider.defaultModelId
            val (resolvedFamily, resolvedSurfaceMode) = resolveThemeSelection(
                rawFamily = prefs[Keys.THEME_FAMILY],
                rawSurfaceMode = prefs[Keys.THEME_SURFACE_MODE],
                legacyThemeMode = prefs[Keys.LEGACY_THEME_MODE]
            )
            CodeveanSettings(
                editorFontSizeSp = (prefs[Keys.EDITOR_FONT_SIZE] ?: CodeveanSettings.DEFAULT_FONT_SIZE_SP)
                    .coerceIn(10, 24),
                tabWidth = normalizeTabWidth(prefs[Keys.TAB_WIDTH] ?: CodeveanSettings.DEFAULT_TAB_WIDTH),
                wordWrap = prefs[Keys.WORD_WRAP] ?: CodeveanSettings.DEFAULT_WORD_WRAP,
                autoSave = prefs[Keys.AUTO_SAVE] ?: CodeveanSettings.DEFAULT_AUTO_SAVE,
                themeFamily = resolvedFamily,
                themeSurfaceMode = resolvedSurfaceMode,
                defaultPermissionMode = prefs[Keys.PERMISSION_MODE]
                    ?.let { raw -> runCatching { CorePermissionMode.valueOf(raw) }.getOrNull() }
                    ?: CorePermissionMode.DEFAULT,
                selectedAiProvider = provider,
                coreEnabledExtraProviders = parseCoreEnabledExtraProviders(prefs[Keys.CORE_ENABLED_EXTRA_PROVIDERS]),
                customProviderBaseUrl = prefs[Keys.CUSTOM_PROVIDER_BASE_URL]
                    ?.let { sanitizeCustomProviderBaseUrl(it) }
                    ?: AiProvider.CUSTOM_OPENAI.defaultBaseUrl,
                selectedModelId = resolvedModelId,
                aiEffortLevel = AiEffortLevel.fromNameOrDefault(prefs[Keys.AI_EFFORT_LEVEL]),
                showThinking = prefs[Keys.SHOW_THINKING] ?: CodeveanSettings.DEFAULT_SHOW_THINKING,
                activeWorkspaceId = prefs[Keys.ACTIVE_WORKSPACE_ID]?.trim()?.takeIf { it.isNotEmpty() },
                accessoryPairedSymbols = prefs[Keys.ACCESSORY_PAIRED_SYMBOLS] ?: true,
                accessoryQuickOperators = prefs[Keys.ACCESSORY_QUICK_OPERATORS] ?: true,
                accessoryTabKey = prefs[Keys.ACCESSORY_TAB_KEY] ?: true,
                accessoryUndoRedo = prefs[Keys.ACCESSORY_UNDO_REDO] ?: true,
                accessoryCursorControls = prefs[Keys.ACCESSORY_CURSOR_CONTROLS] ?: true,
                accessoryExtraSymbols = prefs[Keys.ACCESSORY_EXTRA_SYMBOLS] ?: false,
                firebaseSyncEnabled = prefs[Keys.FIREBASE_SYNC_ENABLED] ?: false,
                customRunnerUrl = prefs[Keys.CUSTOM_RUNNER_URL]?.trim()?.trimEnd('/').orEmpty(),
                customRunnerExplicitlyDisabled = prefs[Keys.CUSTOM_RUNNER_EXPLICITLY_DISABLED] ?: false,
                gitAuthorName = prefs[Keys.GIT_AUTHOR_NAME]?.trim().orEmpty(),
                gitAuthorEmail = prefs[Keys.GIT_AUTHOR_EMAIL]?.trim().orEmpty(),
                profileCustomAvatarPath = prefs[Keys.PROFILE_CUSTOM_AVATAR_PATH]?.trim().orEmpty(),
                profileDisplayName = prefs[Keys.PROFILE_DISPLAY_NAME]?.trim().orEmpty(),
                profileHandle = prefs[Keys.PROFILE_HANDLE]?.trim().orEmpty(),
                profileBio = prefs[Keys.PROFILE_BIO]?.trim().orEmpty(),
                profileLanguages = prefs[Keys.PROFILE_LANGUAGES].orEmpty(),
                profilePinnedRepos = prefs[Keys.PROFILE_PINNED_REPOS].orEmpty(),
                receiveNightlyCiBuilds = prefs[Keys.RECEIVE_NIGHTLY_CI_BUILDS] ?: false,
                dismissedUpdateVersionCode = (prefs[Keys.DISMISSED_UPDATE_VERSION_CODE] ?: 0).coerceAtLeast(0),
                lastNotifiedVersionCode = (prefs[Keys.LAST_NOTIFIED_VERSION_CODE] ?: 0).coerceAtLeast(0),
                dismissedAnnouncementId = prefs[Keys.DISMISSED_ANNOUNCEMENT_ID]?.trim()?.takeIf { it.isNotEmpty() },
                hasSeenStarHint = prefs[Keys.HAS_SEEN_STAR_HINT] ?: false,
                founderServerAlertsEnabled = prefs[Keys.FOUNDER_SERVER_ALERTS_ENABLED] ?: true,
                terminalFontSizeSp = (prefs[Keys.TERMINAL_FONT_SIZE] ?: CodeveanSettings.DEFAULT_TERMINAL_FONT_SIZE_SP)
                    .coerceIn(12, 24),
                preferOfflineRunner = prefs[Keys.PREFER_OFFLINE_RUNNER] ?: true,
                developerModeEnabled = prefs[Keys.DEVELOPER_MODE_ENABLED] ?: false
            )
        }

    val hasCompletedOnboarding: Flow<Boolean> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> prefs[Keys.HAS_COMPLETED_ONBOARDING] ?: false }

    val hasSeenWorkspaceSpotlight: Flow<Boolean> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> prefs[Keys.HAS_SEEN_WORKSPACE_SPOTLIGHT] ?: false }

    val hasSeenSocialSpotlight: Flow<Boolean> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs -> prefs[Keys.HAS_SEEN_SOCIAL_SPOTLIGHT] ?: false }

    val cloudQuotaFlow: Flow<CodeveanCloudQuota> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val today = currentUtcDayString()
            val nextMidnight = nextUtcMidnightEpochMs()
            val rawQuota = readStoredCloudQuota(prefs, today, nextMidnight)
            normalizeCloudQuotaForDayAndAccount(
                stored = rawQuota,
                currentUtcDay = today,
                accountKey = rawQuota.accountKey,
                nextResetAtEpochMs = nextMidnight
            )
        }

    private fun readStoredCloudQuota(
        prefs: Preferences,
        fallbackDay: String,
        fallbackResetAtMs: Long
    ): CodeveanCloudQuota {
        return CodeveanCloudQuota(
            utcDay = prefs[Keys.CLOUD_QUOTA_DAY]?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackDay,
            accountKey = normalizeAccountKey(prefs[Keys.CLOUD_QUOTA_ACCOUNT]),
            usedTokens = (prefs[Keys.CLOUD_QUOTA_USED_TOKENS] ?: 0).coerceAtLeast(0),
            tokenLimit = (prefs[Keys.CLOUD_QUOTA_TOKEN_LIMIT] ?: CodeveanCloudQuota.DEFAULT_DAILY_TOKEN_LIMIT)
                .coerceAtLeast(1_000),
            usedRequests = (prefs[Keys.CLOUD_QUOTA_USED_REQUESTS] ?: 0).coerceAtLeast(0),
            requestLimit = (prefs[Keys.CLOUD_QUOTA_REQUEST_LIMIT] ?: CodeveanCloudQuota.DEFAULT_DAILY_REQUEST_LIMIT)
                .coerceAtLeast(1),
            resetAtEpochMs = (prefs[Keys.CLOUD_QUOTA_RESET_AT_MS] ?: fallbackResetAtMs)
                .takeIf { it > 0L } ?: fallbackResetAtMs,
            isServerSynced = prefs[Keys.CLOUD_QUOTA_SERVER_SYNCED] ?: false
        )
    }

    suspend fun syncCloudQuotaAccount(accountKey: String) {
        val normalizedKey = normalizeAccountKey(accountKey)
        val today = currentUtcDayString()
        val nextMidnight = nextUtcMidnightEpochMs()
        dataStore.edit { prefs ->
            val current = readStoredCloudQuota(prefs, today, nextMidnight)
            val normalized = normalizeCloudQuotaForDayAndAccount(
                stored = current,
                currentUtcDay = today,
                accountKey = normalizedKey,
                nextResetAtEpochMs = nextMidnight
            )
            writeCloudQuota(prefs, normalized)
        }
    }

    suspend fun recordCodeveanCloudUsage(
        accountKey: String,
        tokensDelta: Int,
        requestsDelta: Int,
        serverSnapshot: CloudQuotaServerSnapshot? = null
    ) {
        val normalizedKey = normalizeAccountKey(accountKey)
        val today = currentUtcDayString()
        val nextMidnight = nextUtcMidnightEpochMs()
        dataStore.edit { prefs ->
            val current = readStoredCloudQuota(prefs, today, nextMidnight)
            val updated = applyCloudQuotaUsage(
                current = current,
                currentUtcDay = today,
                accountKey = normalizedKey,
                tokensDelta = tokensDelta,
                requestsDelta = requestsDelta,
                serverSnapshot = serverSnapshot,
                nextResetAtEpochMs = nextMidnight
            )
            writeCloudQuota(prefs, updated)
        }
    }

    suspend fun markCodeveanCloudExhausted(
        accountKey: String,
        serverSnapshot: CloudQuotaServerSnapshot? = null
    ) {
        val normalizedKey = normalizeAccountKey(accountKey)
        val today = currentUtcDayString()
        val nextMidnight = nextUtcMidnightEpochMs()
        dataStore.edit { prefs ->
            val current = readStoredCloudQuota(prefs, today, nextMidnight)
            val updated = applyCloudQuotaExhausted(
                current = current,
                currentUtcDay = today,
                accountKey = normalizedKey,
                serverSnapshot = serverSnapshot,
                nextResetAtEpochMs = nextMidnight
            )
            writeCloudQuota(prefs, updated)
        }
    }

    private fun writeCloudQuota(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        quota: CodeveanCloudQuota
    ) {
        prefs[Keys.CLOUD_QUOTA_DAY] = quota.utcDay
        prefs[Keys.CLOUD_QUOTA_ACCOUNT] = quota.accountKey
        prefs[Keys.CLOUD_QUOTA_USED_TOKENS] = quota.usedTokens
        prefs[Keys.CLOUD_QUOTA_TOKEN_LIMIT] = quota.tokenLimit
        prefs[Keys.CLOUD_QUOTA_USED_REQUESTS] = quota.usedRequests
        prefs[Keys.CLOUD_QUOTA_REQUEST_LIMIT] = quota.requestLimit
        prefs[Keys.CLOUD_QUOTA_RESET_AT_MS] = quota.resetAtEpochMs
        prefs[Keys.CLOUD_QUOTA_SERVER_SYNCED] = quota.isServerSynced
    }

    suspend fun setEditorFontSize(sizeSp: Int) {
        dataStore.edit { it[Keys.EDITOR_FONT_SIZE] = sizeSp.coerceIn(10, 24) }
    }

    suspend fun setTerminalFontSize(sizeSp: Int) {
        dataStore.edit { it[Keys.TERMINAL_FONT_SIZE] = sizeSp.coerceIn(12, 24) }
    }

    suspend fun setTabWidth(width: Int) {
        dataStore.edit { it[Keys.TAB_WIDTH] = normalizeTabWidth(width) }
    }

    suspend fun setWordWrap(enabled: Boolean) {
        dataStore.edit { it[Keys.WORD_WRAP] = enabled }
    }

    suspend fun setAutoSave(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_SAVE] = enabled }
    }

    suspend fun setThemeFamily(family: ThemeFamily) {
        dataStore.edit { prefs ->
            if (prefs[Keys.THEME_SURFACE_MODE] == null) {
                val (_, migratedSurface) = resolveThemeSelection(
                    rawFamily = null,
                    rawSurfaceMode = null,
                    legacyThemeMode = prefs[Keys.LEGACY_THEME_MODE]
                )
                prefs[Keys.THEME_SURFACE_MODE] = migratedSurface.name
            }
            prefs[Keys.THEME_FAMILY] = family.name
            prefs.remove(Keys.LEGACY_THEME_MODE)
        }
    }

    suspend fun setThemeSurfaceMode(surfaceMode: ThemeSurfaceMode) {
        dataStore.edit { prefs ->
            if (prefs[Keys.THEME_FAMILY] == null) {
                val (migratedFamily, _) = resolveThemeSelection(
                    rawFamily = null,
                    rawSurfaceMode = null,
                    legacyThemeMode = prefs[Keys.LEGACY_THEME_MODE]
                )
                prefs[Keys.THEME_FAMILY] = migratedFamily.name
            }
            prefs[Keys.THEME_SURFACE_MODE] = surfaceMode.name
            prefs.remove(Keys.LEGACY_THEME_MODE)
        }
    }

    suspend fun setDefaultPermissionMode(mode: CorePermissionMode) {
        dataStore.edit { it[Keys.PERMISSION_MODE] = mode.name }
    }

    suspend fun setSelectedAiProvider(provider: AiProvider, resetModelToDefault: Boolean = true) {
        dataStore.edit { prefs ->
            prefs[Keys.SELECTED_AI_PROVIDER] = provider.name
            val existingModel = prefs[Keys.SELECTED_MODEL_ID]?.trim().orEmpty()
            if (resetModelToDefault || existingModel.isEmpty() || !isModelCompatibleWithProvider(existingModel, provider)) {
                prefs[Keys.SELECTED_MODEL_ID] = provider.defaultModelId
            }
        }
    }

    suspend fun setCoreExtraProviderEnabled(provider: AiProvider, enabled: Boolean) {
        if (provider == AiProvider.GITHUB_COPILOT) return
        dataStore.edit { prefs ->
            val current = parseCoreEnabledExtraProviders(prefs[Keys.CORE_ENABLED_EXTRA_PROVIDERS])
            val updated = if (enabled) current + provider else current - provider
            if (updated.isEmpty()) {
                prefs.remove(Keys.CORE_ENABLED_EXTRA_PROVIDERS)
            } else {
                prefs[Keys.CORE_ENABLED_EXTRA_PROVIDERS] = updated.map { it.name }.toSet()
            }
            if (!enabled) {
                val activeProvider = AiProvider.fromNameOrDefault(prefs[Keys.SELECTED_AI_PROVIDER])
                if (activeProvider == provider) {
                    prefs[Keys.SELECTED_AI_PROVIDER] = AiProvider.GITHUB_COPILOT.name
                    prefs[Keys.SELECTED_MODEL_ID] = AiProvider.GITHUB_COPILOT.defaultModelId
                }
            }
        }
    }

    suspend fun setCustomProviderBaseUrl(baseUrl: String) {
        val validated = sanitizeCustomProviderBaseUrl(baseUrl)
        dataStore.edit { prefs ->
            if (validated == null) {
                prefs.remove(Keys.CUSTOM_PROVIDER_BASE_URL)
            } else {
                prefs[Keys.CUSTOM_PROVIDER_BASE_URL] = validated
            }
        }
    }

    suspend fun setSelectedModelId(modelId: String) {
        val cleaned = modelId.trim()
        dataStore.edit { prefs ->
            if (cleaned.isNotEmpty()) {
                prefs[Keys.SELECTED_MODEL_ID] = cleaned
            } else {
                val provider = AiProvider.fromNameOrDefault(prefs[Keys.SELECTED_AI_PROVIDER])
                prefs[Keys.SELECTED_MODEL_ID] = provider.defaultModelId
            }
        }
    }

    suspend fun setAiEffortLevel(level: AiEffortLevel) {
        dataStore.edit { it[Keys.AI_EFFORT_LEVEL] = level.name }
    }

    suspend fun setShowThinking(enabled: Boolean) {
        dataStore.edit { it[Keys.SHOW_THINKING] = enabled }
    }

    suspend fun setActiveWorkspaceId(workspaceId: String?) {
        val cleaned = workspaceId?.trim()
        dataStore.edit { prefs ->
            if (cleaned.isNullOrEmpty()) {
                prefs.remove(Keys.ACTIVE_WORKSPACE_ID)
            } else {
                prefs[Keys.ACTIVE_WORKSPACE_ID] = cleaned
            }
        }
    }

    suspend fun setHasSeenStarHint(seen: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.HAS_SEEN_STAR_HINT] = seen
        }
    }

    companion object {
        internal fun parseCoreEnabledExtraProviders(raw: Set<String>?): Set<AiProvider> {
            if (raw.isNullOrEmpty()) return emptySet()
            return raw.mapNotNull { entry ->
                val trimmed = entry.trim()
                AiProvider.entries.firstOrNull {
                    it != AiProvider.GITHUB_COPILOT && it.name.equals(trimmed, ignoreCase = true)
                }
            }.toSet()
        }

        internal fun normalizeTabWidth(width: Int): Int = width.coerceIn(2, 8)

        internal fun resolveThemeSelection(
            rawFamily: String?,
            rawSurfaceMode: String?,
            legacyThemeMode: String?
        ): Pair<ThemeFamily, ThemeSurfaceMode> {
            val migratedLegacy = when (legacyThemeMode?.trim()?.uppercase(java.util.Locale.US)) {
                "OLED_BLACK" -> ThemeFamily.DEFAULT to ThemeSurfaceMode.TRUE_DARK
                "DARK" -> ThemeFamily.DEFAULT to ThemeSurfaceMode.DARK
                "PAPER" -> ThemeFamily.PAPER to ThemeSurfaceMode.TRUE_DARK
                else -> ThemeFamily.DEFAULT to ThemeSurfaceMode.TRUE_DARK
            }
            val family = rawFamily?.trim()
                ?.let { runCatching { ThemeFamily.valueOf(it) }.getOrNull() }
                ?: migratedLegacy.first
            val surfaceMode = rawSurfaceMode?.trim()
                ?.let { runCatching { ThemeSurfaceMode.valueOf(it) }.getOrNull() }
                ?: migratedLegacy.second
            return family to surfaceMode
        }

        private val ALLOWED_LOCAL_HTTP_HOSTS = setOf("localhost", "127.0.0.1")
        private const val EMULATOR_LOOPBACK_HOST = "10.0.2.2"

        internal fun isAllowedLocalHttpHost(
            host: String,
            allowEmulatorHost: Boolean = BuildConfig.DEBUG
        ): Boolean {
            val normalized = host.lowercase(java.util.Locale.US)
            return normalized in ALLOWED_LOCAL_HTTP_HOSTS ||
                (allowEmulatorHost && normalized == EMULATOR_LOOPBACK_HOST)
        }

        internal fun sanitizeCustomProviderBaseUrl(
            rawUrl: String,
            allowEmulatorHost: Boolean = BuildConfig.DEBUG
        ): String? {
            val cleaned = rawUrl.trim().trimEnd('/')
            if (cleaned.isEmpty()) return null
            val uri = runCatching { java.net.URI(cleaned) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase(java.util.Locale.US) ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.trim().orEmpty()
            if (host.isEmpty()) return null
            if (scheme == "http" && !isAllowedLocalHttpHost(host, allowEmulatorHost)) {
                return null
            }
            return cleaned
        }

        internal fun isModelCompatibleWithProvider(modelId: String, provider: AiProvider): Boolean {
            val cleaned = modelId.trim()
            if (cleaned.isEmpty()) return false
            return when (provider) {
                AiProvider.GEMINI -> {
                    val bare = if (cleaned.startsWith("models/", ignoreCase = true)) {
                        cleaned.substring("models/".length)
                    } else {
                        cleaned
                    }
                    bare.isNotEmpty() && !bare.contains('/') && (
                        bare.startsWith("gemini-", ignoreCase = true) ||
                            bare.startsWith("gemma-", ignoreCase = true) ||
                            bare.startsWith("learnlm-", ignoreCase = true)
                        )
                }
                AiProvider.CODEVEAN_CLOUD -> {
                    cleaned.lowercase(java.util.Locale.US) in setOf("auto", "fast", "deep")
                }
                else -> true
            }
        }

        internal data class DefaultCloudRunnerSyncDecision(
            val nextUrl: String,
            val nextExplicitlyDisabled: Boolean
        )

        private const val LEGACY_RENDER_CLOUD_RUNNER_URL = "https://sidvean-codevean-runner.onrender.com"

        internal fun resolveDefaultCloudRunnerSync(
            isGitHubConnected: Boolean,
            currentUrl: String,
            explicitlyDisabled: Boolean,
            defaultRunnerUrl: String
        ): DefaultCloudRunnerSyncDecision {
            val cleanCurrent = currentUrl.trim().trimEnd('/')
            val cleanDefault = defaultRunnerUrl.trim().trimEnd('/')
            val isLegacyDefault = cleanCurrent.equals(LEGACY_RENDER_CLOUD_RUNNER_URL, ignoreCase = true)
            if (cleanDefault.isEmpty()) {
                return DefaultCloudRunnerSyncDecision(
                    nextUrl = cleanCurrent,
                    nextExplicitlyDisabled = explicitlyDisabled
                )
            }
            return if (isGitHubConnected) {
                if ((cleanCurrent.isEmpty() || isLegacyDefault) && !explicitlyDisabled) {
                    DefaultCloudRunnerSyncDecision(
                        nextUrl = cleanDefault,
                        nextExplicitlyDisabled = false
                    )
                } else {
                    DefaultCloudRunnerSyncDecision(
                        nextUrl = cleanCurrent,
                        nextExplicitlyDisabled = explicitlyDisabled
                    )
                }
            } else {
                val clearedAutoDefault = if (cleanCurrent.equals(cleanDefault, ignoreCase = true) || isLegacyDefault) {
                    ""
                } else {
                    cleanCurrent
                }
                DefaultCloudRunnerSyncDecision(
                    nextUrl = clearedAutoDefault,
                    nextExplicitlyDisabled = false
                )
            }
        }

        internal fun currentUtcDayString(nowEpochMs: Long = System.currentTimeMillis()): String =
            Instant.ofEpochMilli(nowEpochMs).atZone(ZoneOffset.UTC).toLocalDate().toString()

        internal fun nextUtcMidnightEpochMs(nowEpochMs: Long = System.currentTimeMillis()): Long {
            val todayUtc: LocalDate = Instant.ofEpochMilli(nowEpochMs).atZone(ZoneOffset.UTC).toLocalDate()
            return todayUtc.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }

        internal fun normalizeAccountKey(rawAccountKey: String?): String =
            rawAccountKey?.trim()?.takeIf { it.isNotEmpty() } ?: CodeveanCloudQuota.DEFAULT_ACCOUNT_KEY

        internal fun normalizeCloudQuotaForDayAndAccount(
            stored: CodeveanCloudQuota,
            currentUtcDay: String,
            accountKey: String,
            nextResetAtEpochMs: Long
        ): CodeveanCloudQuota {
            val targetAccount = normalizeAccountKey(accountKey)
            val sameDay = stored.utcDay == currentUtcDay
            val sameAccount = stored.accountKey == targetAccount ||
                stored.accountKey == CodeveanCloudQuota.DEFAULT_ACCOUNT_KEY
            return if (sameDay && sameAccount) {
                stored.copy(
                    accountKey = targetAccount,
                    resetAtEpochMs = stored.resetAtEpochMs.takeIf { it > 0L } ?: nextResetAtEpochMs
                )
            } else {
                CodeveanCloudQuota(
                    utcDay = currentUtcDay,
                    accountKey = targetAccount,
                    usedTokens = 0,
                    tokenLimit = stored.tokenLimit.coerceAtLeast(1_000),
                    usedRequests = 0,
                    requestLimit = stored.requestLimit.coerceAtLeast(1),
                    resetAtEpochMs = nextResetAtEpochMs,
                    isServerSynced = false
                )
            }
        }

        internal fun applyCloudQuotaUsage(
            current: CodeveanCloudQuota,
            currentUtcDay: String,
            accountKey: String,
            tokensDelta: Int,
            requestsDelta: Int,
            serverSnapshot: CloudQuotaServerSnapshot? = null,
            nextResetAtEpochMs: Long
        ): CodeveanCloudQuota {
            val base = normalizeCloudQuotaForDayAndAccount(
                stored = current,
                currentUtcDay = currentUtcDay,
                accountKey = accountKey,
                nextResetAtEpochMs = nextResetAtEpochMs
            )
            val incrementedTokens = (base.usedTokens + tokensDelta.coerceAtLeast(0)).coerceAtLeast(0)
            val incrementedRequests = (base.usedRequests + requestsDelta.coerceAtLeast(0)).coerceAtLeast(0)

            val resolvedTokenLimit = serverSnapshot?.tokenLimit
                ?.takeIf { it >= 1_000 }
                ?: base.tokenLimit
            val resolvedRequestLimit = serverSnapshot?.requestLimit
                ?.takeIf { it >= 1 }
                ?: base.requestLimit
            val resolvedUsedTokens = serverSnapshot?.usedTokens
                ?.coerceAtLeast(0)
                ?: incrementedTokens
            val resolvedUsedRequests = serverSnapshot?.usedRequests
                ?.coerceAtLeast(0)
                ?: incrementedRequests
            val resolvedResetAt = serverSnapshot?.resetAtEpochMs
                ?.takeIf { it > 0L }
                ?: base.resetAtEpochMs

            return base.copy(
                usedTokens = resolvedUsedTokens,
                tokenLimit = resolvedTokenLimit,
                usedRequests = resolvedUsedRequests,
                requestLimit = resolvedRequestLimit,
                resetAtEpochMs = resolvedResetAt,
                isServerSynced = base.isServerSynced || (serverSnapshot?.hasAnyMetric == true)
            )
        }

        internal fun applyCloudQuotaExhausted(
            current: CodeveanCloudQuota,
            currentUtcDay: String,
            accountKey: String,
            serverSnapshot: CloudQuotaServerSnapshot? = null,
            nextResetAtEpochMs: Long
        ): CodeveanCloudQuota {
            val synced = applyCloudQuotaUsage(
                current = current,
                currentUtcDay = currentUtcDay,
                accountKey = accountKey,
                tokensDelta = 0,
                requestsDelta = 0,
                serverSnapshot = serverSnapshot,
                nextResetAtEpochMs = nextResetAtEpochMs
            )
            if (synced.isExhausted) return synced
            return synced.copy(
                usedRequests = maxOf(synced.usedRequests, synced.requestLimit)
            )
        }

        internal fun formatQuotaResetCountdown(
            resetAtEpochMs: Long,
            nowEpochMs: Long = System.currentTimeMillis()
        ): String {
            val diffMs = (resetAtEpochMs - nowEpochMs).coerceAtLeast(0L)
            if (diffMs <= 60_000L) return "resets 00:00 UTC"
            val totalMinutes = diffMs / 60_000L
            val hours = totalMinutes / 60L
            val minutes = totalMinutes % 60L
            return when {
                hours >= 1L && minutes > 0L -> "resets in ${hours}h ${minutes}m"
                hours >= 1L -> "resets in ${hours}h"
                else -> "resets in ${minutes}m"
            }
        }
        internal const val COPILOT_AUTH_STATE_TTL_MS: Long = 10L * 60L * 1000L

        internal fun generateCopilotAuthStateNonce(random: SecureRandom = SecureRandom()): String {
            val bytes = ByteArray(16)
            random.nextBytes(bytes)
            val hex = StringBuilder(32)
            bytes.forEach { b ->
                val v = b.toInt() and 0xFF
                hex.append("0123456789abcdef"[v ushr 4])
                hex.append("0123456789abcdef"[v and 0x0F])
            }
            return hex.toString()
        }

        internal fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false
            return MessageDigest.isEqual(
                a.toByteArray(StandardCharsets.UTF_8),
                b.toByteArray(StandardCharsets.UTF_8)
            )
        }
    }

    suspend fun issueCopilotAuthStateNonce(
        nowEpochMs: Long = System.currentTimeMillis()
    ): String {
        val nonce = generateCopilotAuthStateNonce()
        val expiresAt = nowEpochMs + COPILOT_AUTH_STATE_TTL_MS
        dataStore.edit { prefs ->
            prefs[Keys.COPILOT_AUTH_STATE_NONCE] = nonce
            prefs[Keys.COPILOT_AUTH_STATE_EXPIRES_AT_MS] = expiresAt
        }
        return nonce
    }

    /**
     * Atomically verifies an incoming Copilot OAuth callback `state` parameter against the
     * stored 32-char hex nonce and its 10-minute expiry. Consumes (clears) the nonce on a
     * valid match or expiry, while silently rejecting mismatched/missing states without
     * clobbering an active in-flight legitimate nonce.
     */
    suspend fun verifyAndConsumeCopilotAuthState(
        incomingState: String?,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        val candidate = incomingState?.trim().orEmpty()
        var matched = false
        dataStore.edit { prefs ->
            val storedNonce = prefs[Keys.COPILOT_AUTH_STATE_NONCE]?.trim().orEmpty()
            val expiresAt = prefs[Keys.COPILOT_AUTH_STATE_EXPIRES_AT_MS] ?: 0L
            if (storedNonce.isEmpty() || expiresAt <= 0L || nowEpochMs > expiresAt) {
                prefs.remove(Keys.COPILOT_AUTH_STATE_NONCE)
                prefs.remove(Keys.COPILOT_AUTH_STATE_EXPIRES_AT_MS)
                matched = false
            } else if (constantTimeEquals(storedNonce, candidate)) {
                prefs.remove(Keys.COPILOT_AUTH_STATE_NONCE)
                prefs.remove(Keys.COPILOT_AUTH_STATE_EXPIRES_AT_MS)
                matched = true
            } else {
                matched = false
            }
        }
        return matched
    }

    suspend fun clearCopilotAuthStateNonce() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.COPILOT_AUTH_STATE_NONCE)
            prefs.remove(Keys.COPILOT_AUTH_STATE_EXPIRES_AT_MS)
        }
    }

    suspend fun setAccessoryPairedSymbols(enabled: Boolean) {
        dataStore.edit { it[Keys.ACCESSORY_PAIRED_SYMBOLS] = enabled }
    }

    suspend fun setAccessoryQuickOperators(enabled: Boolean) {
        dataStore.edit { it[Keys.ACCESSORY_QUICK_OPERATORS] = enabled }
    }

    suspend fun setAccessoryTabKey(enabled: Boolean) {
        dataStore.edit { it[Keys.ACCESSORY_TAB_KEY] = enabled }
    }

    suspend fun setAccessoryUndoRedo(enabled: Boolean) {
        dataStore.edit { it[Keys.ACCESSORY_UNDO_REDO] = enabled }
    }

    suspend fun setAccessoryCursorControls(enabled: Boolean) {
        dataStore.edit { it[Keys.ACCESSORY_CURSOR_CONTROLS] = enabled }
    }

    suspend fun setAccessoryExtraSymbols(enabled: Boolean) {
        dataStore.edit { it[Keys.ACCESSORY_EXTRA_SYMBOLS] = enabled }
    }

    suspend fun setFirebaseSyncEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.FIREBASE_SYNC_ENABLED] = enabled }
    }

    suspend fun setCustomRunnerUrl(url: String) {
        val cleaned = url.trim().trimEnd('/')
        dataStore.edit { prefs ->
            if (cleaned.isEmpty()) {
                prefs.remove(Keys.CUSTOM_RUNNER_URL)
                prefs[Keys.CUSTOM_RUNNER_EXPLICITLY_DISABLED] = true
            } else {
                prefs[Keys.CUSTOM_RUNNER_URL] = cleaned
                prefs[Keys.CUSTOM_RUNNER_EXPLICITLY_DISABLED] = false
            }
        }
    }

    /**
     * Auto-enables the built-in default Cloud Runner when the user is signed in with GitHub
     * (unless the user explicitly cleared/disabled it), and turns the auto-enabled default back
     * off when signed out while preserving any custom third-party URL.
     */
    suspend fun syncDefaultCloudRunnerForGitHubAuth(
        isGitHubConnected: Boolean,
        defaultRunnerUrl: String
    ) {
        val cleanDefault = defaultRunnerUrl.trim().trimEnd('/')
        if (cleanDefault.isEmpty()) return
        dataStore.edit { prefs ->
            val currentUrl = prefs[Keys.CUSTOM_RUNNER_URL]?.trim()?.trimEnd('/').orEmpty()
            val explicitlyDisabled = prefs[Keys.CUSTOM_RUNNER_EXPLICITLY_DISABLED] ?: false
            val decision = resolveDefaultCloudRunnerSync(
                isGitHubConnected = isGitHubConnected,
                currentUrl = currentUrl,
                explicitlyDisabled = explicitlyDisabled,
                defaultRunnerUrl = cleanDefault
            )
            if (decision.nextUrl.isEmpty()) {
                prefs.remove(Keys.CUSTOM_RUNNER_URL)
            } else {
                prefs[Keys.CUSTOM_RUNNER_URL] = decision.nextUrl
            }
            if (decision.nextExplicitlyDisabled) {
                prefs[Keys.CUSTOM_RUNNER_EXPLICITLY_DISABLED] = true
            } else {
                prefs.remove(Keys.CUSTOM_RUNNER_EXPLICITLY_DISABLED)
            }
        }
    }

    suspend fun setGitAuthorIdentity(name: String, email: String) {
        val cleanName = name.trim().replace("\n", " ").replace("\r", " ")
        val cleanEmail = email.trim().replace("\n", "").replace("\r", "")
        dataStore.edit { prefs ->
            if (cleanName.isEmpty()) {
                prefs.remove(Keys.GIT_AUTHOR_NAME)
            } else {
                prefs[Keys.GIT_AUTHOR_NAME] = cleanName
            }
            if (cleanEmail.isEmpty()) {
                prefs.remove(Keys.GIT_AUTHOR_EMAIL)
            } else {
                prefs[Keys.GIT_AUTHOR_EMAIL] = cleanEmail
            }
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.HAS_COMPLETED_ONBOARDING] = completed
        }
    }

    suspend fun setWorkspaceSpotlightSeen(seen: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.HAS_SEEN_WORKSPACE_SPOTLIGHT] = seen
        }
    }

    suspend fun setSocialSpotlightSeen(seen: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.HAS_SEEN_SOCIAL_SPOTLIGHT] = seen
        }
    }

    suspend fun resetFeatureSpotlights() {
        dataStore.edit { prefs ->
            prefs[Keys.HAS_SEEN_WORKSPACE_SPOTLIGHT] = false
            prefs[Keys.HAS_SEEN_SOCIAL_SPOTLIGHT] = false
        }
    }

    suspend fun setProfileCustomAvatarPath(path: String?) {
        val cleaned = path?.trim().orEmpty()
        dataStore.edit { prefs ->
            if (cleaned.isEmpty()) {
                prefs.remove(Keys.PROFILE_CUSTOM_AVATAR_PATH)
            } else {
                prefs[Keys.PROFILE_CUSTOM_AVATAR_PATH] = cleaned
            }
        }
    }

    suspend fun updateProfileIdentity(
        displayName: String,
        handle: String,
        bio: String
    ) {
        val cleanName = displayName.trim().replace("\n", " ").replace("\r", " ").take(48)
        val cleanHandle = handle.trim()
            .removePrefix("@")
            .replace(Regex("[^A-Za-z0-9._-]"), "")
            .take(32)
        val cleanBio = bio.trim().replace("\n", " ").replace("\r", " ").take(120)
        dataStore.edit { prefs ->
            if (cleanName.isEmpty()) {
                prefs.remove(Keys.PROFILE_DISPLAY_NAME)
            } else {
                prefs[Keys.PROFILE_DISPLAY_NAME] = cleanName
            }
            if (cleanHandle.isEmpty()) {
                prefs.remove(Keys.PROFILE_HANDLE)
            } else {
                prefs[Keys.PROFILE_HANDLE] = cleanHandle
            }
            if (cleanBio.isEmpty()) {
                prefs.remove(Keys.PROFILE_BIO)
            } else {
                prefs[Keys.PROFILE_BIO] = cleanBio
            }
        }
    }

    suspend fun setProfileLanguages(languages: Set<String>) {
        val cleaned = languages.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()
        dataStore.edit { prefs ->
            if (cleaned.isEmpty()) {
                prefs.remove(Keys.PROFILE_LANGUAGES)
            } else {
                prefs[Keys.PROFILE_LANGUAGES] = cleaned
            }
        }
    }

    suspend fun addProfilePinnedRepo(repoSlug: String) {
        val clean = repoSlug.trim()
        if (clean.isEmpty()) return
        dataStore.edit { prefs ->
            val current = prefs[Keys.PROFILE_PINNED_REPOS].orEmpty()
            prefs[Keys.PROFILE_PINNED_REPOS] = (current + clean).take(12).toSet()
        }
    }

    suspend fun setProfilePinnedRepos(repoSlugs: Set<String>) {
        val cleaned = repoSlugs.mapNotNull { it.trim().takeIf(String::isNotEmpty) }.take(12).toSet()
        dataStore.edit { prefs ->
            if (cleaned.isEmpty()) {
                prefs.remove(Keys.PROFILE_PINNED_REPOS)
            } else {
                prefs[Keys.PROFILE_PINNED_REPOS] = cleaned
            }
        }
    }

    suspend fun setReceiveNightlyCiBuilds(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.RECEIVE_NIGHTLY_CI_BUILDS] = enabled
        }
    }

    suspend fun setDismissedUpdateVersionCode(versionCode: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.DISMISSED_UPDATE_VERSION_CODE] = versionCode.coerceAtLeast(0)
        }
    }

    suspend fun setLastNotifiedVersionCode(versionCode: Int) {
        dataStore.edit { prefs ->
            prefs[Keys.LAST_NOTIFIED_VERSION_CODE] = versionCode.coerceAtLeast(0)
        }
    }

    suspend fun setDismissedAnnouncementId(announcementId: String?) {
        val cleaned = announcementId?.trim().orEmpty()
        dataStore.edit { prefs ->
            if (cleaned.isEmpty()) {
                prefs.remove(Keys.DISMISSED_ANNOUNCEMENT_ID)
            } else {
                prefs[Keys.DISMISSED_ANNOUNCEMENT_ID] = cleaned
            }
        }
    }

    suspend fun setFounderServerAlertsEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.FOUNDER_SERVER_ALERTS_ENABLED] = enabled
        }
    }

    suspend fun setPreferOfflineRunner(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.PREFER_OFFLINE_RUNNER] = enabled
        }
    }

    suspend fun setDeveloperModeEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[Keys.DEVELOPER_MODE_ENABLED] = enabled
        }
    }
}
