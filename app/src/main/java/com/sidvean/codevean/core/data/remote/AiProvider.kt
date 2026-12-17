package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.feature.core.CoreModelOption

/**
 * Universal reasoning / thinking effort level shared across all AI providers.
 */
enum class AiEffortLevel(
    val label: String,
    val compactLabel: String
) {
    STANDARD(label = "Standard", compactLabel = "Std"),
    HIGH(label = "High", compactLabel = "High"),
    MAX(label = "Max", compactLabel = "Max");

    companion object {
        fun fromNameOrDefault(raw: String?): AiEffortLevel {
            val cleaned = raw?.trim()
            return entries.firstOrNull { it.name.equals(cleaned, ignoreCase = true) } ?: STANDARD
        }
    }
}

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
    CODEVEAN_CLOUD(
        displayName = "Codevean Cloud (Beta)",
        shortLabel = "Codevean",
        vaultKey = SecretVault.KEY_GITHUB_OAUTH_TOKEN,
        defaultBaseUrl = "https://codevean-ai-proxy.siddhu19019.workers.dev/v1",
        defaultModelId = "auto",
        keyPlaceholder = "",
        keyTitle = "GitHub account",
        customModelPlaceholder = "auto, fast, or deep"
    ),
    GITHUB_COPILOT(
        displayName = "GitHub Copilot",
        shortLabel = "Copilot",
        vaultKey = SecretVault.KEY_COPILOT_BRIDGE_TOKEN,
        defaultBaseUrl = "${BuildConfig.DEFAULT_COPILOT_BRIDGE_URL.trimEnd('/')}/v1",
        defaultModelId = "auto",
        keyPlaceholder = "cvb1…",
        keyTitle = "GitHub Copilot session",
        customModelPlaceholder = "e.g. auto",
        requiresCustomBaseUrl = false
    ),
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
        CODEVEAN_CLOUD -> listOf(
            CoreModelOption(
                id = "auto",
                displayName = "Auto",
                contextWindowTokens = CODEVEAN_CLOUD_CONTEXT_WINDOW_TOKENS,
                description = "Smart routing across Gemini & OpenRouter with automatic failover"
            ),
            CoreModelOption(
                id = "fast",
                displayName = "Fast",
                contextWindowTokens = CODEVEAN_CLOUD_CONTEXT_WINDOW_TOKENS,
                description = "Low-latency Gemini Flash for quick edits & questions"
            ),
            CoreModelOption(
                id = "deep",
                displayName = "Deep",
                contextWindowTokens = CODEVEAN_CLOUD_CONTEXT_WINDOW_TOKENS,
                description = "Stronger coding & refactoring chain via OpenRouter + Gemini"
            )
        )
        GITHUB_COPILOT -> listOf(
            CoreModelOption(
                id = COPILOT_AUTO_MODEL_ID,
                displayName = "Auto",
                contextWindowTokens = 128_000,
                description = COPILOT_AUTO_MODEL_DESCRIPTION
            )
        )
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
        rawKey.startsWith("cvb1") -> "cvb1"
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
        const val CODEVEAN_CLOUD_CONTEXT_WINDOW_TOKENS: Int = 32_000
        val COPILOT_BRIDGE_AUTH_URL: String = "${BuildConfig.DEFAULT_COPILOT_BRIDGE_URL.trimEnd('/')}/auth/github"
        const val COPILOT_AUTO_MODEL_ID: String = "auto"
        const val COPILOT_AUTO_MODEL_DESCRIPTION: String = "Auto — Let Copilot choose the best available model"
        const val COPILOT_FUSION_MODEL_ID: String = "fusion"
        const val COPILOT_FUSION_DISPLAY_NAME: String = "Copilot Fusion"
        const val COPILOT_FUSION_DESCRIPTION: String = "Multi-model Copilot routing · scales with Effort"

        fun fromNameOrDefault(raw: String?): AiProvider {
            val cleaned = raw?.trim()
            return entries.firstOrNull { it.name.equals(cleaned, ignoreCase = true) } ?: GITHUB_COPILOT
        }

        fun isCopilotFusionModelId(modelId: String): Boolean {
            val normalized = modelId.trim().lowercase()
            return normalized == COPILOT_FUSION_MODEL_ID || normalized.startsWith("fusion:")
        }

        fun resolveCopilotFusionWireModel(modelId: String, effort: AiEffortLevel): String {
            return if (isCopilotFusionModelId(modelId)) {
                "fusion:${effort.name.lowercase()}"
            } else {
                modelId
            }
        }

        /**
         * Reconciles a persisted Copilot model ID against the live `/v1/models` list.
         * Normalizes any legacy `fusion:*` variant to `"fusion"` when collapsed, and falls back
         * to `"auto"` (or the first live model) if the saved model is `"gpt-4o"` or is no longer
         * present in the live bridge response.
         */
        fun resolveCopilotModelAfterLiveSync(
            savedModelId: String,
            liveModels: List<CoreModelOption>
        ): String {
            val fallback = liveModels.firstOrNull { it.id.equals(COPILOT_AUTO_MODEL_ID, ignoreCase = true) }?.id
                ?: liveModels.firstOrNull()?.id
                ?: COPILOT_AUTO_MODEL_ID
            val trimmed = savedModelId.trim()
            if (trimmed.isEmpty()) return fallback
            if (trimmed.equals("gpt-4o", ignoreCase = true)) return fallback
            if (isCopilotFusionModelId(trimmed) && liveModels.any { it.id == COPILOT_FUSION_MODEL_ID }) {
                return COPILOT_FUSION_MODEL_ID
            }
            return if (liveModels.any { it.id == trimmed }) trimmed else fallback
        }
    }
}
