package com.sidvean.codevean.feature.core

import android.app.Application
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.core.data.auth.GitHubTokenSource
import com.sidvean.codevean.core.data.auth.GitHubTokenStore
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiGenerateRequest
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GeminiStreamEvent
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubUserDto
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.feature.weave.CompletionEnterInputConnection
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CopilotRecoveryAndCompletionTest {

    // -------------------------------------------------------------------------
    // 1. Silent 401 Token Refresh & Retry in MultiProviderAiClient
    // -------------------------------------------------------------------------

    @Test
    fun `streamGenerateContent silently refreshes once on Copilot 401 and succeeds without error`() = runBlocking {
        val secrets = mutableMapOf(
            SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_expired_bridge_token",
            SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_valid_github_token"
        )
        val refreshCalls = AtomicInteger(0)
        val requestAuthHeaders = mutableListOf<String?>()

        val httpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val auth = req.header("Authorization")
                requestAuthHeaders += auth
                if (auth == "Bearer cvb1_expired_bridge_token") {
                    jsonResponse(req, 401, """{"error":{"message":"Token expired"}}""")
                } else {
                    val sse = """
                        data: {"choices":[{"delta":{"content":"Recovered seamlessly!"}}]}

                        data: [DONE]

                    """.trimIndent()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "text/event-stream")
                        .body(sse.toResponseBody("text/event-stream".toMediaType()))
                        .build()
                }
            }
            .build()

        val client = MultiProviderAiClient.forTestingDynamic(
            secretLookup = { key -> secrets[key] },
            okHttpClient = httpClient,
            copilotBridgeBaseUrl = "https://bridge.example.test/v1",
            onUnauthorizedSilentRefresh = {
                refreshCalls.incrementAndGet()
                secrets.remove(SecretVault.KEY_COPILOT_BRIDGE_TOKEN)
                true
            }
        )

        val events = client.streamGenerateContent(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = "auto",
            requestPayload = GeminiGenerateRequest(
                contents = listOf(GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi"))))
            )
        ).toList()

        assertEquals(1, refreshCalls.get())
        assertEquals(
            listOf("Bearer cvb1_expired_bridge_token", "Bearer gho_valid_github_token"),
            requestAuthHeaders
        )
        val text = events.filterIsInstance<GeminiStreamEvent.TextChunk>().joinToString("") { it.text }
        assertEquals("Recovered seamlessly!", text)
    }

    @Test
    fun `streamGenerateContent surfaces 401 after single failed refresh without infinite loop`() = runBlocking {
        val refreshCalls = AtomicInteger(0)
        val httpCalls = AtomicInteger(0)

        val httpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                httpCalls.incrementAndGet()
                jsonResponse(chain.request(), 401, """{"error":{"message":"Unauthorized"}}""")
            }
            .build()

        val client = MultiProviderAiClient.forTesting(
            secrets = mapOf(SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_revoked_token"),
            okHttpClient = httpClient,
            codeveanCloudBaseUrl = "https://cloud.example.test/v1",
            onUnauthorizedSilentRefresh = {
                refreshCalls.incrementAndGet()
                false
            }
        )

        val caught = runCatching {
            client.streamGenerateContent(
                provider = AiProvider.CODEVEAN_CLOUD,
                modelId = "auto",
                requestPayload = GeminiGenerateRequest(
                    contents = listOf(GeminiContent(role = "user", parts = listOf(GeminiPart(text = "ping"))))
                )
            ).toList()
        }.exceptionOrNull()

        assertTrue(caught is GeminiApiException.InvalidApiKey)
        assertEquals(401, (caught as GeminiApiException.InvalidApiKey).httpCode)
        assertEquals(1, refreshCalls.get())
        assertEquals(1, httpCalls.get())
    }

    @Test
    fun `fetchAvailableModels silently recovers once from Copilot 401`() = runBlocking {
        val secrets = mutableMapOf(
            SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_stale",
            SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_live"
        )
        val refreshCalls = AtomicInteger(0)

        val httpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.header("Authorization") == "Bearer cvb1_stale") {
                    jsonResponse(req, 401, """{"error":"expired"}""")
                } else {
                    jsonResponse(req, 200, """{"data":[{"id":"gpt-4.1","name":"GPT-4.1"}]}""")
                }
            }
            .build()

        val client = MultiProviderAiClient.forTestingDynamic(
            secretLookup = { key -> secrets[key] },
            okHttpClient = httpClient,
            copilotBridgeBaseUrl = "https://bridge.example.test/v1",
            onUnauthorizedSilentRefresh = {
                refreshCalls.incrementAndGet()
                secrets[SecretVault.KEY_COPILOT_BRIDGE_TOKEN] = "cvb1_fresh"
                true
            }
        )

        val result = client.fetchAvailableModels(AiProvider.GITHUB_COPILOT)
        assertTrue(result.isSuccess)
        assertEquals(1, refreshCalls.get())
        assertTrue(result.getOrThrow().any { it.id == "gpt-4.1" })
    }

    // -------------------------------------------------------------------------
    // 2. AuthRepository silent refresh & expiration marking
    // -------------------------------------------------------------------------

    @Test
    fun `silentlyRefreshCloudOrCopilotSession clears stale bridge token when GitHub token is valid`() = runBlocking {
        val store = FakeTokenStore(
            gitHubToken = "gho_live_oauth_token",
            copilotBridgeToken = "cvb1_expired_bridge"
        )
        val repo = AuthRepository(
            tokenStore = store,
            fetchGitHubUser = { Result.success(GitHubUserDto(login = "sidvean", name = "Sid")) },
            firebaseAuth = null,
            clearCredentialManagerState = {},
            resolveGoogleWebClientIdFn = { null }
        )

        val recovered = repo.silentlyRefreshCloudOrCopilotSession(
            provider = AiProvider.GITHUB_COPILOT,
            httpClient = null
        )

        assertTrue(recovered)
        assertNull("Stale bridge token should be cleared to fall back to valid GitHub token", store.copilotBridgeToken)
        assertEquals(GitHubConnectionHealth.VALID, repo.authState.value.gitHubHealth)
    }

    @Test
    fun `silentlyRefreshCloudOrCopilotSession exchanges valid GitHub token for fresh bridge token`() = runBlocking {
        val store = FakeTokenStore(
            gitHubToken = "gho_live_oauth_token",
            copilotBridgeToken = "cvb1_expired_bridge"
        )
        val exchangeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.url.encodedPath == "/auth/exchange" &&
                    req.header("Authorization") == "Bearer gho_live_oauth_token"
                ) {
                    jsonResponse(req, 200, """{"token":"cvb1_newly_minted_token"}""")
                } else {
                    jsonResponse(req, 404, """{}""")
                }
            }
            .build()
        val repo = AuthRepository(
            tokenStore = store,
            fetchGitHubUser = { Result.success(GitHubUserDto(login = "sidvean", name = "Sid")) },
            firebaseAuth = null,
            clearCredentialManagerState = {},
            resolveGoogleWebClientIdFn = { null }
        )

        val recovered = repo.silentlyRefreshCloudOrCopilotSession(
            provider = AiProvider.GITHUB_COPILOT,
            httpClient = exchangeClient,
            copilotBridgeBaseUrl = "https://bridge.example.test"
        )

        assertTrue(recovered)
        assertEquals("cvb1_newly_minted_token", store.copilotBridgeToken)
    }

    @Test
    fun `silentlyRefreshCloudOrCopilotSession marks expired and returns false when GitHub token is revoked`() = runBlocking {
        val store = FakeTokenStore(
            gitHubToken = "gho_revoked_token",
            copilotBridgeToken = null
        )
        val repo = AuthRepository(
            tokenStore = store,
            fetchGitHubUser = {
                Result.failure(GitHubApiException.Unauthorized(httpCode = 401, detail = "Bad credentials"))
            },
            firebaseAuth = null,
            clearCredentialManagerState = {},
            resolveGoogleWebClientIdFn = { null }
        )

        val recovered = repo.silentlyRefreshCloudOrCopilotSession(
            provider = AiProvider.CODEVEAN_CLOUD
        )

        assertFalse(recovered)
        assertEquals(GitHubConnectionHealth.EXPIRED, repo.authState.value.gitHubHealth)
    }

    // -------------------------------------------------------------------------
    // 3. Cloud/Copilot vs BYOK 401 Classification
    // -------------------------------------------------------------------------

    @Test
    fun `isCloudOrCopilot401 targets only Cloud and Copilot 401s while keeping Check Key for BYOK`() {
        val err401 = GeminiApiException.InvalidApiKey(401, "Provider")
        val errRateLimited = GeminiApiException.RateLimited("Quota reached")

        assertTrue(CoreViewModel.isCloudOrCopilot401(AiProvider.CODEVEAN_CLOUD, err401))
        assertTrue(CoreViewModel.isCloudOrCopilot401(AiProvider.GITHUB_COPILOT, err401))
        assertFalse(CoreViewModel.isCloudOrCopilot401(AiProvider.CODEVEAN_CLOUD, errRateLimited))

        assertFalse(CoreViewModel.isCloudOrCopilot401(AiProvider.GEMINI, err401))
        assertFalse(CoreViewModel.isCloudOrCopilot401(AiProvider.OPENROUTER, err401))
        assertFalse(CoreViewModel.isCloudOrCopilot401(AiProvider.OPENAI, err401))
        assertFalse(CoreViewModel.isCloudOrCopilot401(AiProvider.ANTHROPIC, err401))
        assertFalse(CoreViewModel.isCloudOrCopilot401(AiProvider.CUSTOM_OPENAI, err401))
    }

    // -------------------------------------------------------------------------
    // 4. Sora CompletionEnterInputConnection Soft-Keyboard Enter Acceptance
    // -------------------------------------------------------------------------

    @Test
    fun `CompletionEnterInputConnection accepts suggestion on newline commit or Enter key only when showing`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val targetView = View(context)
        val committedTexts = mutableListOf<String>()
        val forwardedKeyEvents = mutableListOf<KeyEvent>()
        val recordingBase = object : BaseInputConnection(targetView, true) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                committedTexts += text?.toString().orEmpty()
                return true
            }

            override fun sendKeyEvent(event: KeyEvent?): Boolean {
                if (event != null) forwardedKeyEvents += event
                return true
            }
        }

        var showing = true
        val selectCalls = AtomicInteger(0)
        val ic = CompletionEnterInputConnection(
            target = recordingBase,
            isCompletionShowing = { showing },
            selectCompletion = {
                selectCalls.incrementAndGet()
                true
            }
        )

        // 1. Soft keyboard commits "\n" while popup is showing -> selects completion, does NOT insert newline
        assertTrue(ic.commitText("\n", 1))
        assertEquals(1, selectCalls.get())
        assertTrue("Newline must be consumed when completion popup is visible", committedTexts.isEmpty())

        // 2. Soft keyboard sends KEYCODE_ENTER ACTION_DOWN + ACTION_UP while popup is showing -> selects & consumes both
        assertTrue(ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)))
        assertTrue(ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER)))
        assertEquals(2, selectCalls.get())
        assertTrue("Enter key events must be consumed when completion popup is visible", forwardedKeyEvents.isEmpty())

        // 3. When popup is closed, both "\n" and KEYCODE_ENTER forward normally
        showing = false
        assertTrue(ic.commitText("\n", 1))
        assertTrue(ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)))
        assertEquals(2, selectCalls.get())
        assertEquals(listOf("\n"), committedTexts)
        assertEquals(1, forwardedKeyEvents.size)
    }

    private fun jsonResponse(request: Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .header("Content-Type", "application/json")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    private class FakeTokenStore(
        var gitHubToken: String?,
        var copilotBridgeToken: String?,
        var source: GitHubTokenSource = GitHubTokenSource.OAUTH
    ) : GitHubTokenStore {
        override suspend fun saveGitHubToken(token: String, source: GitHubTokenSource) {
            gitHubToken = token
            this.source = source
        }

        override suspend fun clearGitHubToken() {
            gitHubToken = null
            source = GitHubTokenSource.NONE
        }

        override fun hasGitHubToken(): Boolean = !gitHubToken.isNullOrBlank()

        override fun getGitHubTokenSource(): GitHubTokenSource = source

        override suspend fun getGitHubToken(): String? = gitHubToken

        override suspend fun getCopilotBridgeToken(): String? = copilotBridgeToken

        override suspend fun saveCopilotBridgeToken(token: String) {
            copilotBridgeToken = token
        }

        override suspend fun clearCopilotBridgeToken() {
            copilotBridgeToken = null
        }
    }
}
