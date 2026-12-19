package com.sidvean.codevean.core.data.remote.providers

import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiClient
import com.sidvean.codevean.core.data.remote.GeminiGenerateRequest
import com.sidvean.codevean.core.data.remote.GeminiModelDescriptor
import com.sidvean.codevean.core.data.remote.GeminiStreamEvent
import kotlinx.coroutines.flow.Flow

internal class GeminiProviderAdapter(
    private val geminiApiClient: GeminiApiClient?
) {
    fun streamGenerateContent(
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        enableThinking: Boolean,
        effortLevel: AiEffortLevel
    ): Flow<GeminiStreamEvent> = requireNotNull(geminiApiClient) {
        "GeminiApiClient is required for AiProvider.GEMINI"
    }.streamGenerateContent(
        modelId = modelId,
        requestPayload = requestPayload,
        enableThinking = enableThinking,
        effortLevel = effortLevel
    )

    suspend fun fetchAvailableModels(): Result<List<GeminiModelDescriptor>> =
        requireNotNull(geminiApiClient) {
            "GeminiApiClient is required for AiProvider.GEMINI"
        }.fetchAvailableModels()

    fun codeveanCloudFallbackModels(): Result<List<GeminiModelDescriptor>> = Result.success(
        AiProvider.CODEVEAN_CLOUD.fallbackModels().map { model ->
            GeminiModelDescriptor(
                id = model.id,
                displayName = model.displayName,
                contextWindowTokens = model.contextWindowTokens,
                description = model.description
            )
        }
    )
}
