package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.CopilotAuthCallbackResult
import com.sidvean.codevean.MainActivity
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.feature.core.CoreModelOption
import com.sidvean.codevean.feature.tools.formatCopilotResetDate
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CopilotBridgeTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun sampleRequest(
        tools: List<GeminiTool>? = null,
        contents: List<GeminiContent> = listOf(
            GeminiContent(
                role = "user",
                parts = listOf(GeminiPart(text = "Summarize this Kotlin file"))
            )
        )
    ): GeminiGenerateRequest = GeminiGenerateRequest(
        contents = contents,
        tools = tools
    )

    private fun readRequestBody(request: Request?): String {
        val body = request?.body ?: return ""
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readUtf8()
    }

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
    fun githubCopilotProviderUsesAutoOnlyWithNoHardcodedModels() {
        val provider = AiProvider.GITHUB_COPILOT
        assertEquals("GitHub Copilot", provider.displayName)
        assertEquals("Copilot", provider.shortLabel)
        assertEquals(SecretVault.KEY_COPILOT_BRIDGE_TOKEN, provider.vaultKey)
        assertEquals("byok_copilot_bridge_token", SecretVault.KEY_COPILOT_BRIDGE_TOKEN)
        assertEquals("https://65-52-164-114.sslip.io/v1", provider.defaultBaseUrl)
        assertEquals("https://65-52-164-114.sslip.io/auth/github", AiProvider.COPILOT_BRIDGE_AUTH_URL)
        assertEquals("auto", provider.defaultModelId)
        assertEquals("cvb1…", provider.keyPlaceholder)
        assertEquals("GitHub Copilot session", provider.keyTitle)
        assertFalse(provider.requiresCustomBaseUrl)
        assertEquals("cvb1", provider.maskedPrefixFor("cvb1_session_token_9876"))

        val fallbacks = provider.fallbackModels()
        assertEquals(1, fallbacks.size)
        assertEquals("auto", fallbacks.first().id)
        assertEquals("Auto — Let Copilot choose the best available model", fallbacks.first().description)
    }

    @Test
    fun resolveCopilotModelAfterLiveSyncFallsBackOnGpt4oOrRemovedModel() {
        val liveModels = listOf(
            CoreModelOption(id = "auto", displayName = "Auto"),
            CoreModelOption(id = "gpt-4.1-mini", displayName = "GPT-4.1 Mini"),
            CoreModelOption(id = "claude-3.7-sonnet", displayName = "Claude 3.7 Sonnet")
        )
        assertEquals(
            "auto",
            AiProvider.resolveCopilotModelAfterLiveSync("gpt-4o", liveModels)
        )
        assertEquals(
            "auto",
            AiProvider.resolveCopilotModelAfterLiveSync("removed-tier-model", liveModels)
        )
        assertEquals(
            "claude-3.7-sonnet",
            AiProvider.resolveCopilotModelAfterLiveSync("claude-3.7-sonnet", liveModels)
        )
        val noAutoLive = listOf(
            CoreModelOption(id = "gpt-4.1-mini", displayName = "GPT-4.1 Mini")
        )
        assertEquals(
            "gpt-4.1-mini",
            AiProvider.resolveCopilotModelAfterLiveSync("gpt-4o", noAutoLive)
        )
    }

    @Test
    fun githubCopilotFetchesLiveModelsVerbatimAndPrependsAutoAtTop() = runBlocking {
        var capturedRequest: Request? = null
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_models_token_5678")
        ) { request ->
            capturedRequest = request
            val body = """
                {
                  "object": "list",
                  "data": [
                    {"id": "custom-tier-alpha", "name": "Custom Tier Alpha"},
                    {"id": "copilot-preview-embedding-test", "name": "Copilot Preview"},
                    {"id": "o3-mini", "name": "o3-mini"}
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
        val models = result.getOrThrow()
        assertEquals(
            listOf("auto", "custom-tier-alpha", "copilot-preview-embedding-test", "o3-mini"),
            models.map { it.id }
        )
        assertEquals("Auto", models.first().displayName)
        assertEquals("Custom Tier Alpha", models[1].displayName)
    }

    @Test
    fun githubCopilotFetchesLiveUsageAndParsesQuotaSnapshots() = runBlocking {
        var capturedRequest: Request? = null
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_usage_token_4242")
        ) { request ->
            capturedRequest = request
            val body = """
                {
                  "plan": "student",
                  "resetDate": "2027-01-01",
                  "snapshots": {
                    "premium_interactions": {
                      "entitlement": 300,
                      "remaining": 245,
                      "percentRemaining": 81.67,
                      "unlimited": false
                    },
                    "chat": {
                      "entitlement": 0,
                      "remaining": 0,
                      "percentRemaining": 100,
                      "unlimited": true
                    },
                    "completions": {
                      "entitlement": 0,
                      "remaining": 0,
                      "percentRemaining": 100,
                      "unlimited": true
                    }
                  }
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

        val result = client.fetchCopilotUsage()
        assertTrue(result.isSuccess)
        assertEquals(
            "https://65-52-164-114.sslip.io/v1/copilot/usage",
            capturedRequest?.url?.toString()
        )
        assertEquals(
            "Bearer cvb1_usage_token_4242",
            capturedRequest?.header("Authorization")
        )
        val usage = result.getOrThrow()
        assertEquals("student", usage.plan)
        assertEquals("2027-01-01", usage.resetDate)
        assertEquals("Jan 1, 2027", formatCopilotResetDate(usage.resetDate))

        val premium = usage.premiumInteractions
        assertNotNull(premium)
        assertEquals(300, premium!!.entitlement)
        assertEquals(245, premium.remaining)
        assertEquals(81.67, premium.percentRemaining, 0.01)
        assertFalse(premium.unlimited)

        assertTrue(usage.chat?.unlimited == true)
        assertTrue(usage.completions?.unlimited == true)
    }

    @Test
    fun githubCopilotStreamsToolsToolCallsFollowUpAndFinalSseUsage() = runBlocking {
        var capturedRequest: Request? = null
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_live_bridge_token_1234")
        ) { request ->
            capturedRequest = request
            val ssePayload = buildString {
                append("data: {\"choices\":[{\"delta\":{\"content\":\"Checking file...\"},\"finish_reason\":null}]}\n\n")
                append(
                    "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_read_1\"," +
                        "\"type\":\"function\",\"function\":{\"name\":\"read_file\",\"arguments\":\"{\\\"path\\\":\"}}]},\"finish_reason\":null}]}\n\n"
                )
                append(
                    "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0," +
                        "\"function\":{\"arguments\":\"\\\"Main.kt\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n"
                )
                append(
                    "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":35,\"total_tokens\":155}}\n\n"
                )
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

        val toolDecl = GeminiFunctionDeclaration(
            name = "read_file",
            description = "Read a file from the workspace",
            parameters = buildJsonObject {
                put("type", "OBJECT")
                put(
                    "properties",
                    buildJsonObject {
                        put("path", buildJsonObject { put("type", "STRING") })
                    }
                )
            }
        )

        val events = client.streamGenerateContent(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "auto",
            requestPayload = sampleRequest(tools = listOf(GeminiTool(listOf(toolDecl))))
        ).toList()

        assertEquals(
            "https://65-52-164-114.sslip.io/v1/chat/completions",
            capturedRequest?.url?.toString()
        )
        assertEquals(
            "Bearer cvb1_live_bridge_token_1234",
            capturedRequest?.header("Authorization")
        )

        val requestJson = json.parseToJsonElement(readRequestBody(capturedRequest)).jsonObject
        assertEquals("auto", (requestJson["model"] as? JsonPrimitive)?.contentOrNull)
        assertTrue(requestJson["stream_options"]?.jsonObject?.get("include_usage") != null)
        val sentTools = requestJson["tools"]?.jsonArray
        assertNotNull(sentTools)
        assertEquals(1, sentTools!!.size)
        assertEquals(
            "read_file",
            (sentTools[0].jsonObject["function"]?.jsonObject?.get("name") as? JsonPrimitive)?.contentOrNull
        )

        val text = events.filterIsInstance<GeminiStreamEvent.TextChunk>().joinToString("") { it.text }
        assertEquals("Checking file...", text)

        val fnCalls = events.filterIsInstance<GeminiStreamEvent.FunctionCallReceived>()
        assertEquals(1, fnCalls.size)
        assertEquals("call_read_1", fnCalls.first().call.callId)
        assertEquals("read_file", fnCalls.first().call.name)
        assertEquals(
            "Main.kt",
            (fnCalls.first().call.args["path"] as? JsonPrimitive)?.contentOrNull
        )

        val usageEvents = events.filterIsInstance<GeminiStreamEvent.UsageUpdated>()
        assertEquals(1, usageEvents.size)
        assertEquals(120, usageEvents.first().promptTokens)
        assertEquals(35, usageEvents.first().candidatesTokens)
        assertEquals(155, usageEvents.first().totalTokens)

        // Verify follow-up role="tool" serialization preserves tool_call_id for GITHUB_COPILOT
        val followUpPayload = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "auto",
            requestPayload = sampleRequest(
                contents = listOf(
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Read Main.kt"))),
                    GeminiContent(
                        role = "model",
                        parts = listOf(
                            GeminiPart(
                                functionCall = GeminiFunctionCall(
                                    name = "read_file",
                                    args = buildJsonObject { put("path", "Main.kt") },
                                    callId = "call_read_1"
                                )
                            )
                        )
                    ),
                    GeminiContent(
                        role = "user",
                        parts = listOf(
                            GeminiPart(
                                functionResponse = GeminiFunctionResponse(
                                    name = "read_file",
                                    response = buildJsonObject { put("content", "fun main() {}") },
                                    callId = "call_read_1"
                                )
                            )
                        )
                    )
                )
            )
        )
        val messages = followUpPayload["messages"]!!.jsonArray
        val toolMessage = messages.last().jsonObject
        assertEquals("tool", (toolMessage["role"] as? JsonPrimitive)?.contentOrNull)
        assertEquals("call_read_1", (toolMessage["tool_call_id"] as? JsonPrimitive)?.contentOrNull)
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

        val missingUsageResult = disconnectedClient.fetchCopilotUsage()
        assertTrue(missingUsageResult.isFailure)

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
