package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.CopilotAuthCallbackResult
import com.sidvean.codevean.MainActivity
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CopilotBridgeTest {

    private fun sampleRequest(): GeminiGenerateRequest = GeminiGenerateRequest(
        contents = listOf(
            GeminiContent(
                role = "user",
                parts = listOf(GeminiPart(text = "Summarize this Kotlin file"))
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

    @Test
    fun githubCopilotProviderMetadataMatchesSpec() {
        val provider = AiProvider.GITHUB_COPILOT
        assertEquals("GitHub Copilot", provider.displayName)
        assertEquals("Copilot", provider.shortLabel)
        assertEquals(SecretVault.KEY_COPILOT_BRIDGE_TOKEN, provider.vaultKey)
        assertEquals("byok_copilot_bridge_token", SecretVault.KEY_COPILOT_BRIDGE_TOKEN)
        assertEquals("https://65-52-164-114.sslip.io/v1", provider.defaultBaseUrl)
        assertEquals("https://65-52-164-114.sslip.io/auth/github", AiProvider.COPILOT_BRIDGE_AUTH_URL)
        assertEquals("gpt-4o", provider.defaultModelId)
        assertEquals("cvb1…", provider.keyPlaceholder)
        assertEquals("GitHub Copilot session", provider.keyTitle)
        assertEquals("e.g. gpt-4o, claude-sonnet-4", provider.customModelPlaceholder)
        assertFalse(provider.requiresCustomBaseUrl)
        assertEquals("cvb1", provider.maskedPrefixFor("cvb1_session_token_9876"))

        val fallbackIds = provider.fallbackModels().map { it.id }
        assertEquals(
            listOf("gpt-4o", "claude-sonnet-4", "o3-mini", "gemini-2.5-pro"),
            fallbackIds
        )
    }

    @Test
    fun githubCopilotStreamsViaBridgeWithBearerToken() = runBlocking {
        var capturedRequest: Request? = null
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_live_bridge_token_1234")
        ) { request ->
            capturedRequest = request
            val ssePayload = buildString {
                append("data: {\"choices\":[{\"delta\":{\"content\":\"Hello from Copilot Bridge\"},\"finish_reason\":null}]}\n\n")
                append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n")
                append("data: [DONE]\n\n")
            }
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
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "claude-sonnet-4",
            requestPayload = sampleRequest()
        ).toList()

        assertEquals(
            "https://65-52-164-114.sslip.io/v1/chat/completions",
            capturedRequest?.url?.toString()
        )
        assertEquals(
            "Bearer cvb1_live_bridge_token_1234",
            capturedRequest?.header("Authorization")
        )
        val text = events.filterIsInstance<GeminiStreamEvent.TextChunk>().joinToString("") { it.text }
        assertEquals("Hello from Copilot Bridge", text)
        assertTrue(events.any { it is GeminiStreamEvent.Completed })
    }

    @Test
    fun githubCopilotFetchesLiveModelsFromBridge() = runBlocking {
        var capturedRequest: Request? = null
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_models_token_5678")
        ) { request ->
            capturedRequest = request
            val body = """
                {
                  "object": "list",
                  "data": [
                    {"id": "gemini-2.5-pro", "name": "Gemini 2.5 Pro"},
                    {"id": "o3-mini", "name": "o3-mini"},
                    {"id": "claude-sonnet-4", "name": "Claude Sonnet 4"},
                    {"id": "gpt-4o", "name": "GPT-4o"}
                  ]
                }
            """.trimIndent()
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "application/json")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }

        val result = client.fetchAvailableModels(AiProvider.GITHUB_COPILOT)
        assertTrue(result.isSuccess)
        assertEquals(
            "https://65-52-164-114.sslip.io/v1/models",
            capturedRequest?.url?.toString()
        )
        assertEquals(
            "Bearer cvb1_models_token_5678",
            capturedRequest?.header("Authorization")
        )
        val ids = result.getOrThrow().map { it.id }
        assertEquals(listOf("gpt-4o", "claude-sonnet-4", "o3-mini", "gemini-2.5-pro"), ids)
    }

    @Test
    fun githubCopilotMissingTokenAndUnauthorizedErrorsAreActionableAndRedactTokens() = runBlocking {
        val disconnectedClient = clientWithResponder(secrets = emptyMap()) {
            fail("Network call should not be attempted without a Copilot token")
            error("unreachable")
        }
        val missingModelsResult = disconnectedClient.fetchAvailableModels(AiProvider.GITHUB_COPILOT)
        assertTrue(missingModelsResult.isFailure)
        val missingErr = missingModelsResult.exceptionOrNull() as? GeminiApiException.InvalidApiKey
        assertEquals(MultiProviderAiClient.GITHUB_COPILOT_401_MESSAGE, missingErr?.userMessage)

        val errorClient = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_secret_token_xyz999")
        ) { request ->
            val body = """{"error":{"message":"Rejected token cvb1_secret_token_xyz999","code":500}}"""
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(500)
                .message("Server Error")
                .header("Content-Type", "application/json")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }
        val serverErrResult = errorClient.fetchAvailableModels(AiProvider.GITHUB_COPILOT)
        assertTrue(serverErrResult.isFailure)
        val detail = serverErrResult.exceptionOrNull()?.message.orEmpty()
        assertFalse("Copilot token must be redacted from errors", detail.contains("cvb1_secret_token_xyz999"))
        assertTrue(detail.contains("[REDACTED]"))
    }

    @Test
    fun parseCopilotAuthCallbackUriValidatesSchemeHostTokenAndSanitizesErrors() {
        val success = MainActivity.parseCopilotAuthCallbackUri(
            "codevean://copilot-auth?token=cvb1_sample_bridge_token_001"
        )
        assertEquals(
            CopilotAuthCallbackResult.Success("cvb1_sample_bridge_token_001"),
            success
        )

        val oauthError = MainActivity.parseCopilotAuthCallbackUri(
            "codevean://copilot-auth?error=access_denied&error_description=User%20cancelled%20sign-in"
        )
        assertEquals(
            CopilotAuthCallbackResult.Error("User cancelled sign-in"),
            oauthError
        )

        val leakedTokenError = MainActivity.parseCopilotAuthCallbackUri(
            "codevean://copilot-auth?error=bad_session_cvb1_secret_leak_9999"
        ) as CopilotAuthCallbackResult.Error
        assertFalse(leakedTokenError.message.contains("cvb1_secret_leak_9999"))
        assertTrue(leakedTokenError.message.contains("[REDACTED]"))

        val missingToken = MainActivity.parseCopilotAuthCallbackUri("codevean://copilot-auth")
        assertTrue(missingToken is CopilotAuthCallbackResult.Error)

        val whitespaceToken = MainActivity.parseCopilotAuthCallbackUri(
            "codevean://copilot-auth?token=bad%20token%0Avalue"
        )
        assertTrue(whitespaceToken is CopilotAuthCallbackResult.Error)

        assertNull(MainActivity.parseCopilotAuthCallbackUri("https://65-52-164-114.sslip.io/auth/github"))
        assertNull(MainActivity.parseCopilotAuthCallbackUri("codevean://other-host?token=cvb1_abc"))
        assertNull(MainActivity.parseCopilotAuthCallbackUri(null))
    }
}
