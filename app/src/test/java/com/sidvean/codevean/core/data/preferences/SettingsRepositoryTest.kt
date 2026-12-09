package com.sidvean.codevean.core.data.preferences

import com.sidvean.codevean.core.data.remote.AiProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRepositoryTest {

    @Test
    fun githubModelsAcceptsPublisherSlashModelIds() {
        assertTrue(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "openai/gpt-4.1-mini",
                provider = AiProvider.GITHUB_MODELS
            )
        )
        assertTrue(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "openai/gpt-4.1",
                provider = AiProvider.GITHUB_MODELS
            )
        )
        assertTrue(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "deepseek/deepseek-r1",
                provider = AiProvider.GITHUB_MODELS
            )
        )
        assertTrue(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "meta/meta-llama-3.3-70b-instruct",
                provider = AiProvider.GITHUB_MODELS
            )
        )
    }

    @Test
    fun githubModelsRejectsGeminiAndMalformedModelIds() {
        assertFalse(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "gemini-2.5-flash",
                provider = AiProvider.GITHUB_MODELS
            )
        )
        assertFalse(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "gpt-4.1-mini",
                provider = AiProvider.GITHUB_MODELS
            )
        )
        assertFalse(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "",
                provider = AiProvider.GITHUB_MODELS
            )
        )
        assertFalse(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "openai/",
                provider = AiProvider.GITHUB_MODELS
            )
        )
        assertFalse(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "/gpt-4.1-mini",
                provider = AiProvider.GITHUB_MODELS
            )
        )
        assertFalse(
            SettingsRepository.isModelCompatibleWithProvider(
                modelId = "a/b/c",
                provider = AiProvider.GITHUB_MODELS
            )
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
