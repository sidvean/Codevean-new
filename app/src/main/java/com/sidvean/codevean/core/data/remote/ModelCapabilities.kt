package com.sidvean.codevean.core.data.remote

/**
 * Centralized model capability, wire-policy, and locked timeout registry for all AI providers.
 *
 * Keeps reasoning-model detection, token-parameter naming (`max_completion_tokens` vs `max_tokens`),
 * temperature omission, and SSE/wall-clock timeout ceilings consistent across OpenAI, Copilot,
 * OpenRouter, Custom OpenAI-compatible, Anthropic, Gemini, and Codevean Cloud.
 */
object ModelCapabilities {

    // Locked per-round SSE idle timeouts
    const val SSE_IDLE_TIMEOUT_STANDARD_MS: Long = 45_000L
    const val SSE_IDLE_TIMEOUT_REASONING_MS: Long = 60_000L

    // Locked per-round SSE total timeouts
    const val SSE_TOTAL_TIMEOUT_STANDARD_MS: Long = 90_000L
    const val SSE_TOTAL_TIMEOUT_REASONING_MS: Long = 120_000L
    const val SSE_TOTAL_TIMEOUT_CLOUD_MS: Long = 60_000L

    // Locked outer runAgentTurn wall-clock timeouts & soft wrap-up thresholds
    const val OUTER_TURN_TIMEOUT_COPILOT_MS: Long = 240_000L
    const val OUTER_SOFT_WRAP_UP_COPILOT_MS: Long = 210_000L
    const val OUTER_TURN_TIMEOUT_BYOK_MS: Long = 360_000L
    const val OUTER_SOFT_WRAP_UP_BYOK_MS: Long = 330_000L
    const val OUTER_TURN_TIMEOUT_CLOUD_MS: Long = 90_000L
    const val OUTER_SOFT_WRAP_UP_CLOUD_MS: Long = 75_000L

    // Output token caps
    const val MAX_OUTPUT_TOKENS_STANDARD: Int = 8_192
    const val MAX_OUTPUT_TOKENS_REASONING: Int = 16_384

    // Conservative fallback context window for collapsed Copilot Fusion metadata
    const val COPILOT_FUSION_FALLBACK_CONTEXT_TOKENS: Int = 64_000

    private val OPENAI_REASONING_PREFIXES = listOf("o1", "o3", "o4", "gpt-5")
    private val MAX_COMPLETION_TOKEN_PREFIXES = listOf("o1", "o3", "o4", "gpt-5", "gpt-4.1")

    /**
     * Extracts the base model identifier stripped of provider prefixes such as `openai/`,
     * `deepseek/`, `qwen/`, `anthropic/`, `google/`, or `models/`.
     */
    internal fun baseModelName(modelId: String): String {
        val trimmed = modelId.trim().lowercase()
        val afterSlash = trimmed.substringAfterLast('/')
        return afterSlash.removePrefix("models/")
    }

    /**
     * Returns true for OpenAI o-series (`o1*`, `o3*`, `o4*`) and `gpt-5*` models
     * (including path-prefixed forms like `openai/o3` or `openai/gpt-5`).
     */
    fun isOpenAiReasoningModel(modelId: String): Boolean {
        val base = baseModelName(modelId)
        return OPENAI_REASONING_PREFIXES.any { prefix -> matchesFamilyPrefix(base, prefix) }
    }

    /**
     * Returns true for reasoning / thinking-capable models across ALL providers:
     * `o1*`, `o3*`, `o4*`, `gpt-5*`, `deepseek-r1*`, `deepseek-reasoner*`, `qwq*`,
     * `claude-3-7+` / `claude-4+` / `claude-(sonnet|opus|haiku)-4*`,
     * `gemini-2.5+` / `gemini-3*`, and explicit `*thinking*` variants.
     */
    fun isReasoningModel(modelId: String): Boolean {
        val base = baseModelName(modelId)
        if (base.isEmpty()) return false
        if (isOpenAiReasoningModel(base)) return true
        if (base.startsWith("deepseek-r1") || base.startsWith("deepseek-reasoner")) return true
        if (base.startsWith("qwq")) return true
        if (base.contains("thinking")) return true
        if (base.startsWith("claude-3-7") ||
            base.startsWith("claude-3.7") ||
            base.startsWith("claude-sonnet-4") ||
            base.startsWith("claude-opus-4") ||
            base.startsWith("claude-haiku-4") ||
            base.startsWith("claude-4")
        ) {
            return true
        }
        if (base.startsWith("gemini-2.5") || base.startsWith("gemini-3")) {
            return true
        }
        return false
    }

