package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.core.data.preferences.CloudQuotaServerSnapshot
import com.sidvean.codevean.core.data.security.SecretVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
data class GeminiGenerateRequest(
    @SerialName("system_instruction")
    val systemInstruction: GeminiContent? = null,
    val contents: List<GeminiContent>,
    val tools: List<GeminiTool>? = null,
    val generationConfig: GeminiGenerationConfig? = null
)

@Serializable
data class GeminiThinkingConfig(
    val includeThoughts: Boolean = true,
    val thinkingBudget: Int? = null
)

@Serializable
data class GeminiGenerationConfig(
    val temperature: Double? = 0.25,
    val maxOutputTokens: Int = 8192,
    val thinkingConfig: GeminiThinkingConfig? = null
)

@Serializable
data class GeminiContent(
    val role: String? = null,
    val parts: List<GeminiPart>,
    @Transient
    val reasoningDetails: List<JsonElement> = emptyList()
)

@Serializable
data class GeminiInlineData(
    @SerialName("mime_type")
    val mimeType: String,
    val data: String
)

@Serializable
data class GeminiPart(
    val text: String? = null,
    val thought: Boolean? = null,
    val thoughtSignature: String? = null,
    @SerialName("inline_data")
    val inlineData: GeminiInlineData? = null,
    val functionCall: GeminiFunctionCall? = null,
    val functionResponse: GeminiFunctionResponse? = null
)

@Serializable
data class GeminiFunctionCall(
    val name: String,
    val args: JsonObject = JsonObject(emptyMap()),
    @Transient
    val callId: String? = null,
    @Transient
    val thoughtSignature: String? = null,
    @Transient
    val extraContent: JsonObject? = null
)

@Serializable
data class GeminiFunctionResponse(
    val name: String,
    val response: JsonObject,
    @Transient
    val callId: String? = null
)

@Serializable
data class GeminiTool(
    val functionDeclarations: List<GeminiFunctionDeclaration>
)

@Serializable
data class GeminiFunctionDeclaration(
    val name: String,
    val description: String,
    val parameters: JsonObject
)

@Serializable
data class GeminiStreamChunk(
    val candidates: List<GeminiCandidate> = emptyList(),
    val usageMetadata: GeminiUsageMetadata? = null
)

@Serializable
data class GeminiCandidate(
    val content: GeminiContent? = null,
    val finishReason: String? = null
)

@Serializable
data class GeminiUsageMetadata(
    val promptTokenCount: Int = 0,
    val candidatesTokenCount: Int = 0,
    val totalTokenCount: Int = 0
)

@Serializable
private data class GeminiModelsResponse(
    val models: List<GeminiRemoteModelDto> = emptyList(),
    val nextPageToken: String? = null
)

@Serializable
private data class GeminiRemoteModelDto(
    val name: String = "",
    val displayName: String = "",
    val description: String = "",
    val inputTokenLimit: Int = 128_000,
    val supportedGenerationMethods: List<String> = emptyList()
)

@Serializable
private data class GeminiErrorEnvelope(
    val error: GeminiErrorDetail? = null
)

@Serializable
private data class GeminiErrorDetail(
    val code: Int? = null,
    val message: String? = null,
    val status: String? = null
)

data class GeminiModelDescriptor(
    val id: String,
    val displayName: String,
    val contextWindowTokens: Int,
    val description: String
)

sealed interface GeminiStreamEvent {
    data class ThoughtChunk(val text: String) : GeminiStreamEvent
    data class TextChunk(val text: String) : GeminiStreamEvent
    data class FunctionCallReceived(val call: GeminiFunctionCall) : GeminiStreamEvent
    data class ReasoningDetailsReceived(val details: List<JsonElement>) : GeminiStreamEvent
    data class UsageUpdated(
        val promptTokens: Int,
        val candidatesTokens: Int,
        val totalTokens: Int
    ) : GeminiStreamEvent
    data class CloudQuotaSynced(
        val snapshot: CloudQuotaServerSnapshot
    ) : GeminiStreamEvent
    data object KeepAlive : GeminiStreamEvent
    data class Completed(val finishReason: String?) : GeminiStreamEvent
}

/**
 * Clean typed error hierarchy for Gemini REST & SSE requests.
 * Never embeds or exposes the user's BYOK API key.
 */
