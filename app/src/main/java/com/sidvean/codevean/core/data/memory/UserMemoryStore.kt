package com.sidvean.codevean.core.data.memory

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.Locale
import java.util.UUID

private val Context.userMemoryDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "codevean_user_memory"
)

@Serializable
data class UserMemoryItem(
    val id: String,
    val fact: String,
    val category: String = UserMemoryStore.CATEGORY_PREFERENCES,
    val updatedAtEpochMs: Long
)

@Serializable
data class UserMemoryProfile(
    val enabled: Boolean = true,
    val preferredName: String? = null,
    val preferredNameCustomized: Boolean = false,
    val gitHubUsername: String? = null,
    val memories: List<UserMemoryItem> = emptyList()
) {
    val effectiveDisplayName: String?
        get() = preferredName?.trim()?.takeIf { it.isNotEmpty() }
            ?: gitHubUsername?.trim()?.takeIf { it.isNotEmpty() }

    val hasInjectedContent: Boolean
        get() = enabled && (effectiveDisplayName != null || memories.isNotEmpty())

    /**
     * Formats a compact `<user_memory>` block for Core's system prompt, or returns `null` when
     * memory is disabled or empty.
     */
    fun formatPromptBlock(): String? {
        if (!hasInjectedContent) return null
        val displayName = effectiveDisplayName
        val handle = gitHubUsername?.trim()?.takeIf { it.isNotEmpty() }
        return buildString {
            appendLine("<user_memory>")
            if (displayName != null) {
                val handleSuffix = if (handle != null && !handle.equals(displayName, ignoreCase = true)) {
                    " (GitHub: @$handle)"
                } else {
                    ""
                }
                appendLine("User name: $displayName$handleSuffix")
            }
            if (memories.isNotEmpty()) {
                appendLine("Remembered facts:")
                memories.sortedByDescending { it.updatedAtEpochMs }.forEach { item ->
                    appendLine("- [${item.category}] ${item.fact}")
                }
            }
            append("</user_memory>")
        }
    }
}

sealed interface MemoryMutationResult {
    data class Saved(
        val item: UserMemoryItem,
        val wasUpdated: Boolean,
        val updatedPreferredName: String? = null
    ) : MemoryMutationResult

    data class UpdatedNameOnly(
        val preferredName: String
    ) : MemoryMutationResult

    data class Rejected(val reason: String) : MemoryMutationResult
}

internal interface UserMemoryBackend {
    val profileFlow: Flow<UserMemoryProfile>
    suspend fun update(transform: (UserMemoryProfile) -> UserMemoryProfile): UserMemoryProfile
}

private class DataStoreUserMemoryBackend(
    private val context: Context,
    private val json: Json
) : UserMemoryBackend {
    private val keyProfileJson = stringPreferencesKey("user_memory_profile_json")
    private val mutex = Mutex()

    override val profileFlow: Flow<UserMemoryProfile> = context.userMemoryDataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs -> decode(prefs[keyProfileJson]) }

    override suspend fun update(
        transform: (UserMemoryProfile) -> UserMemoryProfile
    ): UserMemoryProfile = mutex.withLock {
        var updated = UserMemoryProfile()
        context.userMemoryDataStore.edit { prefs ->
            val current = decode(prefs[keyProfileJson])
            updated = transform(current)
            prefs[keyProfileJson] = json.encodeToString(updated)
        }
        updated
    }

    private fun decode(raw: String?): UserMemoryProfile {
        if (raw.isNullOrBlank()) return UserMemoryProfile()
        return runCatching { json.decodeFromString<UserMemoryProfile>(raw) }
            .getOrDefault(UserMemoryProfile())
    }
}

