package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.preferences.CloudQuotaServerSnapshot
import com.sidvean.codevean.core.data.remote.providers.AnthropicProviderAdapter
import com.sidvean.codevean.core.data.remote.providers.CopilotProviderAdapter
import com.sidvean.codevean.core.data.remote.providers.GeminiProviderAdapter
import com.sidvean.codevean.core.data.remote.providers.OpenAiCompatibleProviderAdapter
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Multi-provider BYOK streaming & model discovery client supporting:
 * - Google Gemini (delegates directly to [GeminiProviderAdapter])
 * - OpenRouter (`https://openrouter.ai/api/v1`)
 * - Anthropic Claude (`https://api.anthropic.com/v1/messages` via [AnthropicProviderAdapter])
 * - OpenAI & Custom OpenAI-compatible endpoints (via [OpenAiCompatibleProviderAdapter])
 * - GitHub Copilot Bridge & Codevean Cloud (with [CopilotProviderAdapter])
 *
 * Reads API keys strictly at request time from [SecretVault] and never logs credentials.
 */
class MultiProviderAiClient private constructor(
    private val secretLookup: suspend (String) -> String?,
    private val geminiApiClient: GeminiApiClient?,
    private val okHttpClient: OkHttpClient,
    private val codeveanCloudBaseUrlOverride: String? = null,
    internal val copilotBridgeBaseUrlOverride: String? = null,
    private val onUnauthorizedSilentRefresh: (suspend (AiProvider) -> Boolean)? = null,
    private val chunkIdleTimeoutMsOverride: Long? = null,
    private val turnTotalTimeoutMsOverride: Long? = null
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

    internal val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    internal val restHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    internal val streamingHttpClient: OkHttpClient by lazy {
        val currentReadMs = okHttpClient.readTimeoutMillis.toLong()
        val maxIdleMs = chunkIdleTimeoutMsOverride
            ?: ModelCapabilities.SSE_IDLE_TIMEOUT_REASONING_MS
        val targetReadMs = maxOf(
            maxIdleMs.coerceAtLeast(1L) + 10_000L,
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

    private val geminiAdapter by lazy { GeminiProviderAdapter(geminiApiClient) }
    private val anthropicAdapter by lazy { AnthropicProviderAdapter(secretLookup, this) }
    private val openAiCompatibleAdapter by lazy { OpenAiCompatibleProviderAdapter(this) }
    private val copilotAdapter by lazy { CopilotProviderAdapter(this) }

    fun streamGenerateContent(
        provider: AiProvider,
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        customBaseUrl: String? = null,
        enableThinking: Boolean = true,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD,
        sessionId: String? = null
    ): Flow<GeminiStreamEvent> {
        val rawFlow = when (provider) {
            AiProvider.GEMINI -> geminiAdapter.streamGenerateContent(
                modelId = modelId,
                requestPayload = requestPayload,
                enableThinking = enableThinking,
                effortLevel = effortLevel
            )
            AiProvider.ANTHROPIC -> anthropicAdapter.streamMessages(
                modelId = modelId,
                requestPayload = requestPayload,
                enableThinking = enableThinking,
                effortLevel = effortLevel
            )
            AiProvider.CODEVEAN_CLOUD,
            AiProvider.GITHUB_COPILOT,
            AiProvider.OPENROUTER,
            AiProvider.OPENAI,
            AiProvider.CUSTOM_OPENAI -> openAiCompatibleAdapter.streamChatCompletions(
                provider = provider,
                modelId = modelId,
                requestPayload = requestPayload,
                customBaseUrl = customBaseUrl,
                enableThinking = enableThinking,
                effortLevel = effortLevel,
                sessionId = sessionId
            )
        }
        val effectiveIdleTimeoutMs = chunkIdleTimeoutMsOverride
            ?: ModelCapabilities.sseIdleTimeoutMs(provider, modelId)
        val effectiveTotalTimeoutMs = turnTotalTimeoutMsOverride
            ?: ModelCapabilities.sseTotalTimeoutMs(provider, modelId)
        return rawFlow
            .enforceStreamTimeouts(
                chunkIdleTimeoutMs = effectiveIdleTimeoutMs,
                turnTotalTimeoutMs = effectiveTotalTimeoutMs
            )
            .sanitizeStreamOutput(provider = provider)
    }

    suspend fun fetchAvailableModels(
        provider: AiProvider,
        customBaseUrl: String? = null
    ): Result<List<GeminiModelDescriptor>> = when (provider) {
        AiProvider.CODEVEAN_CLOUD -> geminiAdapter.codeveanCloudFallbackModels()
        AiProvider.GEMINI -> geminiAdapter.fetchAvailableModels()
        AiProvider.ANTHROPIC -> anthropicAdapter.fetchModels()
        AiProvider.GITHUB_COPILOT,
        AiProvider.OPENROUTER,
        AiProvider.OPENAI,
        AiProvider.CUSTOM_OPENAI -> openAiCompatibleAdapter.fetchModels(provider, customBaseUrl)
    }

    internal suspend fun resolveBearerToken(provider: AiProvider): String = when (provider) {
        AiProvider.GITHUB_COPILOT ->
            secretLookup(SecretVault.KEY_COPILOT_BRIDGE_TOKEN)?.trim()?.takeIf { it.isNotEmpty() }
                ?: secretLookup(SecretVault.KEY_GITHUB_OAUTH_TOKEN)?.trim().orEmpty()
        else -> secretLookup(provider.vaultKey)?.trim().orEmpty()
    }

    internal fun supportsSilent401Refresh(provider: AiProvider): Boolean =
        provider == AiProvider.CODEVEAN_CLOUD || provider == AiProvider.GITHUB_COPILOT

    internal suspend fun attemptSilentRefreshFor401(provider: AiProvider): String? {
        if (!supportsSilent401Refresh(provider)) return null
        val refreshFn = onUnauthorizedSilentRefresh ?: return null
        val refreshed = suspendRunCatching { refreshFn(provider) }.getOrDefault(false)
        if (!refreshed) return null
        return resolveBearerToken(provider).takeIf { it.isNotEmpty() }
    }

    /**
     * Fetches live GitHub Copilot plan & quota snapshots from `GET /v1/copilot/usage`.
     */
    suspend fun fetchCopilotUsage(): Result<CopilotUsageReport> =
        copilotAdapter.fetchCopilotUsage()

    /**
     * Asks the Azure Copilot Bridge (`POST {bridgeBaseUrl}/v1/chat/completions`) to transform
     * filtered commit messages into concise, user-facing `"whatsNew"` and `"whatsFixed"` notes
     * with zero raw commit hashes or workflow filenames.
     */
    suspend fun draftReleaseNotesWithCopilot(
        commitMessages: List<String>,
        versionTag: String,
        bridgeBaseUrl: String = BuildConfig.DEFAULT_COPILOT_BRIDGE_URL
    ): Result<CopilotDraftReleaseNotes> =
        copilotAdapter.draftReleaseNotesWithCopilot(commitMessages, versionTag, bridgeBaseUrl)

    internal fun parseCopilotUsageJson(root: JsonObject): CopilotUsageReport =
        copilotAdapter.parseCopilotUsageJson(root)

    internal fun buildOpenAiChatPayload(
        provider: AiProvider,
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        enableThinking: Boolean = true,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
    ): JsonObject = openAiCompatibleAdapter.buildOpenAiChatPayload(
        provider = provider,
        modelId = modelId,
        requestPayload = requestPayload,
        enableThinking = enableThinking,
        effortLevel = effortLevel
    )

    internal fun buildAnthropicPayload(
        modelId: String,
        requestPayload: GeminiGenerateRequest,
        enableThinking: Boolean = true,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD
    ): JsonObject = anthropicAdapter.buildAnthropicPayload(
        modelId = modelId,
        requestPayload = requestPayload,
        enableThinking = enableThinking,
        effortLevel = effortLevel
    )

    // -------------------------------------------------------------------------
    // Shared Helpers, Validation, Error Mapping & Stream Hygiene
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
        val parsed = cleaned.toHttpUrlOrNull() ?: return null
        val scheme = parsed.scheme.lowercase()
        val host = parsed.host.lowercase()
        return when (scheme) {
            "https" -> if (host.isNotBlank()) cleaned else null
            "http" -> if (isAllowedLocalHttpHost(host)) cleaned else null
            else -> null
        }
    }

    internal fun localHttpErrorDetail(): String = if (BuildConfig.DEBUG) {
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

    internal fun normalizeJsonSchemaForStandardApi(element: JsonElement): JsonElement = when (element) {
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
                detail = "$MALFORMED_TOOL_ARGS_PREFIX$toolName'. Please retry."
            )
        }
        return parsed
    }

    internal fun isMalformedToolArgsError(err: Throwable): Boolean =
        err is GeminiApiException.ServerError &&
            err.httpCode == 0 &&
            err.detail.startsWith(MALFORMED_TOOL_ARGS_PREFIX)

    internal fun extractMalformedToolName(err: Throwable): String? =
        (err as? GeminiApiException.ServerError)?.detail
            ?.takeIf { it.startsWith(MALFORMED_TOOL_ARGS_PREFIX) }
            ?.removePrefix(MALFORMED_TOOL_ARGS_PREFIX)
            ?.substringBefore("'")
            ?.takeIf { it.isNotBlank() }

    internal fun isContextLengthExceededError(err: Throwable): Boolean {
        val serverErr = err as? GeminiApiException.ServerError ?: return false
        if (serverErr.httpCode != 400 && serverErr.httpCode != 0) return false
        val hay = "${serverErr.detail} ${serverErr.userMessage}".lowercase()
        return hay.contains("context_length_exceeded") ||
            hay.contains("maximum context length") ||
            hay.contains("prompt is too long") ||
            hay.contains("exceeds the context") ||
            hay.contains("context window") ||
            hay.contains("token limit")
    }

    internal fun mapProviderHttpError(
        provider: AiProvider,
        code: Int,
        rawBody: String,
        cloudQuotaSnapshot: CloudQuotaServerSnapshot? = null,
        retryAfterMs: Long? = null
    ): GeminiApiException {
        val parsedMsg = runCatching {
            val root = json.parseToJsonElement(rawBody).jsonObject
            root["error"]?.let(::extractErrorMessage)
                ?: (root["message"] as? JsonPrimitive)?.contentOrNull
        }.getOrNull()?.let(::sanitizeErrorReason)
            ?: detectUpstreamErrorPayload(rawBody, provider, streamFinished = true, httpCodeHint = code)?.userMessage

        val isBridgeCapacity = code == 503 &&
            (StreamRetryPolicy.isBridgeCapacityError(rawBody) || StreamRetryPolicy.isBridgeCapacityError(parsedMsg))

        if (provider == AiProvider.CODEVEAN_CLOUD) {
            return when (code) {
                401 -> GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = CODEVEAN_CLOUD_401_MESSAGE
                )
                429 -> GeminiApiException.RateLimited(
                    retryHint = CODEVEAN_CLOUD_429_MESSAGE,
                    cloudQuotaSnapshot = cloudQuotaSnapshot,
                    retryAfterMs = retryAfterMs
                )
                502, 503 -> GeminiApiException.ServerError(
                    httpCode = code,
                    detail = CODEVEAN_CLOUD_BUSY_MESSAGE,
                    isBridgeCapacity = isBridgeCapacity
                )
                else -> GeminiApiException.ServerError(
                    httpCode = code,
                    detail = parsedMsg ?: "Unexpected response from ${provider.displayName} (HTTP $code).",
                    isBridgeCapacity = isBridgeCapacity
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
            429 -> GeminiApiException.RateLimited(parsedMsg, retryAfterMs = retryAfterMs)
            else -> GeminiApiException.ServerError(
                httpCode = code,
                detail = parsedMsg ?: "Unexpected response from ${provider.displayName} (HTTP $code).",
                isBridgeCapacity = isBridgeCapacity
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

    internal fun extractErrorMessage(elem: JsonElement): String? = when (elem) {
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

    internal fun sanitizeErrorReason(raw: String): String {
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

    internal fun defaultContextForModel(id: String): Int {
        val lower = id.lowercase()
        return when {
            "gemini" in lower || "gpt-4.1" in lower -> 1_048_576
            "claude" in lower || lower.startsWith("o3") || lower.startsWith("o4") -> 200_000
            else -> 128_000
        }
    }

    internal fun modelPriority(provider: AiProvider, id: String): Int {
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

    companion object {
        internal val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        internal const val ANTHROPIC_VERSION = "2023-06-01"
        internal const val OPENROUTER_REFERER = "https://codevean.app"
        internal const val OPENROUTER_TITLE = "Codevean"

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
            when (modelId.trim().lowercase(Locale.US)) {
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
                return if (numeric < 100_000_000_000L) numeric * 1_000L else numeric
            }
            return runCatching { Instant.parse(raw).toEpochMilli() }
                .recoverCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
                .getOrNull()
                ?.takeIf { it > 0L }
        }

        internal fun sanitizeReleaseNoteBullet(raw: String): String? =
            CopilotProviderAdapter.sanitizeReleaseNoteBullet(raw)

        internal fun parseCopilotDraftReleaseNotes(rawContent: String): CopilotDraftReleaseNotes =
            CopilotProviderAdapter.parseCopilotDraftReleaseNotes(rawContent)

        internal const val DEFAULT_CHUNK_IDLE_TIMEOUT_MS: Long = ModelCapabilities.SSE_IDLE_TIMEOUT_STANDARD_MS
        internal const val DEFAULT_TURN_TOTAL_TIMEOUT_MS: Long = ModelCapabilities.SSE_TOTAL_TIMEOUT_STANDARD_MS
        internal const val MIN_STREAM_SOCKET_READ_TIMEOUT_MS: Long = ModelCapabilities.SSE_IDLE_TIMEOUT_REASONING_MS + 10_000L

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
            val lower = trimmed.lowercase(Locale.US)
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
                val tailLower = tail.lowercase(Locale.US)
                if (tailLower.startsWith("<|") || tailLower.startsWith("<｜")) {
                    if (!tail.contains("|>") && !tail.contains("｜>")) {
                        return idx
                    }
                }
                if (STREAM_TRAILING_PREFIX_MARKERS.any { marker ->
                        val mLower = marker.lowercase(Locale.US)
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

        internal const val MALFORMED_TOOL_ARGS_PREFIX = "Malformed or truncated JSON arguments for tool '"

        internal fun forTesting(
            secrets: Map<String, String>,
            okHttpClient: OkHttpClient,
            codeveanCloudBaseUrl: String? = null,
            copilotBridgeBaseUrl: String? = null,
            onUnauthorizedSilentRefresh: (suspend (AiProvider) -> Boolean)? = null,
            chunkIdleTimeoutMs: Long? = null,
            turnTotalTimeoutMs: Long? = null
        ): MultiProviderAiClient {
            val readSecret: suspend (String) -> String? = { key -> secrets[key] }
            return MultiProviderAiClient(
                secretLookup = readSecret,
                geminiApiClient = null,
                okHttpClient = okHttpClient,
                codeveanCloudBaseUrlOverride = codeveanCloudBaseUrl,
                copilotBridgeBaseUrlOverride = copilotBridgeBaseUrl,
                onUnauthorizedSilentRefresh = onUnauthorizedSilentRefresh,
                chunkIdleTimeoutMsOverride = chunkIdleTimeoutMs,
                turnTotalTimeoutMsOverride = turnTotalTimeoutMs
            )
        }

        internal fun forTestingDynamic(
            secretLookup: suspend (String) -> String?,
            okHttpClient: OkHttpClient,
            codeveanCloudBaseUrl: String? = null,
            copilotBridgeBaseUrl: String? = null,
            onUnauthorizedSilentRefresh: (suspend (AiProvider) -> Boolean)? = null,
            chunkIdleTimeoutMs: Long? = null,
            turnTotalTimeoutMs: Long? = null
        ): MultiProviderAiClient = MultiProviderAiClient(
            secretLookup = secretLookup,
            geminiApiClient = null,
            okHttpClient = okHttpClient,
            codeveanCloudBaseUrlOverride = codeveanCloudBaseUrl,
            copilotBridgeBaseUrlOverride = copilotBridgeBaseUrl,
            onUnauthorizedSilentRefresh = onUnauthorizedSilentRefresh,
            chunkIdleTimeoutMsOverride = chunkIdleTimeoutMs,
            turnTotalTimeoutMsOverride = turnTotalTimeoutMs
        )
    }
}

@Serializable
data class CopilotDraftReleaseNotes(
    val whatsNew: List<String> = emptyList(),
    val whatsFixed: List<String> = emptyList()
)
