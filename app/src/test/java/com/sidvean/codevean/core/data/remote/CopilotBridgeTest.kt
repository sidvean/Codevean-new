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
    fun parseCopilotAuthCallbackUriValidatesSchemeHostTokenStateAndSanitizesErrors() {
        val validState = "0123456789abcdef0123456789abcdef"
        val nowMs = 1_750_000_000_000L
        val validExpiryMs = nowMs + 60_000L

        val success = MainActivity.parseCopilotAuthCallbackUri(
            rawUri = "codevean://copilot-auth?token=cvb1_sample_bridge_token_001&state=$validState",
            expectedState = validState,
            stateExpiresAtEpochMs = validExpiryMs,
            nowEpochMs = nowMs
        )
        assertEquals(
            CopilotAuthCallbackResult.Success("cvb1_sample_bridge_token_001"),
            success
        )

        val oauthError = MainActivity.parseCopilotAuthCallbackUri(
            rawUri = "codevean://copilot-auth?error=access_denied&error_description=User%20cancelled%20sign-in&state=$validState",
            expectedState = validState,
            stateExpiresAtEpochMs = validExpiryMs,
            nowEpochMs = nowMs
        )
        assertEquals(
            CopilotAuthCallbackResult.Error("User cancelled sign-in"),
            oauthError
        )

        val leakedTokenError = MainActivity.parseCopilotAuthCallbackUri(
            rawUri = "codevean://copilot-auth?error=bad_session_cvb1_secret_leak_9999&state=$validState",
            expectedState = validState,
            stateExpiresAtEpochMs = validExpiryMs,
            nowEpochMs = nowMs
        ) as CopilotAuthCallbackResult.Error
        assertFalse(leakedTokenError.message.contains("cvb1_secret_leak_9999"))
        assertTrue(leakedTokenError.message.contains("[REDACTED]"))

        val missingToken = MainActivity.parseCopilotAuthCallbackUri(
            rawUri = "codevean://copilot-auth?state=$validState",
            expectedState = validState,
            stateExpiresAtEpochMs = validExpiryMs,
            nowEpochMs = nowMs
        )
        assertTrue(missingToken is CopilotAuthCallbackResult.Error)

        val whitespaceToken = MainActivity.parseCopilotAuthCallbackUri(
            rawUri = "codevean://copilot-auth?token=bad%20token%0Avalue&state=$validState",
            expectedState = validState,
            stateExpiresAtEpochMs = validExpiryMs,
            nowEpochMs = nowMs
        )
        assertTrue(whitespaceToken is CopilotAuthCallbackResult.Error)

        // CSRF rejections: missing state, mismatched state, expired state, or no active expected state
        assertNull(
            MainActivity.parseCopilotAuthCallbackUri(
                rawUri = "codevean://copilot-auth?token=cvb1_sample_bridge_token_001",
                expectedState = validState,
                stateExpiresAtEpochMs = validExpiryMs,
                nowEpochMs = nowMs
            )
        )
        assertNull(
            MainActivity.parseCopilotAuthCallbackUri(
                rawUri = "codevean://copilot-auth?token=cvb1_sample_bridge_token_001&state=fedcba9876543210fedcba9876543210",
                expectedState = validState,
                stateExpiresAtEpochMs = validExpiryMs,
                nowEpochMs = nowMs
            )
        )
        assertNull(
            MainActivity.parseCopilotAuthCallbackUri(
                rawUri = "codevean://copilot-auth?token=cvb1_sample_bridge_token_001&state=$validState",
                expectedState = validState,
                stateExpiresAtEpochMs = nowMs - 1L,
                nowEpochMs = nowMs
            )
        )
        assertNull(
            MainActivity.parseCopilotAuthCallbackUri(
                rawUri = "codevean://copilot-auth?token=cvb1_sample_bridge_token_001&state=$validState",
                expectedState = null,
                stateExpiresAtEpochMs = validExpiryMs,
                nowEpochMs = nowMs
            )
        )

        assertNull(MainActivity.parseCopilotAuthCallbackUri("https://65-52-164-114.sslip.io/auth/github", validState))
        assertNull(MainActivity.parseCopilotAuthCallbackUri("codevean://other-host?token=cvb1_abc&state=$validState", validState))
        assertNull(MainActivity.parseCopilotAuthCallbackUri(null, validState))
    }

    @Test
    fun buildCopilotAuthLaunchUrlAppendsStateQueryParamCleanly() {
        val nonce = "0123456789abcdef0123456789abcdef"
        assertEquals(
            "https://65-52-164-114.sslip.io/auth/github?state=$nonce",
            MainActivity.buildCopilotAuthLaunchUrl("https://65-52-164-114.sslip.io/auth/github", nonce)
        )
        assertEquals(
            "https://65-52-164-114.sslip.io/auth/github?client=android&state=$nonce",
            MainActivity.buildCopilotAuthLaunchUrl("https://65-52-164-114.sslip.io/auth/github?client=android", nonce)
        )
        assertEquals(
            nonce,
            MainActivity.extractCopilotAuthStateParam("codevean://copilot-auth?token=cvb1_abc&state=$nonce")
        )
    }

    @Test
    fun githubCopilotAutoBindsToPrimaryGitHubTokenAndPrefersDedicatedBridgeToken() = runBlocking {
        var capturedAuthHeader: String? = null
        val fallbackClient = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_primary_github_login_token")
        ) { request ->
            capturedAuthHeader = request.header("Authorization")
            val body = """{"object":"list","data":[{"id":"gpt-4.1","name":"GPT-4.1"}]}"""
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "application/json")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }

        assertEquals(
            "gho_primary_github_login_token",
            fallbackClient.resolveBearerToken(AiProvider.GITHUB_COPILOT)
        )
        val modelsResult = fallbackClient.fetchAvailableModels(AiProvider.GITHUB_COPILOT)
        assertTrue(modelsResult.isSuccess)
        assertEquals("Bearer gho_primary_github_login_token", capturedAuthHeader)

        val dedicatedClient = clientWithResponder(
            secrets = mapOf(
                SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_primary_github_login_token",
                SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_dedicated_override_token"
            )
        ) { request ->
            capturedAuthHeader = request.header("Authorization")
            val body = """{"plan":"individual","resetDate":"2027-02-01","snapshots":{}}"""
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "application/json")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }

        assertEquals(
            "cvb1_dedicated_override_token",
            dedicatedClient.resolveBearerToken(AiProvider.GITHUB_COPILOT)
        )
        val usageResult = dedicatedClient.fetchCopilotUsage()
        assertTrue(usageResult.isSuccess)
        assertEquals("Bearer cvb1_dedicated_override_token", capturedAuthHeader)
    }

    @Test
    fun githubCopilotCollapsesFusionVariantsIntoSingleCopilotFusionModel() = runBlocking {
        val client = clientWithResponder(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_fusion_test_token")
        ) { request ->
            val body = """
                {
                  "object": "list",
                  "data": [
                    {"id": "fusion:standard", "name": "Fusion Standard"},
                    {"id": "fusion:high", "name": "Fusion High"},
                    {"id": "fusion:max", "name": "Fusion Max"},
                    {"id": "claude-sonnet-4", "name": "Claude Sonnet 4"},
                    {"id": "gpt-4.1", "name": "GPT-4.1"}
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

        val models = client.fetchAvailableModels(AiProvider.GITHUB_COPILOT).getOrThrow()
        assertEquals(
            listOf("auto", "fusion", "claude-sonnet-4", "gpt-4.1"),
            models.map { it.id }
        )
        assertEquals(AiProvider.COPILOT_FUSION_DISPLAY_NAME, models[1].displayName)
        assertEquals(AiProvider.COPILOT_FUSION_DESCRIPTION, models[1].description)

        // Saved legacy fusion:<tier> ids normalize cleanly to "fusion"
        val coreModelOptions = models.map { CoreModelOption(id = it.id, displayName = it.displayName) }
        assertEquals(
            AiProvider.COPILOT_FUSION_MODEL_ID,
            AiProvider.resolveCopilotModelAfterLiveSync("fusion:high", coreModelOptions)
        )
        assertEquals(
            AiProvider.COPILOT_FUSION_MODEL_ID,
            AiProvider.resolveCopilotModelAfterLiveSync("fusion", coreModelOptions)
        )
    }

    @Test
    fun effortLevelMapsCorrectlyAcrossAllProviders() {
        val client = clientWithResponder(
            secrets = mapOf(
                SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_effort_test",
                SecretVault.KEY_OPENAI_API_KEY to "sk-test",
                SecretVault.KEY_OPENROUTER_API_KEY to "sk-or-test",
                SecretVault.KEY_ANTHROPIC_API_KEY to "sk-ant-test"
            )
        ) { error("No network calls expected for payload builder tests") }

        val req = sampleRequest()

        // 1. GITHUB_COPILOT with Copilot Fusion sends fusion:<effort> and omits reasoning_effort
        val copilotFusionStd = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "fusion",
            requestPayload = req,
            effortLevel = AiEffortLevel.STANDARD
        )
        assertEquals("fusion:standard", (copilotFusionStd["model"] as? JsonPrimitive)?.contentOrNull)
        assertNull(copilotFusionStd["reasoning_effort"])

        val copilotFusionHigh = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "fusion",
            requestPayload = req,
            effortLevel = AiEffortLevel.HIGH
        )
        assertEquals("fusion:high", (copilotFusionHigh["model"] as? JsonPrimitive)?.contentOrNull)
        assertNull(copilotFusionHigh["reasoning_effort"])

        val copilotFusionMax = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "fusion",
            requestPayload = req,
            effortLevel = AiEffortLevel.MAX
        )
        assertEquals("fusion:max", (copilotFusionMax["model"] as? JsonPrimitive)?.contentOrNull)
        assertNull(copilotFusionMax["reasoning_effort"])

        // 2. GITHUB_COPILOT non-fusion sends reasoning_effort low / high / max
        val copilotAutoStd = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "auto",
            requestPayload = req,
            effortLevel = AiEffortLevel.STANDARD
        )
        assertEquals("auto", (copilotAutoStd["model"] as? JsonPrimitive)?.contentOrNull)
        assertEquals("low", (copilotAutoStd["reasoning_effort"] as? JsonPrimitive)?.contentOrNull)

        val copilotAutoHigh = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "auto",
            requestPayload = req,
            effortLevel = AiEffortLevel.HIGH
        )
        assertEquals("high", (copilotAutoHigh["reasoning_effort"] as? JsonPrimitive)?.contentOrNull)

        val copilotAutoMax = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "auto",
            requestPayload = req,
            effortLevel = AiEffortLevel.MAX
        )
        assertEquals("max", (copilotAutoMax["reasoning_effort"] as? JsonPrimitive)?.contentOrNull)

        // 3. OPENAI reasoning model maps STANDARD->medium, HIGH/MAX->high; non-reasoning omits it
        val openAiReasoningStd = client.buildOpenAiChatPayload(
            provider = AiProvider.OPENAI,
            modelId = "o4-mini",
            requestPayload = req,
            effortLevel = AiEffortLevel.STANDARD
        )
        assertEquals("medium", (openAiReasoningStd["reasoning_effort"] as? JsonPrimitive)?.contentOrNull)

        val openAiReasoningMax = client.buildOpenAiChatPayload(
            provider = AiProvider.OPENAI,
            modelId = "o4-mini",
            requestPayload = req,
            effortLevel = AiEffortLevel.MAX
        )
        assertEquals("high", (openAiReasoningMax["reasoning_effort"] as? JsonPrimitive)?.contentOrNull)

        val openAiStandardModel = client.buildOpenAiChatPayload(
            provider = AiProvider.OPENAI,
            modelId = "gpt-4.1",
            requestPayload = req,
            effortLevel = AiEffortLevel.HIGH
        )
        assertNull(openAiStandardModel["reasoning_effort"])

        // 4. OPENROUTER / CUSTOM_OPENAI / CODEVEAN_CLOUD send reasoning_effort high on HIGH/MAX
        val openRouterHigh = client.buildOpenAiChatPayload(
            provider = AiProvider.OPENROUTER,
            modelId = "anthropic/claude-sonnet-4",
            requestPayload = req,
            effortLevel = AiEffortLevel.HIGH
        )
        assertEquals("high", (openRouterHigh["reasoning_effort"] as? JsonPrimitive)?.contentOrNull)

        val cloudDeepStd = client.buildOpenAiChatPayload(
            provider = AiProvider.CODEVEAN_CLOUD,
            modelId = "deep",
            requestPayload = req,
            effortLevel = AiEffortLevel.STANDARD
        )
        assertEquals("medium", (cloudDeepStd["reasoning_effort"] as? JsonPrimitive)?.contentOrNull)

        // 5. GEMINI maps STANDARD/HIGH/MAX to thinkingBudget 1024/8192/24576 on Gemini 2.5+
        val geminiStd = GeminiApiClient.buildEffectiveRequest(
            requestPayload = req,
            enableThinking = true,
            modelId = "gemini-2.5-pro",
            effortLevel = AiEffortLevel.STANDARD
        )
        assertEquals(1024, geminiStd.generationConfig?.thinkingConfig?.thinkingBudget)

        val geminiHigh = GeminiApiClient.buildEffectiveRequest(
            requestPayload = req,
            enableThinking = true,
            modelId = "gemini-2.5-pro",
            effortLevel = AiEffortLevel.HIGH
        )
        assertEquals(8192, geminiHigh.generationConfig?.thinkingConfig?.thinkingBudget)

        val geminiMax = GeminiApiClient.buildEffectiveRequest(
            requestPayload = req,
            enableThinking = true,
            modelId = "gemini-2.5-pro",
            effortLevel = AiEffortLevel.MAX
        )
        assertEquals(24576, geminiMax.generationConfig?.thinkingConfig?.thinkingBudget)

        // 6. ANTHROPIC omits thinking on STANDARD, enables 8192/16384 budget on HIGH/MAX for Claude 4+
        val anthropicStd = client.buildAnthropicPayload(
            modelId = "claude-sonnet-4-20250514",
            requestPayload = req,
            enableThinking = true,
            effortLevel = AiEffortLevel.STANDARD
        )
        assertNull(anthropicStd["thinking"])

        val anthropicHigh = client.buildAnthropicPayload(
            modelId = "claude-sonnet-4-20250514",
            requestPayload = req,
            enableThinking = true,
            effortLevel = AiEffortLevel.HIGH
        )
        assertEquals(
            "8192",
            (anthropicHigh["thinking"]?.jsonObject?.get("budget_tokens") as? JsonPrimitive)?.contentOrNull
        )

        val anthropicMax = client.buildAnthropicPayload(
            modelId = "claude-sonnet-4-20250514",
            requestPayload = req,
            enableThinking = true,
            effortLevel = AiEffortLevel.MAX
        )
        assertEquals(
            "16384",
            (anthropicMax["thinking"]?.jsonObject?.get("budget_tokens") as? JsonPrimitive)?.contentOrNull
        )
    }

    @Test
    fun quickSwitcherDefaultsStrictlyToCopilotAndRevealsOptedInExtraProviders() {
        val defaultState = com.sidvean.codevean.feature.core.CoreUiState(
            configuredProviders = setOf(
                AiProvider.GITHUB_COPILOT,
                AiProvider.GEMINI,
                AiProvider.OPENROUTER
            )
        )
        assertEquals(AiProvider.GITHUB_COPILOT, defaultState.selectedProvider)
        assertEquals(
            listOf(AiProvider.GITHUB_COPILOT),
            defaultState.quickSwitcherProviders
        )

        val withOptInExtras = com.sidvean.codevean.feature.core.CoreUiState(
            selectedProvider = AiProvider.GITHUB_COPILOT,
            enabledExtraProviders = setOf(AiProvider.GEMINI, AiProvider.OPENROUTER),
            configuredProviders = setOf(
                AiProvider.GITHUB_COPILOT,
                AiProvider.GEMINI,
                AiProvider.OPENROUTER
            )
        )
        assertEquals(
            listOf(
                AiProvider.GITHUB_COPILOT,
                AiProvider.GEMINI,
                AiProvider.OPENROUTER
            ),
            withOptInExtras.quickSwitcherProviders
        )
    }

    @Test
    fun copilotQuotaSnapshotComputesUsedCountPercentAndFractionAccurately() {
        val snapshot = CopilotQuotaSnapshot(
            entitlement = 300,
            remaining = 245,
            percentRemaining = 81.67,
            unlimited = false
        )
        assertEquals(55, snapshot.used)
        assertEquals(18.33, snapshot.usedPercent, 0.05)
        assertEquals(55f / 300f, snapshot.usedFraction, 0.005f)

        val fullSnapshot = CopilotQuotaSnapshot(
            entitlement = 50,
            remaining = 0,
            percentRemaining = 0.0,
            unlimited = false
        )
        assertEquals(50, fullSnapshot.used)
        assertEquals(100.0, fullSnapshot.usedPercent, 0.01)
        assertEquals(1.0f, fullSnapshot.usedFraction, 0.001f)

        val unlimitedSnapshot = CopilotQuotaSnapshot(
            entitlement = 0,
            remaining = 0,
            percentRemaining = 100.0,
            unlimited = true
        )
        assertEquals(0, unlimitedSnapshot.used)
        assertEquals(0.0, unlimitedSnapshot.usedPercent, 0.01)
        assertEquals(0.0f, unlimitedSnapshot.usedFraction, 0.001f)
    }

    @Test
    fun githubCopilotForwardsPdfAndBinaryInlineAttachmentsAsFilePartsWhileOtherOpenAiProvidersOmitThem() {
        val client = clientWithResponder(secrets = emptyMap()) { error("no network") }
        val requestWithPdfImageAndBin = sampleRequest(
            contents = listOf(
                GeminiContent(
                    role = "user",
                    parts = listOf(
                        GeminiPart(text = "Summarize this spec"),
                        GeminiPart(
                            inlineData = GeminiInlineData(
                                mimeType = "image/png",
                                data = "iVBORw0KGgo="
                            )
                        ),
                        GeminiPart(
                            inlineData = GeminiInlineData(
                                mimeType = "application/pdf",
                                data = "JVBERi0xLjQK"
                            )
                        ),
                        GeminiPart(
                            inlineData = GeminiInlineData(
                                mimeType = "application/octet-stream",
                                data = "AQIDBA=="
                            )
                        )
                    )
                )
            )
        )

        val copilotPayload = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "gpt-4.1",
            requestPayload = requestWithPdfImageAndBin
        )
        val copilotUserMsg = copilotPayload["messages"]!!.jsonArray.last().jsonObject
        assertEquals("user", (copilotUserMsg["role"] as JsonPrimitive).content)
        val copilotParts = copilotUserMsg["content"]!!.jsonArray
        assertEquals(4, copilotParts.size)

        // Text part has NO omitted-attachment notice
        val textPart = copilotParts[0].jsonObject
        assertEquals("text", (textPart["type"] as JsonPrimitive).content)
        assertEquals("Summarize this spec", (textPart["text"] as JsonPrimitive).content)

        // Image part preserved
        val imagePart = copilotParts[1].jsonObject
        assertEquals("image_url", (imagePart["type"] as JsonPrimitive).content)
        assertEquals(
            "data:image/png;base64,iVBORw0KGgo=",
            (imagePart["image_url"]!!.jsonObject["url"] as JsonPrimitive).content
        )

        // PDF forwarded as OpenAI file part
        val pdfPart = copilotParts[2].jsonObject
        assertEquals("file", (pdfPart["type"] as JsonPrimitive).content)
        val pdfFile = pdfPart["file"]!!.jsonObject
        assertEquals("document.pdf", (pdfFile["filename"] as JsonPrimitive).content)
        assertEquals(
            "data:application/pdf;base64,JVBERi0xLjQK",
            (pdfFile["file_data"] as JsonPrimitive).content
        )

        // Generic binary forwarded with attachment.bin fallback
        val binPart = copilotParts[3].jsonObject
        assertEquals("file", (binPart["type"] as JsonPrimitive).content)
        val binFile = binPart["file"]!!.jsonObject
        assertEquals("attachment.bin", (binFile["filename"] as JsonPrimitive).content)
        assertEquals(
            "data:application/octet-stream;base64,AQIDBA==",
            (binFile["file_data"] as JsonPrimitive).content
        )

        // PDF-only message (no images, no text) still uses JSON array content for GITHUB_COPILOT
        val pdfOnlyRequest = sampleRequest(
            contents = listOf(
                GeminiContent(
                    role = "user",
                    parts = listOf(
                        GeminiPart(
                            inlineData = GeminiInlineData(
                                mimeType = "application/pdf",
                                data = "JVBERi0xLjQK"
                            )
                        )
                    )
                )
            )
        )
        val copilotPdfOnlyPayload = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "gpt-4.1",
            requestPayload = pdfOnlyRequest
        )
        val copilotPdfOnlyParts = copilotPdfOnlyPayload["messages"]!!.jsonArray.last().jsonObject["content"]!!.jsonArray
        assertEquals(1, copilotPdfOnlyParts.size)
        assertEquals("file", (copilotPdfOnlyParts[0].jsonObject["type"] as JsonPrimitive).content)

        // OpenAI and OpenRouter keep omitting non-image attachments as plain text notice
        listOf(AiProvider.OPENAI, AiProvider.OPENROUTER).forEach { nonCopilotProvider ->
            val otherPayload = client.buildOpenAiChatPayload(
                provider = nonCopilotProvider,
                modelId = nonCopilotProvider.defaultModelId,
                requestPayload = pdfOnlyRequest
            )
            val otherUserContent = otherPayload["messages"]!!.jsonArray.last().jsonObject["content"] as JsonPrimitive
            assertTrue(
                "${nonCopilotProvider.name} must continue omitting PDF attachments",
                otherUserContent.content.contains("[Binary attachment (application/pdf) omitted:")
            )
        }
    }
}
