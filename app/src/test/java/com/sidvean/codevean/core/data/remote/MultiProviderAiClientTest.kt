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
import org.junit.Assert.assertEquals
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

    private fun sseSuccessResponse(request: Request, textDelta: String = "Hello from GitHub Models"): Response {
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
    fun githubModelsHitsInferenceEndpointWithApiVersionHeader() = runBlocking {
        var capturedRequest: Request? = null
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_MODELS_TOKEN to "github_pat_models_1234")
        ) { request ->
            capturedRequest = request
            sseSuccessResponse(request, "Ready")
        }

        val events = client.streamGenerateContent(
            provider = AiProvider.GITHUB_MODELS,
            modelId = "openai/gpt-4.1-mini",
            requestPayload = sampleRequest()
        ).toList()

        val request = capturedRequest
        assertNotNull("Expected HTTP request to be issued", request)
        assertEquals(
            "https://models.github.ai/inference/chat/completions",
            request!!.url.toString()
        )
        assertEquals("2022-11-28", request.header("X-GitHub-Api-Version"))
        assertEquals("Bearer github_pat_models_1234", request.header("Authorization"))
        assertTrue(
            "Expected streamed text chunk",
            events.filterIsInstance<GeminiStreamEvent.TextChunk>().any { it.text == "Ready" }
        )
    }

    @Test
    fun githubModelsTokenResolutionPrefersModelsTokenOverOAuthToken() = runBlocking {
        var capturedAuthHeader: String? = null
        val secrets = mapOf(
            SecretVault.KEY_GITHUB_MODELS_TOKEN to "github_pat_override_9999",
            SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_connected_oauth_1111"
        )
        val client = clientWithResponder(secrets = secrets) { request ->
            capturedAuthHeader = request.header("Authorization")
            sseSuccessResponse(request)
        }

        client.streamGenerateContent(
            provider = AiProvider.GITHUB_MODELS,
            modelId = "openai/gpt-4.1-mini",
            requestPayload = sampleRequest()
        ).toList()

        assertEquals("Bearer github_pat_override_9999", capturedAuthHeader)
        assertEquals(
            "github_pat_override_9999",
            SecretVault.resolveGitHubModelsToken { secrets[it] }
        )
    }

    @Test
    fun githubModelsTokenResolutionFallsBackToOAuthTokenWhenOverrideMissingOrBlank() = runBlocking {
        var capturedAuthHeader: String? = null
        val secrets = mapOf(
            SecretVault.KEY_GITHUB_MODELS_TOKEN to "   ",
            SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_connected_oauth_5678"
        )
        val client = clientWithResponder(secrets = secrets) { request ->
            capturedAuthHeader = request.header("Authorization")
            sseSuccessResponse(request)
        }

        client.streamGenerateContent(
            provider = AiProvider.GITHUB_MODELS,
            modelId = "openai/gpt-4.1-mini",
            requestPayload = sampleRequest()
        ).toList()

        assertEquals("Bearer gho_connected_oauth_5678", capturedAuthHeader)
        assertEquals(
            "gho_connected_oauth_5678",
            SecretVault.resolveGitHubModelsToken { secrets[it] }
        )
    }

    @Test
    fun githubModelsHttp403MapsToModelsPermissionError() = runBlocking {
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_missing_models_scope")
        ) { request ->
            jsonErrorResponse(request, 403, "Forbidden: missing models:read")
        }

        try {
            client.streamGenerateContent(
                provider = AiProvider.GITHUB_MODELS,
                modelId = "openai/gpt-4.1-mini",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.InvalidApiKey for HTTP 403")
        } catch (err: GeminiApiException.InvalidApiKey) {
            assertEquals(403, err.httpCode)
            assertTrue(
                "Expected Models: Read-only guidance, got: ${err.userMessage}",
                err.userMessage.contains("Models: Read-only", ignoreCase = true)
            )
            assertTrue(
                "Expected Fine-Grained PAT guidance, got: ${err.userMessage}",
                err.userMessage.contains("Fine-Grained", ignoreCase = true)
            )
        }
    }

    @Test
    fun githubModelsHttp413MapsToFreeTierInputLimitError() = runBlocking {
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_MODELS_TOKEN to "github_pat_models_1234")
        ) { request ->
            jsonErrorResponse(request, 413, "Payload too large")
        }

        try {
            client.streamGenerateContent(
                provider = AiProvider.GITHUB_MODELS,
                modelId = "openai/gpt-4.1-mini",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.ServerError for HTTP 413")
        } catch (err: GeminiApiException.ServerError) {
            assertEquals(413, err.httpCode)
            assertTrue(
                "Expected ~8K free-tier input limit guidance, got: ${err.userMessage}",
                err.userMessage.contains("~8K") && err.userMessage.contains("input limit", ignoreCase = true)
            )
        }
    }

    @Test
    fun githubModelsHttp429MapsToRateLimitedWithMiniGuidance() = runBlocking {
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_MODELS_TOKEN to "github_pat_models_1234")
        ) { request ->
            jsonErrorResponse(request, 429, "Too Many Requests")
        }

        try {
            client.streamGenerateContent(
                provider = AiProvider.GITHUB_MODELS,
                modelId = "openai/gpt-4.1",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.RateLimited for HTTP 429")
        } catch (err: GeminiApiException.RateLimited) {
            assertTrue(
                "Expected openai/gpt-4.1-mini guidance, got: ${err.userMessage}",
                err.userMessage.contains("openai/gpt-4.1-mini")
            )
            assertTrue(
                "Expected BYOK fallback guidance, got: ${err.userMessage}",
                err.userMessage.contains("BYOK", ignoreCase = true)
            )
        }
    }

    @Test
    fun githubModelsHttp200JsonCompletionParsesMessageAndToolCalls() = runBlocking {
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
            secrets = mapOf(SecretVault.KEY_GITHUB_MODELS_TOKEN to "github_pat_models_1234")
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
            provider = AiProvider.GITHUB_MODELS,
            modelId = "openai/gpt-4.1-mini",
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
    fun githubModelsHttp200OctetStreamSseChunksStreamCleanly() = runBlocking {
        val ssePayload = buildString {
            append("data: {\"choices\":[{\"delta\":{\"content\":\"Chunk 1 \"},\"finish_reason\":null}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"Chunk 2\"},\"finish_reason\":\"stop\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_MODELS_TOKEN to "github_pat_models_1234")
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
            provider = AiProvider.GITHUB_MODELS,
            modelId = "openai/gpt-4.1-mini",
            requestPayload = sampleRequest()
        ).toList()

        val text = events.filterIsInstance<GeminiStreamEvent.TextChunk>().joinToString("") { it.text }
        assertEquals("Chunk 1 Chunk 2", text)
        assertTrue(events.any { it is GeminiStreamEvent.Completed })
    }

    @Test
    fun githubModelsHttp200RetiredPlainTextOkReportsRetirementNotice() = runBlocking {
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_MODELS_TOKEN to "github_pat_models_1234")
        ) { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "text/plain")
                .body("OK\r\n".toResponseBody("text/plain".toMediaType()))
                .build()
        }

        try {
            client.streamGenerateContent(
                provider = AiProvider.GITHUB_MODELS,
                modelId = "openai/gpt-4.1-mini",
                requestPayload = sampleRequest()
            ).toList()
            fail("Expected GeminiApiException.ServerError for retired plain text OK response")
        } catch (err: GeminiApiException.ServerError) {
            assertEquals(0, err.httpCode)
            assertTrue(
                "Expected clear retirement notice, got: ${err.userMessage}",
                err.userMessage.contains("retired", ignoreCase = true) &&
                    err.userMessage.contains("July 30, 2026", ignoreCase = true)
            )
        }
    }

    @Test
    fun githubModelsHttp200NonStreamPlainTextReportsDiagnosticInsteadOfHttp200() = runBlocking {
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_MODELS_TOKEN to "github_pat_models_1234")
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
                provider = AiProvider.GITHUB_MODELS,
                modelId = "openai/gpt-4.1-mini",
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
}