    /**
     * Provider-aware overload that also recognizes Codevean Cloud's `deep` routing alias.
     */
    fun isReasoningModel(provider: AiProvider, modelId: String): Boolean {
        if (provider == AiProvider.CODEVEAN_CLOUD && baseModelName(modelId) == "deep") {
            return true
        }
        return isReasoningModel(modelId)
    }

    /**
     * Returns true when OpenAI-compatible wire payloads must emit `max_completion_tokens`
     * instead of legacy `max_tokens` (`o1*`, `o3*`, `o4*`, `gpt-5*`, `gpt-4.1*` across all
     * OpenAI-compatible providers: OPENAI, GITHUB_COPILOT, OPENROUTER, CUSTOM_OPENAI).
     */
    fun usesMaxCompletionTokens(modelId: String): Boolean {
        val base = baseModelName(modelId)
        return MAX_COMPLETION_TOKEN_PREFIXES.any { prefix -> matchesFamilyPrefix(base, prefix) }
    }

    /**
     * Maximum output tokens cap for a model (`16_384` for reasoning, `8_192` for standard).
     */
    fun maxOutputTokensCap(provider: AiProvider, modelId: String): Int =
        if (isReasoningModel(provider, modelId)) MAX_OUTPUT_TOKENS_REASONING else MAX_OUTPUT_TOKENS_STANDARD

    /**
     * Returns true for providers where reasoning metadata (`reasoning_details` / `reasoning_content`)
     * should be preserved during an active multi-step tool-call loop.
     */
    fun requiresReasoningInActiveToolLoop(provider: AiProvider, modelId: String): Boolean {
        val base = baseModelName(modelId)
        return provider == AiProvider.ANTHROPIC ||
            provider == AiProvider.GEMINI ||
            base.startsWith("gemini") ||
            base.startsWith("claude") ||
            base.startsWith("deepseek") ||
            base.startsWith("qwq")
    }

    fun sseIdleTimeoutMs(provider: AiProvider, modelId: String): Long =
        if (isReasoningModel(provider, modelId)) SSE_IDLE_TIMEOUT_REASONING_MS else SSE_IDLE_TIMEOUT_STANDARD_MS

    fun sseTotalTimeoutMs(provider: AiProvider, modelId: String): Long = when {
        provider == AiProvider.CODEVEAN_CLOUD -> SSE_TOTAL_TIMEOUT_CLOUD_MS
        isReasoningModel(provider, modelId) -> SSE_TOTAL_TIMEOUT_REASONING_MS
        else -> SSE_TOTAL_TIMEOUT_STANDARD_MS
    }

    fun outerTurnTimeoutMs(provider: AiProvider): Long = when (provider) {
        AiProvider.GITHUB_COPILOT -> OUTER_TURN_TIMEOUT_COPILOT_MS
        AiProvider.CODEVEAN_CLOUD -> OUTER_TURN_TIMEOUT_CLOUD_MS
        else -> OUTER_TURN_TIMEOUT_BYOK_MS
    }

    fun outerSoftWrapUpMs(provider: AiProvider): Long = when (provider) {
        AiProvider.GITHUB_COPILOT -> OUTER_SOFT_WRAP_UP_COPILOT_MS
        AiProvider.CODEVEAN_CLOUD -> OUTER_SOFT_WRAP_UP_CLOUD_MS
        else -> OUTER_SOFT_WRAP_UP_BYOK_MS
    }

    private fun matchesFamilyPrefix(base: String, prefix: String): Boolean {
        if (!base.startsWith(prefix)) return false
        if (base.length == prefix.length) return true
        val next = base[prefix.length]
        return next == '-' || next == '.' || next == ':' || next == '_'
    }
}