sealed class GeminiApiException(
    val userTitle: String,
    val userMessage: String,
    val isKeyIssue: Boolean = false
) : Exception(userMessage) {

    data object MissingApiKey : GeminiApiException(
        userTitle = "Gemini API key required",
        userMessage = "Add your local Gemini API key in Model & permissions to stream live responses.",
        isKeyIssue = true
    )

    data class MissingProviderApiKey(val providerName: String) : GeminiApiException(
        userTitle = "$providerName API key required",
        userMessage = "Add your local $providerName API key in Model & permissions or Tools -> AI Brain & API keys.",
        isKeyIssue = true
    )

    data class InvalidApiKey(
        val httpCode: Int,
        val providerName: String = "Gemini",
        val customMessage: String? = null
    ) : GeminiApiException(
        userTitle = "$providerName API key rejected (HTTP $httpCode)",
        userMessage = customMessage
            ?: "Your local $providerName API key was rejected or lacks permission. Check your key in Model & permissions.",
        isKeyIssue = true
    )

    data class RateLimited(
        val retryHint: String?,
        val cloudQuotaSnapshot: CloudQuotaServerSnapshot? = null,
        val retryAfterMs: Long? = null
    ) : GeminiApiException(
        userTitle = "Quota or rate limit reached (HTTP 429)",
        userMessage = retryHint ?: "Provider rate limit or quota exceeded. Wait a moment and tap Retry, or switch models.",
        isKeyIssue = false
    )

    data class NetworkUnavailable(val reason: String) : GeminiApiException(
        userTitle = "Network unavailable",
        userMessage = "Could not reach AI provider ($reason). Check your connection and tap Retry.",
        isKeyIssue = false
    )

    data class ServerError(
        val httpCode: Int,
        val detail: String,
        val isBridgeCapacity: Boolean = false
    ) : GeminiApiException(
        userTitle = if (httpCode > 0) "AI request failed (HTTP $httpCode)" else "AI request failed",
        userMessage = detail,
        isKeyIssue = false
    )
}

/**
 * Direct OkHttp + SSE client for Google's Generative Language API v1beta.
 * Reads the BYOK Gemini API key strictly at request time from [SecretVault] and never logs it.
 */
