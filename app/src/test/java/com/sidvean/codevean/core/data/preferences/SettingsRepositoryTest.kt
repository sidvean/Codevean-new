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
    fun codeveanCloudProviderResolvesByNameAndUnknownFallsBackToGemini() {
        assertEquals(
            AiProvider.CODEVEAN_CLOUD,
            AiProvider.fromNameOrDefault("CODEVEAN_CLOUD")
        )
        assertEquals(
            AiProvider.GEMINI,
            AiProvider.fromNameOrDefault("UNKNOWN_PROVIDER")
        )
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
