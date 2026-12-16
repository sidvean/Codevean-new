package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.core.data.security.SecretVault
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MultiProviderAiClientTest {

    private fun sampleRequest(): GeminiGenerateRequest = GeminiGenerateRequest(
        contents = listOf(
            GeminiContent(
                role = "user",
                parts = listOf(GeminiPart(text = "Explain MainActivity"))
            )
        )
    )

    private fun clientWithResponder(
        secrets: Map<String, String>,
        onRequest: (Request) -> Response
    ): MultiProviderAiClient {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> onRequest(chain.request()) })
            .build()
        return MultiProviderAiClient.forTesting(
            secrets = secrets,
            okHttpClient = okHttp
        )
    }

    private fun sseSuccessResponse(request: Request, textDelta: String = "Hello from Codevean Cloud"): Response {
        val ssePayload = buildString {
            append("data: {\"choices\":[{\"delta\":{\"content\":\"")
            append(textDelta)
            append("\"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Content-Type", "text/event-stream")
            .body(ssePayload.toResponseBody("text/event-stream".toMediaType()))
            .build()
    }

    private fun jsonErrorResponse(request: Request, code: Int, message: String): Response {
        val body = """{"error":{"message":"$message","code":$code}}"""
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(message)
            .header("Content-Type", "application/json")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    @Test
    fun codeveanCloudStreamsUsingGitHubOAuthBearerToken() = runBlocking {
        var capturedRequest: Request? = null
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_connected_user_1234")
        ) { request ->
            capturedRequest = request
            sseSuccessResponse(request, "Ready from Cloud Beta")
        }

        val events = client.streamGenerateContent(
            provider = AiProvider.CODEVEAN_CLOUD,
            modelId = "auto",
            requestPayload = sampleRequest()
        ).toList()

        val request = capturedRequest
        assertNotNull("Expected HTTP request to be issued", request)
        assertEquals(
            "https://codevean-ai-proxy.siddhu19019.workers.dev/v1/chat/completions",
            request!!.url.toString()
        )
        assertEquals("Bearer gho_connected_user_1234", request.header("Authorization"))
        assertTrue(
            "Expected streamed text chunk",
            events.filterIsInstance<GeminiStreamEvent.TextChunk>().any { it.text == "Ready from Cloud Beta" }
        )
        assertTrue(events.any { it is GeminiStreamEvent.Completed })
    }

    @Test
    fun codeveanCloudFetchAvailableModelsSkipsRemoteHttpAndReturnsThreeModes() = runBlocking {
        var httpCalled = false
        val client = clientWithResponder(
            secrets = emptyMap()
        ) { request ->
            httpCalled = true
            sseSuccessResponse(request)
        }

        val result = client.fetchAvailableModels(AiProvider.CODEVEAN_CLOUD)

        assertFalse("CODEVEAN_CLOUD must skip remote /models discovery", httpCalled)
        assertTrue("Expected success result", result.isSuccess)
        val models = result.getOrThrow()
        assertEquals(listOf("auto", "fast", "deep"), models.map { it.id })
        assertEquals(listOf("Auto", "Fast", "Deep"), models.map { it.displayName })
    }

    @Test
    fun codeveanCloudMissingGitHubTokenMapsTo401SignInPrompt() = runBlocking {
        val client = clientWithResponder(secrets = emptyMap()) { request ->
            sseSuccessResponse(request)
        }

        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "auto",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.InvalidApiKey when GitHub token is missing")
        } catch (err: GeminiApiException.InvalidApiKey) {
            assertEquals(401, err.httpCode)
            assertEquals(
                "Sign in with GitHub in Profile to use Codevean Cloud Beta.",
                err.userMessage
            )
        }
    }

    @Test
    fun codeveanCloudHttp401MapsToSignInWithGitHubMessage() = runBlocking {
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_expired_token")
        ) { request ->
            jsonErrorResponse(request, 401, "Unauthorized")
        }

        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "fast",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.InvalidApiKey for HTTP 401")
        } catch (err: GeminiApiException.InvalidApiKey) {
            assertEquals(401, err.httpCode)
            assertEquals(
                "Sign in with GitHub in Profile to use Codevean Cloud Beta.",
                err.userMessage
            )
        }
    }

    @Test
    fun codeveanCloudHttp429MapsToDailyBetaLimitMessage() = runBlocking {
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            jsonErrorResponse(request, 429, "Too Many Requests")
        }

        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "deep",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.RateLimited for HTTP 429")
        } catch (err: GeminiApiException.RateLimited) {
            assertEquals(
                "Daily beta limit reached. Add your own Gemini or OpenRouter key in AI Brain.",
                err.userMessage
            )
        }
    }

    @Test
    fun codeveanCloudHttp502And503MapToTemporarilyBusyMessage() = runBlocking {
        for (statusCode in listOf(502, 503)) {
            val client = clientWithResponder(
                secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
            ) { request ->
                jsonErrorResponse(request, statusCode, "Upstream unavailable")
            }

            try {
                client.streamGenerateContent(
                    provider = AiProvider.CODEVEAN_CLOUD,
                    modelId = "auto",
                    requestPayload = sampleRequest()
                ).toList()
                fail("Expected GeminiApiException.ServerError for HTTP $statusCode")
            } catch (err: GeminiApiException.ServerError) {
                assertEquals(statusCode, err.httpCode)
                assertEquals(
                    "Codevean Cloud Beta is temporarily busy — tap Retry or switch to a BYOK key.",
                    err.userMessage
                )
            }
        }
    }

    @Test
    fun codeveanCloudHttp200JsonCompletionParsesMessageAndToolCalls() = runBlocking {
        val jsonCompletion = """
            {
              "id": "chatcmpl-123",
              "choices": [
                {
                  "index": 0,
                  "message": {
                    "role": "assistant",
                    "content": "Here is the summary.",
                    "tool_calls": [
                      {
                        "id": "call_read_1",
                        "type": "function",
                        "function": {
                          "name": "read_file",
                          "arguments": "{\"path\":\"MainActivity.kt\"}"
                        }
                      }
                    ]
                  },
                  "finish_reason": "tool_calls"
                }
              ],
              "usage": {
                "prompt_tokens": 120,
                "completion_tokens": 25,
                "total_tokens": 145
              }
            }
        """.trimIndent()
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "application/json")
                .body(jsonCompletion.toResponseBody("application/json".toMediaType()))
                .build()
        }

        val events = client.streamGenerateContent(
            provider = AiProvider.CODEVEAN_CLOUD,
            modelId = "auto",
            requestPayload = sampleRequest()
        ).toList()

        assertTrue(
            events.filterIsInstance<GeminiStreamEvent.TextChunk>().any { it.text == "Here is the summary." }
        )
        val fnCall = events.filterIsInstance<GeminiStreamEvent.FunctionCallReceived>().singleOrNull()
        assertNotNull("Expected parsed tool call from HTTP 200 JSON completion", fnCall)
        assertEquals("read_file", fnCall!!.call.name)
        assertTrue(events.any { it is GeminiStreamEvent.Completed })
    }

    @Test
    fun codeveanCloudHttp200OctetStreamSseChunksStreamCleanly() = runBlocking {
        val ssePayload = buildString {
            append("data: {\"choices\":[{\"delta\":{\"content\":\"Chunk 1 \"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"Chunk 2\"},\"finish_reason\":\"stop\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "application/octet-stream")
                .body(ssePayload.toResponseBody("application/octet-stream".toMediaType()))
                .build()
        }

        val events = client.streamGenerateContent(
            provider = AiProvider.CODEVEAN_CLOUD,
            modelId = "fast",
            requestPayload = sampleRequest()
        ).toList()

        val text = events.filterIsInstance<GeminiStreamEvent.TextChunk>().joinToString("") { it.text }
        assertEquals("Chunk 1 Chunk 2", text)
        assertTrue(events.any { it is GeminiStreamEvent.Completed })
    }

    @Test
    fun codeveanCloudHttp200NonStreamPlainTextReportsDiagnostic() = runBlocking {
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/plain")
                .body("Unexpected gateway proxy text".toResponseBody("text/plain".toMediaType()))
                .build()
        }

        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "auto",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.ServerError for non-stream plain text HTTP 200")
        } catch (err: GeminiApiException.ServerError) {
            assertEquals(0, err.httpCode)
            assertTrue(
                "Expected clear non-stream diagnostic, got: ${err.userMessage}",
                err.userMessage.contains("non-stream response", ignoreCase = true)
            )
        }
    }

    @Test
    fun midStreamIoExceptionWithoutDoneOrFinishReasonThrowsNetworkUnavailable() = runBlocking {
        val partialChunk =
            "data: {\"choices\":[{\"delta\":{\"content\":\"Partial answer\"},\"finish_reason\":null}]}\n\n"
                .toByteArray(Charsets.UTF_8)
        val failingSource = object : okio.Source {
            private var emitted = false
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                if (!emitted) {
                    emitted = true
                    sink.write(partialChunk)
                    return partialChunk.size.toLong()
                }
                throw java.io.IOException("Simulated mid-stream TCP reset")
            }

            override fun timeout(): okio.Timeout = okio.Timeout.NONE
            override fun close() = Unit
        }
        val body = object : okhttp3.ResponseBody() {
            override fun contentType() = "text/event-stream".toMediaType()
            override fun contentLength(): Long = -1L
            override fun source(): okio.BufferedSource = failingSource.buffer()
        }
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/event-stream")
                .body(body)
                .build()
        }

        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "auto",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.NetworkUnavailable on truncated mid-stream IOException")
        } catch (_: GeminiApiException.NetworkUnavailable) {
            // Expected: mid-stream drop without [DONE] or finish_reason must not silently complete
        }
    }

    @Test
    fun truncatedToolCallJsonArgumentsFailInsteadOfExecutingEmptyArgs() = runBlocking {
        val ssePayload = buildString {
            append(
                "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"write_file\",\"arguments\":\"{\\\"path\\\":\\\"Main.kt\\\"\"}}]},\"finish_reason\":null}]}\n\n"
            )
            append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/event-stream")
                .body(ssePayload.toResponseBody("text/event-stream".toMediaType()))
                .build()
        }

        val collected = mutableListOf<GeminiStreamEvent>()
        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "auto",
                requestPayload = sampleRequest()
            ).collect { collected += it }
            fail("Expected GeminiApiException.ServerError for malformed tool-call JSON")
        } catch (err: GeminiApiException.ServerError) {
            assertTrue(
                "Expected malformed tool-call error message, got: ${err.userMessage}",
                err.userMessage.contains("write_file", ignoreCase = true)
            )
            assertTrue(
                "Malformed tool call must never be emitted for execution",
                collected.filterIsInstance<GeminiStreamEvent.FunctionCallReceived>().isEmpty()
            )
        }
    }

    @Test
    fun transient503RetryPolicyRetriesOnlyBeforeTurnOutput() {
        val transient503 = GeminiApiException.ServerError(503, "Service unavailable")
        val transient502 = GeminiApiException.ServerError(502, "Bad gateway")
        val transient504 = GeminiApiException.ServerError(504, "Gateway timeout")
        val fatal500 = GeminiApiException.ServerError(500, "Internal error")
        val rateLimited = GeminiApiException.RateLimited("Quota reached")

        assertTrue(com.sidvean.codevean.feature.core.AgentEngine.isRetryableTransientStreamError(transient503, hasEmittedTurnOutput = false))
        assertTrue(com.sidvean.codevean.feature.core.AgentEngine.isRetryableTransientStreamError(transient502, hasEmittedTurnOutput = false))
        assertTrue(com.sidvean.codevean.feature.core.AgentEngine.isRetryableTransientStreamError(transient504, hasEmittedTurnOutput = false))

        // Must never retry once partial output has been emitted on this turn
        assertFalse(com.sidvean.codevean.feature.core.AgentEngine.isRetryableTransientStreamError(transient503, hasEmittedTurnOutput = true))
        assertFalse(com.sidvean.codevean.feature.core.AgentEngine.isRetryableTransientStreamError(fatal500, hasEmittedTurnOutput = false))
        assertFalse(com.sidvean.codevean.feature.core.AgentEngine.isRetryableTransientStreamError(rateLimited, hasEmittedTurnOutput = false))

        assertEquals(1_200L, com.sidvean.codevean.feature.core.AgentEngine.transientRetryDelayMs(0))
        assertEquals(2_400L, com.sidvean.codevean.feature.core.AgentEngine.transientRetryDelayMs(1))
    }

    @Test
    fun perChunkIdleTimeoutThrowsNetworkUnavailableWhenStreamStalls() = runBlocking {
        val firstChunk =
            "data: {\"choices\":[{\"delta\":{\"content\":\"Starting...\"},\"finish_reason\":null}]}\n\n"
                .toByteArray(Charsets.UTF_8)
        val closedLatch = java.util.concurrent.CountDownLatch(1)
        val stallingSource = object : okio.Source {
            private var emittedFirst = false
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                if (!emittedFirst) {
                    emittedFirst = true
                    sink.write(firstChunk)
                    return firstChunk.size.toLong()
                }
                try {
                    closedLatch.await(10, java.util.concurrent.TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    // Closed/cancelled
                }
                throw java.io.IOException("Stream closed after idle stall")
            }

            override fun timeout(): okio.Timeout = okio.Timeout.NONE
            override fun close() {
                closedLatch.countDown()
            }
        }
        val body = object : okhttp3.ResponseBody() {
            override fun contentType() = "text/event-stream".toMediaType()
            override fun contentLength(): Long = -1L
            override fun source(): okio.BufferedSource = stallingSource.buffer()
        }
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "text/event-stream")
                    .body(body)
                    .build()
            }
            .build()
        val client = MultiProviderAiClient.forTesting(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token"),
            okHttpClient = okHttp,
            chunkIdleTimeoutMs = 150L,
            turnTotalTimeoutMs = 5_000L
        )

        val collected = mutableListOf<GeminiStreamEvent>()
        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "auto",
                requestPayload = sampleRequest()
            ).collect { collected += it }
            fail("Expected GeminiApiException.NetworkUnavailable on per-chunk idle stall")
        } catch (err: GeminiApiException.NetworkUnavailable) {
            assertTrue(
                "Expected timeout diagnostic, got: ${err.userMessage}",
                err.userMessage.contains("timed out", ignoreCase = true)
            )
        } finally {
            closedLatch.countDown()
        }
    }

    @Test
    fun totalTurnCeilingThrowsNetworkUnavailableWhenChunksTrickleForever() = runBlocking {
        val closedLatch = java.util.concurrent.CountDownLatch(1)
        val trickleSource = object : okio.Source {
            private var count = 0
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                if (count > 0) {
                    if (closedLatch.await(50, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        throw java.io.IOException("Closed by ceiling timeout")
                    }
                }
                count++
                val chunk =
                    "data: {\"choices\":[{\"delta\":{\"content\":\"tick \"},\"finish_reason\":null}]}\n\n"
                        .toByteArray(Charsets.UTF_8)
                sink.write(chunk)
                return chunk.size.toLong()
            }

            override fun timeout(): okio.Timeout = okio.Timeout.NONE
            override fun close() {
                closedLatch.countDown()
            }
        }
        val body = object : okhttp3.ResponseBody() {
            override fun contentType() = "text/event-stream".toMediaType()
            override fun contentLength(): Long = -1L
            override fun source(): okio.BufferedSource = trickleSource.buffer()
        }
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "text/event-stream")
                    .body(body)
                    .build()
            }
            .build()
        val client = MultiProviderAiClient.forTesting(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token"),
            okHttpClient = okHttp,
            chunkIdleTimeoutMs = 400L,
            turnTotalTimeoutMs = 240L
        )

        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "auto",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.NetworkUnavailable on total turn ceiling timeout")
        } catch (err: GeminiApiException.NetworkUnavailable) {
            assertTrue(
                "Expected ceiling timeout diagnostic, got: ${err.userMessage}",
                err.userMessage.contains("exceeded", ignoreCase = true) &&
                    err.userMessage.contains("limit", ignoreCase = true)
            )
        } finally {
            closedLatch.countDown()
        }
    }

    @Test
    fun rawHtmlErrorPageSplitAcrossSseChunksThrowsServerErrorWithoutEmittingRawMarkup() = runBlocking {
        val ssePayload = buildString {
            append("data: {\"choices\":[{\"delta\":{\"content\":\"<!DOCTYPE \"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"html><html><head><title>502 Bad Gateway</title></head><body><h1>502 Bad Gateway</h1></body></html>\"},\"finish_reason\":\"stop\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/event-stream")
                .body(ssePayload.toResponseBody("text/event-stream".toMediaType()))
                .build()
        }

        val collected = mutableListOf<GeminiStreamEvent>()
        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "auto",
                requestPayload = sampleRequest()
            ).collect { collected += it }
            fail("Expected GeminiApiException.ServerError for streamed HTML error page")
        } catch (err: GeminiApiException.ServerError) {
            assertEquals(502, err.httpCode)
            assertFalse(err.userMessage.contains("<html", ignoreCase = true))
            assertFalse(err.userMessage.contains("<!DOCTYPE", ignoreCase = true))
            val emittedText = collected.filterIsInstance<GeminiStreamEvent.TextChunk>().joinToString("") { it.text }
            assertEquals("", emittedText)
        }
    }

    @Test
    fun rawHtmlErrorPageInHttp200BodyThrowsCleanServerError() = runBlocking {
        val htmlBody = "<!DOCTYPE html><html><head><title>503 Service Unavailable</title></head><body>Cloudflare Error 503</body></html>"
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/html")
                .body(htmlBody.toResponseBody("text/html".toMediaType()))
                .build()
        }

        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "auto",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.ServerError for HTTP 200 HTML error page")
        } catch (err: GeminiApiException.ServerError) {
            assertEquals(503, err.httpCode)
            assertFalse(err.userMessage.contains("<html", ignoreCase = true))
            assertFalse(err.userMessage.contains("<!DOCTYPE", ignoreCase = true))
        }
    }

    @Test
    fun bridgeErrorPayloadSplitAcrossSseChunksThrowsServerError() = runBlocking {
        val ssePayload = buildString {
            append("data: {\"choices\":[{\"delta\":{\"content\":\"[Bridge Error\"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\": Upstream Copilot stream closed 502]\"},\"finish_reason\":\"stop\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/event-stream")
                .body(ssePayload.toResponseBody("text/event-stream".toMediaType()))
                .build()
        }

        val collected = mutableListOf<GeminiStreamEvent>()
        try {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "auto",
                requestPayload = sampleRequest()
            ).collect { collected += it }
            fail("Expected GeminiApiException.ServerError for [Bridge Error: payload")
        } catch (err: GeminiApiException.ServerError) {
            assertFalse(err.userMessage.contains("<html", ignoreCase = true))
            val emittedText = collected.filterIsInstance<GeminiStreamEvent.TextChunk>().joinToString("") { it.text }
            assertEquals("", emittedText)
        }
    }

    @Test
    fun fencedHtmlTutorialInSseStreamsNormallyAndPreservesSpacing() = runBlocking {
        val delta1 = "Hello "
        val delta2 = "world\\n\\n```html\\n<!DOCTYPE html>\\n<html><body>Hi</body></html>\\n```"
        val ssePayload = buildString {
            append("data: {\"choices\":[{\"delta\":{\"content\":\"$delta1\"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"$delta2\"},\"finish_reason\":\"stop\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/event-stream")
                .body(ssePayload.toResponseBody("text/event-stream".toMediaType()))
                .build()
        }

        val events = client.streamGenerateContent(
            provider = AiProvider.CODEVEAN_CLOUD,
            modelId = "auto",
            requestPayload = sampleRequest()
        ).toList()

        val fullText = events.filterIsInstance<GeminiStreamEvent.TextChunk>().joinToString("") { it.text }
        assertEquals(
            "Hello world\n\n```html\n<!DOCTYPE html>\n<html><body>Hi</body></html>\n```",
            fullText
        )
        assertTrue(events.any { it is GeminiStreamEvent.Completed })
    }

    @Test
    fun leakedToolCallWrappersAreStrippedOutsideFencesButPreservedInsideFences() = runBlocking {
        val ssePayload = buildString {
            append("data: {\"choices\":[{\"delta\":{\"content\":\"Before \"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"<tool_call>{\\\"name\\\":\\\"read_file\\\"}\"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"</tool_call> <invoke name=\\\"list\\\">abc</invoke> \"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"<｜tool▁calls▁begin｜>secret<｜tool▁calls▁end｜> \"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"{\\\"tool_calls\\\":[{\\\"id\\\":\\\"1\\\"}]}\"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"After\\n```xml\\n<tool_call>kept example</tool_call>\\n```\"},\"finish_reason\":\"stop\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/event-stream")
                .body(ssePayload.toResponseBody("text/event-stream".toMediaType()))
                .build()
        }

        val events = client.streamGenerateContent(
            provider = AiProvider.CODEVEAN_CLOUD,
            modelId = "auto",
            requestPayload = sampleRequest()
        ).toList()

        val fullText = events.filterIsInstance<GeminiStreamEvent.TextChunk>().joinToString("") { it.text }
        assertTrue("Expected 'Before' to remain, got: $fullText", fullText.contains("Before"))
        assertTrue("Expected 'After' to remain, got: $fullText", fullText.contains("After"))
        assertTrue(
            "Expected fenced XML example to remain untouched, got: $fullText",
            fullText.contains("```xml\n<tool_call>kept example</tool_call>\n```")
        )
        assertFalse("Leaked <invoke> wrapper should be stripped, got: $fullText", fullText.contains("<invoke"))
        assertFalse("Leaked fullwidth token should be stripped, got: $fullText", fullText.contains("tool▁calls▁begin"))
        assertFalse("Leaked tool_calls JSON should be stripped, got: $fullText", fullText.contains("\"tool_calls\""))
    }

    @Test
    fun defaultStreamTimeoutsAndStreamingSocketReadTimeoutAreConfiguredForLongTurns() {
        assertEquals(150_000L, MultiProviderAiClient.DEFAULT_CHUNK_IDLE_TIMEOUT_MS)
        assertEquals(300_000L, MultiProviderAiClient.DEFAULT_TURN_TOTAL_TIMEOUT_MS)
        assertTrue(GeminiApiClient.defaultOkHttpClient().readTimeoutMillis >= 160_000)

        val shortBaseClient = OkHttpClient.Builder()
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val aiClient = MultiProviderAiClient.forTesting(
            secrets = emptyMap(),
            okHttpClient = shortBaseClient
        )
        assertTrue(
            "Expected streamingHttpClient readTimeout >= 160s, was ${aiClient.streamingHttpClient.readTimeoutMillis}",
            aiClient.streamingHttpClient.readTimeoutMillis >= 160_000
        )
    }

    @Test
    fun sseKeepAliveCommentLinesRefreshIdleTimeoutWithoutLeakingEvents() = runBlocking {
        // chunkIdleTimeoutMs = 180ms, total duration with 3x90ms keepalives = 270ms (< 1500ms ceiling)
        val scriptedSource = object : okio.Source {
            private var step = 0
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                val payload = when (step++) {
                    0 -> ": keepalive\n\n"
                    1 -> {
                        Thread.sleep(90)
                        ": keepalive\n\n"
                    }
                    2 -> {
                        Thread.sleep(90)
                        ": keepalive\n\n"
                    }
                    3 -> {
                        Thread.sleep(90)
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Survived keepalives!\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
                    }
                    else -> return -1L
                }
                val bytes = payload.toByteArray(Charsets.UTF_8)
                sink.write(bytes)
                return bytes.size.toLong()
            }

            override fun timeout(): okio.Timeout = okio.Timeout.NONE
            override fun close() = Unit
        }
        val body = object : okhttp3.ResponseBody() {
            override fun contentType() = "text/event-stream".toMediaType()
            override fun contentLength(): Long = -1L
            override fun source(): okio.BufferedSource = scriptedSource.buffer()
        }
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "text/event-stream")
                    .body(body)
                    .build()
            }
            .build()
        val client = MultiProviderAiClient.forTesting(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_token"),
            okHttpClient = okHttp,
            chunkIdleTimeoutMs = 180L,
            turnTotalTimeoutMs = 1_500L
        )

        val events = client.streamGenerateContent(
            provider = AiProvider.CODEVEAN_CLOUD,
            modelId = "auto",
            requestPayload = sampleRequest()
        ).toList()

        assertFalse("KeepAlive events must be filtered before callers", events.any { it is GeminiStreamEvent.KeepAlive })
        val fullText = events.filterIsInstance<GeminiStreamEvent.TextChunk>().joinToString("") { it.text }
        assertEquals("Survived keepalives!", fullText)
        assertTrue(events.any { it is GeminiStreamEvent.Completed })
    }
}