class GeminiApiClient(
    private val secretVault: SecretVault,
    private val okHttpClient: OkHttpClient = defaultOkHttpClient()
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val restHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Streams content, real reasoning thoughts, and tool calls from:
     * `POST https://generativelanguage.googleapis.com/v1beta/models/{modelId}:streamGenerateContent?alt=sse`
     *
     * When [enableThinking] is true, attaches `thinkingConfig: { includeThoughts: true }` inside
     * `generationConfig`. If the selected model rejects `thinkingConfig` with HTTP 400 before
     * streaming begins, retries once transparently with `thinkingConfig` omitted.
     * Cancelling the returned Flow cancels the active OkHttp EventSource immediately.
     */
    fun streamGenerateContent(
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        enableThinking: Boolean = true,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
    ): Flow<GeminiStreamEvent> = callbackFlow {
        val apiKey = secretVault.getSecret(SecretVault.KEY_GEMINI_API_KEY)?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            close(GeminiApiException.MissingApiKey)
            return@callbackFlow
        }

        val normalizedModel = normalizeModelId(modelId)
        val encodedModelSegment = java.net.URLEncoder.encode(normalizedModel, "UTF-8").replace("+", "%20")
        val url = "$BASE_URL/models/$encodedModelSegment:streamGenerateContent?alt=sse"
        val factory = EventSources.createFactory(okHttpClient)

        val lock = Any()
        var currentEventSource: EventSource? = null
        var isClosedByDownstream = false

        fun launchAttempt(includeThinkingConfig: Boolean) {
            val effectivePayload = buildEffectiveRequest(
                requestPayload = requestPayload,
                enableThinking = includeThinkingConfig,
                modelId = normalizedModel,
                effortLevel = effortLevel
            )
            val bodyString = json.encodeToString(effectivePayload)
            val request = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .post(bodyString.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            var lastFinishReason: String? = null
            var receivedAnyEvent = false
            var completedSent = false

            fun emitCompletedOnce() {
                if (!completedSent) {
                    completedSent = true
                    trySend(GeminiStreamEvent.Completed(lastFinishReason))
                }
            }

            val listener = object : EventSourceListener() {
                override fun onEvent(
                    eventSource: EventSource,
                    id: String?,
                    type: String?,
                    data: String
                ) {
                    val events = parseSsePayload(data)
                    if (events.isEmpty()) return
                    receivedAnyEvent = true
                    events.forEach { event ->
                        if (event is GeminiStreamEvent.Completed) {
                            if (!event.finishReason.isNullOrBlank()) {
                                lastFinishReason = event.finishReason
                            }
                        } else {
                            trySend(event)
                        }
                    }
                }

                override fun onClosed(eventSource: EventSource) {
                    emitCompletedOnce()
                    close()
                }

                override fun onFailure(
                    eventSource: EventSource,
                    t: Throwable?,
                    response: Response?
                ) {
                    if (response != null) {
                        val code = response.code
                        val rawError = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                        val retryAfterMs = StreamRetryPolicy.parseRetryAfterHeaderMs(response.header("Retry-After"))
                        response.close()

                        // Graceful fallback: if model rejects thinkingConfig with HTTP 400 before
                        // emitting content, retry once without thinkingConfig rather than failing.
                        if (code == 400 && includeThinkingConfig && !receivedAnyEvent) {
                            eventSource.cancel()
                            val shouldRetry = synchronized(lock) { !isClosedByDownstream }
                            if (shouldRetry) {
                                logNonFatalWarning(
                                    "Model $normalizedModel rejected thinkingConfig (HTTP 400); retrying without thinkingConfig."
                                )
                                launchAttempt(includeThinkingConfig = false)
                                return
                            }
                        }
                        close(mapHttpError(code, rawError, retryAfterMs))
                    } else if (t is IOException) {
                        close(
                            GeminiApiException.NetworkUnavailable(
                                sanitizeErrorReason(t.message ?: "connection interrupted")
                            )
                        )
                    } else if (t != null) {
                        close(
                            GeminiApiException.NetworkUnavailable(
                                sanitizeErrorReason(t.message ?: "request cancelled")
                            )
                        )
                    } else if (receivedAnyEvent) {
                        emitCompletedOnce()
                        close()
                    } else {
                        close(
                            GeminiApiException.NetworkUnavailable(
                                "Stream terminated without response."
                            )
                        )
                    }
                }
            }

            val nextSource = factory.newEventSource(request, listener)
            val cancelledDuringLaunch = synchronized(lock) {
                if (isClosedByDownstream) {
                    true
                } else {
                    currentEventSource = nextSource
                    false
                }
            }
            if (cancelledDuringLaunch) {
                nextSource.cancel()
            }
        }

        launchAttempt(includeThinkingConfig = enableThinking)

        awaitClose {
            val toCancel = synchronized(lock) {
                isClosedByDownstream = true
                currentEventSource.also { currentEventSource = null }
            }
            toCancel?.cancel()
        }
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    internal fun buildEffectiveRequest(
        requestPayload: GeminiGenerateRequest,
        enableThinking: Boolean,
        modelId: String = "",
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
    ): GeminiGenerateRequest = Companion.buildEffectiveRequest(
        requestPayload = requestPayload,
        enableThinking = enableThinking,
        modelId = modelId,
        effortLevel = effortLevel
    )

    internal fun parseSsePayload(data: String): List<GeminiStreamEvent> =
        Companion.parseSsePayload(data)

    private fun logNonFatalWarning(message: String) {
        runCatching { android.util.Log.w(TAG, message) }
    }

    /**
     * Fetches available Gemini models supporting `generateContent` via `GET /v1beta/models`.
     */
    suspend fun fetchAvailableModels(): Result<List<GeminiModelDescriptor>> =
        withContext(Dispatchers.IO) {
            val apiKey = secretVault.getSecret(SecretVault.KEY_GEMINI_API_KEY)?.trim().orEmpty()
            if (apiKey.isEmpty()) {
                return@withContext Result.failure(GeminiApiException.MissingApiKey)
            }

            try {
                val collectedModels = mutableListOf<GeminiRemoteModelDto>()
                var pageToken: String? = null
                var pageCount = 0

                while (pageCount < 5) {
                    pageCount++
                    val encodedToken = pageToken?.let {
                        "&pageToken=" + java.net.URLEncoder.encode(it, "UTF-8")
                    }.orEmpty()
                    val request = Request.Builder()
                        .url("$BASE_URL/models?pageSize=100$encodedToken")
                        .header("x-goog-api-key", apiKey)
                        .header("Accept", "application/json")
                        .get()
                        .build()

                    val parsedPage = restHttpClient.newCall(request).execute().use { response ->
                        val rawBody = response.body?.string().orEmpty()
                        if (!response.isSuccessful) {
                            return@withContext Result.failure(mapHttpError(response.code, rawBody))
                        }
                        json.decodeFromString<GeminiModelsResponse>(rawBody)
                    }
                    collectedModels += parsedPage.models
                    val next = parsedPage.nextPageToken?.trim()?.takeIf { it.isNotEmpty() }
                    if (next == null || next == pageToken) break
                    pageToken = next
                }

                val filtered = collectedModels
                    .filter { dto ->
                        "generateContent" in dto.supportedGenerationMethods &&
                            dto.name.contains("gemini", ignoreCase = true)
                    }
                    .map { dto ->
                        val cleanId = dto.name.removePrefix("models/")
                        GeminiModelDescriptor(
                            id = cleanId,
                            displayName = dto.displayName.ifBlank { cleanId },
                            contextWindowTokens = dto.inputTokenLimit.coerceAtLeast(32_000),
                            description = dto.description.trim()
                        )
                    }
                    .sortedWith(
                        compareByDescending<GeminiModelDescriptor> { modelPriority(it.id) }
                            .thenBy { it.displayName.lowercase() }
                    )
                    .distinctBy { it.id }

                Result.success(filtered)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (ioe: IOException) {
                Result.failure(
                    GeminiApiException.NetworkUnavailable(
                        sanitizeErrorReason(ioe.message ?: "offline or timed out")
                    )
                )
            } catch (e: Exception) {
                Result.failure(
                    GeminiApiException.ServerError(
                        httpCode = 0,
                        detail = sanitizeErrorReason(e.message ?: "Failed to parse models response")
                    )
                )
            }
        }

    private fun mapHttpError(code: Int, rawBody: String, retryAfterMs: Long? = null): GeminiApiException {
        val parsedMessage = runCatching {
            json.decodeFromString<GeminiErrorEnvelope>(rawBody).error?.message
        }.getOrNull()?.let(::sanitizeErrorReason)

        return when (code) {
            401 -> GeminiApiException.InvalidApiKey(code)
            403 -> {
                val lower = parsedMessage?.lowercase().orEmpty()
                if (lower.contains("api key") || lower.contains("api_key") || lower.contains("unauthenticated") || lower.contains("credential") || lower.isEmpty()) {
                    GeminiApiException.InvalidApiKey(code)
                } else if (lower.contains("quota") || lower.contains("rate limit") || lower.contains("resource_exhausted")) {
                    GeminiApiException.RateLimited(parsedMessage, retryAfterMs = retryAfterMs)
                } else {
                    GeminiApiException.ServerError(
                        httpCode = code,
                        detail = parsedMessage ?: "Access denied by Gemini API (HTTP 403)."
                    )
                }
            }
            429 -> GeminiApiException.RateLimited(parsedMessage, retryAfterMs = retryAfterMs)
            else -> GeminiApiException.ServerError(
                httpCode = code,
                detail = parsedMessage ?: "Unexpected response from Gemini API (HTTP $code).",
                isBridgeCapacity = code == 503 && StreamRetryPolicy.isBridgeCapacityError(rawBody)
            )
        }
    }

    private fun sanitizeErrorReason(raw: String): String {
        // Strip any accidental key-like query parameter or token patterns
        return raw
            .replace(GEMINI_KEY_REDACTION_REGEX, "[REDACTED]")
            .replace(KEY_QUERY_PARAM_REDACTION_REGEX, "key=[REDACTED]")
            .take(220)
            .ifBlank { "Request error" }
    }

    private fun normalizeModelId(rawId: String): String {
        val candidate = rawId.trim().removePrefix("models/")
            .replace(MODEL_ID_SANITIZE_REGEX, "")
        return candidate.ifEmpty { DEFAULT_MODEL_ID }
    }

    private fun modelPriority(modelId: String): Int {
        val lower = modelId.lowercase()
        return when {
            lower == "gemini-2.5-pro" -> 100
            lower == "gemini-2.5-flash" -> 95
            lower.startsWith("gemini-2.5-pro") -> 90
            lower.startsWith("gemini-2.5-flash") -> 85
            lower.startsWith("gemini-2.0-flash") -> 75
            lower.contains("pro") -> 60
            lower.contains("flash") -> 55
            else -> 20
        }
    }

    companion object {
        private const val TAG = "GeminiApiClient"
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private const val DEFAULT_MODEL_ID = "gemini-2.5-flash"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val GEMINI_KEY_REDACTION_REGEX = Regex("AIza[0-9A-Za-z_-]{10,}")
        private val KEY_QUERY_PARAM_REDACTION_REGEX = Regex("key=[^&\\s]+")
        private val MODEL_ID_SANITIZE_REGEX = Regex("[^A-Za-z0-9._-]")

        private val sharedJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

        internal fun isGeminiThinkingModel(modelId: String): Boolean {
            val lower = modelId.trim().removePrefix("models/").lowercase()
            return lower.startsWith("gemini-2.5") ||
                lower.startsWith("gemini-3") ||
                lower.contains("thinking")
        }

        internal fun thinkingBudgetForEffort(effortLevel: AiEffortLevel): Int = when (effortLevel) {
            AiEffortLevel.STANDARD -> 1_024
            AiEffortLevel.HIGH -> 8_192
            AiEffortLevel.MAX -> 24_576
        }

        internal fun buildEffectiveRequest(
            requestPayload: GeminiGenerateRequest,
            enableThinking: Boolean,
            modelId: String = "",
            effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
        ): GeminiGenerateRequest {
            val baseConfig = requestPayload.generationConfig ?: GeminiGenerationConfig()
            val isReasoning = modelId.isNotBlank() && ModelCapabilities.isReasoningModel(modelId)
            val resolvedTemperature = if (isReasoning) null else baseConfig.temperature
            val cappedMaxTokens = baseConfig.maxOutputTokens.coerceAtMost(
                if (modelId.isNotBlank()) {
                    ModelCapabilities.maxOutputTokensCap(AiProvider.GEMINI, modelId)
                } else {
                    ModelCapabilities.MAX_OUTPUT_TOKENS_REASONING
                }
            )
            val updatedConfig = if (enableThinking) {
                val budget = if (modelId.isNotBlank() && isGeminiThinkingModel(modelId)) {
                    thinkingBudgetForEffort(effortLevel)
                } else if (modelId.isBlank() && effortLevel != AiEffortLevel.STANDARD) {
                    thinkingBudgetForEffort(effortLevel)
                } else {
                    null
                }
                baseConfig.copy(
                    temperature = resolvedTemperature,
                    maxOutputTokens = cappedMaxTokens,
                    thinkingConfig = GeminiThinkingConfig(
                        includeThoughts = true,
                        thinkingBudget = budget
                    )
                )
            } else {
                baseConfig.copy(
                    temperature = resolvedTemperature,
                    maxOutputTokens = cappedMaxTokens,
                    thinkingConfig = null
                )
            }
            return requestPayload.copy(generationConfig = updatedConfig)
        }

        internal fun encodeEffectiveRequestJson(
            requestPayload: GeminiGenerateRequest,
            enableThinking: Boolean,
            modelId: String = "",
            effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
        ): String = sharedJson.encodeToString(
            buildEffectiveRequest(
                requestPayload = requestPayload,
                enableThinking = enableThinking,
                modelId = modelId,
                effortLevel = effortLevel
            )
        )

        internal fun parseSsePayload(data: String): List<GeminiStreamEvent> {
            val payload = data.trim()
            if (payload.isEmpty() || payload == "[DONE]") return emptyList()

            val chunk = runCatching {
                sharedJson.decodeFromString<GeminiStreamChunk>(payload)
            }.getOrNull() ?: return emptyList()

            val events = mutableListOf<GeminiStreamEvent>()

            chunk.usageMetadata?.let { usage ->
                val total = if (usage.totalTokenCount > 0) {
                    usage.totalTokenCount
                } else {
                    usage.promptTokenCount + usage.candidatesTokenCount
                }
                events += GeminiStreamEvent.UsageUpdated(
                    promptTokens = usage.promptTokenCount,
                    candidatesTokens = usage.candidatesTokenCount,
                    totalTokens = total
                )
            }

            chunk.candidates.forEach { candidate ->
                candidate.content?.parts?.forEach { part ->
                    val text = part.text
                    if (!text.isNullOrEmpty()) {
                        if (part.thought == true) {
                            events += GeminiStreamEvent.ThoughtChunk(text)
                        } else {
                            events += GeminiStreamEvent.TextChunk(text)
                        }
                    }
                    val call = part.functionCall
                    if (call != null) {
                        val enrichedCall = if (!part.thoughtSignature.isNullOrBlank()) {
                            call.copy(thoughtSignature = part.thoughtSignature)
                        } else {
                            call
                        }
                        events += GeminiStreamEvent.FunctionCallReceived(enrichedCall)
                    }
                }
                if (!candidate.finishReason.isNullOrBlank()) {
                    events += GeminiStreamEvent.Completed(candidate.finishReason)
                }
            }

            return events
        }

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(160, TimeUnit.SECONDS) // Per-chunk SSE idle safety ceiling (>= 160s)
            .writeTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
