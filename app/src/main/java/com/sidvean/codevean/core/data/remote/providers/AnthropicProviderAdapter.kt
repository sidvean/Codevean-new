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
import com.sidvean.codevean.core.data.security.SecretVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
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
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import com.sidvean.codevean.core.util.suspendRunCatching

internal class AnthropicProviderAdapter(
    private val secretLookup: suspend (String) -> String?,
    private val client: MultiProviderAiClient
) {
    fun streamMessages(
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
            .header("anthropic-version", MultiProviderAiClient.ANTHROPIC_VERSION)
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")
            .post(payloadJson.toString().toRequestBody(MultiProviderAiClient.JSON_MEDIA_TYPE))
            .build()

        val activeToolBlocks = mutableMapOf<Int, MutableAnthropicToolBlock>()
        val activeThinkingBlocks = mutableMapOf<Int, MutableAnthropicThinkingBlock>()
        var inputTokens = 0
        var outputTokens = 0
        var lastStopReason: String? = null
        var sawMessageStop = false
        var completedSent = false

        fun emitCompletedOnce() {
            if (!completedSent) {
                completedSent = true
                trySend(GeminiStreamEvent.Completed(lastStopReason))
            }
        }

        val eventSource = EventSources.createFactory(client.streamingHttpClient).newEventSource(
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

                    val root = runCatching { client.json.parseToJsonElement(payload).jsonObject }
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
                                        client.parseToolArgsJsonObject(rawArgs, toolBlock.name)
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
                            val msg = root["error"]?.let { client.extractErrorMessage(it) }
                                ?: "Anthropic streaming error."
                            close(GeminiApiException.ServerError(0, client.sanitizeErrorReason(msg)))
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
                        val retryAfterMs = StreamRetryPolicy.parseRetryAfterHeaderMs(response.header("Retry-After"))
                        val rawError = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                        response.close()
                        close(client.mapProviderHttpError(AiProvider.ANTHROPIC, code, rawError, retryAfterMs = retryAfterMs))
                    } else if (t is IOException) {
                        response?.close()
                        if (sawMessageStop || lastStopReason != null) {
                            emitCompletedOnce()
                            close()
                        } else {
                            close(
                                GeminiApiException.NetworkUnavailable(
                                    client.sanitizeErrorReason(t.message ?: "connection interrupted")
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
                                client.sanitizeErrorReason(t.message ?: "request cancelled")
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

    suspend fun fetchModels(): Result<List<GeminiModelDescriptor>> =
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
                .header("anthropic-version", MultiProviderAiClient.ANTHROPIC_VERSION)
                .header("Accept", "application/json")
                .get()
                .build()

            try {
                client.restHttpClient.newCall(request).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            client.mapProviderHttpError(AiProvider.ANTHROPIC, response.code, rawBody)
                        )
                    }
                    val root = client.json.parseToJsonElement(rawBody).jsonObject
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
                                client.modelPriority(AiProvider.ANTHROPIC, it.id)
                            }.thenBy { it.displayName.lowercase() }
                        )
                        .distinctBy { it.id }

                    Result.success(models)
                }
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
                        detail = client.sanitizeErrorReason(e.message ?: "Failed to parse Anthropic models")
                    )
                )
            }
        }

    fun buildAnthropicPayload(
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
        val isReasoning = ModelCapabilities.isReasoningModel(AiProvider.ANTHROPIC, modelId)
        val requestedMaxTokens = (requestPayload.generationConfig?.maxOutputTokens ?: 8192)
            .coerceAtMost(ModelCapabilities.maxOutputTokensCap(AiProvider.ANTHROPIC, modelId))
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
            } else if (!isReasoning) {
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
                                        client.normalizeJsonSchemaForStandardApi(decl.parameters)
                                    )
                                }
                            )
                        }
                    }
                )
            }
        }
    }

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
}
