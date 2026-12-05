package com.example.core.data.remote

import com.example.core.data.security.SecretVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException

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
class MultiProviderAiClient(
    private val secretVault: SecretVault,
    private val geminiApiClient: GeminiApiClient,
    private val okHttpClient: OkHttpClient = GeminiApiClient.defaultOkHttpClient()
) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun streamGenerateContent(
        provider: AiProvider,
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        customBaseUrl: String? = null,
        enableThinking: Boolean = true
    ): Flow<GeminiStreamEvent> = when (provider) {
        AiProvider.GEMINI -> geminiApiClient.streamGenerateContent(
            modelId = modelId,
            requestPayload = requestPayload,
            enableThinking = enableThinking
        )
        AiProvider.ANTHROPIC -> streamAnthropicMessages(modelId, requestPayload, enableThinking)
        AiProvider.OPENROUTER,
        AiProvider.OPENAI,
        AiProvider.CUSTOM_OPENAI -> streamOpenAiCompatible(
            provider = provider,
            modelId = modelId,
            requestPayload = requestPayload,
            customBaseUrl = customBaseUrl,
            enableThinking = enableThinking
        )
    }

    suspend fun fetchAvailableModels(
        provider: AiProvider,
        customBaseUrl: String? = null
    ): Result<List<GeminiModelDescriptor>> = when (provider) {
        AiProvider.GEMINI -> geminiApiClient.fetchAvailableModels()
        AiProvider.ANTHROPIC -> fetchAnthropicModels()
        AiProvider.OPENROUTER,
        AiProvider.OPENAI,
        AiProvider.CUSTOM_OPENAI -> fetchOpenAiCompatibleModels(provider, customBaseUrl)
    }

    // -------------------------------------------------------------------------
    // OpenRouter / OpenAI / Custom OpenAI-compatible SSE Streaming
    // -------------------------------------------------------------------------

    private fun streamOpenAiCompatible(
        provider: AiProvider,
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        customBaseUrl: String?,
        enableThinking: Boolean
    ): Flow<GeminiStreamEvent> = callbackFlow {
        val apiKey = secretVault.getSecret(provider.vaultKey)?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            close(GeminiApiException.MissingProviderApiKey(provider.displayName))
            return@callbackFlow
        }

        val baseUrl = resolveBaseUrl(provider, customBaseUrl)
            ?: run {
                close(
                    GeminiApiException.ServerError(
                        httpCode = 0,
                        detail = "Invalid base URL. Use an https:// endpoint (or http://localhost for local servers)."
                    )
                )
                return@callbackFlow
            }

        val normalizedModel = modelId.trim().ifEmpty { provider.defaultModelId }
        val payloadJson = buildOpenAiChatPayload(
            provider = provider,
            modelId = normalizedModel,
            requestPayload = requestPayload
        )

        val requestBuilder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")
            .post(payloadJson.toString().toRequestBody(JSON_MEDIA_TYPE))

        if (provider == AiProvider.OPENROUTER) {
            requestBuilder
                .header("HTTP-Referer", OPENROUTER_REFERER)
                .header("X-Title", OPENROUTER_TITLE)
        }

        val pendingToolCalls = linkedMapOf<Int, MutableOpenAiToolCall>()
        var emittedToolCalls = false
        var lastFinishReason: String? = null

        fun flushToolCallsOnce() {
            if (emittedToolCalls || pendingToolCalls.isEmpty()) return
            emittedToolCalls = true
            pendingToolCalls.entries.sortedBy { it.key }.forEach { (idx, acc) ->
                val fnName = acc.name.trim()
                if (fnName.isNotEmpty()) {
                    val parsedArgs = parseToolArgsJsonObject(acc.argumentsBuffer.toString())
                    trySend(
                        GeminiStreamEvent.FunctionCallReceived(
                            GeminiFunctionCall(
                                name = fnName,
                                args = parsedArgs,
                                callId = acc.id.ifBlank { "call_$idx" }
                            )
                        )
                    )
                }
            }
        }

        val eventSource = EventSources.createFactory(okHttpClient).newEventSource(
            requestBuilder.build(),
            object : EventSourceListener() {
                override fun onEvent(
                    eventSource: EventSource,
                    id: String?,
                    type: String?,
                    data: String
                ) {
                    val payload = data.trim()
                    if (payload.isEmpty()) return
                    if (payload == "[DONE]") {
                        flushToolCallsOnce()
                        return
                    }

                    val root = runCatching { json.parseToJsonElement(payload).jsonObject }
                        .getOrNull() ?: return

                    // Some OpenAI-compatible routers stream mid-stream error objects
                    root["error"]?.let { errElem ->
                        val msg = extractErrorMessage(errElem)
                            ?: "${provider.displayName} returned an error."
                        close(GeminiApiException.ServerError(0, sanitizeErrorReason(msg)))
                        eventSource.cancel()
                        return
                    }

                    // Extract usage if present
                    root["usage"]?.let { usageElem ->
                        runCatching { usageElem.jsonObject }.getOrNull()?.let { u ->
                            val prompt = u["prompt_tokens"]?.jsonPrimitive?.intOrNull ?: 0
                            val completion = u["completion_tokens"]?.jsonPrimitive?.intOrNull ?: 0
                            val total = u["total_tokens"]?.jsonPrimitive?.intOrNull
                                ?: (prompt + completion)
                            if (total > 0) {
                                trySend(
                                    GeminiStreamEvent.UsageUpdated(
                                        promptTokens = prompt,
                                        candidatesTokens = completion,
                                        totalTokens = total
                                    )
                                )
                            }
                        }
                    }

                    val choices = root["choices"]?.let { runCatching { it.jsonArray }.getOrNull() }
                        ?: return
                    for (choiceElem in choices) {
                        val choice = runCatching { choiceElem.jsonObject }.getOrNull() ?: continue
                        val finish = choice["finish_reason"]?.jsonPrimitive?.contentOrNull
                        if (!finish.isNullOrBlank()) {
                            lastFinishReason = finish
                        }

                        val delta = choice["delta"]?.let { runCatching { it.jsonObject }.getOrNull() }
                            ?: continue

                        if (enableThinking) {
                            val reasoningDelta = delta["reasoning_content"]?.jsonPrimitive?.contentOrNull
                                ?: delta["reasoning"]?.jsonPrimitive?.contentOrNull
                            if (!reasoningDelta.isNullOrEmpty()) {
                                trySend(GeminiStreamEvent.ThoughtChunk(reasoningDelta))
                            }
                        }

                        val textDelta = delta["content"]?.jsonPrimitive?.contentOrNull
                        if (!textDelta.isNullOrEmpty()) {
                            trySend(GeminiStreamEvent.TextChunk(textDelta))
                        }

                        val toolCalls = delta["tool_calls"]
                            ?.let { runCatching { it.jsonArray }.getOrNull() }
                        if (toolCalls != null) {
                            for (tcElem in toolCalls) {
                                val tc = runCatching { tcElem.jsonObject }.getOrNull() ?: continue
                                val index = tc["index"]?.jsonPrimitive?.intOrNull
                                    ?: pendingToolCalls.size
                                val acc = pendingToolCalls.getOrPut(index) { MutableOpenAiToolCall() }
                                tc["id"]?.jsonPrimitive?.contentOrNull
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let { acc.id = it }
                                val fn = tc["function"]?.let { runCatching { it.jsonObject }.getOrNull() }
                                fn?.get("name")?.jsonPrimitive?.contentOrNull
                                    ?.takeIf { it.isNotBlank() }
                                    ?.let { acc.name += it }
                                fn?.get("arguments")?.jsonPrimitive?.contentOrNull
                                    ?.let { acc.argumentsBuffer.append(it) }
                            }
                        }
                    }
                }

                override fun onClosed(eventSource: EventSource) {
                    flushToolCallsOnce()
                    trySend(GeminiStreamEvent.Completed(lastFinishReason))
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
                        response.close()
                        close(mapProviderHttpError(provider, code, rawError))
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
                    } else {
                        flushToolCallsOnce()
                        trySend(GeminiStreamEvent.Completed(lastFinishReason))
                        close()
                    }
                }
            }
        )

        awaitClose { eventSource.cancel() }
    }.flowOn(Dispatchers.IO)

    private suspend fun fetchOpenAiCompatibleModels(
        provider: AiProvider,
        customBaseUrl: String?
    ): Result<List<GeminiModelDescriptor>> = withContext(Dispatchers.IO) {
        val apiKey = secretVault.getSecret(provider.vaultKey)?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(
                GeminiApiException.MissingProviderApiKey(provider.displayName)
            )
        }
        val baseUrl = resolveBaseUrl(provider, customBaseUrl)
            ?: return@withContext Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = "Invalid base URL. Enter an https:// API endpoint."
                )
            )

        val requestBuilder = Request.Builder()
            .url("$baseUrl/models")
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .get()

        if (provider == AiProvider.OPENROUTER) {
            requestBuilder
                .header("HTTP-Referer", OPENROUTER_REFERER)
                .header("X-Title", OPENROUTER_TITLE)
        }

        try {
            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        mapProviderHttpError(provider, response.code, rawBody)
                    )
                }

                val root = json.parseToJsonElement(rawBody).jsonObject
                val dataArray = root["data"]?.let { runCatching { it.jsonArray }.getOrNull() }
                    ?: JsonArray(emptyList())

                val models = dataArray.mapNotNull { elem ->
                    val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (id.isEmpty()) return@mapNotNull null
                    if (provider == AiProvider.OPENAI && !isChatCapableOpenAiModel(id)) {
                        return@mapNotNull null
                    }
                    val displayName = obj["name"]?.jsonPrimitive?.contentOrNull
                        ?.trim()
                        ?.ifEmpty { id }
                        ?: id
                    val ctx = obj["context_length"]?.jsonPrimitive?.intOrNull
                        ?: obj["top_provider"]?.let {
                            runCatching {
                                it.jsonObject["context_length"]?.jsonPrimitive?.intOrNull
                            }.getOrNull()
                        }
                        ?: defaultContextForModel(id)
                    val description = obj["description"]?.jsonPrimitive?.contentOrNull
                        ?.trim()
                        ?.replace("\n", " ")
                        ?.take(120)
                        .orEmpty()

                    GeminiModelDescriptor(
                        id = id,
                        displayName = displayName,
                        contextWindowTokens = ctx.coerceAtLeast(16_000),
                        description = description.ifEmpty { id }
                    )
                }
                    .sortedWith(
                        compareByDescending<GeminiModelDescriptor> { modelPriority(provider, it.id) }
                            .thenBy { it.displayName.lowercase() }
                    )
                    .distinctBy { it.id }

                Result.success(models)
            }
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

    // -------------------------------------------------------------------------
    // Anthropic Claude Messages API Native SSE Streaming
    // -------------------------------------------------------------------------

    private fun streamAnthropicMessages(
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        enableThinking: Boolean
    ): Flow<GeminiStreamEvent> = callbackFlow {
        val apiKey = secretVault.getSecret(AiProvider.ANTHROPIC.vaultKey)?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            close(GeminiApiException.MissingProviderApiKey(AiProvider.ANTHROPIC.displayName))
            return@callbackFlow
        }

        val normalizedModel = modelId.trim().ifEmpty { AiProvider.ANTHROPIC.defaultModelId }
        val payloadJson = buildAnthropicPayload(
            modelId = normalizedModel,
            requestPayload = requestPayload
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
        var inputTokens = 0
        var outputTokens = 0
        var lastStopReason: String? = null

        val eventSource = EventSources.createFactory(okHttpClient).newEventSource(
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

                    val root = runCatching { json.parseToJsonElement(payload).jsonObject }
                        .getOrNull() ?: return
                    val eventType = type?.takeIf { it.isNotBlank() }
                        ?: root["type"]?.jsonPrimitive?.contentOrNull.orEmpty()

                    when (eventType) {
                        "message_start" -> {
                            val usage = root["message"]
                                ?.let { runCatching { it.jsonObject["usage"]?.jsonObject }.getOrNull() }
                            inputTokens = usage?.get("input_tokens")?.jsonPrimitive?.intOrNull ?: inputTokens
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
                            val index = root["index"]?.jsonPrimitive?.intOrNull ?: return
                            val block = root["content_block"]
                                ?.let { runCatching { it.jsonObject }.getOrNull() } ?: return
                            val blockType = block["type"]?.jsonPrimitive?.contentOrNull
                            if (blockType == "tool_use") {
                                val toolId = block["id"]?.jsonPrimitive?.contentOrNull
                                    .orEmpty()
                                    .ifBlank { "toolu_$index" }
                                val toolName = block["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val initialInput = block["input"]
                                    ?.let { runCatching { it.jsonObject }.getOrNull() }
                                activeToolBlocks[index] = MutableAnthropicToolBlock(
                                    id = toolId,
                                    name = toolName,
                                    initialInput = initialInput
                                )
                            }
                        }

                        "content_block_delta" -> {
                            val index = root["index"]?.jsonPrimitive?.intOrNull
                            val delta = root["delta"]
                                ?.let { runCatching { it.jsonObject }.getOrNull() } ?: return
                            when (delta["type"]?.jsonPrimitive?.contentOrNull) {
                                "thinking_delta" -> {
                                    if (enableThinking) {
                                        val thinking = delta["thinking"]?.jsonPrimitive?.contentOrNull
                                        if (!thinking.isNullOrEmpty()) {
                                            trySend(GeminiStreamEvent.ThoughtChunk(thinking))
                                        }
                                    }
                                }
                                "text_delta" -> {
                                    val text = delta["text"]?.jsonPrimitive?.contentOrNull
                                    if (!text.isNullOrEmpty()) {
                                        trySend(GeminiStreamEvent.TextChunk(text))
                                    }
                                }
                                "input_json_delta" -> {
                                    val partial = delta["partial_json"]?.jsonPrimitive?.contentOrNull
                                    if (index != null && !partial.isNullOrEmpty()) {
                                        activeToolBlocks[index]?.jsonBuffer?.append(partial)
                                    }
                                }
                            }
                        }

                        "content_block_stop" -> {
                            val index = root["index"]?.jsonPrimitive?.intOrNull ?: return
                            val toolBlock = activeToolBlocks.remove(index) ?: return
                            if (toolBlock.name.isNotBlank()) {
                                val rawArgs = toolBlock.jsonBuffer.toString().trim()
                                val args = if (rawArgs.isNotEmpty()) {
                                    parseToolArgsJsonObject(rawArgs)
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
                            delta?.get("stop_reason")?.jsonPrimitive?.contentOrNull
                                ?.takeIf { it.isNotBlank() }
                                ?.let { lastStopReason = it }

                            val usage = root["usage"]
                                ?.let { runCatching { it.jsonObject }.getOrNull() }
                            outputTokens = usage?.get("output_tokens")?.jsonPrimitive?.intOrNull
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

                        "error" -> {
                            val msg = root["error"]?.let(::extractErrorMessage)
                                ?: "Anthropic streaming error."
                            close(GeminiApiException.ServerError(0, sanitizeErrorReason(msg)))
                            eventSource.cancel()
                        }
                    }
                }

                override fun onClosed(eventSource: EventSource) {
                    trySend(GeminiStreamEvent.Completed(lastStopReason))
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
                        response.close()
                        close(mapProviderHttpError(AiProvider.ANTHROPIC, code, rawError))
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
                    } else {
                        trySend(GeminiStreamEvent.Completed(lastStopReason))
                        close()
                    }
                }
            }
        )

        awaitClose { eventSource.cancel() }
    }.flowOn(Dispatchers.IO)

    private suspend fun fetchAnthropicModels(): Result<List<GeminiModelDescriptor>> =
        withContext(Dispatchers.IO) {
            val apiKey = secretVault.getSecret(AiProvider.ANTHROPIC.vaultKey)?.trim().orEmpty()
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
                okHttpClient.newCall(request).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            mapProviderHttpError(AiProvider.ANTHROPIC, response.code, rawBody)
                        )
                    }
                    val root = json.parseToJsonElement(rawBody).jsonObject
                    val data = root["data"]?.let { runCatching { it.jsonArray }.getOrNull() }
                        ?: JsonArray(emptyList())
                    val models = data.mapNotNull { elem ->
                        val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
                        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        if (id.isEmpty()) return@mapNotNull null
                        val name = obj["display_name"]?.jsonPrimitive?.contentOrNull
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
                        detail = sanitizeErrorReason(e.message ?: "Failed to parse Anthropic models")
                    )
                )
            }
        }

    // -------------------------------------------------------------------------
    // Wire Payload Translators (Gemini Canonical Request -> OpenAI / Anthropic)
    // -------------------------------------------------------------------------

    private fun buildOpenAiChatPayload(
        provider: AiProvider,
        modelId: String,
        requestPayload: GeminiGenerateRequest
    ): JsonObject {
        val callIdQueue = ArrayDeque<String>()
        var syntheticCounter = 0

        val messages = buildJsonArray {
            val sysText = requestPayload.systemInstruction?.parts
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
                val textBody = content.parts
                    .mapNotNull { it.text }
                    .joinToString("\n")
                    .trim()
                val functionCalls = content.parts.mapNotNull { it.functionCall }
                val functionResponses = content.parts.mapNotNull { it.functionResponse }

                when {
                    functionResponses.isNotEmpty() -> {
                        functionResponses.forEach { resp ->
                            val resolvedCallId = resp.callId
                                ?.takeIf { it.isNotBlank() }
                                ?: callIdQueue.removeFirstOrNull()
                                ?: "call_resp_${syntheticCounter++}"
                            add(
                                buildJsonObject {
                                    put("role", "tool")
                                    put("tool_call_id", resolvedCallId)
                                    put("content", resp.response.toString())
                                }
                            )
                        }
                    }

                    content.role == "model" -> {
                        add(
                            buildJsonObject {
                                put("role", "assistant")
                                if (textBody.isNotEmpty()) {
                                    put("content", textBody)
                                } else if (functionCalls.isEmpty()) {
                                    put("content", "")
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
                        if (inlineImages.isNotEmpty()) {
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

        return buildJsonObject {
            put("model", modelId)
            put("messages", messages)
            put("stream", true)
            if (provider == AiProvider.OPENAI || provider == AiProvider.OPENROUTER) {
                put(
                    "stream_options",
                    buildJsonObject {
                        put("include_usage", true)
                    }
                )
            }
            val isReasoningModel = modelId.startsWith("o1") ||
                modelId.startsWith("o3") ||
                modelId.startsWith("o4") ||
                modelId.contains("/o1") ||
                modelId.contains("/o3") ||
                modelId.contains("/o4")
            if (!isReasoningModel) {
                requestPayload.generationConfig?.temperature?.let { put("temperature", it) }
            }
            requestPayload.generationConfig?.maxOutputTokens?.let { maxTokens ->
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

    private fun buildAnthropicPayload(
        modelId: String,
        requestPayload: GeminiGenerateRequest
    ): JsonObject {
        val toolUseIdQueue = ArrayDeque<String>()
        var syntheticCounter = 0

        val sysText = requestPayload.systemInstruction?.parts
            ?.mapNotNull { it.text }
            ?.joinToString("\n")
            ?.trim()
            .orEmpty()

        val messages = buildJsonArray {
            requestPayload.contents.forEach { content ->
                val textBody = content.parts
                    .mapNotNull { it.text }
                    .joinToString("\n")
                    .trim()
                val functionCalls = content.parts.mapNotNull { it.functionCall }
                val functionResponses = content.parts.mapNotNull { it.functionResponse }

                when {
                    functionResponses.isNotEmpty() -> {
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put(
                                    "content",
                                    buildJsonArray {
                                        functionResponses.forEach { resp ->
                                            val resolvedId = resp.callId
                                                ?.takeIf { it.isNotBlank() }
                                                ?: toolUseIdQueue.removeFirstOrNull()
                                                ?: "toolu_resp_${syntheticCounter++}"
                                            add(
                                                buildJsonObject {
                                                    put("type", "tool_result")
                                                    put("tool_use_id", resolvedId)
                                                    put("content", resp.response.toString())
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                        )
                    }

                    content.role == "model" -> {
                        val blocks = buildJsonArray {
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
                        if (blocks.isNotEmpty()) {
                            add(
                                buildJsonObject {
                                    put("role", "assistant")
                                    put("content", blocks)
                                }
                            )
                        }
                    }

                    else -> {
                        val inlineImages = content.parts
                            .mapNotNull { it.inlineData }
                            .filter { it.mimeType.startsWith("image/", ignoreCase = true) }
                        if (inlineImages.isNotEmpty()) {
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    put(
                                        "content",
                                        buildJsonArray {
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
                                            if (textBody.isNotEmpty()) {
                                                add(
                                                    buildJsonObject {
                                                        put("type", "text")
                                                        put("text", textBody)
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

        return buildJsonObject {
            put("model", modelId)
            put("max_tokens", requestPayload.generationConfig?.maxOutputTokens ?: 8192)
            requestPayload.generationConfig?.temperature?.let { put("temperature", it) }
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

    private fun resolveBaseUrl(provider: AiProvider, customBaseUrl: String?): String? {
        val raw = if (provider.requiresCustomBaseUrl) {
            customBaseUrl?.trim().orEmpty().ifEmpty { provider.defaultBaseUrl }
        } else {
            provider.defaultBaseUrl
        }
        val cleaned = raw.trimEnd('/')
        val isHttps = cleaned.startsWith("https://", ignoreCase = true)
        val isLocalHttp = cleaned.startsWith("http://localhost", ignoreCase = true) ||
            cleaned.startsWith("http://127.0.0.1", ignoreCase = true) ||
            cleaned.startsWith("http://10.0.2.2", ignoreCase = true) ||
            cleaned.startsWith("http://192.168.", ignoreCase = true)
        return if (isHttps || isLocalHttp) cleaned else null
    }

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

    private fun parseToolArgsJsonObject(raw: String): JsonObject {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return JsonObject(emptyMap())
        return runCatching {
            json.parseToJsonElement(trimmed).jsonObject
        }.getOrElse {
            JsonObject(emptyMap())
        }
    }

    private fun mapProviderHttpError(
        provider: AiProvider,
        code: Int,
        rawBody: String
    ): GeminiApiException {
        val parsedMsg = runCatching {
            val root = json.parseToJsonElement(rawBody).jsonObject
            root["error"]?.let(::extractErrorMessage)
                ?: root["message"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.let(::sanitizeErrorReason)

        return when (code) {
            401, 403 -> GeminiApiException.InvalidApiKey(code, provider.displayName)
            429 -> GeminiApiException.RateLimited(parsedMsg)
            else -> GeminiApiException.ServerError(
                httpCode = code,
                detail = parsedMsg ?: "Unexpected response from ${provider.displayName} (HTTP $code)."
            )
        }
    }

    private fun extractErrorMessage(elem: JsonElement): String? = when (elem) {
        is JsonPrimitive -> elem.contentOrNull
        is JsonObject -> elem["message"]?.jsonPrimitive?.contentOrNull
            ?: elem["error"]?.jsonPrimitive?.contentOrNull
        else -> null
    }

    private fun sanitizeErrorReason(raw: String): String = raw
        .replace(Regex("AIza[0-9A-Za-z_-]{10,}"), "[REDACTED]")
        .replace(Regex("sk-(or-|ant-|proj-)?[0-9A-Za-z_-]{10,}"), "[REDACTED]")
        .replace(Regex("Bearer\\s+[0-9A-Za-z._-]{10,}", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
        .replace(Regex("key=[^&\\s]+"), "key=[REDACTED]")
        .take(240)
        .ifBlank { "Request error" }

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
            else -> 50
        }
    }

    private class MutableOpenAiToolCall(
        var id: String = "",
        var name: String = "",
        val argumentsBuffer: StringBuilder = StringBuilder()
    )

    private class MutableAnthropicToolBlock(
        val id: String,
        val name: String,
        val initialInput: JsonObject? = null,
        val jsonBuffer: StringBuilder = StringBuilder()
    )

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ANTHROPIC_VERSION = "2023-06-01"
        private const val OPENROUTER_REFERER = "https://codevean.app"
        private const val OPENROUTER_TITLE = "Codevean"
    }
}
