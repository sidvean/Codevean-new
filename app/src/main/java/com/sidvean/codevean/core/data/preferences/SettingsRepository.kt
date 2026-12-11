package com.sidvean.codevean.core.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.sidvean.codevean.core.data.remote.AiProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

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
    PLAN_READ_ONLY
}

data class CodeveanSettings(
    val editorFontSizeSp: Int = DEFAULT_FONT_SIZE_SP,
    val tabWidth: Int = DEFAULT_TAB_WIDTH,
    val wordWrap: Boolean = DEFAULT_WORD_WRAP,
    val autoSave: Boolean = DEFAULT_AUTO_SAVE,
    val themeFamily: ThemeFamily = ThemeFamily.DEFAULT,
    val themeSurfaceMode: ThemeSurfaceMode = ThemeSurfaceMode.TRUE_DARK,
    val defaultPermissionMode: CorePermissionMode = CorePermissionMode.DEFAULT,
    val selectedAiProvider: AiProvider = AiProvider.GEMINI,
    val customProviderBaseUrl: String = AiProvider.CUSTOM_OPENAI.defaultBaseUrl,
    val selectedModelId: String = DEFAULT_MODEL_ID,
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
    val gitAuthorEmail: String = ""
) {
    companion object {
        const val DEFAULT_FONT_SIZE_SP = 14
        const val DEFAULT_TAB_WIDTH = 2
        const val DEFAULT_WORD_WRAP = true
        const val DEFAULT_AUTO_SAVE = true
        const val DEFAULT_SHOW_THINKING = true
        const val DEFAULT_MODEL_ID = "gemini-2.5-flash"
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
        val CUSTOM_PROVIDER_BASE_URL = stringPreferencesKey("custom_provider_base_url")
        val SELECTED_MODEL_ID = stringPreferencesKey("selected_model_id")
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
                customProviderBaseUrl = prefs[Keys.CUSTOM_PROVIDER_BASE_URL]
                    ?.let { sanitizeCustomProviderBaseUrl(it) }
                    ?: AiProvider.CUSTOM_OPENAI.defaultBaseUrl,
                selectedModelId = resolvedModelId,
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
                gitAuthorEmail = prefs[Keys.GIT_AUTHOR_EMAIL]?.trim().orEmpty()
            )
        }

    suspend fun setEditorFontSize(sizeSp: Int) {
        dataStore.edit { it[Keys.EDITOR_FONT_SIZE] = sizeSp.coerceIn(10, 24) }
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

    companion object {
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

        private val ALLOWED_LOCAL_HTTP_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")

        internal fun sanitizeCustomProviderBaseUrl(rawUrl: String): String? {
            val cleaned = rawUrl.trim().trimEnd('/')
            if (cleaned.isEmpty()) return null
            val uri = runCatching { java.net.URI(cleaned) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase(java.util.Locale.US) ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.trim().orEmpty()
            if (host.isEmpty()) return null
            if (scheme == "http" && host.lowercase(java.util.Locale.US) !in ALLOWED_LOCAL_HTTP_HOSTS) {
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

        internal fun resolveDefaultCloudRunnerSync(
            isGitHubConnected: Boolean,
            currentUrl: String,
            explicitlyDisabled: Boolean,
            defaultRunnerUrl: String
        ): DefaultCloudRunnerSyncDecision {
            val cleanCurrent = currentUrl.trim().trimEnd('/')
            val cleanDefault = defaultRunnerUrl.trim().trimEnd('/')
            if (cleanDefault.isEmpty()) {
                return DefaultCloudRunnerSyncDecision(
                    nextUrl = cleanCurrent,
                    nextExplicitlyDisabled = explicitlyDisabled
                )
            }
            return if (isGitHubConnected) {
                if (cleanCurrent.isEmpty() && !explicitlyDisabled) {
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
                val clearedAutoDefault = if (cleanCurrent.equals(cleanDefault, ignoreCase = true)) {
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
}
