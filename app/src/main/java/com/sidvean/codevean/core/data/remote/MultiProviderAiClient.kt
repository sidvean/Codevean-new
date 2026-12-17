package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.preferences.CloudQuotaServerSnapshot
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime

/**
 * Multi-provider BYOK streaming & model discovery client supporting:
 * - Google Gemini (delegates directly to [GeminiApiClient])
 * - OpenRouter (`https://openrouter.ai/api/v1`)
 * - Anthropic Claude (`https://api.anthropic.com/v1/messages` native SSE + tool_use)
 * - OpenAI (`https://api.openai.com/v1/chat/completions` SSE + tool_calls)
 * - Custom OpenAI-compatible endpoints (DeepSeek, Groq, Mistral, Together, Ollama, etc.)
 *
 * Reads API keys strictly at request time from [SecretVault] and never logs credentials.
 */
class MultiProviderAiClient private constructor(
    private val secretLookup: suspend (String) -> String?,
    private val geminiApiClient: GeminiApiClient?,
    private val okHttpClient: OkHttpClient,
    private val codeveanCloudBaseUrlOverride: String? = null,
    private val copilotBridgeBaseUrlOverride: String? = null,
    private val onUnauthorizedSilentRefresh: (suspend (AiProvider) -> Boolean)? = null,
    private val chunkIdleTimeoutMs: Long = DEFAULT_CHUNK_IDLE_TIMEOUT_MS,
    private val turnTotalTimeoutMs: Long = DEFAULT_TURN_TOTAL_TIMEOUT_MS
) {

    constructor(
        secretVault: SecretVault,
        geminiApiClient: GeminiApiClient,
        okHttpClient: OkHttpClient = GeminiApiClient.defaultOkHttpClient(),
        onUnauthorizedSilentRefresh: (suspend (AiProvider) -> Boolean)? = null
    ) : this(
        secretLookup = secretVault::getSecret,
        geminiApiClient = geminiApiClient,
        okHttpClient = okHttpClient,
        codeveanCloudBaseUrlOverride = null,
        copilotBridgeBaseUrlOverride = null,
        onUnauthorizedSilentRefresh = onUnauthorizedSilentRefresh
    )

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

    internal val streamingHttpClient: OkHttpClient by lazy {
        val currentReadMs = okHttpClient.readTimeoutMillis.toLong()
        val targetReadMs = maxOf(
            chunkIdleTimeoutMs.coerceAtLeast(1L) + 10_000L,
            MIN_STREAM_SOCKET_READ_TIMEOUT_MS
        )
        if (currentReadMs == 0L || currentReadMs < targetReadMs) {
            okHttpClient.newBuilder()
                .readTimeout(targetReadMs, TimeUnit.MILLISECONDS)
                .build()
        } else {
            okHttpClient
        }
    }

    fun streamGenerateContent(
        provider: AiProvider,
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        customBaseUrl: String? = null,
        enableThinking: Boolean = true,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
    ): Flow<GeminiStreamEvent> {
        val rawFlow = when (provider) {
            AiProvider.GEMINI -> requireNotNull(geminiApiClient) {
                "GeminiApiClient is required for AiProvider.GEMINI"
            }.streamGenerateContent(
                modelId = modelId,
                requestPayload = requestPayload,
                enableThinking = enableThinking,
                effortLevel = effortLevel
            )
            AiProvider.ANTHROPIC -> streamAnthropicMessages(
                modelId = modelId,
                requestPayload = requestPayload,
                enableThinking = enableThinking,
                effortLevel = effortLevel
            )
            AiProvider.CODEVEAN_CLOUD,
            AiProvider.GITHUB_COPILOT,
            AiProvider.OPENROUTER,
            AiProvider.OPENAI,
            AiProvider.CUSTOM_OPENAI -> streamOpenAiCompatible(
                provider = provider,
                modelId = modelId,
                requestPayload = requestPayload,
                customBaseUrl = customBaseUrl,
                enableThinking = enableThinking,
                effortLevel = effortLevel
            )
        }
        return rawFlow
            .enforceStreamTimeouts(
                chunkIdleTimeoutMs = chunkIdleTimeoutMs,
                turnTotalTimeoutMs = turnTotalTimeoutMs
            )
            .sanitizeStreamOutput(provider = provider)
    }

    suspend fun fetchAvailableModels(
        provider: AiProvider,
        customBaseUrl: String? = null
    ): Result<List<GeminiModelDescriptor>> = when (provider) {
        AiProvider.CODEVEAN_CLOUD -> Result.success(
            AiProvider.CODEVEAN_CLOUD.fallbackModels().map { model ->
                GeminiModelDescriptor(
                    id = model.id,
                    displayName = model.displayName,
                    contextWindowTokens = model.contextWindowTokens,
                    description = model.description
                )
            }
        )
        AiProvider.GEMINI -> requireNotNull(geminiApiClient) {
            "GeminiApiClient is required for AiProvider.GEMINI"
        }.fetchAvailableModels()
        AiProvider.ANTHROPIC -> fetchAnthropicModels()
        AiProvider.GITHUB_COPILOT,
        AiProvider.OPENROUTER,
        AiProvider.OPENAI,
        AiProvider.CUSTOM_OPENAI -> fetchOpenAiCompatibleModels(provider, customBaseUrl)
    }

    internal suspend fun resolveBearerToken(provider: AiProvider): String = when (provider) {
        AiProvider.GITHUB_COPILOT ->
            secretLookup(SecretVault.KEY_COPILOT_BRIDGE_TOKEN)?.trim()?.takeIf { it.isNotEmpty() }
                ?: secretLookup(SecretVault.KEY_GITHUB_OAUTH_TOKEN)?.trim().orEmpty()
        else -> secretLookup(provider.vaultKey)?.trim().orEmpty()
    }

    private fun supportsSilent401Refresh(provider: AiProvider): Boolean =
        provider == AiProvider.CODEVEAN_CLOUD || provider == AiProvider.GITHUB_COPILOT

    private suspend fun attemptSilentRefreshFor401(provider: AiProvider): String? {
        if (!supportsSilent401Refresh(provider)) return null
        val refreshFn = onUnauthorizedSilentRefresh ?: return null
        val refreshed = suspendRunCatching { refreshFn(provider) }.getOrDefault(false)
        if (!refreshed) return null
        return resolveBearerToken(provider).takeIf { it.isNotEmpty() }
    }

    // -------------------------------------------------------------------------
    // Codevean Cloud / OpenRouter / OpenAI / Custom OpenAI-compatible SSE Streaming
    // -------------------------------------------------------------------------

    private fun streamOpenAiCompatible(
        provider: AiProvider,
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        customBaseUrl: String?,
        enableThinking: Boolean,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
    ): Flow<GeminiStreamEvent> = flow {
        val apiKey = resolveBearerToken(provider)
        if (apiKey.isEmpty()) {
            when (provider) {
                AiProvider.CODEVEAN_CLOUD -> throw GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = CODEVEAN_CLOUD_401_MESSAGE
                )
                AiProvider.GITHUB_COPILOT -> throw GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = GITHUB_COPILOT_401_MESSAGE
                )
                AiProvider.CUSTOM_OPENAI -> Unit
                else -> throw GeminiApiException.MissingProviderApiKey(provider.displayName)
            }
        }

        val baseUrl = resolveBaseUrl(provider, customBaseUrl)
            ?: throw GeminiApiException.ServerError(
                httpCode = 0,
                detail = localHttpErrorDetail()
            )

        val normalizedModel = modelId.trim().ifEmpty { provider.defaultModelId }
        val payloadJson = buildOpenAiChatPayload(
            provider = provider,
            modelId = normalizedModel,
            requestPayload = requestPayload,
            enableThinking = enableThinking,
            effortLevel = effortLevel
        )

        fun buildStreamRequest(bearerToken: String): Request {
            val builder = Request.Builder()
                .url("$baseUrl/chat/completions")
                .header("Accept", "text/event-stream, application/json")
                .header("Content-Type", "application/json")
                .post(payloadJson.toString().toRequestBody(JSON_MEDIA_TYPE))

            if (bearerToken.isNotEmpty()) {
                builder.header("Authorization", "Bearer $bearerToken")
            }

            if (provider == AiProvider.OPENROUTER) {
                builder
                    .header("HTTP-Referer", OPENROUTER_REFERER)
                    .header("X-Title", OPENROUTER_TITLE)
            }
            return builder.build()
        }

        val pendingToolCalls = linkedMapOf<Int, MutableOpenAiToolCall>()
        val reasoningDetailsAccumulator = mutableListOf<JsonElement>()
        var lastToolCallIndex = 0
        var emittedToolCalls = false
        var emittedReasoningDetails = false
        var completedSent = false
        var receivedAnyEvent = false
        var sawDone = false
        var lastFinishReason: String? = null

        suspend fun flushReasoningDetailsOnce() {
            if (emittedReasoningDetails || reasoningDetailsAccumulator.isEmpty()) return
            emittedReasoningDetails = true
            emit(
                GeminiStreamEvent.ReasoningDetailsReceived(
                    reasoningDetailsAccumulator.toList()
                )
            )
        }

        suspend fun flushToolCallsOnce() {
            if (emittedToolCalls || pendingToolCalls.isEmpty()) return
            emittedToolCalls = true
            pendingToolCalls.entries.sortedBy { it.key }.forEach { (idx, acc) ->
                val fnName = acc.name.trim()
                if (fnName.isNotEmpty()) {
                    val parsedArgs = parseToolArgsJsonObject(
                        raw = acc.argumentsBuffer.toString(),
                        toolName = fnName
                    )
                    emit(
                        GeminiStreamEvent.FunctionCallReceived(
                            GeminiFunctionCall(
                                name = fnName,
                                args = parsedArgs,
                                callId = acc.id.ifBlank { "call_$idx" },
                                thoughtSignature = acc.thoughtSignature,
                                extraContent = acc.extraContent
                            )
                        )
                    )
                }
            }
        }

        suspend fun emitCompletedOnce() {
            if (!completedSent) {
                completedSent = true
                emit(GeminiStreamEvent.Completed(lastFinishReason))
            }
        }

        suspend fun processOpenAiJsonObject(root: JsonObject) {
            // Parse embedded SSE/JSON error payloads (top-level error or choices[0].error)
            parseEmbeddedSseError(provider, root)?.let { embeddedError ->
                throw embeddedError
            }

            // Extract usage if present
            root["usage"]?.let { usageElem ->
                suspendRunCatching { usageElem.jsonObject }.getOrNull()?.let { u ->
                    val prompt = (u["prompt_tokens"] as? JsonPrimitive)?.intOrNull ?: 0
                    val completion = (u["completion_tokens"] as? JsonPrimitive)?.intOrNull ?: 0
                    val rawTotal = (u["total_tokens"] as? JsonPrimitive)?.intOrNull
                    val total = rawTotal?.takeIf { it > 0 } ?: (prompt + completion)
                    if (total > 0 || prompt > 0 || completion > 0) {
                        receivedAnyEvent = true
                        emit(
                            GeminiStreamEvent.UsageUpdated(
                                promptTokens = prompt,
                                candidatesTokens = completion,
                                totalTokens = total
                            )
                        )
                    }
                }
            }

            val choices = root["choices"]?.let { suspendRunCatching { it.jsonArray }.getOrNull() }
                ?: return
            receivedAnyEvent = true
            for (choiceElem in choices) {
                val choice = suspendRunCatching { choiceElem.jsonObject }.getOrNull() ?: continue
                val finish = (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull
                if (!finish.isNullOrBlank()) {
                    lastFinishReason = finish
                }

                val delta = choice["delta"]?.let { suspendRunCatching { it.jsonObject }.getOrNull() }
                    ?: choice["message"]?.let { suspendRunCatching { it.jsonObject }.getOrNull() }
                    ?: continue

                // Capture provider-specific reasoning_details (OpenRouter Gemini/Claude/o-series)
                delta["reasoning_details"]
                    ?.let { suspendRunCatching { it.jsonArray }.getOrNull() }
                    ?.let { rdArray ->
                        appendReasoningDetails(reasoningDetailsAccumulator, rdArray)
                    }

                if (enableThinking) {
                    val reasoningDelta = (delta["reasoning_content"] as? JsonPrimitive)?.contentOrNull
                        ?: (delta["reasoning"] as? JsonPrimitive)?.contentOrNull
                    if (!reasoningDelta.isNullOrEmpty()) {
                        emit(GeminiStreamEvent.ThoughtChunk(reasoningDelta))
                    }
                }

                when (val contentElem = delta["content"]) {
                    is JsonPrimitive -> {
                        val textDelta = contentElem.contentOrNull
                        if (!textDelta.isNullOrEmpty()) {
                            emit(GeminiStreamEvent.TextChunk(textDelta))
                        }
                    }
                    is JsonArray -> {
                        val combined = contentElem.mapNotNull { partElem ->
                            val partObj = suspendRunCatching { partElem.jsonObject }.getOrNull()
                            (partObj?.get("text") as? JsonPrimitive)?.contentOrNull
                        }.joinToString("")
                        if (combined.isNotEmpty()) {
                            emit(GeminiStreamEvent.TextChunk(combined))
                        }
                    }
                    else -> Unit
                }

                val toolCalls = delta["tool_calls"]
                    ?.let { suspendRunCatching { it.jsonArray }.getOrNull() }
                if (toolCalls != null) {
                    for (tcElem in toolCalls) {
                        val tc = suspendRunCatching { tcElem.jsonObject }.getOrNull() ?: continue
                        val explicitIndex = (tc["index"] as? JsonPrimitive)?.intOrNull
                        val incomingId = (tc["id"] as? JsonPrimitive)?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                        val index = when {
                            explicitIndex != null -> explicitIndex
                            incomingId != null -> {
                                pendingToolCalls.entries.firstOrNull { it.value.id == incomingId }?.key
                                    ?: ((pendingToolCalls.keys.maxOrNull() ?: -1) + 1)
                            }
                            pendingToolCalls.isNotEmpty() -> lastToolCallIndex
                            else -> 0
                        }
                        lastToolCallIndex = index
                        val acc = pendingToolCalls.getOrPut(index) { MutableOpenAiToolCall() }
                        if (incomingId != null) {
                            acc.id = incomingId
                        }
                        val fn = tc["function"]?.let { suspendRunCatching { it.jsonObject }.getOrNull() }
                        (fn?.get("name") as? JsonPrimitive)?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                            ?.let { acc.name += it }
                        when (val argsElem = fn?.get("arguments")) {
                            is JsonPrimitive -> argsElem.contentOrNull?.let { acc.argumentsBuffer.append(it) }
                            is JsonObject -> acc.argumentsBuffer.append(argsElem.toString())
                            else -> Unit
                        }
                        val incomingSig = (tc["thought_signature"] as? JsonPrimitive)?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                            ?: (fn?.get("thought_signature") as? JsonPrimitive)?.contentOrNull
                                ?.takeIf { it.isNotBlank() }
                        if (incomingSig != null) {
                            acc.thoughtSignature = incomingSig
                        }
                        tc["extra_content"]
                            ?.let { suspendRunCatching { it.jsonObject }.getOrNull() }
                            ?.let { acc.extraContent = it }
                    }
                }
            }
        }

        suspend fun dispatchSseData(rawPayload: String): Boolean {
            val payload = rawPayload.trim()
            if (payload.isEmpty()) return false
            if (payload == "[DONE]") {
                sawDone = true
                receivedAnyEvent = true
                flushReasoningDetailsOnce()
                flushToolCallsOnce()
                return true
            }
            val root = suspendRunCatching { json.parseToJsonElement(payload).jsonObject }
                .getOrNull() ?: return false
            processOpenAiJsonObject(root)
            return false
        }

        suspend fun parseBufferedSseText(rawText: String) {
            val dataBuffer = StringBuilder()
            for (rawLine in rawText.lineSequence()) {
                val line = rawLine.trimEnd('\r')
                when {
                    line.isEmpty() -> {
                        if (dataBuffer.isNotEmpty()) {
                            val done = dispatchSseData(dataBuffer.toString())
                            dataBuffer.setLength(0)
                            if (done) return
                        }
                    }
                    line.startsWith(":") -> {
                        emit(GeminiStreamEvent.KeepAlive)
                    }
                    line.startsWith("data:") -> {
                        val value = line.substring(5).removePrefix(" ")
                        if (dataBuffer.isNotEmpty()) {
                            val existing = dataBuffer.toString().trim()
                            if (existing == "[DONE]" || (existing.startsWith("{") && existing.endsWith("}"))) {
                                val done = dispatchSseData(existing)
                                dataBuffer.setLength(0)
                                if (done) return
                            } else {
                                dataBuffer.append('\n')
                            }
                        }
                        dataBuffer.append(value)
                    }
                }
            }
            if (dataBuffer.isNotEmpty()) {
                dispatchSseData(dataBuffer.toString())
            }
        }

        var currentApiKey = apiKey
        var attempt = 0
        while (true) {
            val call = streamingHttpClient.newCall(buildStreamRequest(currentApiKey))
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                call.cancel()
            }
            var shouldRetryAfter401Refresh = false
            var deferred401Error: GeminiApiException? = null

            try {
                call.execute().use { response ->
                    val cloudQuotaSnapshot = if (provider == AiProvider.CODEVEAN_CLOUD) {
                        parseCloudQuotaHeaders(response.headers)
                    } else {
                        null
                    }
                    val body = response.body
                    if (!response.isSuccessful) {
                        val code = response.code
                        val rawError = suspendRunCatching { body?.string().orEmpty() }.getOrDefault("")
                        val mappedErr = if (code == 401 || code == 403 || code == 429) {
                            mapProviderHttpError(provider, code, rawError, cloudQuotaSnapshot)
                        } else {
                            val embedded = suspendRunCatching {
                                json.parseToJsonElement(rawError).jsonObject
                            }.getOrNull()?.let { parsedRoot ->
                                parseEmbeddedSseError(provider, parsedRoot, cloudQuotaSnapshot)
                            }
                            embedded ?: mapProviderHttpError(provider, code, rawError, cloudQuotaSnapshot)
                        }
                        if (code == 401 && attempt == 0 && supportsSilent401Refresh(provider)) {
                            shouldRetryAfter401Refresh = true
                            deferred401Error = mappedErr
                            return@use
                        }
                        throw mappedErr
                    }

                    if (cloudQuotaSnapshot != null) {
                        emit(GeminiStreamEvent.CloudQuotaSynced(cloudQuotaSnapshot))
                    }

                if (body == null) {
                    throw GeminiApiException.ServerError(
                        httpCode = 0,
                        detail = "${provider.displayName} returned an empty response body."
                    )
                }

                val contentType = body.contentType()
                val isExplicitJson = contentType?.subtype?.contains("json", ignoreCase = true) == true

                if (isExplicitJson) {
                    val rawBody = body.string().trimStart('\uFEFF').trim()
                    if (rawBody.isEmpty()) {
                        throw GeminiApiException.ServerError(
                            httpCode = 0,
                            detail = "${provider.displayName} returned an empty JSON response."
                        )
                    }
                    if (rawBody.startsWith("data:") || rawBody.startsWith("event:") || rawBody.startsWith(":")) {
                        parseBufferedSseText(rawBody)
                    } else {
                        val root = suspendRunCatching { json.parseToJsonElement(rawBody).jsonObject }
                            .getOrNull()
                            ?: run {
                                detectUpstreamErrorPayload(rawBody, provider, streamFinished = true)?.let { throw it }
                                throw GeminiApiException.ServerError(
                                    httpCode = 0,
                                    detail = "${provider.displayName} returned an invalid JSON payload: ${sanitizeErrorReason(rawBody)}"
                                )
                            }
                        processOpenAiJsonObject(root)
                    }
                    flushReasoningDetailsOnce()
                    flushToolCallsOnce()
                    emitCompletedOnce()
                } else {
                    val source = body.source()
                    val dataBuffer = StringBuilder()
                    val fallbackBodyBuffer = StringBuilder()
                    var isFirstLine = true
                    var sawSseFrame = false
                    var bufferingFallbackJson = false

                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val rawLine = source.readUtf8Line() ?: break
                        val line = if (isFirstLine) {
                            isFirstLine = false
                            rawLine.removePrefix("\uFEFF")
                        } else {
                            rawLine
                        }

                        if (bufferingFallbackJson) {
                            if (fallbackBodyBuffer.length < 512_000) {
                                fallbackBodyBuffer.append(line).append('\n')
                            }
                            continue
                        }

                        when {
                            line.isEmpty() -> {
                                if (dataBuffer.isNotEmpty()) {
                                    val done = dispatchSseData(dataBuffer.toString())
                                    dataBuffer.setLength(0)
                                    if (done) break
                                }
                            }
                            line.startsWith(":") -> {
                                sawSseFrame = true
                                emit(GeminiStreamEvent.KeepAlive)
                            }
                            line.startsWith("data:") -> {
                                sawSseFrame = true
                                val value = line.substring(5).removePrefix(" ")
                                if (dataBuffer.isNotEmpty()) {
                                    val existing = dataBuffer.toString().trim()
                                    if (existing == "[DONE]" || (existing.startsWith("{") && existing.endsWith("}"))) {
                                        val done = dispatchSseData(existing)
                                        dataBuffer.setLength(0)
                                        if (done) break
                                    } else {
                                        dataBuffer.append('\n')
                                    }
                                }
                                dataBuffer.append(value)
                            }
                            line.startsWith("event:") || line.startsWith("id:") || line.startsWith("retry:") -> {
                                sawSseFrame = true
                            }
                            !sawSseFrame && line.trimStart().startsWith("{") -> {
                                // Some OpenAI-compatible gateways return raw JSON without application/json Content-Type
                                bufferingFallbackJson = true
                                fallbackBodyBuffer.append(line).append('\n')
                            }
                            !sawSseFrame && fallbackBodyBuffer.length < 4_096 -> {
                                fallbackBodyBuffer.append(line).append('\n')
                            }
                        }
                    }

                    if (!sawDone && dataBuffer.isNotEmpty()) {
                        dispatchSseData(dataBuffer.toString())
                    }

                    if (!receivedAnyEvent && fallbackBodyBuffer.isNotEmpty()) {
                        val fallbackText = fallbackBodyBuffer.toString().trim()
                        val parsedFallback = suspendRunCatching {
                            json.parseToJsonElement(fallbackText).jsonObject
                        }.getOrNull()
                        if (parsedFallback != null) {
                            processOpenAiJsonObject(parsedFallback)
                        } else {
                            detectUpstreamErrorPayload(fallbackText, provider, streamFinished = true)?.let { throw it }
                            val ctLabel = contentType?.toString() ?: "unknown content-type"
                            throw GeminiApiException.ServerError(
                                httpCode = 0,
                                detail = "${provider.displayName} returned a non-stream response ($ctLabel): ${sanitizeErrorReason(fallbackText)}"
                            )
                        }
                    }

                    if (!receivedAnyEvent && !sawDone) {
                        throw GeminiApiException.NetworkUnavailable(
                            "Stream terminated without response."
                        )
                    }

                    flushReasoningDetailsOnce()
                    flushToolCallsOnce()
                    emitCompletedOnce()
                }
            }
            } catch (ce: CancellationException) {
                throw ce
            } catch (apiErr: GeminiApiException) {
                throw apiErr
            } catch (ioe: IOException) {
                currentCoroutineContext().ensureActive()
                if (sawDone || lastFinishReason != null) {
                    flushReasoningDetailsOnce()
                    flushToolCallsOnce()
                    emitCompletedOnce()
                } else {
                    throw GeminiApiException.NetworkUnavailable(
                        sanitizeErrorReason(ioe.message ?: "connection interrupted")
                    )
                }
            } finally {
                cancelHandle?.dispose()
                call.cancel()
            }

            if (shouldRetryAfter401Refresh) {
                val refreshedKey = attemptSilentRefreshFor401(provider)
                if (!refreshedKey.isNullOrEmpty()) {
                    currentApiKey = refreshedKey
                    attempt += 1
                    continue
                }
                throw deferred401Error ?: mapProviderHttpError(provider, 401, "")
            }
            break
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun fetchOpenAiCompatibleModels(
        provider: AiProvider,
        customBaseUrl: String?
    ): Result<List<GeminiModelDescriptor>> = withContext(Dispatchers.IO) {
        val apiKey = resolveBearerToken(provider)
        if (apiKey.isEmpty() && provider != AiProvider.CUSTOM_OPENAI) {
            val missingErr = if (provider == AiProvider.GITHUB_COPILOT) {
                GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = GITHUB_COPILOT_401_MESSAGE
                )
            } else {
                GeminiApiException.MissingProviderApiKey(provider.displayName)
            }
            return@withContext Result.failure(missingErr)
        }
        val baseUrl = resolveBaseUrl(provider, customBaseUrl)
            ?: return@withContext Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = localHttpErrorDetail()
                )
            )

        fun buildModelsRequest(bearerToken: String): Request {
            val requestBuilder = Request.Builder()
                .url("$baseUrl/models")
                .header("Accept", "application/json")
                .get()

            if (bearerToken.isNotEmpty()) {
                requestBuilder.header("Authorization", "Bearer $bearerToken")
            }

            if (provider == AiProvider.OPENROUTER) {
                requestBuilder
                    .header("HTTP-Referer", OPENROUTER_REFERER)
                    .header("X-Title", OPENROUTER_TITLE)
            }
            return requestBuilder.build()
        }

        try {
            var currentKey = apiKey
            var attempt = 0
            while (true) {
                var retryAfter401 = false
                var deferred401: GeminiApiException? = null
                var modelsResult: Result<List<GeminiModelDescriptor>>? = null

                restHttpClient.newCall(buildModelsRequest(currentKey)).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val mappedErr = mapProviderHttpError(provider, response.code, rawBody)
                        if (response.code == 401 && attempt == 0 && supportsSilent401Refresh(provider)) {
                            retryAfter401 = true
                            deferred401 = mappedErr
                            return@use
                        }
                        modelsResult = Result.failure(mappedErr)
                        return@use
                    }

                    val parsedRoot = json.parseToJsonElement(rawBody)
                val dataArray = when (parsedRoot) {
                    is JsonArray -> parsedRoot
                    is JsonObject -> parsedRoot["data"]?.let { suspendRunCatching { it.jsonArray }.getOrNull() }
                        ?: JsonArray(emptyList())
                    else -> JsonArray(emptyList())
                }

                val rawModels = dataArray.mapNotNull { elem ->
                    val obj = suspendRunCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
                    val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (id.isEmpty()) return@mapNotNull null
                    if (provider == AiProvider.OPENAI && !isChatCapableOpenAiModel(id)) {
                        return@mapNotNull null
                    }
                    val displayName = (obj["name"] as? JsonPrimitive)?.contentOrNull
                        ?.trim()
                        ?.ifEmpty { id }
                        ?: id
                    val ctx = (obj["context_length"] as? JsonPrimitive)?.intOrNull
                        ?: obj["limits"]?.let {
                            suspendRunCatching {
                                (it.jsonObject["max_input_tokens"] as? JsonPrimitive)?.intOrNull
                            }.getOrNull()
                        }
                        ?: obj["top_provider"]?.let {
                            suspendRunCatching {
                                (it.jsonObject["context_length"] as? JsonPrimitive)?.intOrNull
                            }.getOrNull()
                        }
                        ?: defaultContextForModel(id)
                    val description = (
                        (obj["description"] as? JsonPrimitive)?.contentOrNull
                            ?: (obj["summary"] as? JsonPrimitive)?.contentOrNull
                        )
                        ?.trim()
                        ?.replace("\n", " ")
                        ?.take(120)
                        .orEmpty()

                    val boundedContext = if (provider == AiProvider.CODEVEAN_CLOUD) {
                        ctx.coerceIn(8_000, AiProvider.CODEVEAN_CLOUD_CONTEXT_WINDOW_TOKENS)
                    } else {
                        ctx.coerceAtLeast(16_000)
                    }
                    GeminiModelDescriptor(
                        id = id,
                        displayName = displayName,
                        contextWindowTokens = boundedContext,
                        description = description.ifEmpty { id }
                    )
                }

                val models = if (provider == AiProvider.GITHUB_COPILOT) {
                    val distinctLive = rawModels.distinctBy { it.id }
                    val existingAuto = distinctLive.firstOrNull {
                        it.id.equals(AiProvider.COPILOT_AUTO_MODEL_ID, ignoreCase = true)
                    }
                    val autoEntry = existingAuto ?: GeminiModelDescriptor(
                        id = AiProvider.COPILOT_AUTO_MODEL_ID,
                        displayName = "Auto",
                        contextWindowTokens = 128_000,
                        description = AiProvider.COPILOT_AUTO_MODEL_DESCRIPTION
                    )
                    val fusionVariants = distinctLive.filter { AiProvider.isCopilotFusionModelId(it.id) }
                    val collapsedFusion = if (fusionVariants.isNotEmpty()) {
                        GeminiModelDescriptor(
                            id = AiProvider.COPILOT_FUSION_MODEL_ID,
                            displayName = AiProvider.COPILOT_FUSION_DISPLAY_NAME,
                            contextWindowTokens = fusionVariants
                                .maxOfOrNull { it.contextWindowTokens }
                                ?.coerceAtLeast(128_000)
                                ?: 200_000,
                            description = AiProvider.COPILOT_FUSION_DESCRIPTION
                        )
                    } else {
                        null
                    }
                    buildList {
                        add(autoEntry)
                        if (collapsedFusion != null) {
                            add(collapsedFusion)
                        }
                        distinctLive.forEach { descriptor ->
                            if (!descriptor.id.equals(AiProvider.COPILOT_AUTO_MODEL_ID, ignoreCase = true) &&
                                !AiProvider.isCopilotFusionModelId(descriptor.id)
                            ) {
                                add(descriptor)
                            }
                        }
                    }
                } else {
                    rawModels
                        .sortedWith(
                            compareByDescending<GeminiModelDescriptor> { modelPriority(provider, it.id) }
                                .thenBy { it.displayName.lowercase() }
                        )
                        .distinctBy { it.id }
                }

                    modelsResult = Result.success(models)
                }

                if (retryAfter401) {
                    val refreshedKey = attemptSilentRefreshFor401(provider)
                    if (!refreshedKey.isNullOrEmpty()) {
                        currentKey = refreshedKey
                        attempt += 1
                        continue
                    }
                    modelsResult = Result.failure(deferred401 ?: mapProviderHttpError(provider, 401, ""))
                }
                return@withContext modelsResult
                    ?: Result.failure(mapProviderHttpError(provider, 500, "Empty models response"))
            }
            Result.failure(mapProviderHttpError(provider, 500, "Empty models response"))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            Result.failure(
                GeminiApiException.NetworkUnavailable(
                    sanitizeErrorReason(ioe.message ?: "offline or timed out")
                )
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = sanitizeErrorReason(e.message ?: "Failed to parse models response")
                )
            )
        }
    }

    /**
     * Fetches live GitHub Copilot plan & quota snapshots from `GET /v1/copilot/usage`.
     */
    suspend fun fetchCopilotUsage(): Result<CopilotUsageReport> = withContext(Dispatchers.IO) {
        val provider = AiProvider.GITHUB_COPILOT
        val token = resolveBearerToken(provider)
        if (token.isEmpty()) {
            return@withContext Result.failure(
                GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = GITHUB_COPILOT_401_MESSAGE
                )
            )
        }
        val baseUrl = resolveBaseUrl(provider, null)
            ?: return@withContext Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = "Invalid GitHub Copilot bridge base URL."
                )
            )

        fun buildUsageRequest(bearerToken: String): Request =
            Request.Builder()
                .url("$baseUrl/copilot/usage")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer $bearerToken")
                .get()
                .build()

        try {
            var currentToken = token
            var attempt = 0
            while (true) {
                var retryAfter401 = false
                var deferred401: GeminiApiException? = null
                var usageResult: Result<CopilotUsageReport>? = null

                restHttpClient.newCall(buildUsageRequest(currentToken)).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val mappedErr = mapProviderHttpError(provider, response.code, rawBody)
                        if (response.code == 401 && attempt == 0) {
                            retryAfter401 = true
                            deferred401 = mappedErr
                            return@use
                        }
                        usageResult = Result.failure(mappedErr)
                        return@use
                    }
                    val root = json.parseToJsonElement(rawBody).jsonObject
                    usageResult = Result.success(parseCopilotUsageJson(root))
                }

                if (retryAfter401) {
                    val refreshedToken = attemptSilentRefreshFor401(provider)
                    if (!refreshedToken.isNullOrEmpty()) {
                        currentToken = refreshedToken
                        attempt += 1
                        continue
                    }
                    usageResult = Result.failure(deferred401 ?: mapProviderHttpError(provider, 401, ""))
                }
                return@withContext usageResult
                    ?: Result.failure(mapProviderHttpError(provider, 500, "Empty usage response"))
            }
            Result.failure(mapProviderHttpError(provider, 500, "Empty usage response"))
        } catch (ce: CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            Result.failure(
                GeminiApiException.NetworkUnavailable(
                    sanitizeErrorReason(ioe.message ?: "offline or timed out")
                )
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = sanitizeErrorReason(e.message ?: "Failed to parse Copilot usage response")
                )
            )
        }
    }

    /**
     * Asks the Azure Copilot Bridge (`POST {bridgeBaseUrl}/v1/chat/completions`) to transform
     * filtered commit messages into concise, user-facing `"whatsNew"` and `"whatsFixed"` notes
     * with zero raw commit hashes or workflow filenames.
     */
    suspend fun draftReleaseNotesWithCopilot(
        commitMessages: List<String>,
        versionTag: String,
        bridgeBaseUrl: String = BuildConfig.DEFAULT_COPILOT_BRIDGE_URL
    ): Result<CopilotDraftReleaseNotes> = withContext(Dispatchers.IO) {
        val provider = AiProvider.GITHUB_COPILOT
        val token = resolveBearerToken(provider)
        if (token.isEmpty()) {
            return@withContext Result.failure(
                GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = "Sign in with GitHub Copilot in AI Brain (or GitHub in Profile) to draft notes with Copilot."
                )
            )
        }

        val trustedOriginBase = (copilotBridgeBaseUrlOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: BuildConfig.DEFAULT_COPILOT_BRIDGE_URL)
            .trimEnd('/')
            .removeSuffix("/v1")
            .trimEnd('/')
        val effectiveRawUrl = if (!copilotBridgeBaseUrlOverride.isNullOrBlank() &&
            bridgeBaseUrl.trim() == BuildConfig.DEFAULT_COPILOT_BRIDGE_URL
        ) {
            copilotBridgeBaseUrlOverride.trim()
        } else {
            bridgeBaseUrl.trim()
        }.trimEnd('/').removeSuffix("/v1").trimEnd('/')

        val parsedHost = okhttp3.HttpUrl.run { "$effectiveRawUrl/v1/chat/completions".toHttpUrlOrNull() }
        val trustedHost = okhttp3.HttpUrl.run { trustedOriginBase.toHttpUrlOrNull() }
        val isTrustedOrigin = parsedHost != null && trustedHost != null &&
            parsedHost.scheme.equals(trustedHost.scheme, ignoreCase = true) &&
            parsedHost.host.equals(trustedHost.host, ignoreCase = true) &&
            parsedHost.port == trustedHost.port &&
            (parsedHost.scheme.equals("https", ignoreCase = true) ||
                (parsedHost.scheme.equals("http", ignoreCase = true) && isAllowedLocalHttpHost(parsedHost.host.lowercase())))
        if (!isTrustedOrigin || parsedHost == null) {
            return@withContext Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = "Untrusted or invalid Copilot Bridge URL."
                )
            )
        }

        val cleanCommits = commitMessages
            .mapNotNull { sanitizeReleaseNoteBullet(it) }
            .distinct()
            .take(10)
        if (cleanCommits.isEmpty()) {
            return@withContext Result.success(
                CopilotDraftReleaseNotes(
                    whatsNew = emptyList(),
                    whatsFixed = listOf("General performance and stability improvements.")
                )
            )
        }

        val cleanTag = versionTag.trim().ifEmpty { "latest" }
        val systemPrompt = """
            You are writing concise, friendly mobile app release notes for Codevean $cleanTag.
            Respond with STRICT JSON ONLY (no markdown fences, no commentary) matching:
            {"whatsNew": ["..."], "whatsFixed": ["..."]}
            Rules:
            - Put new user-facing features or enhancements in "whatsNew" (2 to 4 items max, or [] if none).
            - Put bug fixes, reliability, performance, or crash fixes in "whatsFixed" (2 to 4 items max, or [] if none).
            - Write plain, clear English for Android developers.
            - NEVER include git commit hashes, PR numbers, file paths, or CI/workflow names.
        """.trimIndent()
        val userPrompt = buildString {
            appendLine("Target release: $cleanTag")
            appendLine("Recent changes:")
            cleanCommits.forEach { msg ->
                appendLine("- $msg")
            }
        }

        val payloadJson = buildJsonObject {
            put("model", AiProvider.COPILOT_AUTO_MODEL_ID)
            put("stream", false)
            put("temperature", 0.2)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", systemPrompt)
                        }
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", userPrompt)
                        }
                    )
                }
            )
        }

        val request = Request.Builder()
            .url(parsedHost)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $token")
            .post(payloadJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            restHttpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        mapProviderHttpError(provider, response.code, rawBody)
                    )
                }
                val contentText = extractCopilotChatCompletionText(rawBody)
                    ?: return@withContext Result.failure(
                        GeminiApiException.ServerError(
                            httpCode = 0,
                            detail = "Copilot returned an empty response while drafting release notes."
                        )
                    )
                val parsed = parseCopilotDraftReleaseNotes(contentText)
                Result.success(parsed)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            Result.failure(
                GeminiApiException.NetworkUnavailable(
                    sanitizeErrorReason(ioe.message ?: "offline or timed out")
                )
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = sanitizeErrorReason(e.message ?: "Failed to draft release notes with Copilot")
                )
            )
        }
    }

    private fun extractCopilotChatCompletionText(rawBody: String): String? {
        val trimmed = rawBody.trimStart('\uFEFF').trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) {
            val root = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
                ?: return null
            val choices = root["choices"] as? JsonArray ?: return null
            val first = choices.firstOrNull() as? JsonObject ?: return null
            val msgObj = first["message"] as? JsonObject
            val msgContent = (msgObj?.get("content") as? JsonPrimitive)?.contentOrNull
            if (!msgContent.isNullOrBlank()) return msgContent
            val deltaObj = first["delta"] as? JsonObject
            val deltaContent = (deltaObj?.get("content") as? JsonPrimitive)?.contentOrNull
            if (!deltaContent.isNullOrBlank()) return deltaContent
            return null
        }
        // Fallback if bridge streams SSE lines even when stream=false
        val acc = StringBuilder()
        trimmed.lineSequence().forEach { line ->
            val cleanLine = line.trim()
            if (cleanLine.startsWith("data:")) {
                val data = cleanLine.removePrefix("data:").trim()
                if (data.isNotEmpty() && data != "[DONE]" && data.startsWith("{")) {
                    runCatching {
                        val chunk = json.parseToJsonElement(data).jsonObject
                        val choices = chunk["choices"] as? JsonArray
                        val first = choices?.firstOrNull() as? JsonObject
                        val delta = first?.get("delta") as? JsonObject
                        val token = (delta?.get("content") as? JsonPrimitive)?.contentOrNull
                        if (!token.isNullOrEmpty()) acc.append(token)
                    }
                }
            }
        }
        return acc.toString().takeIf { it.isNotBlank() }
    }

    internal fun parseCopilotUsageJson(root: JsonObject): CopilotUsageReport {
        val plan = (
            (root["plan"] as? JsonPrimitive)?.contentOrNull
                ?: (root["copilot_plan"] as? JsonPrimitive)?.contentOrNull
            )?.trim().orEmpty()
        val resetDate = (
            (root["resetDate"] as? JsonPrimitive)?.contentOrNull
                ?: (root["reset_date"] as? JsonPrimitive)?.contentOrNull
                ?: (root["quota_reset_date"] as? JsonPrimitive)?.contentOrNull
            )?.trim()?.takeIf { it.isNotEmpty() }

        val snapshotsObj = root["snapshots"]?.let { runCatching { it.jsonObject }.getOrNull() }
            ?: root["quota_snapshots"]?.let { runCatching { it.jsonObject }.getOrNull() }

        val parsedSnapshots = linkedMapOf<String, CopilotQuotaSnapshot>()
        snapshotsObj?.forEach { (key, value) ->
            val obj = runCatching { value.jsonObject }.getOrNull() ?: return@forEach
            val unlimited = (obj["unlimited"] as? JsonPrimitive)?.booleanOrNull ?: false
            val entitlement = (obj["entitlement"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0
            val remaining = (obj["remaining"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0
            val rawPercent = (obj["percentRemaining"] as? JsonPrimitive)?.doubleOrNull
                ?: (obj["percent_remaining"] as? JsonPrimitive)?.doubleOrNull
            val percentRemaining = when {
                unlimited -> 100.0
                rawPercent != null -> rawPercent.coerceIn(0.0, 100.0)
                entitlement > 0 -> ((remaining.toDouble() / entitlement.toDouble()) * 100.0).coerceIn(0.0, 100.0)
                else -> 0.0
            }
            parsedSnapshots[key.trim().lowercase()] = CopilotQuotaSnapshot(
                entitlement = entitlement,
                remaining = remaining,
                percentRemaining = percentRemaining,
                unlimited = unlimited
            )
        }

        return CopilotUsageReport(
            plan = plan,
            resetDate = resetDate,
            snapshots = parsedSnapshots
        )
    }

    // -------------------------------------------------------------------------
    // Anthropic Claude Messages API Native SSE Streaming
    // -------------------------------------------------------------------------

    private fun streamAnthropicMessages(
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        enableThinking: Boolean,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
    ): Flow<GeminiStreamEvent> = callbackFlow {
        val apiKey = secretLookup(AiProvider.ANTHROPIC.vaultKey)?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            close(GeminiApiException.MissingProviderApiKey(AiProvider.ANTHROPIC.displayName))
            return@callbackFlow
        }

        val normalizedModel = modelId.trim().ifEmpty { AiProvider.ANTHROPIC.defaultModelId }
        val payloadJson = buildAnthropicPayload(
            modelId = normalizedModel,
            requestPayload = requestPayload,
            enableThinking = enableThinking,
            effortLevel = effortLevel
        )

        val request = Request.Builder()
            .url("${AiProvider.ANTHROPIC.defaultBaseUrl}/messages")
            .header("x-api-key", apiKey)
            .header("anthropic-version", ANTHROPIC_VERSION)
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")
            .post(payloadJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val activeToolBlocks = mutableMapOf<Int, MutableAnthropicToolBlock>()
        val activeThinkingBlocks = mutableMapOf<Int, MutableAnthropicThinkingBlock>()
        var inputTokens = 0
        var outputTokens = 0
        var lastStopReason: String? = null
        var sawMessageStop = false
        var completedSent = false
        var receivedAnyEvent = false

        fun emitCompletedOnce() {
            if (!completedSent) {
                completedSent = true
                trySend(GeminiStreamEvent.Completed(lastStopReason))
            }
        }

        val eventSource = EventSources.createFactory(streamingHttpClient).newEventSource(
            request,
            object : EventSourceListener() {
                override fun onEvent(
                    eventSource: EventSource,
                    id: String?,
                    type: String?,
                    data: String
                ) {
                    val payload = data.trim()
                    if (payload.isEmpty()) return
                    receivedAnyEvent = true

                    val root = runCatching { json.parseToJsonElement(payload).jsonObject }
                        .getOrNull() ?: return
                    val eventType = type?.takeIf { it.isNotBlank() }
                        ?: (root["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()

                    when (eventType) {
                        "message_start" -> {
                            val usage = root["message"]
                                ?.let { runCatching { it.jsonObject["usage"]?.jsonObject }.getOrNull() }
                            inputTokens = (usage?.get("input_tokens") as? JsonPrimitive)?.intOrNull ?: inputTokens
                            if (inputTokens > 0) {
                                trySend(
                                    GeminiStreamEvent.UsageUpdated(
                                        promptTokens = inputTokens,
                                        candidatesTokens = outputTokens,
                                        totalTokens = inputTokens + outputTokens
                                    )
                                )
                            }
                        }

                        "content_block_start" -> {
                            val index = (root["index"] as? JsonPrimitive)?.intOrNull ?: return
                            val block = root["content_block"]
                                ?.let { runCatching { it.jsonObject }.getOrNull() } ?: return
                            val blockType = (block["type"] as? JsonPrimitive)?.contentOrNull
                            when (blockType) {
                                "thinking" -> {
                                    val initialThinking = (block["thinking"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                                    val initialSig = (block["signature"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                                    val acc = MutableAnthropicThinkingBlock(isRedacted = false)
                                    if (initialThinking.isNotEmpty()) {
                                        acc.thinkingBuffer.append(initialThinking)
                                        if (enableThinking) {
                                            trySend(GeminiStreamEvent.ThoughtChunk(initialThinking))
                                        }
                                    }
                                    if (initialSig.isNotEmpty()) {
                                        acc.signatureBuffer.append(initialSig)
                                    }
                                    activeThinkingBlocks[index] = acc
                                }
                                "redacted_thinking" -> {
                                    val redacted = (block["data"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                                    activeThinkingBlocks[index] = MutableAnthropicThinkingBlock(
                                        isRedacted = true,
                                        redactedData = redacted
                                    )
                                }
                                "tool_use" -> {
                                    val toolId = (block["id"] as? JsonPrimitive)?.contentOrNull
                                        .orEmpty()
                                        .ifBlank { "toolu_$index" }
                                    val toolName = (block["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                                    val initialInput = block["input"]
                                        ?.let { runCatching { it.jsonObject }.getOrNull() }
                                    activeToolBlocks[index] = MutableAnthropicToolBlock(
                                        id = toolId,
                                        name = toolName,
                                        initialInput = initialInput
                                    )
                                }
                            }
                        }

                        "content_block_delta" -> {
                            val index = (root["index"] as? JsonPrimitive)?.intOrNull
                            val delta = root["delta"]
                                ?.let { runCatching { it.jsonObject }.getOrNull() } ?: return
                            when ((delta["type"] as? JsonPrimitive)?.contentOrNull) {
                                "thinking_delta" -> {
                                    val thinking = (delta["thinking"] as? JsonPrimitive)?.contentOrNull
                                    if (!thinking.isNullOrEmpty()) {
                                        if (index != null) {
                                            activeThinkingBlocks
                                                .getOrPut(index) { MutableAnthropicThinkingBlock(isRedacted = false) }
                                                .thinkingBuffer
                                                .append(thinking)
                                        }
                                        if (enableThinking) {
                                            trySend(GeminiStreamEvent.ThoughtChunk(thinking))
                                        }
                                    }
                                }
                                "signature_delta" -> {
                                    val sig = (delta["signature"] as? JsonPrimitive)?.contentOrNull
                                    if (index != null && !sig.isNullOrEmpty()) {
                                        activeThinkingBlocks
                                            .getOrPut(index) { MutableAnthropicThinkingBlock(isRedacted = false) }
                                            .signatureBuffer
                                            .append(sig)
                                    }
                                }
                                "text_delta" -> {
                                    val text = (delta["text"] as? JsonPrimitive)?.contentOrNull
                                    if (!text.isNullOrEmpty()) {
                                        trySend(GeminiStreamEvent.TextChunk(text))
                                    }
                                }
                                "input_json_delta" -> {
                                    val partial = (delta["partial_json"] as? JsonPrimitive)?.contentOrNull
                                    if (index != null && !partial.isNullOrEmpty()) {
                                        activeToolBlocks[index]?.jsonBuffer?.append(partial)
                                    }
                                }
                            }
                        }

                        "content_block_stop" -> {
                            val index = (root["index"] as? JsonPrimitive)?.intOrNull ?: return
                            val thinkingBlock = activeThinkingBlocks.remove(index)
                            if (thinkingBlock != null) {
                                val blockJson = if (thinkingBlock.isRedacted) {
                                    thinkingBlock.redactedData.takeIf { it.isNotEmpty() }?.let { dataVal ->
                                        buildJsonObject {
                                            put("type", "redacted_thinking")
                                            put("data", dataVal)
                                        }
                                    }
                                } else {
                                    val thinkingText = thinkingBlock.thinkingBuffer.toString()
                                    val signatureText = thinkingBlock.signatureBuffer.toString()
                                    if (thinkingText.isNotEmpty() || signatureText.isNotEmpty()) {
                                        buildJsonObject {
                                            put("type", "thinking")
                                            put("thinking", thinkingText)
                                            if (signatureText.isNotEmpty()) {
                                                put("signature", signatureText)
                                            }
                                        }
                                    } else {
                                        null
                                    }
                                }
                                if (blockJson != null) {
                                    trySend(GeminiStreamEvent.ReasoningDetailsReceived(listOf(blockJson)))
                                }
                                return
                            }

                            val toolBlock = activeToolBlocks.remove(index) ?: return
                            if (toolBlock.name.isNotBlank()) {
                                val rawArgs = toolBlock.jsonBuffer.toString().trim()
                                val args = if (rawArgs.isNotEmpty()) {
                                    try {
                                        parseToolArgsJsonObject(rawArgs, toolBlock.name)
                                    } catch (err: GeminiApiException) {
                                        close(err)
                                        eventSource.cancel()
                                        return
                                    }
                                } else {
                                    toolBlock.initialInput ?: JsonObject(emptyMap())
                                }
                                trySend(
                                    GeminiStreamEvent.FunctionCallReceived(
                                        GeminiFunctionCall(
                                            name = toolBlock.name,
                                            args = args,
                                            callId = toolBlock.id
                                        )
                                    )
                                )
                            }
                        }

                        "message_delta" -> {
                            val delta = root["delta"]
                                ?.let { runCatching { it.jsonObject }.getOrNull() }
                            (delta?.get("stop_reason") as? JsonPrimitive)?.contentOrNull
                                ?.takeIf { it.isNotBlank() }
                                ?.let { lastStopReason = it }

                            val usage = root["usage"]
                                ?.let { runCatching { it.jsonObject }.getOrNull() }
                            outputTokens = (usage?.get("output_tokens") as? JsonPrimitive)?.intOrNull
                                ?: outputTokens
                            val total = inputTokens + outputTokens
                            if (total > 0) {
                                trySend(
                                    GeminiStreamEvent.UsageUpdated(
                                        promptTokens = inputTokens,
                                        candidatesTokens = outputTokens,
                                        totalTokens = total
                                    )
                                )
                            }
                        }

                        "message_stop" -> {
                            sawMessageStop = true
                        }

                        "ping" -> {
                            trySend(GeminiStreamEvent.KeepAlive)
                        }

                        "error" -> {
                            val msg = root["error"]?.let(::extractErrorMessage)
                                ?: "Anthropic streaming error."
                            close(GeminiApiException.ServerError(0, sanitizeErrorReason(msg)))
                            eventSource.cancel()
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
                    if (response != null && !response.isSuccessful) {
                        val code = response.code
                        val rawError = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                        response.close()
                        close(mapProviderHttpError(AiProvider.ANTHROPIC, code, rawError))
                    } else if (t is IOException) {
                        response?.close()
                        if (sawMessageStop || lastStopReason != null) {
                            emitCompletedOnce()
                            close()
                        } else {
                            close(
                                GeminiApiException.NetworkUnavailable(
                                    sanitizeErrorReason(t.message ?: "connection interrupted")
                                )
                            )
                        }
                    } else if (sawMessageStop || lastStopReason != null) {
                        response?.close()
                        emitCompletedOnce()
                        close()
                    } else if (t != null) {
                        response?.close()
                        close(
                            GeminiApiException.NetworkUnavailable(
                                sanitizeErrorReason(t.message ?: "request cancelled")
                            )
                        )
                    } else {
                        response?.close()
                        close(
                            GeminiApiException.NetworkUnavailable(
                                "Stream terminated without response."
                            )
                        )
                    }
                }
            }
        )

        awaitClose { eventSource.cancel() }
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    private suspend fun fetchAnthropicModels(): Result<List<GeminiModelDescriptor>> =
        withContext(Dispatchers.IO) {
            val apiKey = secretLookup(AiProvider.ANTHROPIC.vaultKey)?.trim().orEmpty()
            if (apiKey.isEmpty()) {
                return@withContext Result.failure(
                    GeminiApiException.MissingProviderApiKey(AiProvider.ANTHROPIC.displayName)
                )
            }

            val request = Request.Builder()
                .url("${AiProvider.ANTHROPIC.defaultBaseUrl}/models?limit=100")
                .header("x-api-key", apiKey)
                .header("anthropic-version", ANTHROPIC_VERSION)
                .header("Accept", "application/json")
                .get()
                .build()

            try {
                restHttpClient.newCall(request).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            mapProviderHttpError(AiProvider.ANTHROPIC, response.code, rawBody)
                        )
                    }
                    val root = json.parseToJsonElement(rawBody).jsonObject
                    val data = root["data"]?.let { suspendRunCatching { it.jsonArray }.getOrNull() }
                        ?: JsonArray(emptyList())
                    val models = data.mapNotNull { elem ->
                        val obj = suspendRunCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
                        val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        if (id.isEmpty()) return@mapNotNull null
                        val name = (obj["display_name"] as? JsonPrimitive)?.contentOrNull
                            ?.trim()
                            ?.ifEmpty { id }
                            ?: id
                        GeminiModelDescriptor(
                            id = id,
                            displayName = name,
                            contextWindowTokens = 200_000,
                            description = id
                        )
                    }
                        .sortedWith(
                            compareByDescending<GeminiModelDescriptor> {
                                modelPriority(AiProvider.ANTHROPIC, it.id)
                            }.thenBy { it.displayName.lowercase() }
                        )
                        .distinctBy { it.id }

                    Result.success(models)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (ioe: IOException) {
                Result.failure(
                    GeminiApiException.NetworkUnavailable(
                        sanitizeErrorReason(ioe.message ?: "offline or timed out")
                    )
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Result.failure(
                    GeminiApiException.ServerError(
                        httpCode = 0,
                        detail = sanitizeErrorReason(e.message ?: "Failed to parse Anthropic models")
                    )
                )
            }
        }

    // -------------------------------------------------------------------------
    // Wire Payload Translators (Gemini Canonical Request -> OpenAI / Anthropic)
    // -------------------------------------------------------------------------

    private fun defaultFilenameForMimeType(mimeType: String): String {
        val normalized = mimeType.substringBefore(';').trim().lowercase()
        return when (normalized) {
            "application/pdf" -> "document.pdf"
            "text/plain" -> "attachment.txt"
            "text/markdown", "text/x-markdown" -> "document.md"
            "text/csv" -> "data.csv"
            "application/json" -> "data.json"
            "application/xml", "text/xml" -> "document.xml"
            "text/html" -> "document.html"
            "application/zip" -> "archive.zip"
            else -> "attachment.bin"
        }
    }

    internal fun buildOpenAiChatPayload(
        provider: AiProvider,
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        enableThinking: Boolean = true,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
    ): JsonObject {
        val callIdQueue = ArrayDeque<String>()
        val openCallIds = linkedSetOf<String>()
        var syntheticCounter = 0

        val messages = buildJsonArray {
            val sysText = requestPayload.systemInstruction?.parts
                ?.filter { it.thought != true }
                ?.mapNotNull { it.text }
                ?.joinToString("\n")
                ?.trim()
                .orEmpty()
            if (sysText.isNotEmpty()) {
                add(
                    buildJsonObject {
                        put("role", "system")
                        put("content", sysText)
                    }
                )
            }

            requestPayload.contents.forEach { content ->
                val nonThoughtText = content.parts
                    .filter { it.thought != true }
                    .mapNotNull { it.text }
                    .joinToString("\n")
                    .trim()
                val nonImageAttachments = content.parts
                    .mapNotNull { it.inlineData }
                    .filterNot { it.mimeType.startsWith("image/", ignoreCase = true) }
                val attachmentNotice = if (nonImageAttachments.isNotEmpty() && provider != AiProvider.GITHUB_COPILOT) {
                    nonImageAttachments.joinToString("\n") { att ->
                        "[Binary attachment (${att.mimeType}) omitted: ${provider.displayName} OpenAI chat endpoint only supports image attachments or text files.]"
                    }
                } else {
                    ""
                }
                val textBody = listOf(nonThoughtText, attachmentNotice)
                    .filter { it.isNotEmpty() }
                    .joinToString("\n\n")

                val functionCalls = content.parts.mapNotNull { it.functionCall }
                val functionResponses = content.parts.mapNotNull { it.functionResponse }

                when {
                    functionResponses.isNotEmpty() -> {
                        functionResponses.forEach { resp ->
                            val explicitId = resp.callId?.takeIf { it.isNotBlank() }
                            val resolvedCallId = when {
                                explicitId != null && openCallIds.remove(explicitId) -> {
                                    callIdQueue.remove(explicitId)
                                    explicitId
                                }
                                callIdQueue.isNotEmpty() -> {
                                    val nextId = callIdQueue.removeFirst()
                                    openCallIds.remove(nextId)
                                    nextId
                                }
                                explicitId != null -> explicitId
                                else -> "call_resp_${syntheticCounter++}"
                            }
                            add(
                                buildJsonObject {
                                    put("role", "tool")
                                    put("tool_call_id", resolvedCallId)
                                    put("content", resp.response.toString())
                                }
                            )
                        }
                        if (textBody.isNotEmpty()) {
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    put("content", textBody)
                                }
                            )
                        }
                    }

                    content.role == "model" -> {
                        add(
                            buildJsonObject {
                                put("role", "assistant")
                                when {
                                    textBody.isNotEmpty() -> put("content", textBody)
                                    functionCalls.isNotEmpty() -> put("content", JsonNull)
                                    else -> put("content", "")
                                }
                                if (content.reasoningDetails.isNotEmpty()) {
                                    put("reasoning_details", JsonArray(content.reasoningDetails))
                                }
                                if (functionCalls.isNotEmpty()) {
                                    put(
                                        "tool_calls",
                                        buildJsonArray {
                                            functionCalls.forEach { fc ->
                                                val cid = fc.callId
                                                    ?.takeIf { it.isNotBlank() }
                                                    ?: "call_${syntheticCounter++}"
                                                callIdQueue.addLast(cid)
                                                openCallIds.add(cid)
                                                add(
                                                    buildJsonObject {
                                                        put("id", cid)
                                                        put("type", "function")
                                                        put(
                                                            "function",
                                                            buildJsonObject {
                                                                put("name", fc.name)
                                                                put("arguments", fc.args.toString())
                                                            }
                                                        )
                                                        fc.thoughtSignature?.takeIf { it.isNotBlank() }?.let { sig ->
                                                            put("thought_signature", sig)
                                                        }
                                                        fc.extraContent?.let { extra ->
                                                            put("extra_content", extra)
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        )
                    }

                    else -> {
                        val inlineImages = content.parts
                            .mapNotNull { it.inlineData }
                            .filter { it.mimeType.startsWith("image/", ignoreCase = true) }
                        val copilotFileAttachments = if (provider == AiProvider.GITHUB_COPILOT) {
                            nonImageAttachments
                        } else {
                            emptyList()
                        }
                        if (inlineImages.isNotEmpty() || copilotFileAttachments.isNotEmpty()) {
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    put(
                                        "content",
                                        buildJsonArray {
                                            if (textBody.isNotEmpty()) {
                                                add(
                                                    buildJsonObject {
                                                        put("type", "text")
                                                        put("text", textBody)
                                                    }
                                                )
                                            }
                                            inlineImages.forEach { img ->
                                                add(
                                                    buildJsonObject {
                                                        put("type", "image_url")
                                                        put(
                                                            "image_url",
                                                            buildJsonObject {
                                                                put("url", "data:${img.mimeType};base64,${img.data}")
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                            copilotFileAttachments.forEach { att ->
                                                add(
                                                    buildJsonObject {
                                                        put("type", "file")
                                                        put(
                                                            "file",
                                                            buildJsonObject {
                                                                put("filename", defaultFilenameForMimeType(att.mimeType))
                                                                put("file_data", "data:${att.mimeType};base64,${att.data}")
                                                            }
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                    )
                                }
                            )
                        } else if (textBody.isNotEmpty()) {
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    put("content", textBody)
                                }
                            )
                        }
                    }
                }
            }
        }

        val declaredTools = requestPayload.tools
            ?.flatMap { it.functionDeclarations }
            .orEmpty()

        val isCopilotFusion = provider == AiProvider.GITHUB_COPILOT &&
            AiProvider.isCopilotFusionModelId(modelId)
        val wireModelId = if (isCopilotFusion) {
            AiProvider.resolveCopilotFusionWireModel(modelId, effortLevel)
        } else {
            modelId
        }
        val lowerModel = wireModelId.lowercase()
        val isOpenAiReasoningModel = lowerModel.startsWith("o1") ||
            lowerModel.startsWith("o3") ||
            lowerModel.startsWith("o4") ||
            lowerModel.startsWith("gpt-5") ||
            lowerModel.contains("/o1") ||
            lowerModel.contains("/o3") ||
            lowerModel.contains("/o4") ||
            lowerModel.contains("/gpt-5")
        val isReasoningModel = isOpenAiReasoningModel ||
            lowerModel.contains("deepseek-reasoner") ||
            lowerModel.contains("deepseek-r1") ||
            lowerModel.contains("qwq") ||
            (provider == AiProvider.CODEVEAN_CLOUD && lowerModel == "deep")

        return buildJsonObject {
            put("model", wireModelId)
            put("messages", messages)
            put("stream", true)
            if (provider == AiProvider.OPENAI ||
                provider == AiProvider.OPENROUTER ||
                provider == AiProvider.CODEVEAN_CLOUD ||
                provider == AiProvider.GITHUB_COPILOT
            ) {
                put(
                    "stream_options",
                    buildJsonObject {
                        put("include_usage", true)
                    }
                )
            }
            when (provider) {
                AiProvider.GITHUB_COPILOT -> {
                    if (!isCopilotFusion) {
                        val copilotEffort = when (effortLevel) {
                            AiEffortLevel.STANDARD -> "low"
                            AiEffortLevel.HIGH -> "high"
                            AiEffortLevel.MAX -> "max"
                        }
                        put("reasoning_effort", copilotEffort)
                    }
                }
                AiProvider.OPENAI -> {
                    if (isOpenAiReasoningModel && enableThinking) {
                        val effortValue = when (effortLevel) {
                            AiEffortLevel.STANDARD -> "medium"
                            AiEffortLevel.HIGH, AiEffortLevel.MAX -> "high"
                        }
                        put("reasoning_effort", effortValue)
                    }
                }
                AiProvider.OPENROUTER,
                AiProvider.CUSTOM_OPENAI,
                AiProvider.CODEVEAN_CLOUD -> {
                    if (enableThinking && (isReasoningModel || effortLevel != AiEffortLevel.STANDARD)) {
                        val effortValue = when (effortLevel) {
                            AiEffortLevel.STANDARD -> "medium"
                            AiEffortLevel.HIGH, AiEffortLevel.MAX -> "high"
                        }
                        put("reasoning_effort", effortValue)
                    }
                }
                else -> Unit
            }
            if (!isOpenAiReasoningModel) {
                requestPayload.generationConfig?.temperature?.let { put("temperature", it) }
            }
            val requestedMaxTokens = requestPayload.generationConfig?.maxOutputTokens
            val effectiveMaxTokens = if (provider == AiProvider.CODEVEAN_CLOUD) {
                val cloudCap = resolveCodeveanCloudMaxOutputTokens(wireModelId)
                requestedMaxTokens?.coerceIn(256, cloudCap) ?: cloudCap
            } else {
                requestedMaxTokens
            }
            effectiveMaxTokens?.let { maxTokens ->
                if (provider == AiProvider.OPENAI && isReasoningModel) {
                    put("max_completion_tokens", maxTokens)
                } else {
                    put("max_tokens", maxTokens)
                }
            }
            if (declaredTools.isNotEmpty()) {
                put(
                    "tools",
                    buildJsonArray {
                        declaredTools.forEach { decl ->
                            add(
                                buildJsonObject {
                                    put("type", "function")
                                    put(
                                        "function",
                                        buildJsonObject {
                                            put("name", decl.name)
                                            put("description", decl.description)
                                            put(
                                                "parameters",
                                                normalizeJsonSchemaForStandardApi(decl.parameters)
                                            )
                                        }
                                    )
                                }
                            )
                        }
                    }
                )
            }
        }
    }

    internal fun buildAnthropicPayload(
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        enableThinking: Boolean = true,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
    ): JsonObject {
        val toolUseIdQueue = ArrayDeque<String>()
        var syntheticCounter = 0

        val sysText = requestPayload.systemInstruction?.parts
            ?.filter { it.thought != true }
            ?.mapNotNull { it.text }
            ?.joinToString("\n")
            ?.trim()
            .orEmpty()

        val coalescedMessages = mutableListOf<Pair<String, MutableList<JsonObject>>>()

        fun appendMessageBlocks(role: String, newBlocks: List<JsonObject>) {
            if (newBlocks.isEmpty()) return
            val last = coalescedMessages.lastOrNull()
            if (last != null && last.first == role) {
                last.second.addAll(newBlocks)
            } else {
                coalescedMessages += role to newBlocks.toMutableList()
            }
        }

        requestPayload.contents.forEach { content ->
            val nonThoughtText = content.parts
                .filter { it.thought != true }
                .mapNotNull { it.text }
                .joinToString("\n")
                .trim()
            val unsupportedAttachments = content.parts
                .mapNotNull { it.inlineData }
                .filterNot {
                    it.mimeType.startsWith("image/", ignoreCase = true) ||
                        it.mimeType.equals("application/pdf", ignoreCase = true)
                }
            val unsupportedNotice = if (unsupportedAttachments.isNotEmpty()) {
                unsupportedAttachments.joinToString("\n") { att ->
                    "[Binary attachment (${att.mimeType}) omitted: Anthropic supports image and PDF attachments.]"
                }
            } else {
                ""
            }
            val textBody = listOf(nonThoughtText, unsupportedNotice)
                .filter { it.isNotEmpty() }
                .joinToString("\n\n")

            val functionCalls = content.parts.mapNotNull { it.functionCall }
            val functionResponses = content.parts.mapNotNull { it.functionResponse }

            when {
                functionResponses.isNotEmpty() -> {
                    val blocks = buildList {
                        functionResponses.forEach { resp ->
                            val explicitId = resp.callId?.takeIf { it.isNotBlank() }
                            val resolvedId = if (explicitId != null) {
                                toolUseIdQueue.remove(explicitId)
                                explicitId
                            } else {
                                toolUseIdQueue.removeFirstOrNull()
                                    ?: "toolu_resp_${syntheticCounter++}"
                            }
                            add(
                                buildJsonObject {
                                    put("type", "tool_result")
                                    put("tool_use_id", resolvedId)
                                    put("content", resp.response.toString())
                                }
                            )
                        }
                        if (textBody.isNotEmpty()) {
                            add(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", textBody)
                                }
                            )
                        }
                    }
                    appendMessageBlocks("user", blocks)
                }

                content.role == "model" -> {
                    val blocks = buildList {
                        var emittedAnyThinking = false
                        content.reasoningDetails.forEach { detail ->
                            val obj = runCatching { detail.jsonObject }.getOrNull() ?: return@forEach
                            when ((obj["type"] as? JsonPrimitive)?.contentOrNull) {
                                "thinking" -> {
                                    val thinkingText = (obj["thinking"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                                    val signature = (obj["signature"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                                    if (signature.isNotEmpty()) {
                                        emittedAnyThinking = true
                                        add(
                                            buildJsonObject {
                                                put("type", "thinking")
                                                put("thinking", thinkingText)
                                                put("signature", signature)
                                            }
                                        )
                                    }
                                }
                                "redacted_thinking" -> {
                                    val redactedData = (obj["data"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                                    if (redactedData.isNotEmpty()) {
                                        emittedAnyThinking = true
                                        add(
                                            buildJsonObject {
                                                put("type", "redacted_thinking")
                                                put("data", redactedData)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        if (!emittedAnyThinking) {
                            content.parts
                                .filter { it.thought == true && !it.thoughtSignature.isNullOrBlank() }
                                .forEach { part ->
                                    add(
                                        buildJsonObject {
                                            put("type", "thinking")
                                            put("thinking", part.text.orEmpty())
                                            put("signature", part.thoughtSignature.orEmpty())
                                        }
                                    )
                                }
                        }
                        if (textBody.isNotEmpty()) {
                            add(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", textBody)
                                }
                            )
                        }
                        functionCalls.forEach { fc ->
                            val tid = fc.callId
                                ?.takeIf { it.isNotBlank() }
                                ?: "toolu_${syntheticCounter++}"
                            toolUseIdQueue.addLast(tid)
                            add(
                                buildJsonObject {
                                    put("type", "tool_use")
                                    put("id", tid)
                                    put("name", fc.name)
                                    put("input", fc.args)
                                }
                            )
                        }
                    }
                    appendMessageBlocks("assistant", blocks)
                }

                else -> {
                    val inlineImages = content.parts
                        .mapNotNull { it.inlineData }
                        .filter { it.mimeType.startsWith("image/", ignoreCase = true) }
                    val inlinePdfs = content.parts
                        .mapNotNull { it.inlineData }
                        .filter { it.mimeType.equals("application/pdf", ignoreCase = true) }
                    val blocks = buildList {
                        inlineImages.forEach { img ->
                            add(
                                buildJsonObject {
                                    put("type", "image")
                                    put(
                                        "source",
                                        buildJsonObject {
                                            put("type", "base64")
                                            put("media_type", img.mimeType)
                                            put("data", img.data)
                                        }
                                    )
                                }
                            )
                        }
                        inlinePdfs.forEach { pdf ->
                            add(
                                buildJsonObject {
                                    put("type", "document")
                                    put(
                                        "source",
                                        buildJsonObject {
                                            put("type", "base64")
                                            put("media_type", "application/pdf")
                                            put("data", pdf.data)
                                        }
                                    )
                                }
                            )
                        }
                        if (textBody.isNotEmpty()) {
                            add(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", textBody)
                                }
                            )
                        }
                    }
                    appendMessageBlocks("user", blocks)
                }
            }
        }

        val messages = buildJsonArray {
            coalescedMessages.forEach { (role, blocks) ->
                if (role == "user" &&
                    blocks.size == 1 &&
                    (blocks[0]["type"] as? JsonPrimitive)?.contentOrNull == "text"
                ) {
                    val plainText = (blocks[0]["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    add(
                        buildJsonObject {
                            put("role", role)
                            put("content", plainText)
                        }
                    )
                } else {
                    add(
                        buildJsonObject {
                            put("role", role)
                            put("content", JsonArray(blocks))
                        }
                    )
                }
            }
        }

        val declaredTools = requestPayload.tools
            ?.flatMap { it.functionDeclarations }
            .orEmpty()

        val lowerModel = modelId.lowercase()
        val isClaudeThinkingCapable = lowerModel.contains("claude-3-7") ||
            lowerModel.contains("claude-sonnet-4") ||
            lowerModel.contains("claude-opus-4") ||
            lowerModel.contains("claude-haiku-4") ||
            lowerModel.contains("claude-4")
        val anthropicThinkingBudget = if (enableThinking && isClaudeThinkingCapable) {
            when (effortLevel) {
                AiEffortLevel.STANDARD -> null
                AiEffortLevel.HIGH -> 8_192
                AiEffortLevel.MAX -> 16_384
            }
        } else {
            null
        }
        val requestedMaxTokens = requestPayload.generationConfig?.maxOutputTokens ?: 8192
        val effectiveMaxTokens = if (anthropicThinkingBudget != null) {
            maxOf(requestedMaxTokens, anthropicThinkingBudget + 4_096)
        } else {
            requestedMaxTokens
        }

        return buildJsonObject {
            put("model", modelId)
            put("max_tokens", effectiveMaxTokens)
            if (anthropicThinkingBudget != null) {
                put(
                    "thinking",
                    buildJsonObject {
                        put("type", "enabled")
                        put("budget_tokens", anthropicThinkingBudget)
                    }
                )
            } else {
                requestPayload.generationConfig?.temperature?.let { put("temperature", it) }
            }
            if (sysText.isNotEmpty()) {
                put("system", sysText)
            }
            put("messages", messages)
            put("stream", true)
            if (declaredTools.isNotEmpty()) {
                put(
                    "tools",
                    buildJsonArray {
                        declaredTools.forEach { decl ->
                            add(
                                buildJsonObject {
                                    put("name", decl.name)
                                    put("description", decl.description)
                                    put(
                                        "input_schema",
                                        normalizeJsonSchemaForStandardApi(decl.parameters)
                                    )
                                }
                            )
                        }
                    }
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    internal fun resolveBaseUrl(provider: AiProvider, customBaseUrl: String?): String? {
        val raw = when {
            provider.requiresCustomBaseUrl ->
                customBaseUrl?.trim().orEmpty().ifEmpty { provider.defaultBaseUrl }
            provider == AiProvider.CODEVEAN_CLOUD && !codeveanCloudBaseUrlOverride.isNullOrBlank() ->
                codeveanCloudBaseUrlOverride.trim()
            provider == AiProvider.GITHUB_COPILOT && !copilotBridgeBaseUrlOverride.isNullOrBlank() ->
                copilotBridgeBaseUrlOverride.trim()
            else -> provider.defaultBaseUrl
        }
        val cleaned = raw.trim().trimEnd('/')
        val parsed = okhttp3.HttpUrl.run { cleaned.toHttpUrlOrNull() } ?: return null
        val scheme = parsed.scheme.lowercase()
        val host = parsed.host.lowercase()
        return when (scheme) {
            "https" -> if (host.isNotBlank()) cleaned else null
            "http" -> if (isAllowedLocalHttpHost(host)) cleaned else null
            else -> null
        }
    }

    private fun localHttpErrorDetail(): String = if (BuildConfig.DEBUG) {
        "Invalid base URL. Use an https:// endpoint (cleartext http:// is only allowed for localhost, 127.0.0.1, or 10.0.2.2)."
    } else {
        "Invalid base URL. Use an https:// endpoint (cleartext http:// is only allowed for localhost or 127.0.0.1)."
    }

    internal fun isAllowedLocalHttpHost(
        host: String,
        allowEmulatorHost: Boolean = BuildConfig.DEBUG
    ): Boolean = host == "localhost" ||
        host == "127.0.0.1" ||
        (allowEmulatorHost && host == "10.0.2.2")

    private fun normalizeJsonSchemaForStandardApi(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> buildJsonObject {
            element.forEach { (key, value) ->
                if (key == "type" && value is JsonPrimitive && value.isString) {
                    put(key, value.content.lowercase())
                } else {
                    put(key, normalizeJsonSchemaForStandardApi(value))
                }
            }
        }
        is JsonArray -> JsonArray(element.map { normalizeJsonSchemaForStandardApi(it) })
        else -> element
    }

    internal fun parseToolArgsJsonObject(raw: String, toolName: String = "tool"): JsonObject {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return JsonObject(emptyMap())
        val parsed = runCatching {
            json.parseToJsonElement(trimmed).jsonObject
        }.getOrNull()
        if (parsed == null) {
            throw GeminiApiException.ServerError(
                httpCode = 0,
                detail = "Malformed or truncated JSON arguments for tool '$toolName'. Please retry."
            )
        }
        return parsed
    }

    internal fun mapProviderHttpError(
        provider: AiProvider,
        code: Int,
        rawBody: String,
        cloudQuotaSnapshot: CloudQuotaServerSnapshot? = null
    ): GeminiApiException {
        val parsedMsg = runCatching {
            val root = json.parseToJsonElement(rawBody).jsonObject
            root["error"]?.let(::extractErrorMessage)
                ?: (root["message"] as? JsonPrimitive)?.contentOrNull
        }.getOrNull()?.let(::sanitizeErrorReason)
            ?: detectUpstreamErrorPayload(rawBody, provider, streamFinished = true, httpCodeHint = code)?.userMessage

        if (provider == AiProvider.CODEVEAN_CLOUD) {
            return when (code) {
                401 -> GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = CODEVEAN_CLOUD_401_MESSAGE
                )
                429 -> GeminiApiException.RateLimited(
                    retryHint = CODEVEAN_CLOUD_429_MESSAGE,
                    cloudQuotaSnapshot = cloudQuotaSnapshot
                )
                502, 503 -> GeminiApiException.ServerError(
                    httpCode = code,
                    detail = CODEVEAN_CLOUD_BUSY_MESSAGE
                )
                else -> GeminiApiException.ServerError(
                    httpCode = code,
                    detail = parsedMsg ?: "Unexpected response from ${provider.displayName} (HTTP $code)."
                )
            }
        }

        if (provider == AiProvider.GITHUB_COPILOT && (code == 401 || code == 403)) {
            return GeminiApiException.InvalidApiKey(
                httpCode = code,
                providerName = provider.displayName,
                customMessage = GITHUB_COPILOT_SESSION_EXPIRED_MESSAGE
            )
        }

        return when (code) {
            401, 403 -> GeminiApiException.InvalidApiKey(code, provider.displayName)
            429 -> GeminiApiException.RateLimited(parsedMsg)
            else -> GeminiApiException.ServerError(
                httpCode = code,
                detail = parsedMsg ?: "Unexpected response from ${provider.displayName} (HTTP $code)."
            )
        }
    }

    internal fun parseEmbeddedSseError(
        provider: AiProvider,
        root: JsonObject,
        cloudQuotaSnapshot: CloudQuotaServerSnapshot? = null
    ): GeminiApiException? {
        val topError = root["error"]?.takeUnless { it is JsonNull }
        val choiceError = if (topError == null) {
            root["choices"]
                ?.let { runCatching { it.jsonArray }.getOrNull() }
                ?.firstNotNullOfOrNull { elem ->
                    runCatching { elem.jsonObject }.getOrNull()
                        ?.get("error")
                        ?.takeUnless { it is JsonNull }
                }
        } else {
            null
        }
        val errElem = topError ?: choiceError ?: return null

        val errObj = runCatching { errElem.jsonObject }.getOrNull()
        val rawCode = errObj?.get("code")?.let { codeEl ->
            (codeEl as? JsonPrimitive)?.intOrNull
                ?: (codeEl as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        }
        val message = sanitizeErrorReason(
            extractErrorMessage(errElem)
                ?: "${provider.displayName} returned an error."
        )
        if (provider == AiProvider.CODEVEAN_CLOUD && rawCode in setOf(401, 429, 502, 503)) {
            return mapProviderHttpError(provider, rawCode!!, "", cloudQuotaSnapshot)
        }
        return when (rawCode) {
            401, 403 -> GeminiApiException.InvalidApiKey(rawCode, provider.displayName)
            429 -> GeminiApiException.RateLimited(message)
            else -> GeminiApiException.ServerError(
                httpCode = rawCode ?: 0,
                detail = message
            )
        }
    }

    private fun appendReasoningDetails(
        accumulator: MutableList<JsonElement>,
        incoming: JsonArray
    ) {
        for (elem in incoming) {
            val obj = runCatching { elem.jsonObject }.getOrNull()
            if (obj == null) {
                accumulator.add(elem)
                continue
            }
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val prevObj = accumulator.lastOrNull()?.let { runCatching { it.jsonObject }.getOrNull() }
            val sameGroup = prevObj != null &&
                (type == "reasoning.text" || type == "reasoning.summary") &&
                (prevObj["type"] as? JsonPrimitive)?.contentOrNull == type &&
                (prevObj["id"] as? JsonPrimitive)?.contentOrNull == (obj["id"] as? JsonPrimitive)?.contentOrNull &&
                (prevObj["index"] as? JsonPrimitive)?.intOrNull == (obj["index"] as? JsonPrimitive)?.intOrNull
            if (sameGroup) {
                val merged = buildJsonObject {
                    prevObj.forEach { (k, v) -> put(k, v) }
                    obj.forEach { (k, v) ->
                        when (k) {
                            "text", "summary" -> {
                                val prevStr = (prevObj[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
                                val nextStr = (v as? JsonPrimitive)?.contentOrNull.orEmpty()
                                put(k, prevStr + nextStr)
                            }
                            else -> if (v !is JsonNull) put(k, v)
                        }
                    }
                }
                accumulator[accumulator.lastIndex] = merged
            } else {
                accumulator.add(elem)
            }
        }
    }

    private fun extractErrorMessage(elem: JsonElement): String? = when (elem) {
        is JsonPrimitive -> elem.contentOrNull?.takeIf { it.isNotBlank() }
        is JsonObject -> {
            val baseMsg = (elem["message"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: (elem["error"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            val metadata = elem["metadata"]?.let { runCatching { it.jsonObject }.getOrNull() }
            val providerName = (metadata?.get("provider_name") as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() }
            val rawDetail = (metadata?.get("raw") as? JsonPrimitive)?.contentOrNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { raw ->
                    runCatching {
                        val parsedRaw = json.parseToJsonElement(raw).jsonObject
                        parsedRaw["error"]?.let(::extractErrorMessage)
                            ?: (parsedRaw["message"] as? JsonPrimitive)?.contentOrNull
                    }.getOrNull() ?: raw
                }
            when {
                !rawDetail.isNullOrBlank() && !providerName.isNullOrBlank() -> "$providerName: $rawDetail"
                !rawDetail.isNullOrBlank() -> rawDetail
                !baseMsg.isNullOrBlank() && !providerName.isNullOrBlank() && !baseMsg.contains(providerName, ignoreCase = true) ->
                    "$providerName: $baseMsg"
                else -> baseMsg
            }
        }
        else -> null
    }

    private fun sanitizeErrorReason(raw: String): String {
        val normalized = summarizeRawErrorMarkupIfNeeded(raw)
        return AdminDiagnosticsHelper
            .redactSensitiveTokens(normalized)
            .replace(GEMINI_KEY_REDACTION_REGEX, "[REDACTED]")
            .replace(SK_KEY_REDACTION_REGEX, "[REDACTED]")
            .replace(GITHUB_TOKEN_REDACTION_REGEX, "[REDACTED]")
            .replace(COPILOT_BRIDGE_TOKEN_REDACTION_REGEX, "[REDACTED]")
            .replace(BEARER_TOKEN_REDACTION_REGEX, "Bearer [REDACTED]")
            .replace(KEY_QUERY_PARAM_REDACTION_REGEX, "key=[REDACTED]")
            .take(240)
            .ifBlank { "Request error" }
    }

    private fun Flow<GeminiStreamEvent>.enforceStreamTimeouts(
        chunkIdleTimeoutMs: Long,
        turnTotalTimeoutMs: Long
    ): Flow<GeminiStreamEvent> = channelFlow {
        val safeIdleMs = chunkIdleTimeoutMs.coerceAtLeast(1L)
        val safeCeilingMs = turnTotalTimeoutMs.coerceAtLeast(safeIdleMs)
        val lastActivityMs = AtomicLong(System.currentTimeMillis())
        val timeoutException = AtomicReference<GeminiApiException?>(null)
        var collectorJob: Job? = null

        val idleJob = launch(start = CoroutineStart.LAZY) {
            val idleSec = (safeIdleMs / 1_000L).coerceAtLeast(1L)
            while (isActive) {
                val elapsed = System.currentTimeMillis() - lastActivityMs.get()
                val remaining = safeIdleMs - elapsed
                if (remaining <= 0L) {
                    val err = GeminiApiException.NetworkUnavailable(
                        "Response timed out after ${idleSec}s without data"
                    )
                    timeoutException.compareAndSet(null, err)
                    collectorJob?.cancel()
                    close(err)
                    break
                }
                delay(remaining.coerceAtLeast(1L))
            }
        }

        val ceilingJob = launch(start = CoroutineStart.LAZY) {
            val ceilingSec = (safeCeilingMs / 1_000L).coerceAtLeast(1L)
            delay(safeCeilingMs)
            val err = GeminiApiException.NetworkUnavailable(
                "AI turn exceeded ${ceilingSec}s limit"
            )
            timeoutException.compareAndSet(null, err)
            collectorJob?.cancel()
            close(err)
        }

        collectorJob = launch(start = CoroutineStart.LAZY) {
            try {
                collect { event ->
                    lastActivityMs.set(System.currentTimeMillis())
                    if (event !is GeminiStreamEvent.KeepAlive) {
                        send(event)
                    }
                }
                idleJob.cancel()
                ceilingJob.cancel()
                close()
            } catch (ce: CancellationException) {
                idleJob.cancel()
                ceilingJob.cancel()
                val timedOut = timeoutException.get()
                when {
                    timedOut != null -> close(timedOut)
                    ce is kotlinx.coroutines.TimeoutCancellationException -> close(ce)
                    else -> throw ce
                }
            } catch (t: Throwable) {
                idleJob.cancel()
                ceilingJob.cancel()
                close(timeoutException.get() ?: t)
            }
        }

        collectorJob.start()
        idleJob.start()
        ceilingJob.start()

        awaitClose {
            collectorJob.cancel()
            idleJob.cancel()
            ceilingJob.cancel()
        }
    }

    private fun Flow<GeminiStreamEvent>.sanitizeStreamOutput(
        provider: AiProvider
    ): Flow<GeminiStreamEvent> = flow {
        val sanitizer = StreamTextSanitizer(provider = provider)
        var flushed = false
        suspend fun flushRemaining() {
            if (flushed) return
            flushed = true
            val tail = sanitizer.finish()
            if (tail.isNotEmpty()) {
                emit(GeminiStreamEvent.TextChunk(tail))
            }
        }
        collect { event ->
            when (event) {
                is GeminiStreamEvent.TextChunk -> {
                    val cleanDelta = sanitizer.onTextChunk(event.text)
                    if (cleanDelta.isNotEmpty()) {
                        emit(GeminiStreamEvent.TextChunk(cleanDelta))
                    }
                }
                is GeminiStreamEvent.Completed -> {
                    flushRemaining()
                    emit(event)
                }
                else -> emit(event)
            }
        }
        flushRemaining()
    }

    private fun isChatCapableOpenAiModel(id: String): Boolean {
        val lower = id.lowercase()
        val excluded = listOf(
            "embedding", "whisper", "tts", "dall-e", "moderation",
            "babbage", "davinci", "realtime", "audio", "transcribe", "image"
        )
        if (excluded.any { it in lower }) return false
        return lower.startsWith("gpt-") ||
            lower.startsWith("o1") ||
            lower.startsWith("o3") ||
            lower.startsWith("o4") ||
            lower.startsWith("chatgpt-")
    }

    private fun defaultContextForModel(id: String): Int {
        val lower = id.lowercase()
        return when {
            "gemini" in lower || "gpt-4.1" in lower -> 1_048_576
            "claude" in lower || lower.startsWith("o3") || lower.startsWith("o4") -> 200_000
            else -> 128_000
        }
    }

    private fun modelPriority(provider: AiProvider, id: String): Int {
        val lower = id.lowercase()
        return when (provider) {
            AiProvider.OPENROUTER -> when {
                lower == "anthropic/claude-sonnet-4" -> 120
                lower == "anthropic/claude-opus-4" -> 115
                lower == "openai/gpt-4.1" -> 110
                lower == "google/gemini-2.5-pro" -> 108
                lower == "google/gemini-2.5-flash" -> 105
                lower.startsWith("anthropic/claude-3.7") || lower.startsWith("anthropic/claude-sonnet") -> 102
                lower.startsWith("deepseek/deepseek-chat") || lower.startsWith("deepseek/deepseek-r1") -> 98
                lower.startsWith("openai/o4") || lower.startsWith("openai/o3") -> 95
                lower.startsWith("anthropic/") -> 85
                lower.startsWith("openai/") -> 80
                lower.startsWith("google/") -> 78
                lower.startsWith("deepseek/") -> 75
                lower.startsWith("meta-llama/") -> 70
                lower.startsWith("qwen/") -> 68
                else -> 30
            }
            AiProvider.ANTHROPIC -> when {
                lower.startsWith("claude-sonnet-4") -> 120
                lower.startsWith("claude-opus-4") -> 115
                lower.startsWith("claude-3-7-sonnet") -> 105
                lower.startsWith("claude-3-5-sonnet") -> 95
                lower.startsWith("claude-3-5-haiku") -> 85
                else -> 50
            }
            AiProvider.OPENAI -> when {
                lower == "gpt-4.1" -> 120
                lower == "gpt-4.1-mini" -> 110
                lower == "o4-mini" -> 105
                lower == "o3" -> 100
                lower == "gpt-4o" -> 95
                lower.startsWith("gpt-4.1") -> 90
                lower.startsWith("gpt-4o") -> 80
                else -> 40
            }
            AiProvider.GITHUB_COPILOT -> if (lower == AiProvider.COPILOT_AUTO_MODEL_ID) 120 else 50
            AiProvider.CODEVEAN_CLOUD,
            AiProvider.GEMINI,
            AiProvider.CUSTOM_OPENAI -> 50
        }
    }

    private class MutableOpenAiToolCall(
        var id: String = "",
        var name: String = "",
        val argumentsBuffer: StringBuilder = StringBuilder(),
        var thoughtSignature: String? = null,
        var extraContent: JsonObject? = null
    )

    private class MutableAnthropicToolBlock(
        val id: String,
        val name: String,
        val initialInput: JsonObject? = null,
        val jsonBuffer: StringBuilder = StringBuilder()
    )

    private class MutableAnthropicThinkingBlock(
        val isRedacted: Boolean,
        val redactedData: String = "",
        val thinkingBuffer: StringBuilder = StringBuilder(),
        val signatureBuffer: StringBuilder = StringBuilder()
    )

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ANTHROPIC_VERSION = "2023-06-01"
        private const val OPENROUTER_REFERER = "https://codevean.app"
        private const val OPENROUTER_TITLE = "Codevean"

        private val GEMINI_KEY_REDACTION_REGEX = Regex("AIza[0-9A-Za-z_-]{10,}")
        private val SK_KEY_REDACTION_REGEX = Regex("sk-(or-|ant-|proj-)?[0-9A-Za-z_-]{10,}")
        private val GITHUB_TOKEN_REDACTION_REGEX = Regex("(?:github_pat_|gh[pousr]_)[0-9A-Za-z_]{10,}")
        private val COPILOT_BRIDGE_TOKEN_REDACTION_REGEX = Regex("cvb1[0-9A-Za-z._-]{8,}")
        private val BEARER_TOKEN_REDACTION_REGEX = Regex("Bearer\\s+[0-9A-Za-z._-]{10,}", RegexOption.IGNORE_CASE)
        private val KEY_QUERY_PARAM_REDACTION_REGEX = Regex("key=[^&\\s]+")

        internal const val CODEVEAN_CLOUD_401_MESSAGE =
            "Sign in with GitHub in Profile to use Codevean Cloud Beta."
        internal const val GITHUB_COPILOT_401_MESSAGE =
            "Sign in with GitHub Copilot in AI Brain to use Copilot models."
        internal const val GITHUB_COPILOT_SESSION_EXPIRED_MESSAGE =
            "GitHub Copilot session expired or unauthorized. Sign in again in AI Brain."
        internal const val CODEVEAN_CLOUD_429_MESSAGE =
            "Daily beta limit reached. Add your own Gemini or OpenRouter key in AI Brain."
        internal const val CODEVEAN_CLOUD_BUSY_MESSAGE =
            "Codevean Cloud Beta is temporarily busy — tap Retry or switch to a BYOK key."

        internal const val CODEVEAN_CLOUD_MAX_OUTPUT_FAST: Int = 1_536
        internal const val CODEVEAN_CLOUD_MAX_OUTPUT_AUTO: Int = 2_048
        internal const val CODEVEAN_CLOUD_MAX_OUTPUT_DEEP: Int = 3_072

        internal fun resolveCodeveanCloudMaxOutputTokens(modelId: String): Int =
            when (modelId.trim().lowercase(java.util.Locale.US)) {
                "fast" -> CODEVEAN_CLOUD_MAX_OUTPUT_FAST
                "deep" -> CODEVEAN_CLOUD_MAX_OUTPUT_DEEP
                else -> CODEVEAN_CLOUD_MAX_OUTPUT_AUTO
            }

        /**
         * Parses optional server-authoritative daily quota headers returned by the Codevean Cloud
         * Cloudflare Worker so all projects and devices stay synced to the exact server quota.
         */
        internal fun parseCloudQuotaHeaders(headers: Headers): CloudQuotaServerSnapshot? {
            val tokenLimit = headers["X-Codevean-Tokens-Limit"]?.trim()?.toIntOrNull()
                ?.takeIf { it >= 1_000 }
            val tokensRemaining = headers["X-Codevean-Tokens-Remaining"]?.trim()?.toIntOrNull()
                ?.coerceAtLeast(0)
            val usedTokens = headers["X-Codevean-Tokens-Used"]?.trim()?.toIntOrNull()
                ?.coerceAtLeast(0)
                ?: if (tokenLimit != null && tokensRemaining != null) {
                    (tokenLimit - tokensRemaining).coerceAtLeast(0)
                } else {
                    null
                }

            val requestLimit = (headers["X-Codevean-Requests-Limit"]
                ?: headers["X-RateLimit-Limit"])
                ?.trim()?.toIntOrNull()?.takeIf { it >= 1 }
            val requestsRemaining = (headers["X-Codevean-Requests-Remaining"]
                ?: headers["X-RateLimit-Remaining"])
                ?.trim()?.toIntOrNull()?.coerceAtLeast(0)
            val usedRequests = headers["X-Codevean-Requests-Used"]?.trim()?.toIntOrNull()
                ?.coerceAtLeast(0)
                ?: if (requestLimit != null && requestsRemaining != null) {
                    (requestLimit - requestsRemaining).coerceAtLeast(0)
                } else {
                    null
                }

            val rawReset = (headers["X-Codevean-Reset-At"]
                ?: headers["X-RateLimit-Reset"])?.trim()
            val resetAtEpochMs = parseQuotaResetEpochMs(rawReset)

            val snapshot = CloudQuotaServerSnapshot(
                usedTokens = usedTokens,
                tokenLimit = tokenLimit,
                usedRequests = usedRequests,
                requestLimit = requestLimit,
                resetAtEpochMs = resetAtEpochMs
            )
            return snapshot.takeIf { it.hasAnyMetric }
        }

        private fun parseQuotaResetEpochMs(raw: String?): Long? {
            if (raw.isNullOrBlank()) return null
            raw.toLongOrNull()?.let { numeric ->
                if (numeric <= 0L) return null
                // Treat 10-digit values as epoch seconds, 13-digit values as epoch milliseconds
                return if (numeric < 100_000_000_000L) numeric * 1_000L else numeric
            }
            return runCatching { Instant.parse(raw).toEpochMilli() }
                .recoverCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
                .getOrNull()
                ?.takeIf { it > 0L }
        }

        private val DRAFT_COMMIT_HASH_REGEX = Regex("""\b[0-9a-f]{7,40}\b""", RegexOption.IGNORE_CASE)
        private val DRAFT_PARENS_HASH_REGEX = Regex("""\s*\(([0-9a-f]{7,40})\)\s*""", RegexOption.IGNORE_CASE)
        private val DRAFT_WORKFLOW_REGEX = Regex("""(?i)\b[\w.-]*\.ya?ml\b|\.github/workflows/?[\w./-]*""")

        internal fun sanitizeReleaseNoteBullet(raw: String): String? {
            var cleaned = raw.trim()
                .removePrefix("-")
                .removePrefix("*")
                .removePrefix("•")
                .trim()
            if (cleaned.isEmpty()) return null
            cleaned = cleaned
                .replace(DRAFT_PARENS_HASH_REGEX, " ")
                .replace(DRAFT_COMMIT_HASH_REGEX, "")
                .replace(DRAFT_WORKFLOW_REGEX, "")
                .replace(Regex("""\s{2,}"""), " ")
                .trim()
                .trimEnd(':', ';')
                .trim()
            if (cleaned.length < 3) return null
            return cleaned
        }

        internal fun parseCopilotDraftReleaseNotes(rawContent: String): CopilotDraftReleaseNotes {
            val unfenced = rawContent.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val jsonCandidate = run {
                val start = unfenced.indexOf('{')
                val end = unfenced.lastIndexOf('}')
                if (start >= 0 && end > start) unfenced.substring(start, end + 1) else unfenced
            }
            val parsedObj = runCatching {
                SHARED_LENIENT_JSON.parseToJsonElement(jsonCandidate).jsonObject
            }.getOrNull()

            if (parsedObj != null) {
                val newItems = (parsedObj["whatsNew"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::sanitizeReleaseNoteBullet) }
                    ?.distinct()
                    ?.take(6)
                    .orEmpty()
                val fixedItems = (parsedObj["whatsFixed"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::sanitizeReleaseNoteBullet) }
                    ?.distinct()
                    ?.take(6)
                    .orEmpty()
                if (newItems.isNotEmpty() || fixedItems.isNotEmpty()) {
                    return CopilotDraftReleaseNotes(
                        whatsNew = newItems,
                        whatsFixed = fixedItems
                    )
                }
            }

            // Fallback: classify plain bullet lines if Copilot returned prose instead of strict JSON
            val fallbackBullets = rawContent.lineSequence()
                .mapNotNull(::sanitizeReleaseNoteBullet)
                .distinct()
                .take(8)
                .toList()
            val fixed = fallbackBullets.filter {
                val l = it.lowercase(java.util.Locale.US)
                l.startsWith("fix") || l.contains("bug") || l.contains("crash") || l.contains("resolv")
            }
            val added = fallbackBullets.filterNot { it in fixed }
            return CopilotDraftReleaseNotes(
                whatsNew = added,
                whatsFixed = if (fixed.isEmpty() && added.isEmpty()) {
                    listOf("General performance and stability improvements.")
                } else {
                    fixed
                }
            )
        }

        internal const val DEFAULT_CHUNK_IDLE_TIMEOUT_MS: Long = 150_000L
        internal const val DEFAULT_TURN_TOTAL_TIMEOUT_MS: Long = 300_000L
        internal const val MIN_STREAM_SOCKET_READ_TIMEOUT_MS: Long = 160_000L

        private val SHARED_LENIENT_JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private val BRIDGE_ERROR_REGEX = Regex(
            """(?is)\[Bridge\s+Error\s*:\s*([^\]\n]*)\]?"""
        )
        private val HTML_ERROR_TAG_START_REGEX = Regex(
            """(?is)^[\uFEFF\s]*(?:<!--[\s\S]*?-->[\s]*)*(?:<!DOCTYPE\s+html|<html\b)"""
        )
        private val HTML_GATEWAY_INDICATOR_REGEX = Regex(
            """(?is)(?:502\s+Bad\s+Gateway|503\s+Service\s+Unavailable|504\s+Gateway\s+Time(?:-?out)?|500\s+Internal\s+Server\s+Error|52[0-4]\s+[A-Za-z ]+|Cloudflare|</title>|</html>|</body>|</head>|<h1>\s*(?:50\d|52\d|403|404|429|Error))"""
        )
        private val EMBEDDED_HTML_ERROR_DOC_REGEX = Regex(
            """(?is)(?:<!DOCTYPE\s+html\b|<html\b)[\s\S]{0,600}?(?:502\s+Bad\s+Gateway|503\s+Service\s+Unavailable|504\s+Gateway|Cloudflare|nginx|</title>|</html>)"""
        )
        private val HTML_STATUS_TITLE_REGEX = Regex(
            """(?is)<(?:title|h1)[^>]*>\s*([^<]{3,120})\s*</(?:title|h1)>"""
        )
        private val HTTP_STATUS_LINE_REGEX = Regex(
            """(?i)\b(50[0234]|52[0-4]|429|403|404)\s+(Bad Gateway|Service Unavailable|Gateway Time(?:-?out)?|Internal Server Error|Too Many Requests|Forbidden|Not Found|Origin [A-Za-z ]+)\b"""
        )
        private val HTML_STRIP_TAG_REGEX = Regex("""<[^>]+>""")

        private val PAIRED_TOOL_WRAPPER_REGEXES = listOf(
            Regex("""(?is)<tool_call\b[^>]*>.*?</tool_call>"""),
            Regex("""(?is)<function_call\b[^>]*>.*?</function_call>"""),
            Regex("""(?is)<function_calls\b[^>]*>.*?</function_calls>"""),
            Regex("""(?is)<minimax:tool_call\b[^>]*>.*?</minimax:tool_call>"""),
            Regex("""(?is)<invoke\b[^>]*>.*?</invoke>"""),
            Regex("""(?is)<tool_response\b[^>]*>.*?</tool_response>"""),
            Regex("""(?is)<tool_output\b[^>]*>.*?</tool_output>"""),
            Regex("""(?is)<function=[^>]*>.*?</function>"""),
            Regex("""(?is)<\|tool_calls_section_begin\|>.*?<\|tool_calls_section_end\|>"""),
            Regex("""(?is)<\|tool_call_begin\|>.*?<\|tool_call_end\|>"""),
            Regex("""(?is)<｜tool▁calls▁begin｜>.*?<｜tool▁calls▁end｜>"""),
            Regex("""(?is)<｜tool▁call▁begin｜>.*?<｜tool▁call▁end｜>"""),
            Regex("""(?is)<\|call:[^>]*\|>.*?<\|/call\|>""")
        )

        private val SINGLETON_CONTROL_TOKEN_REGEX = Regex(
            """(?is)<\|(?:im_end|im_start|endoftext|eot_id|end|return)\|>(?:\s*(?:assistant|user|system)\b)?|<｜(?:end▁of▁sentence|begin▁of▁sentence)｜>|<\|start_header_id\|>.*?<\|end_header_id\|>"""
        )

        private val ORPHANED_WRAPPER_TOKEN_REGEX = Regex(
            """(?is)<\|(?:tool_calls_section_begin|tool_calls_section_end|tool_call_begin|tool_call_end)\|>|<｜(?:tool▁calls▁begin|tool▁calls▁end|tool▁call▁begin|tool▁call▁end)｜>|</?(?:tool_call|function_call|function_calls|minimax:tool_call|invoke|tool_response|tool_output)\b[^>]*>"""
        )

        private val UNCLOSED_TOOL_WRAPPER_START_REGEX = Regex(
            """(?is)(?:<tool_call\b|<function_call\b|<function_calls\b|<minimax:tool_call\b|<invoke(?:\s|>)|<tool_response\b|<tool_output\b|<function=|<\|tool_calls_section_begin\|>|<\|tool_call_begin\|>|<｜tool▁calls▁begin｜>|<｜tool▁call▁begin｜>|<\|call:)"""
        )

        private val STREAM_TRAILING_PREFIX_MARKERS = listOf(
            "<tool_call",
            "<function_call",
            "<function_calls",
            "<minimax:tool_call",
            "<invoke",
            "<tool_response",
            "<tool_output",
            "<function=",
            "<|",
            "<｜",
            "</tool_call>",
            "</function_call>",
            "</function_calls>",
            "</invoke>",
            "</minimax:tool_call>",
            "[Bridge Error:",
            "<!DOCTYPE html",
            "<html"
        )

        private val JSON_TOOL_WRAPPER_ALLOWED_KEYS = setOf(
            "id", "type", "name", "arguments", "parameters", "function", "tool_calls"
        )

        private fun summarizeRawErrorMarkupIfNeeded(raw: String): String {
            val bridgeMatch = BRIDGE_ERROR_REGEX.find(raw)
            if (bridgeMatch != null) {
                val detail = bridgeMatch.groupValues.getOrNull(1).orEmpty().trim()
                return if (detail.isNotEmpty()) {
                    "Bridge error: $detail"
                } else {
                    "Bridge upstream connection error"
                }
            }
            if (HTML_ERROR_TAG_START_REGEX.containsMatchIn(raw) || EMBEDDED_HTML_ERROR_DOC_REGEX.containsMatchIn(raw)) {
                return extractCleanHtmlErrorSummary(raw) ?: "Upstream server returned an HTML error page"
            }
            return raw
        }

        private fun extractCleanHtmlErrorSummary(raw: String): String? {
            val statusMatch = HTTP_STATUS_LINE_REGEX.find(raw)
            if (statusMatch != null) {
                return "${statusMatch.groupValues[1]} ${statusMatch.groupValues[2].trim()}"
            }
            val titleMatch = HTML_STATUS_TITLE_REGEX.find(raw)
            if (titleMatch != null) {
                val cleanTitle = titleMatch.groupValues[1]
                    .replace(HTML_STRIP_TAG_REGEX, " ")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                if (cleanTitle.isNotEmpty()) return cleanTitle
            }
            return null
        }

        private fun extractHttpStatusCode(raw: String): Int? {
            val match = HTTP_STATUS_LINE_REGEX.find(raw)
            return match?.groupValues?.getOrNull(1)?.toIntOrNull()
        }

        private fun isAmbiguousLeadingErrorPrefix(raw: String): Boolean {
            val trimmed = raw.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            if (trimmed.isEmpty() || trimmed.length > 512) return false
            val lower = trimmed.lowercase(java.util.Locale.US)
            return listOf("<!doctype html", "<html", "[bridge error:").any { marker ->
                marker.startsWith(lower) || lower.startsWith(marker)
            }
        }

        internal fun detectUpstreamErrorPayload(
            rawText: String,
            provider: AiProvider = AiProvider.CODEVEAN_CLOUD,
            streamFinished: Boolean = false,
            httpCodeHint: Int? = null
        ): GeminiApiException? {
            if (rawText.isBlank()) return null

            // Check outside markdown fenced code blocks so legitimate HTML/docs tutorials in ```html never trip
            val nonFencedText = extractNonFencedSegments(rawText)
            if (nonFencedText.isBlank()) return null

            val bridgeMatch = BRIDGE_ERROR_REGEX.find(nonFencedText)
            if (bridgeMatch != null) {
                val rawDetail = bridgeMatch.groupValues.getOrNull(1).orEmpty().trim()
                val cleanDetail = AdminDiagnosticsHelper.redactSensitiveTokens(rawDetail)
                    .replace(GEMINI_KEY_REDACTION_REGEX, "[REDACTED]")
                    .replace(SK_KEY_REDACTION_REGEX, "[REDACTED]")
                    .replace(GITHUB_TOKEN_REDACTION_REGEX, "[REDACTED]")
                    .replace(COPILOT_BRIDGE_TOKEN_REDACTION_REGEX, "[REDACTED]")
                    .replace(BEARER_TOKEN_REDACTION_REGEX, "Bearer [REDACTED]")
                    .take(200)
                val code = httpCodeHint ?: extractHttpStatusCode(rawDetail) ?: 502
                val msg = if (cleanDetail.isNotEmpty()) {
                    "${provider.displayName} bridge error: $cleanDetail"
                } else {
                    "${provider.displayName} bridge error. Tap Retry or try again shortly."
                }
                return GeminiApiException.ServerError(httpCode = code, detail = msg)
            }

            val trimmedStart = nonFencedText.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            val startsWithHtml = HTML_ERROR_TAG_START_REGEX.containsMatchIn(trimmedStart)
            val hasHtmlErrorDoc = (startsWithHtml && (streamFinished || HTML_GATEWAY_INDICATOR_REGEX.containsMatchIn(trimmedStart))) ||
                EMBEDDED_HTML_ERROR_DOC_REGEX.containsMatchIn(nonFencedText)
            if (hasHtmlErrorDoc) {
                val summary = extractCleanHtmlErrorSummary(nonFencedText)
                val code = httpCodeHint ?: extractHttpStatusCode(nonFencedText) ?: 502
                val detail = if (summary != null) {
                    "${provider.displayName} returned an upstream error ($summary)."
                } else {
                    "${provider.displayName} returned an upstream HTML error page (HTTP $code)."
                }
                return GeminiApiException.ServerError(httpCode = code, detail = detail)
            }

            return null
        }

        internal fun stripLeakedToolCallWrappers(
            rawText: String,
            stripUnclosedTrailing: Boolean = false
        ): String {
            if (rawText.isEmpty()) return rawText
            val segments = splitByCodeFences(rawText)
            val out = StringBuilder(rawText.length)
            for ((isFenced, segmentText) in segments) {
                if (isFenced) {
                    out.append(segmentText)
                    continue
                }
                var cleaned = segmentText
                for (regex in PAIRED_TOOL_WRAPPER_REGEXES) {
                    cleaned = regex.replace(cleaned, "")
                }
                cleaned = SINGLETON_CONTROL_TOKEN_REGEX.replace(cleaned, "")
                cleaned = stripStandaloneJsonToolCallWrappers(cleaned)
                if (stripUnclosedTrailing) {
                    val unclosedMatch = UNCLOSED_TOOL_WRAPPER_START_REGEX.find(cleaned)
                    if (unclosedMatch != null) {
                        cleaned = cleaned.substring(0, unclosedMatch.range.first)
                    }
                    cleaned = ORPHANED_WRAPPER_TOKEN_REGEX.replace(cleaned, "")
                    cleaned = stripUnclosedTrailingJsonToolCall(cleaned)
                }
                out.append(cleaned)
            }
            return out.toString()
        }

        private fun splitByCodeFences(text: String): List<Pair<Boolean, String>> {
            val result = mutableListOf<Pair<Boolean, String>>()
            val current = StringBuilder()
            var inFence = false
            var lineStart = 0
            while (lineStart < text.length) {
                val nlIdx = text.indexOf('\n', lineStart)
                val lineEnd = if (nlIdx == -1) text.length else nlIdx + 1
                val line = text.substring(lineStart, lineEnd)
                val trimmed = line.trim()
                if (trimmed.startsWith("```")) {
                    if (inFence) {
                        current.append(line)
                        result += true to current.toString()
                        current.setLength(0)
                        inFence = false
                    } else {
                        if (current.isNotEmpty()) {
                            result += false to current.toString()
                            current.setLength(0)
                        }
                        current.append(line)
                        inFence = true
                    }
                } else {
                    current.append(line)
                }
                lineStart = lineEnd
            }
            if (current.isNotEmpty()) {
                result += inFence to current.toString()
            }
            return result
        }

        private fun extractNonFencedSegments(text: String): String =
            splitByCodeFences(text)
                .filterNot { it.first }
                .joinToString("") { it.second }

        private fun isLeakedToolCallJsonObject(candidate: String): Boolean {
            val trimmed = candidate.trim()
            if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return false
            val obj = runCatching { SHARED_LENIENT_JSON.parseToJsonElement(trimmed).jsonObject }.getOrNull()
                ?: return false
            if (obj.keys.isEmpty() || !obj.keys.all { it in JSON_TOOL_WRAPPER_ALLOWED_KEYS }) {
                return false
            }
            if (obj["tool_calls"] is JsonArray) return true
            val typeStr = (obj["type"] as? JsonPrimitive)?.contentOrNull
            if (typeStr == "function" && obj["function"] is JsonObject) return true
            val nameStr = (obj["name"] as? JsonPrimitive)?.contentOrNull
            if (!nameStr.isNullOrBlank() && (obj["arguments"] != null || obj["parameters"] != null)) {
                return true
            }
            return false
        }

        private fun stripStandaloneJsonToolCallWrappers(text: String): String {
            if (!text.contains('{')) return text
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                val atTokenBoundary = i == 0 || text[i - 1].isWhitespace()
                if (ch == '{' && atTokenBoundary) {
                    val closeIdx = findMatchingJsonBrace(text, i)
                    if (closeIdx > i) {
                        val candidate = text.substring(i, closeIdx + 1)
                        val nextChar = text.getOrNull(closeIdx + 1)
                        val afterCloseOk = nextChar == null || (nextChar != ',' && nextChar != ':')
                        if (afterCloseOk && isLeakedToolCallJsonObject(candidate)) {
                            var skipEnd = closeIdx + 1
                            while (skipEnd < text.length && (text[skipEnd] == ' ' || text[skipEnd] == '\t' || text[skipEnd] == '\r')) {
                                skipEnd++
                            }
                            if (skipEnd < text.length && text[skipEnd] == '\n') {
                                skipEnd++
                            }
                            i = skipEnd
                            continue
                        }
                    }
                }
                out.append(ch)
                i++
            }
            return out.toString()
        }

        private fun stripUnclosedTrailingJsonToolCall(text: String): String {
            val unclosedStart = findUnclosedToolCallJsonStart(text) ?: return text
            return text.substring(0, unclosedStart)
        }

        private fun findUnclosedToolCallJsonStart(text: String): Int? {
            var idx = text.indexOf('{')
            while (idx >= 0) {
                val atTokenBoundary = idx == 0 || text[idx - 1].isWhitespace()
                if (atTokenBoundary) {
                    val closeIdx = findMatchingJsonBrace(text, idx)
                    if (closeIdx == -1) {
                        val tail = text.substring(idx).trimStart()
                        val looksLikeToolJson = tail == "{" ||
                            tail.startsWith("{\"tool_calls\"") ||
                            tail.startsWith("{\"name\"") ||
                            tail.startsWith("{\"type\"") ||
                            tail.startsWith("{\"function\"") ||
                            "{\"tool_calls\"".startsWith(tail) ||
                            "{\"name\"".startsWith(tail) ||
                            "{\"type\"".startsWith(tail) ||
                            "{\"function\"".startsWith(tail)
                        if (looksLikeToolJson) {
                            return idx
                        }
                    }
                }
                idx = text.indexOf('{', idx + 1)
            }
            return null
        }

        private fun findMatchingJsonBrace(text: String, openIndex: Int): Int {
            var depth = 0
            var inString = false
            var escaped = false
            for (i in openIndex until text.length) {
                val c = text[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                } else {
                    when (c) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) return i
                        }
                    }
                }
            }
            return -1
        }

        private fun computeSafeEmitEnd(text: String): Int {
            if (text.isEmpty()) return 0
            val segments = splitByCodeFences(text)
            var offset = 0
            for ((isFenced, segment) in segments) {
                if (isFenced) {
                    offset += segment.length
                    continue
                }
                val unclosedTag = UNCLOSED_TOOL_WRAPPER_START_REGEX.find(segment)
                if (unclosedTag != null) {
                    return offset + unclosedTag.range.first
                }
                val unclosedJson = findUnclosedToolCallJsonStart(segment)
                if (unclosedJson != null) {
                    return offset + unclosedJson
                }
                val partialIdx = findTrailingPartialMarkerIndex(segment)
                if (partialIdx != -1) {
                    return offset + partialIdx
                }
                offset += segment.length
            }
            return text.length
        }

        private fun findTrailingPartialMarkerIndex(segment: String): Int {
            val scanStart = (segment.length - 32).coerceAtLeast(0)
            for (idx in scanStart until segment.length) {
                val ch = segment[idx]
                if (ch != '<' && ch != '[') continue
                val tail = segment.substring(idx)
                val tailLower = tail.lowercase(java.util.Locale.US)
                if (tailLower.startsWith("<|") || tailLower.startsWith("<｜")) {
                    if (!tail.contains("|>") && !tail.contains("｜>")) {
                        return idx
                    }
                }
                if (STREAM_TRAILING_PREFIX_MARKERS.any { marker ->
                        val mLower = marker.lowercase(java.util.Locale.US)
                        mLower.startsWith(tailLower)
                    }
                ) {
                    return idx
                }
            }
            return -1
        }

        private class StreamTextSanitizer(
            private val provider: AiProvider
        ) {
            private val rawBuffer = StringBuilder()
            private var emittedText = ""

            fun onTextChunk(delta: String): String {
                if (delta.isEmpty()) return ""
                rawBuffer.append(delta)
                val raw = rawBuffer.toString()

                detectUpstreamErrorPayload(raw, provider)?.let { throw it }

                if (emittedText.isEmpty() && isAmbiguousLeadingErrorPrefix(raw)) {
                    return ""
                }

                val cleaned = stripLeakedToolCallWrappers(raw, stripUnclosedTrailing = false)
                val safeEnd = computeSafeEmitEnd(cleaned)
                if (safeEnd <= emittedText.length) {
                    return ""
                }
                val nextEmitted = cleaned.substring(0, safeEnd)
                val outDelta = if (nextEmitted.startsWith(emittedText)) {
                    nextEmitted.substring(emittedText.length)
                } else {
                    nextEmitted.substring(emittedText.length.coerceAtMost(nextEmitted.length))
                }
                emittedText = nextEmitted
                return outDelta
            }

            fun finish(): String {
                val raw = rawBuffer.toString()
                if (raw.isEmpty()) return ""
                detectUpstreamErrorPayload(raw, provider, streamFinished = true)?.let { throw it }
                val cleaned = stripLeakedToolCallWrappers(raw, stripUnclosedTrailing = true)
                if (cleaned.length <= emittedText.length) return ""
                val outDelta = if (cleaned.startsWith(emittedText)) {
                    cleaned.substring(emittedText.length)
                } else {
                    ""
                }
                emittedText = cleaned
                return outDelta
            }
        }

        internal fun forTesting(
            secrets: Map<String, String>,
            okHttpClient: OkHttpClient,
            codeveanCloudBaseUrl: String? = null,
            copilotBridgeBaseUrl: String? = null,
            onUnauthorizedSilentRefresh: (suspend (AiProvider) -> Boolean)? = null,
            chunkIdleTimeoutMs: Long = DEFAULT_CHUNK_IDLE_TIMEOUT_MS,
            turnTotalTimeoutMs: Long = DEFAULT_TURN_TOTAL_TIMEOUT_MS
        ): MultiProviderAiClient {
            val readSecret: suspend (String) -> String? = { key -> secrets[key] }
            return MultiProviderAiClient(
                secretLookup = readSecret,
                geminiApiClient = null,
                okHttpClient = okHttpClient,
                codeveanCloudBaseUrlOverride = codeveanCloudBaseUrl,
                copilotBridgeBaseUrlOverride = copilotBridgeBaseUrl,
                onUnauthorizedSilentRefresh = onUnauthorizedSilentRefresh,
                chunkIdleTimeoutMs = chunkIdleTimeoutMs,
                turnTotalTimeoutMs = turnTotalTimeoutMs
            )
        }

        internal fun forTestingDynamic(
            secretLookup: suspend (String) -> String?,
            okHttpClient: OkHttpClient,
            codeveanCloudBaseUrl: String? = null,
            copilotBridgeBaseUrl: String? = null,
            onUnauthorizedSilentRefresh: (suspend (AiProvider) -> Boolean)? = null,
            chunkIdleTimeoutMs: Long = DEFAULT_CHUNK_IDLE_TIMEOUT_MS,
            turnTotalTimeoutMs: Long = DEFAULT_TURN_TOTAL_TIMEOUT_MS
        ): MultiProviderAiClient = MultiProviderAiClient(
            secretLookup = secretLookup,
            geminiApiClient = null,
            okHttpClient = okHttpClient,
            codeveanCloudBaseUrlOverride = codeveanCloudBaseUrl,
            copilotBridgeBaseUrlOverride = copilotBridgeBaseUrl,
            onUnauthorizedSilentRefresh = onUnauthorizedSilentRefresh,
            chunkIdleTimeoutMs = chunkIdleTimeoutMs,
            turnTotalTimeoutMs = turnTotalTimeoutMs
        )
    }
}

@Serializable
data class CopilotDraftReleaseNotes(
    val whatsNew: List<String> = emptyList(),
    val whatsFixed: List<String> = emptyList()
)
