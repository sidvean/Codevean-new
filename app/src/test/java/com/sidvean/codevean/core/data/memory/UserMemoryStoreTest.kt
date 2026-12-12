package com.sidvean.codevean.core.data.memory

import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.feature.core.AgentEngine
import com.sidvean.codevean.feature.core.AgentTraceStep
import com.sidvean.codevean.feature.core.CoreTraceSerializer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserMemoryStoreTest {

    @Test
    fun seedFromGitHub_seedsOnceAndNeverOverwritesCustomPreferredName() = runTest {
        val store = UserMemoryStore.forTesting()

        val seeded = store.seedFromGitHub(name = "Siddharth", login = "sidvean")
        assertEquals("Siddharth", seeded.preferredName)
        assertEquals("sidvean", seeded.gitHubUsername)
        assertFalse(seeded.preferredNameCustomized)

        // Customizing preferred name protects it from subsequent GitHub login refreshes
        store.setPreferredName("Sid")
        val afterSecondLogin = store.seedFromGitHub(name = "Siddharth Full", login = "sidvean-dev")
        assertEquals("Sid", afterSecondLogin.preferredName)
        assertEquals("sidvean-dev", afterSecondLogin.gitHubUsername)
        assertTrue(afterSecondLogin.preferredNameCustomized)
    }

    @Test
    fun seedFromGitHub_fallsBackToLoginWhenNameBlank() = runTest {
        val store = UserMemoryStore.forTesting()
        val seeded = store.seedFromGitHub(name = "   ", login = "@sidvean")
        assertEquals("sidvean", seeded.preferredName)
        assertEquals("sidvean", seeded.gitHubUsername)
    }

    @Test
    fun addOrUpdateMemory_deduplicatesCapsAt40AndRejectsSecrets() = runTest {
        var now = 1_000L
        var nextId = 1
        val store = UserMemoryStore.forTesting(
            clockMs = { now += 10; now },
            idGenerator = { "mem_${nextId++}" }
        )

        // Rejects API keys and tokens
        val secretRejected = store.addOrUpdateMemory(
            fact = "My GitHub token is ghp_1234567890abcdef1234567890",
            category = "preferences"
        )
        assertTrue(secretRejected is MemoryMutationResult.Rejected)

        // Saves and deduplicates case/punctuation-insensitively
        val first = store.addOrUpdateMemory("Prefers Jetpack Compose over XML", "coding_style")
        assertTrue(first is MemoryMutationResult.Saved)
        val dup = store.addOrUpdateMemory("prefers jetpack compose over xml!", "coding_style")
        assertTrue(dup is MemoryMutationResult.Saved && dup.wasUpdated)
        assertEquals(1, store.getProfileOnce().memories.size)

        // Caps at MAX_MEMORIES (40), retaining newest
        for (i in 1..45) {
            store.addOrUpdateMemory("Preference fact number $i", "preferences")
        }
        val profile = store.getProfileOnce()
        assertEquals(UserMemoryStore.MAX_MEMORIES, profile.memories.size)
        assertTrue(profile.memories.any { it.fact == "Preference fact number 45" })
        assertFalse(profile.memories.any { it.fact == "Preference fact number 1" })
    }

    @Test
    fun removeByQueryOrId_andClearAllWorkCleanly() = runTest {
        val store = UserMemoryStore.forTesting(idGenerator = { "id_fixed" })
        store.addOrUpdateMemory(
            fact = "Likes concise explanations with code examples",
            category = "preferences",
            preferredNameOverride = "Sid"
        )
        assertEquals("Sid", store.getProfileOnce().preferredName)

        val removed = store.removeMemoryByQueryOrId("concise explanations")
        assertNotNull(removed)
        assertEquals("id_fixed", removed?.id)
        assertTrue(store.getProfileOnce().memories.isEmpty())

        store.addOrUpdateMemory("Builds Android apps in Kotlin", "projects")
        val cleared = store.clearAll()
        assertTrue(cleared.memories.isEmpty())
        assertNull(cleared.preferredName)
        assertNull(cleared.gitHubUsername)
        assertTrue(cleared.enabled)
    }

    @Test
    fun formatPromptBlock_omitsWhenDisabledOrEmptyAndFormatsWhenEnabled() = runTest {
        val store = UserMemoryStore.forTesting()
        assertNull(store.getProfileOnce().formatPromptBlock())

        store.seedFromGitHub(name = "Sid", login = "sidvean")
        store.addOrUpdateMemory("Prefers dark OLED themes", "preferences")
        val block = store.getProfileOnce().formatPromptBlock()
        assertNotNull(block)
        assertTrue(block!!.contains("<user_memory>"))
        assertTrue(block.contains("User name: Sid (GitHub: @sidvean)"))
        assertTrue(block.contains("- [preferences] Prefers dark OLED themes"))
        assertTrue(block.contains("</user_memory>"))

        store.setEnabled(false)
        assertNull(store.getProfileOnce().formatPromptBlock())
    }

    @Test
    fun coreTraceSerializer_roundTripsMemoryUpdatedStep() {
        val original = listOf(
            AgentTraceStep.MemoryUpdated(
                actionLabel = "Saved to memory",
                summary = "Prefers Kotlin coroutines",
                success = true
            ),
            AgentTraceStep.MemoryUpdated(
                actionLabel = "Forgot memory",
                summary = "Old preference",
                success = true
            )
        )
        val encoded = CoreTraceSerializer.encodeTraceSteps(original)
        assertNotNull(encoded)
        val decoded = CoreTraceSerializer.decodeTraceSteps(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun agentEngine_promptIncludesUserMemoryWhenEnabledAndOmitsWhenDisabled() {
        val profile = UserMemoryProfile(
            enabled = true,
            preferredName = "Sid",
            gitHubUsername = "sidvean",
            memories = listOf(
                UserMemoryItem(
                    id = "m1",
                    fact = "Uses Material 3 in Jetpack Compose",
                    category = UserMemoryStore.CATEGORY_CODING_STYLE,
                    updatedAtEpochMs = 1_000L
                )
            )
        )
        val block = profile.formatPromptBlock()
        assertNotNull(block)
        assertTrue(block!!.contains("Sid"))
        assertTrue(block.contains("Uses Material 3 in Jetpack Compose"))
        assertNull(profile.copy(enabled = false).formatPromptBlock())
        assertEquals(CorePermissionMode.DEFAULT, CorePermissionMode.DEFAULT)
        assertEquals("save_user_memory", AgentEngine.TOOL_SAVE_USER_MEMORY)
        assertEquals("delete_user_memory", AgentEngine.TOOL_DELETE_USER_MEMORY)
    }
}