private class InMemoryUserMemoryBackend(
    initial: UserMemoryProfile = UserMemoryProfile()
) : UserMemoryBackend {
    private val mutex = Mutex()
    private val state = MutableStateFlow(initial)
    override val profileFlow: Flow<UserMemoryProfile> = state

    override suspend fun update(
        transform: (UserMemoryProfile) -> UserMemoryProfile
    ): UserMemoryProfile = mutex.withLock {
        val next = transform(state.value)
        state.value = next
        next
    }
}

/**
 * Local-first user profile and chat memory store for Core.
 * Persisted strictly on-device via Jetpack DataStore + JSON.
 */
class UserMemoryStore internal constructor(
    private val backend: UserMemoryBackend,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString().take(8) }
) {

    constructor(context: Context) : this(
        backend = DataStoreUserMemoryBackend(
            context = context.applicationContext,
            json = defaultJson
        )
    )

    val profileFlow: Flow<UserMemoryProfile> = backend.profileFlow

    suspend fun getProfileOnce(): UserMemoryProfile = profileFlow.first()

    /**
     * Auto-seeds the user's preferred name once from GitHub login (`name` or `login`) unless
     * the user already customized or cleared their preferred name.
     */
    suspend fun seedFromGitHub(name: String?, login: String?): UserMemoryProfile {
        val cleanName = sanitizeName(name)
        val cleanLogin = sanitizeHandle(login)
        if (cleanName == null && cleanLogin == null) return getProfileOnce()

        return backend.update { current ->
            val nextGitHubUsername = cleanLogin ?: current.gitHubUsername
            val shouldSeedPreferredName = !current.preferredNameCustomized &&
                current.preferredName.isNullOrBlank()
            val nextPreferredName = if (shouldSeedPreferredName) {
                cleanName ?: cleanLogin
            } else {
                current.preferredName
            }
            current.copy(
                preferredName = nextPreferredName,
                gitHubUsername = nextGitHubUsername
            )
        }
    }

    suspend fun setEnabled(enabled: Boolean): UserMemoryProfile = backend.update { current ->
        current.copy(enabled = enabled)
    }

    suspend fun setPreferredName(name: String?): UserMemoryProfile {
        val cleanName = sanitizeName(name)
        return backend.update { current ->
            current.copy(
                preferredName = cleanName,
                preferredNameCustomized = true
            )
        }
    }

    suspend fun addOrUpdateMemory(
        fact: String,
        category: String = CATEGORY_PREFERENCES,
        preferredNameOverride: String? = null
    ): MemoryMutationResult {
        val cleanOverrideName = sanitizeName(preferredNameOverride)
        val cleanFact = sanitizeFact(fact)

        if (cleanFact != null && containsSensitiveSecret(cleanFact)) {
            return MemoryMutationResult.Rejected("Refused to store sensitive credentials or tokens in memory.")
        }
        if (cleanOverrideName != null && containsSensitiveSecret(cleanOverrideName)) {
            return MemoryMutationResult.Rejected("Refused to store sensitive credentials in profile name.")
        }

        if (cleanFact == null) {
            return if (cleanOverrideName != null) {
                backend.update { current ->
                    current.copy(
                        preferredName = cleanOverrideName,
                        preferredNameCustomized = true
                    )
                }
                MemoryMutationResult.UpdatedNameOnly(cleanOverrideName)
            } else {
                MemoryMutationResult.Rejected("Memory fact cannot be empty.")
            }
        }

        val normalizedCategory = normalizeCategory(category)
        val now = clockMs()
        var savedItem: UserMemoryItem? = null
        var updatedExisting = false

        backend.update { current ->
            val existingIndex = current.memories.indexOfFirst { existing ->
                normalizeForCompare(existing.fact) == normalizeForCompare(cleanFact)
            }
            val nextMemories = current.memories.toMutableList()
            if (existingIndex >= 0) {
                val existing = nextMemories[existingIndex]
                val replacement = existing.copy(
                    fact = cleanFact,
                    category = normalizedCategory,
                    updatedAtEpochMs = now
                )
                nextMemories[existingIndex] = replacement
                savedItem = replacement
                updatedExisting = true
            } else {
                val created = UserMemoryItem(
                    id = idGenerator(),
                    fact = cleanFact,
                    category = normalizedCategory,
                    updatedAtEpochMs = now
                )
                nextMemories.add(0, created)
                savedItem = created
            }

            val capped = nextMemories
                .sortedByDescending { it.updatedAtEpochMs }
                .take(MAX_MEMORIES)

            current.copy(
                preferredName = cleanOverrideName ?: current.preferredName,
                preferredNameCustomized = if (cleanOverrideName != null) true else current.preferredNameCustomized,
                memories = capped
            )
        }

        return MemoryMutationResult.Saved(
            item = savedItem ?: UserMemoryItem(
                id = idGenerator(),
                fact = cleanFact,
                category = normalizedCategory,
                updatedAtEpochMs = now
            ),
            wasUpdated = updatedExisting,
            updatedPreferredName = cleanOverrideName
        )
    }

    suspend fun removeMemory(id: String): UserMemoryItem? {
        val targetId = id.trim()
        if (targetId.isEmpty()) return null
        var removed: UserMemoryItem? = null
        backend.update { current ->
            val match = current.memories.firstOrNull { it.id.equals(targetId, ignoreCase = true) }
            removed = match
            if (match == null) {
                current
            } else {
                current.copy(memories = current.memories.filterNot { it.id == match.id })
            }
        }
        return removed
    }

    suspend fun removeMemoryByQueryOrId(queryOrId: String): UserMemoryItem? {
        val raw = queryOrId.trim()
        if (raw.isEmpty()) return null
        var removed: UserMemoryItem? = null
        backend.update { current ->
            val match = findBestMatch(current.memories, raw)
            removed = match
            if (match == null) {
                current
            } else {
                current.copy(memories = current.memories.filterNot { it.id == match.id })
            }
        }
        return removed
    }

    suspend fun clearAll(): UserMemoryProfile = backend.update { current ->
        current.copy(
            preferredName = null,
            preferredNameCustomized = true,
            gitHubUsername = null,
            memories = emptyList()
        )
    }

    private fun findBestMatch(memories: List<UserMemoryItem>, queryOrId: String): UserMemoryItem? {
        if (memories.isEmpty()) return null
        memories.firstOrNull { it.id.equals(queryOrId, ignoreCase = true) }?.let { return it }

        val normalizedQuery = normalizeForCompare(queryOrId)
        if (normalizedQuery.isEmpty()) return null

        memories.firstOrNull { normalizeForCompare(it.fact) == normalizedQuery }?.let { return it }
        memories.firstOrNull { normalizeForCompare(it.fact).contains(normalizedQuery) }?.let { return it }
        memories.firstOrNull { normalizedQuery.contains(normalizeForCompare(it.fact)) }?.let { return it }

        val queryTokens = normalizedQuery
            .split(' ')
            .filter { it.length >= 3 }
            .toSet()
        if (queryTokens.isEmpty()) return null

        return memories
            .mapNotNull { item ->
                val itemTokens = normalizeForCompare(item.fact)
                    .split(' ')
                    .filter { it.length >= 3 }
                    .toSet()
                val overlap = queryTokens.count { it in itemTokens }
                val required = ((queryTokens.size + 1) / 2).coerceAtLeast(1)
                if (overlap >= required) item to overlap else null
            }
            .maxByOrNull { it.second }
            ?.first
    }

    companion object {
        const val CATEGORY_IDENTITY = "identity"
        const val CATEGORY_CODING_STYLE = "coding_style"
        const val CATEGORY_PREFERENCES = "preferences"
        const val CATEGORY_PROJECTS = "projects"
        const val MAX_MEMORIES = 40
        private const val MAX_FACT_CHARS = 220
        private const val MAX_NAME_CHARS = 64

        val VALID_CATEGORIES: List<String> = listOf(
            CATEGORY_IDENTITY,
            CATEGORY_CODING_STYLE,
            CATEGORY_PREFERENCES,
            CATEGORY_PROJECTS
        )

        private val defaultJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        private val SECRET_PATTERNS = listOf(
            Regex("\\b(?:gh[pousr]_[A-Za-z0-9_]{16,}|github_pat_[A-Za-z0-9_]{16,})\\b"),
            Regex("\\bsk-(?:proj-|ant-|or-v1-)?[A-Za-z0-9_\\-]{16,}\\b"),
            Regex("\\bAIza[0-9A-Za-z_\\-]{24,}\\b"),
            Regex("\\bcvb1\\.[A-Za-z0-9_\\-.]{16,}\\b"),
            Regex("Bearer\\s+[A-Za-z0-9._\\-]{16,}", RegexOption.IGNORE_CASE),
            Regex("-----BEGIN\\s+(?:RSA|EC|OPENSSH|PRIVATE)\\s+KEY-----", RegexOption.IGNORE_CASE),
            Regex("\\b(?:api[_\\-\\s]?key|password|passwd|secret[_\\-\\s]?key|access[_\\-\\s]?token)\\s*[:=]\\s*\\S{8,}", RegexOption.IGNORE_CASE)
        )

        internal fun normalizeCategory(raw: String?): String {
            val cleaned = raw?.trim()?.lowercase(Locale.US)?.replace('-', '_')?.replace(' ', '_')
                ?: return CATEGORY_PREFERENCES
            return when (cleaned) {
                CATEGORY_IDENTITY, "name", "profile", "bio", "personal", "nickname" -> CATEGORY_IDENTITY
                CATEGORY_CODING_STYLE, "style", "code_style", "coding", "formatting", "conventions" -> CATEGORY_CODING_STYLE
                CATEGORY_PROJECTS, "project", "workflow", "stack", "tech_stack", "workspace" -> CATEGORY_PROJECTS
                CATEGORY_PREFERENCES, "preference", "prefs", "communication", "tone" -> CATEGORY_PREFERENCES
                else -> CATEGORY_PREFERENCES
            }
        }

        internal fun categoryDisplayLabel(category: String): String = when (normalizeCategory(category)) {
            CATEGORY_IDENTITY -> "Identity"
            CATEGORY_CODING_STYLE -> "Coding style"
            CATEGORY_PROJECTS -> "Projects"
            else -> "Preferences"
        }

        internal fun containsSensitiveSecret(text: String): Boolean =
            SECRET_PATTERNS.any { it.containsMatchIn(text) }

        internal fun sanitizeFact(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw
                .replace(Regex("[\\r\\n]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .removePrefix("- ")
                .removePrefix("* ")
                .removePrefix("• ")
                .trim()
                .take(MAX_FACT_CHARS)
                .trim()
            return cleaned.takeIf { it.isNotEmpty() }
        }

        internal fun sanitizeName(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw
                .replace(Regex("[\\r\\n]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(MAX_NAME_CHARS)
                .trim()
            return cleaned.takeIf { it.isNotEmpty() }
        }

        private fun sanitizeHandle(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            return raw.trim().removePrefix("@").take(MAX_NAME_CHARS).takeIf { it.isNotEmpty() }
        }

        private fun normalizeForCompare(text: String): String =
            text.lowercase(Locale.US)
                .replace(Regex("[^a-z0-9\\s]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()

        internal fun forTesting(
            initial: UserMemoryProfile = UserMemoryProfile(),
            clockMs: () -> Long = { System.currentTimeMillis() },
            idGenerator: () -> String = { UUID.randomUUID().toString().take(8) }
        ): UserMemoryStore = UserMemoryStore(
            backend = InMemoryUserMemoryBackend(initial),
            clockMs = clockMs,
            idGenerator = idGenerator
        )
    }
}
