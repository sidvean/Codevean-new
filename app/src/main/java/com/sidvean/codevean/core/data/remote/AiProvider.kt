package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.feature.core.CoreModelOption

/**
 * Supported BYOK AI providers in Codevean.
 * Each provider stores its own independently encrypted API key in [SecretVault]
 * so users can configure Gemini, OpenRouter, Anthropic Claude, OpenAI, and any
 * OpenAI-compatible endpoint (DeepSeek, Groq, Mistral, Together, Ollama, etc.)
 * and switch between them at any time.
 */
enum class AiProvider(
    val displayName: String,
    val shortLabel: String,
    val vaultKey: String,
    val defaultBaseUrl: String,
    val defaultModelId: String,
    val keyPlaceholder: String,
    val keyTitle: String,
    val customModelPlaceholder: String,
    val requiresCustomBaseUrl: Boolean = false
) {
    GEMINI(
        displayName = "Google Gemini",
        shortLabel = "Gemini",
        vaultKey = SecretVault.KEY_GEMINI_API_KEY,
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModelId = "gemini-2.5-flash",
        keyPlaceholder = "AIza…",
        keyTitle = "Gemini API key",
        customModelPlaceholder = "e.g. gemini-2.5-pro"
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        shortLabel = "OpenRouter",
        vaultKey = SecretVault.KEY_OPENROUTER_API_KEY,
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModelId = "anthropic/claude-sonnet-4",
        keyPlaceholder = "sk-or-v1-…",
        keyTitle = "OpenRouter API key",
        customModelPlaceholder = "e.g. anthropic/claude-sonnet-4"
    ),
    ANTHROPIC(
        displayName = "Anthropic Claude",
        shortLabel = "Claude",
        vaultKey = SecretVault.KEY_ANTHROPIC_API_KEY,
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultModelId = "claude-sonnet-4-20250514",
        keyPlaceholder = "sk-ant-…",
        keyTitle = "Anthropic API key",
        customModelPlaceholder = "e.g. claude-sonnet-4-20250514"
    ),
    OPENAI(
        displayName = "OpenAI",
        shortLabel = "OpenAI",
        vaultKey = SecretVault.KEY_OPENAI_API_KEY,
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModelId = "gpt-4.1",
        keyPlaceholder = "sk-…",
        keyTitle = "OpenAI API key",
        customModelPlaceholder = "e.g. gpt-4.1 or o4-mini"
    ),
    GITHUB_MODELS(
        displayName = "GitHub Models",
        shortLabel = "GitHub",
        vaultKey = SecretVault.KEY_GITHUB_MODELS_TOKEN,
        defaultBaseUrl = "https://models.github.ai/inference",
        defaultModelId = "openai/gpt-4.1-mini",
        keyPlaceholder = "github_pat_…",
        keyTitle = "GitHub Models PAT (optional if GitHub connected)",
        customModelPlaceholder = "e.g. openai/gpt-4.1, deepseek/deepseek-r1"
    ),
    CUSTOM_OPENAI(
        displayName = "Custom (OpenAI-compatible)",
        shortLabel = "Custom",
        vaultKey = SecretVault.KEY_CUSTOM_OPENAI_API_KEY,
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultModelId = "deepseek-chat",
        keyPlaceholder = "sk-…",
        keyTitle = "Custom endpoint API key",
        customModelPlaceholder = "e.g. deepseek-chat, llama-3.3-70b-versatile",
        requiresCustomBaseUrl = true
    );

    fun fallbackModels(): List<CoreModelOption> = when (this) {
        GEMINI -> CoreModelOption.FALLBACK_MODELS
        OPENROUTER -> listOf(
            CoreModelOption(
                id = "anthropic/claude-sonnet-4",
                displayName = "Claude Sonnet 4 (OpenRouter)",
                contextWindowTokens = 200_000,
                description = "Top coding & agentic tool calling via OpenRouter"
            ),
            CoreModelOption(
                id = "openai/gpt-4.1",
                displayName = "GPT-4.1 (OpenRouter)",
                contextWindowTokens = 1_047_576,
                description = "1M context code reasoning via OpenRouter"
            ),
            CoreModelOption(
                id = "google/gemini-2.5-pro",
                displayName = "Gemini 2.5 Pro (OpenRouter)",
                contextWindowTokens = 1_048_576,
                description = "Deep multi-file refactoring via OpenRouter"
            ),
            CoreModelOption(
                id = "deepseek/deepseek-chat-v3-0324",
                displayName = "DeepSeek V3 (OpenRouter)",
                contextWindowTokens = 128_000,
                description = "Fast, low-cost coding model via OpenRouter"
            ),
            CoreModelOption(
                id = "openai/o4-mini",
                displayName = "o4-mini (OpenRouter)",
                contextWindowTokens = 200_000,
                description = "Compact reasoning model via OpenRouter"
            )
        )
        ANTHROPIC -> listOf(
            CoreModelOption(
                id = "claude-sonnet-4-20250514",
                displayName = "Claude Sonnet 4",
                contextWindowTokens = 200_000,
                description = "Balanced intelligence and coding tool calling"
            ),
            CoreModelOption(
                id = "claude-opus-4-20250514",
                displayName = "Claude Opus 4",
                contextWindowTokens = 200_000,
                description = "Deepest reasoning for complex refactors"
            ),
            CoreModelOption(
                id = "claude-3-7-sonnet-20250219",
                displayName = "Claude 3.7 Sonnet",
                contextWindowTokens = 200_000,
                description = "Fast hybrid reasoning assistant"
            ),
            CoreModelOption(
                id = "claude-3-5-haiku-20241022",
                displayName = "Claude 3.5 Haiku",
                contextWindowTokens = 200_000,
                description = "Ultra-low-latency coding edits"
            )
        )
        OPENAI -> listOf(
            CoreModelOption(
                id = "gpt-4.1",
                displayName = "GPT-4.1",
                contextWindowTokens = 1_047_576,
                description = "Flagship OpenAI coding model with 1M context"
            ),
            CoreModelOption(
                id = "gpt-4.1-mini",
                displayName = "GPT-4.1 mini",
                contextWindowTokens = 1_047_576,
                description = "Fast, cost-efficient streaming & tool calling"
            ),
            CoreModelOption(
                id = "o4-mini",
                displayName = "o4-mini",
                contextWindowTokens = 200_000,
                description = "Fast reasoning model for debugging & architecture"
            ),
            CoreModelOption(
                id = "gpt-4o",
                displayName = "GPT-4o",
                contextWindowTokens = 128_000,
                description = "General-purpose multimodal assistant"
            )
        )
        GITHUB_MODELS -> listOf(
            CoreModelOption(
                id = "openai/gpt-4.1-mini",
                displayName = "GPT-4.1 mini (GitHub Models)",
                contextWindowTokens = 8_000,
                description = "Default free-tier coding model (~150 req/day)"
            ),
            CoreModelOption(
                id = "openai/gpt-4.1",
                displayName = "GPT-4.1 (GitHub Models)",
                contextWindowTokens = 8_000,
                description = "High-capability code reasoning via GitHub Models"
            ),
            CoreModelOption(
                id = "openai/gpt-4o",
                displayName = "GPT-4o (GitHub Models)",
                contextWindowTokens = 8_000,
                description = "Multimodal coding assistant via GitHub Models"
            ),
            CoreModelOption(
                id = "meta/meta-llama-3.3-70b-instruct",
                displayName = "Llama 3.3 70B (GitHub Models)",
                contextWindowTokens = 8_000,
                description = "Fast open-weights coding model via GitHub Models"
            ),
            CoreModelOption(
                id = "deepseek/deepseek-r1",
                displayName = "DeepSeek R1 (GitHub Models)",
                contextWindowTokens = 8_000,
                description = "Step-by-step reasoning model via GitHub Models"
            )
        )
        CUSTOM_OPENAI -> listOf(
            CoreModelOption(
                id = "deepseek-chat",
                displayName = "deepseek-chat",
                contextWindowTokens = 128_000,
                description = "DeepSeek V3 (or enter any custom model ID)"
            ),
            CoreModelOption(
                id = "deepseek-reasoner",
                displayName = "deepseek-reasoner",
                contextWindowTokens = 128_000,
                description = "DeepSeek R1 reasoning model"
            ),
            CoreModelOption(
                id = "llama-3.3-70b-versatile",
                displayName = "llama-3.3-70b-versatile",
                contextWindowTokens = 128_000,
                description = "Groq / Together OpenAI-compatible model"
            )
        )
    }

    fun maskedPrefixFor(rawKey: String): String = when {
        rawKey.startsWith("github_pat_") -> "github_pat_"
        rawKey.startsWith("ghp_") -> "ghp_"
        rawKey.startsWith("gho_") -> "gho_"
        rawKey.startsWith("sk-or-v1-") -> "sk-or-v1-"
        rawKey.startsWith("sk-or-") -> "sk-or-"
        rawKey.startsWith("sk-ant-") -> "sk-ant-"
        rawKey.startsWith("sk-proj-") -> "sk-proj-"
        rawKey.startsWith("sk-") -> "sk-"
        rawKey.startsWith("AIza") -> "AIza"
        rawKey.startsWith("gsk_") -> "gsk_"
        else -> "••••"
    }

    companion object {
        fun fromNameOrDefault(raw: String?): AiProvider {
            val cleaned = raw?.trim()
            return entries.firstOrNull { it.name.equals(cleaned, ignoreCase = true) } ?: GEMINI
        }
    }
}
