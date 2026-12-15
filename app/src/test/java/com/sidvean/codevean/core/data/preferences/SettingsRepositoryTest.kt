package com.sidvean.codevean.core.data.preferences

import com.sidvean.codevean.core.data.remote.AiProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRepositoryTest {

    @Test
    fun codeveanCloudAcceptsAutoFastAndDeepModes() {
        assertTrue(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "auto",
                provider = AiProvider.CODEVEAN_CLOUD
            )
        )
        assertTrue(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "fast",
                provider = AiProvider.CODEVEAN_CLOUD
            )
        )
        assertTrue(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "deep",
                provider = AiProvider.CODEVEAN_CLOUD
            )
        )
    }

    @Test
    fun codeveanCloudRejectsOtherModelIds() {
        assertFalse(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "gemini-2.5-flash",
                provider = AiProvider.CODEVEAN_CLOUD
            )
        )
        assertFalse(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "openai/gpt-4.1-mini",
                provider = AiProvider.CODEVEAN_CLOUD
            )
        )
        assertFalse(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "",
                provider = AiProvider.CODEVEAN_CLOUD
            )
        )
    }

    @Test
    fun codeveanCloudProviderResolvesByNameAndUnknownFallsBackToCopilot() {
        assertEquals(
            AiProvider.CODEVEAN_CLOUD,
            AiProvider.fromNameOrDefault("CODEVEAN_CLOUD")
        )
        assertEquals(
            AiProvider.GITHUB_COPILOT,
            AiProvider.fromNameOrDefault("UNKNOWN_PROVIDER")
        )
        assertEquals(
            AiProvider.GITHUB_COPILOT,
            AiProvider.fromNameOrDefault(null)
        )
    }

    @Test
    fun defaultSettingsStrictToGitHubCopilotWithNoExtraProvidersInCore() {
        val defaults = CodeveanSettings()
        assertEquals(AiProvider.GITHUB_COPILOT, defaults.selectedAiProvider)
        assertEquals(AiProvider.COPILOT_AUTO_MODEL_ID, defaults.selectedModelId)
        assertTrue(defaults.coreEnabledExtraProviders.isEmpty())
        assertFalse(defaults.developerModeEnabled)
    }

    @Test
    fun parseCoreEnabledExtraProvidersFiltersCopilotAndUnknownNames() {
        val parsed = SettingsRepository.parseCoreEnabledExtraProviders(
            setOf("GEMINI", "CODEVEAN_CLOUD", "GITHUB_COPILOT", "NOT_A_PROVIDER")
        )
        assertEquals(
            setOf(AiProvider.GEMINI, AiProvider.CODEVEAN_CLOUD),
            parsed
        )
        assertTrue(SettingsRepository.parseCoreEnabledExtraProviders(null).isEmpty())
    }

    @Test
    fun geminiProviderRemainsCompatibleWithGeminiModelsAndRejectsSlashIds() {
        assertTrue(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "gemini-2.5-flash",
                provider = AiProvider.GEMINI
            )
        )
        assertTrue(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "models/gemini-2.5-pro",
                provider = AiProvider.GEMINI
            )
        )
        assertFalse(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "openai/gpt-4.1-mini",
                provider = AiProvider.GEMINI
            )
        )
    }
}
