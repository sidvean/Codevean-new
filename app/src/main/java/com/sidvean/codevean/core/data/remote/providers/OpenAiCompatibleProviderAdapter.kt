package com.sidvean.codevean.core.data.remote.providers

import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.GeminiFunctionCall
import com.sidvean.codevean.core.data.remote.GeminiGenerateRequest
import com.sidvean.codevean.core.data.remote.GeminiModelDescriptor
import com.sidvean.codevean.core.data.remote.GeminiStreamEvent
import com.sidvean.codevean.core.data.remote.ModelCapabilities
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.remote.StreamRetryPolicy
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

internal class OpenAiCompatibleProviderAdapter(
    private val client: MultiProviderAiClient
) {
    fun streamChatCompletions(
        provider: AiProvider,
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        customBaseUrl: String?,
        enableThinking: Boolean,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD,
        sessionId: String? = null
    ): Flow<GeminiStreamEvent> = flow {
        val apiKey = client.resolveBearerToken(provider)
        if (apiKey.isEmpty()) {
            when (provider) {
                AiProvider.CODEVEAN_CLOUD -> throw GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = MultiProviderAiClient.CODEVEAN_CLOUD_401_MESSAGE
                )
                AiProvider.GITHUB_COPILOT -> throw GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = MultiProviderAiClient.GITHUB_COPILOT_401_MESSAGE
                )
                AiProvider.CUSTOM_OPENAI -> Unit
                else -> throw GeminiApiException.MissingProviderApiKey(provider.displayName)
            }
        }

        val baseUrl = client.resolveBaseUrl(provider, customBaseUrl)
            ?: throw GeminiApiException.ServerError(
                httpCode = 0,
                detail = client.localHttpErrorDetail()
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
                .post(payloadJson.toString().toRequestBody(MultiProviderAiClient.JSON_MEDIA_TYPE))

            if (bearerToken.isNotEmpty()) {
                builder.header("Authorization", "Bearer $bearerToken")
            }

            if (provider == AiProvider.OPENROUTER) {
                builder
                    .header("HTTP-Referer", MultiProviderAiClient.OPENROUTER_REFERER)
                    .header("X-Title", MultiProviderAiClient.OPENROUTER_TITLE)
            }
            if (!sessionId.isNullOrBlank() && provider == AiProvider.GITHUB_COPILOT) {
                builder.header("X-Codevean-Session-Id", sessionId)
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
                    val parsedArgs = client.parseToolArgsJsonObject(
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
            client.parseEmbeddedSseError(provider, root)?.let { embeddedError ->
                throw embeddedError
            }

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
            val root = suspendRunCatching { client.json.parseToJsonElement(payload).jsonObject }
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
            val call = client.streamingHttpClient.newCall(buildStreamRequest(currentApiKey))
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
                call.cancel()
            }
            var shouldRetryAfter401Refresh = false
            var deferred401Error: GeminiApiException? = null

            try {
                call.execute().use { response ->
                    val cloudQuotaSnapshot = if (provider == AiProvider.CODEVEAN_CLOUD) {
                        MultiProviderAiClient.parseCloudQuotaHeaders(response.headers)
                    } else {
                        null
                    }
                    val body = response.body
                    if (!response.isSuccessful) {
                        val code = response.code
                        val retryAfterMs = StreamRetryPolicy.parseRetryAfterHeaderMs(response.header("Retry-After"))
                        val rawError = suspendRunCatching { body?.string().orEmpty() }.getOrDefault("")
                        val mappedErr = if (code == 401 || code == 403 || code == 429) {
                            client.mapProviderHttpError(provider, code, rawError, cloudQuotaSnapshot, retryAfterMs)
                        } else {
                            val embedded = suspendRunCatching {
                                client.json.parseToJsonElement(rawError).jsonObject
                            }.getOrNull()?.let { parsedRoot ->
                                client.parseEmbeddedSseError(provider, parsedRoot, cloudQuotaSnapshot)
                            }
                            embedded ?: client.mapProviderHttpError(provider, code, rawError, cloudQuotaSnapshot, retryAfterMs)
                        }
                        if (code == 401 && attempt == 0 && client.supportsSilent401Refresh(provider)) {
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
                            val root = suspendRunCatching { client.json.parseToJsonElement(rawBody).jsonObject }
                                .getOrNull()
                                ?: run {
                                    MultiProviderAiClient.detectUpstreamErrorPayload(
                                        rawBody,
                                        provider,
                                        streamFinished = true
                                    )?.let { throw it }
                                    throw GeminiApiException.ServerError(
                                        httpCode = 0,
                                        detail = "${provider.displayName} returned an invalid JSON payload: ${client.sanitizeErrorReason(rawBody)}"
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
                                client.json.parseToJsonElement(fallbackText).jsonObject
                            }.getOrNull()
                            if (parsedFallback != null) {
                                processOpenAiJsonObject(parsedFallback)
                            } else {
                                MultiProviderAiClient.detectUpstreamErrorPayload(
                                    fallbackText,
                                    provider,
                                    streamFinished = true
                                )?.let { throw it }
                                val ctLabel = contentType?.toString() ?: "unknown content-type"
                                throw GeminiApiException.ServerError(
                                    httpCode = 0,
                                    detail = "${provider.displayName} returned a non-stream response ($ctLabel): ${client.sanitizeErrorReason(fallbackText)}"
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
                        client.sanitizeErrorReason(ioe.message ?: "connection interrupted")
                    )
                }
            } finally {
                cancelHandle?.dispose()
                call.cancel()
            }

            if (shouldRetryAfter401Refresh) {
                val refreshedKey = client.attemptSilentRefreshFor401(provider)
                if (!refreshedKey.isNullOrEmpty()) {
                    currentApiKey = refreshedKey
                    attempt += 1
                    continue
                }
                throw deferred401Error ?: client.mapProviderHttpError(provider, 401, "")
            }
            break
        }
    }.flowOn(Dispatchers.IO)

    suspend fun fetchModels(
        provider: AiProvider,
        customBaseUrl: String?
    ): Result<List<GeminiModelDescriptor>> = withContext(Dispatchers.IO) {
        val apiKey = client.resolveBearerToken(provider)
        if (apiKey.isEmpty() && provider != AiProvider.CUSTOM_OPENAI) {
            val missingErr = if (provider == AiProvider.GITHUB_COPILOT) {
                GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = MultiProviderAiClient.GITHUB_COPILOT_401_MESSAGE
                )
            } else {
                GeminiApiException.MissingProviderApiKey(provider.displayName)
            }
            return@withContext Result.failure(missingErr)
        }
        val baseUrl = client.resolveBaseUrl(provider, customBaseUrl)
            ?: return@withContext Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = client.localHttpErrorDetail()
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
                    .header("HTTP-Referer", MultiProviderAiClient.OPENROUTER_REFERER)
                    .header("X-Title", MultiProviderAiClient.OPENROUTER_TITLE)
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

                client.restHttpClient.newCall(buildModelsRequest(currentKey)).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val mappedErr = client.mapProviderHttpError(provider, response.code, rawBody)
                        if (response.code == 401 && attempt == 0 && client.supportsSilent401Refresh(provider)) {
                            retryAfter401 = true
                            deferred401 = mappedErr
                            return@use
                        }
                        modelsResult = Result.failure(mappedErr)
                        return@use
                    }

                    val parsedRoot = client.json.parseToJsonElement(rawBody)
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
                            ?: client.defaultContextForModel(id)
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
                                    .minOfOrNull { it.contextWindowTokens }
                                    ?: ModelCapabilities.COPILOT_FUSION_FALLBACK_CONTEXT_TOKENS,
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
                                compareByDescending<GeminiModelDescriptor> { client.modelPriority(provider, it.id) }
                                    .thenBy { it.displayName.lowercase() }
                            )
                            .distinctBy { it.id }
                    }

                    modelsResult = Result.success(models)
                }

                if (retryAfter401) {
                    val refreshedKey = client.attemptSilentRefreshFor401(provider)
                    if (!refreshedKey.isNullOrEmpty()) {
                        currentKey = refreshedKey
                        attempt += 1
                        continue
                    }
                    modelsResult = Result.failure(
                        deferred401 ?: client.mapProviderHttpError(provider, 401, "")
                    )
                }
                return@withContext modelsResult
                    ?: Result.failure(client.mapProviderHttpError(provider, 500, "Empty models response"))
            }
            Result.failure(client.mapProviderHttpError(provider, 500, "Empty models response"))
        } catch (ce: CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            Result.failure(
                GeminiApiException.NetworkUnavailable(
                    client.sanitizeErrorReason(ioe.message ?: "offline or timed out")
                )
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = client.sanitizeErrorReason(e.message ?: "Failed to parse models response")
                )
            )
        }
    }

    fun buildOpenAiChatPayload(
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

            // Locate the index of the last real user message (not a functionResponse frame)
            // so we strip reasoning_content/reasoning_details from all completed prior turns,
            // preserving them within the active tool loop only when required by the provider.
            val lastUserTurnIndex = requestPayload.contents.indexOfLast { c ->
                c.role != "model" && c.parts.none { it.functionResponse != null }
            }
            val keepReasoningInActiveLoop = ModelCapabilities.requiresReasoningInActiveToolLoop(provider, modelId)

            requestPayload.contents.forEachIndexed { contentIndex, content ->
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
                                val isInActiveToolLoop = contentIndex > lastUserTurnIndex
                                if (content.reasoningDetails.isNotEmpty() && isInActiveToolLoop && keepReasoningInActiveLoop) {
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
        val isReasoningModel = ModelCapabilities.isReasoningModel(provider, wireModelId)
        val isOpenAiReasoningModel = ModelCapabilities.isOpenAiReasoningModel(wireModelId)
        val usesMaxCompletionTokens = ModelCapabilities.usesMaxCompletionTokens(wireModelId)
        val modelMaxOutputCap = ModelCapabilities.maxOutputTokensCap(provider, wireModelId)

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
                    if (!enableThinking) {
                        put("reasoning_effort", "low")
                    } else if (!isCopilotFusion) {
                        val copilotEffort = when (effortLevel) {
                            AiEffortLevel.STANDARD -> "low"
                            AiEffortLevel.HIGH -> "high"
                            AiEffortLevel.MAX -> "max"
                        }
                        put("reasoning_effort", copilotEffort)
                    }
                }
                AiProvider.OPENAI -> {
                    if (isOpenAiReasoningModel) {
                        val effortValue = if (!enableThinking) {
                            "low"
                        } else {
                            when (effortLevel) {
                                AiEffortLevel.STANDARD -> "medium"
                                AiEffortLevel.HIGH, AiEffortLevel.MAX -> "high"
                            }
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
            if (!isReasoningModel) {
                requestPayload.generationConfig?.temperature?.let { put("temperature", it) }
            }
            val requestedMaxTokens = requestPayload.generationConfig?.maxOutputTokens
            val effectiveMaxTokens = if (provider == AiProvider.CODEVEAN_CLOUD) {
                val cloudCap = MultiProviderAiClient.resolveCodeveanCloudMaxOutputTokens(wireModelId)
                requestedMaxTokens?.coerceIn(256, cloudCap) ?: cloudCap
            } else {
                requestedMaxTokens?.coerceAtMost(modelMaxOutputCap)
            }
            effectiveMaxTokens?.let { maxTokens ->
                if (usesMaxCompletionTokens &&
                    (provider == AiProvider.OPENAI ||
                        provider == AiProvider.GITHUB_COPILOT ||
                        provider == AiProvider.OPENROUTER ||
                        provider == AiProvider.CUSTOM_OPENAI)
                ) {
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
                                                client.normalizeJsonSchemaForStandardApi(decl.parameters)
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

    private class MutableOpenAiToolCall(
        var id: String = "",
        var name: String = "",
        val argumentsBuffer: StringBuilder = StringBuilder(),
        var thoughtSignature: String? = null,
        var extraContent: JsonObject? = null
    )
}
