package com.sidvean.codevean

import android.app.Application
import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.core.data.auth.GitHubTokenSource
import com.sidvean.codevean.core.data.auth.SharedAuthProfileCache
import com.sidvean.codevean.core.data.local.CodeveanDatabase
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.AppUpdateInfo
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.runtime.BackgroundJobClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.LocalWebPreviewServer
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.core.di.WorkspaceFileChangeEvent
import com.sidvean.codevean.feature.projects.LocalProjectsRepository
import com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
import com.sidvean.codevean.feature.tools.AdminEndpointPingStatus
import com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState
import com.sidvean.codevean.feature.tools.AdminToolsModalSheet
import com.sidvean.codevean.feature.tools.ToolsUiState
import com.sidvean.codevean.feature.tools.ToolsViewModel
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Collections
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class Phase3SecurityHardeningTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var database: CodeveanDatabase
    private lateinit var settingsRepository: SettingsRepository
    private var viewModelStore: ViewModelStore? = null
    private var activeVmJob: Job? = null
    private val tempDirs = mutableListOf<File>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("codevean_secret_vault", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("codevean_shared_auth_profile", Context.MODE_PRIVATE).edit().clear().commit()
        database = Room.inMemoryDatabaseBuilder(context, CodeveanDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settingsRepository = SettingsRepository(context)
        runBlocking {
            settingsRepository.setCustomRunnerUrl("")
        }
    }

    @After
    fun tearDown() {
        viewModelStore?.clear()
        viewModelStore = null
        val vmJob = activeVmJob
        activeVmJob = null
        val deadline = System.currentTimeMillis() + 2_000L
        while (vmJob != null && !vmJob.isCompleted && System.currentTimeMillis() < deadline) {
            testDispatcher.scheduler.advanceUntilIdle()
            if (!vmJob.isCompleted) Thread.sleep(10L)
        }
        testDispatcher.scheduler.advanceUntilIdle()
        runBlocking {
            settingsRepository.setCustomRunnerUrl("")
        }
        context.getSharedPreferences("codevean_secret_vault", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("codevean_shared_auth_profile", Context.MODE_PRIVATE).edit().clear().commit()
        tempDirs.forEach { runCatching { it.deleteRecursively() } }
        tempDirs.clear()
        database.close()
        Dispatchers.resetMain()
    }

    private fun awaitCondition(
        timeoutMs: Long = 5_000L,
        message: () -> String = { "Timed out waiting for condition" },
        condition: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            testDispatcher.scheduler.advanceUntilIdle()
            if (condition()) return
            Thread.sleep(15L)
        }
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(message(), condition())
    }

    private class InMemoryAesKeyProvider(
        private var throwInvalidationOnceOnGet: Boolean = false
    ) : SecretVault.VaultKeyProvider {
        var deleteCount: Int = 0
            private set
        var generateCount: Int = 0
            private set
        private var currentKey: SecretKey = createKey()

        private fun createKey(): SecretKey {
            val gen = KeyGenerator.getInstance("AES")
            gen.init(256)
            return gen.generateKey()
        }

        override fun getOrCreateAesKey(): SecretKey {
            if (throwInvalidationOnceOnGet) {
                throwInvalidationOnceOnGet = false
                throw KeyPermanentlyInvalidatedException("Simulated lockscreen enrollment reset")
            }
            return currentKey
        }

        override fun deleteKey() {
            deleteCount++
        }

        override fun generateFreshAesKey(): SecretKey {
            generateCount++
            currentKey = createKey()
            return currentKey
        }
    }

    // -------------------------------------------------------------------------
    // BUG-18a: LocalWebPreviewServer HTTP Host header validation (DNS rebinding)
    // -------------------------------------------------------------------------

    @Test
    fun localWebPreviewServer_enforcesLoopbackHostHeader_andRejectsForeignOrMalformedHosts() {
        val rootDir = File(context.cacheDir, "preview-host-check-${System.nanoTime()}").apply {
            mkdirs()
            File(this, "index.html").writeText("<html><body><h1>Preview OK</h1></body></html>")
        }
        tempDirs += rootDir

        val server = LocalWebPreviewServer()
        val port = server.ensureStarted(rootDir)
        try {
            fun sendRawRequest(headers: List<String>): Pair<Int, String> {
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 3_000
                    val raw = buildString {
                        append("GET /index.html HTTP/1.1\r\n")
                        headers.forEach { append(it).append("\r\n") }
                        append("Connection: close\r\n")
                        append("\r\n")
                    }
                    socket.getOutputStream().write(raw.toByteArray(StandardCharsets.US_ASCII))
                    socket.getOutputStream().flush()
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                    val statusLine = reader.readLine().orEmpty()
                    val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
                    val body = reader.readText()
                    return code to body
                }
            }

            assertEquals(200, sendRawRequest(listOf("Host: 127.0.0.1:$port")).first)
            assertEquals(200, sendRawRequest(listOf("Host: localhost:$port")).first)
            assertEquals(200, sendRawRequest(listOf("Host: 127.0.0.1")).first)
            assertEquals(200, sendRawRequest(listOf("Host: LOCALHOST")).first)

            val foreign = sendRawRequest(listOf("Host: evil.example.com:$port"))
            assertEquals(403, foreign.first)
            assertTrue(foreign.second.contains("Forbidden Host header"))

            val wrongPort = sendRawRequest(listOf("Host: 127.0.0.1:${port + 1}"))
            assertEquals(403, wrongPort.first)

            val missingHost = sendRawRequest(emptyList())
            assertEquals(403, missingHost.first)

            val duplicateHost = sendRawRequest(listOf("Host: 127.0.0.1:$port", "Host: attacker.invalid"))
            assertEquals(403, duplicateHost.first)
        } finally {
            server.stop()
        }
    }

    // -------------------------------------------------------------------------
    // BUG-13: SecretVault atomic token+provenance writes & reset propagation
    // -------------------------------------------------------------------------

    @Test
    fun secretVault_savesAndClearsTokenWithProvenanceAtomically_andResetsOnKeyInvalidation() = runBlocking {
        val prefs = context.getSharedPreferences("codevean_secret_vault", Context.MODE_PRIVATE)
        val keyProvider = InMemoryAesKeyProvider()
        val vault = SecretVault(context, keyProvider)

        val saveEvent = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000L) {
                vault.vaultChanges.first { it == SecretVault.KEY_GITHUB_OAUTH_TOKEN }
            }
        }
        vault.saveGitHubToken("gho_atomic_test_token_123", GitHubTokenSource.OAUTH)
        assertEquals(SecretVault.KEY_GITHUB_OAUTH_TOKEN, saveEvent.await())

        assertTrue(vault.hasGitHubToken())
        assertEquals("gho_atomic_test_token_123", vault.getGitHubToken())
        assertEquals(GitHubTokenSource.OAUTH, vault.getGitHubTokenSource())
        assertEquals(
            GitHubTokenSource.OAUTH.name,
            prefs.getString(SecretVault.KEY_GITHUB_TOKEN_SOURCE, null)
        )

        val clearEvent = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000L) {
                vault.vaultChanges.first { it == SecretVault.KEY_GITHUB_OAUTH_TOKEN }
            }
        }
        vault.clearGitHubToken()
        assertEquals(SecretVault.KEY_GITHUB_OAUTH_TOKEN, clearEvent.await())
        assertFalse(vault.hasGitHubToken())
        assertEquals(GitHubTokenSource.NONE, vault.getGitHubTokenSource())
        assertFalse(prefs.contains(SecretVault.KEY_GITHUB_OAUTH_TOKEN))
        assertFalse(prefs.contains(SecretVault.KEY_GITHUB_TOKEN_SOURCE))

        // Auto-reset on KeyPermanentlyInvalidatedException wipes stale prefs & emits KEY_VAULT_RESET
        val invalidatingProvider = InMemoryAesKeyProvider(throwInvalidationOnceOnGet = true)
        val resettingVault = SecretVault(context, invalidatingProvider)
        prefs.edit()
            .putString(SecretVault.KEY_GEMINI_API_KEY, "stale_ciphertext")
            .putString(SecretVault.KEY_GITHUB_OAUTH_TOKEN, "stale_token")
            .putString(SecretVault.KEY_GITHUB_TOKEN_SOURCE, GitHubTokenSource.OAUTH.name)
            .commit()

        val resetEvent = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000L) {
                resettingVault.vaultChanges.first { it == SecretVault.KEY_VAULT_RESET }
            }
        }
        resettingVault.saveGitHubToken("gho_fresh_after_reset", GitHubTokenSource.OAUTH)
        assertEquals(SecretVault.KEY_VAULT_RESET, resetEvent.await())
        assertEquals(1, invalidatingProvider.deleteCount)
        assertEquals(1, invalidatingProvider.generateCount)
        assertFalse("Stale unrelated secrets must be wiped on vault reset", resettingVault.hasSecret(SecretVault.KEY_GEMINI_API_KEY))
        assertEquals("gho_fresh_after_reset", resettingVault.getGitHubToken())
    }

    @Test
    fun authRepository_clearsGitHubStateAndProfileCacheWhenSecretVaultResets() = runBlocking {
        val keyProvider = InMemoryAesKeyProvider()
        val vault = SecretVault(context, keyProvider)
        vault.saveGitHubToken("gho_valid_founder_token", GitHubTokenSource.OAUTH)

        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val body = """{"login":"sidvean","name":"Sid Vean","avatar_url":"https://avatars.githubusercontent.com/u/1"}"""
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("X-OAuth-Scopes", "repo, workflow")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val gitHubApiClient = GitHubApiClient(secretVault = vault, okHttpClient = mockClient)
        val authRepository = AuthRepository(context = context, secretVault = vault, gitHubApiClient = gitHubApiClient)

        authRepository.syncGitHubConnectionState()
        assertTrue(authRepository.authState.value.isGitHubConnected)
        assertEquals("sidvean", authRepository.authState.value.gitHubUsername)
        assertEquals("sidvean", SharedAuthProfileCache(context).read().username)

        vault.resetInvalidatedKeyAndVault()

        awaitCondition(message = {
            "Expected AuthRepository to reset after KEY_VAULT_RESET, state=${authRepository.authState.value}"
        }) {
            !authRepository.authState.value.isGitHubConnected &&
                authRepository.authState.value.gitHubUsername == null &&
                authRepository.authState.value.gitHubTokenSource == GitHubTokenSource.NONE &&
                authRepository.authState.value.gitHubHealth == GitHubConnectionHealth.DISCONNECTED
        }
        assertEquals("", SharedAuthProfileCache(context).read().username)
    }

    // -------------------------------------------------------------------------
    // BUG-06: Admin Tools Runner Telemetry removed & Founder OTA auth-connected gate
    // -------------------------------------------------------------------------

    @Test
    fun toolsViewModel_pingAzureServices_skipsAdminStatus_andFounderOtaRequiresConnectedAuth() {
        val observedUrls = Collections.synchronizedList(mutableListOf<String>())
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                observedUrls += url
                if (url.endsWith("/health")) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"ok":true}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":"unexpected endpoint $url"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val keyProvider = InMemoryAesKeyProvider()
        val vault = SecretVault(context, keyProvider)
        val workspaceFileManager = WorkspaceFileManager(context)
        val checkpointManager = WorkspaceCheckpointManager(
            context = context,
            checkpointDao = database.workspaceCheckpointDao(),
            workspaceFileManager = workspaceFileManager
        )
        val projectsRepo = LocalProjectsRepository(
            projectDao = database.projectDao(),
            workspaceFileManager = workspaceFileManager,
            workspaceCheckpointManager = checkpointManager,
            terminalCommandDao = database.terminalCommandDao()
        )
        val gitHubApiClient = GitHubApiClient(secretVault = vault, okHttpClient = mockClient)
        val authRepository = AuthRepository(
            context = context,
            secretVault = vault,
            gitHubApiClient = gitHubApiClient
        )
        val runtimeManager = ExecutionRuntimeManager(
            context = context,
            gitHubApiClient = gitHubApiClient,
            workspaceFileManager = workspaceFileManager,
            secretVault = vault,
            settingsRepository = settingsRepository,
            okHttpClient = mockClient
        )
        val bgClient = BackgroundJobClient(
            settingsRepository = settingsRepository,
            secretVault = vault,
            okHttpClient = mockClient,
            fcmTokenProvider = { null },
            isSignedInProvider = { false }
        )
        val toolsVm = ToolsViewModel(
            appContext = context,
            projectsRepository = projectsRepo,
            settingsRepository = settingsRepository,
            secretVault = vault,
            multiProviderAiClient = MultiProviderAiClient.forTesting(
                secrets = emptyMap(),
                okHttpClient = mockClient
            ),
            gitHubApiClient = gitHubApiClient,
            authRepository = authRepository,
            executionRuntimeManager = runtimeManager,
            backgroundJobClient = bgClient,
            issueDao = database.issueDao(),
            workspaceFileManager = workspaceFileManager,
            workspaceCheckpointManager = checkpointManager,
            workspaceFileChanges = MutableSharedFlow(extraBufferCapacity = 8)
        )
        viewModelStore = ViewModelStore().also { store ->
            store.put("tools", toolsVm)
            activeVmJob = toolsVm.viewModelScope.coroutineContext[Job]
        }

        toolsVm.pingAzureServices()
        awaitCondition(message = {
            "Expected Azure ping to finish, state=${toolsVm.uiState.value.adminAzurePing}"
        }) {
            val ping = toolsVm.uiState.value.adminAzurePing
            !ping.isPinging &&
                ping.copilotStatus is AdminEndpointPingStatus.Reachable &&
                ping.runnerStatus is AdminEndpointPingStatus.Reachable
        }

        assertEquals(
            "Runner telemetry must remain Idle (never hit /admin/status)",
            AdminRunnerTelemetryState.Idle,
            toolsVm.uiState.value.adminAzurePing.runnerTelemetry
        )
        assertTrue(
            "Only /health endpoints should be requested, got $observedUrls",
            observedUrls.any { it == AdminDiagnosticsHelper.resolveCopilotBridgeHealthUrl() } &&
                observedUrls.any { it == AdminDiagnosticsHelper.resolveCloudRunnerHealthUrl("") } &&
                observedUrls.none { it.contains("/admin/status") }
        )

        val preOtaCount = observedUrls.size
        assertFalse(authRepository.authState.value.isGitHubConnected)
        toolsVm.requestConfirmPublishFounderOta()
        toolsVm.draftFounderOtaWithCopilot()
        toolsVm.publishFounderOtaUpdate()
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(toolsVm.uiState.value.founderOta.isPublishConfirmVisible)
        assertFalse(toolsVm.uiState.value.founderOta.isDraftingWithCopilot)
        assertFalse(toolsVm.uiState.value.founderOta.isPublishing)
        assertEquals(
            "Disconnected user must never trigger Founder OTA network calls",
            preOtaCount,
            observedUrls.size
        )
    }

    @Test
    fun adminToolsModalSheet_neverRendersDeprecatedRunnerLiveTelemetryRow() {
        composeRule.setContent {
            CodeveanTheme {
                AdminToolsModalSheet(
                    uiState = ToolsUiState(),
                    updateUiState = UpdateUiState.Idle,
                    projectsCount = 1,
                    activeThemeSummary = "Amber Dark",
                    isFounderAccount = true,
                    onDismiss = {},
                    onReplayOnboarding = {},
                    onPingAzureServices = {},
                    onForceOtaCheck = {},
                    onOpenUpdatePrompt = {}
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(
            0,
            composeRule.onAllNodesWithText("Azure Runner Live Telemetry", substring = true)
                .fetchSemanticsNodes().size
        )
    }

    // -------------------------------------------------------------------------
    // BUG-07 & BUG-18c: 10.0.2.2 debug-only gating & configurable BuildConfig endpoints
    // -------------------------------------------------------------------------

    @Test
    fun emulatorLoopback10_0_2_2_isAllowedOnlyWhenDebugFlagEnabled_andEndpointsComeFromBuildConfig() {
        // SettingsRepository AI provider URL sanitizer
        assertEquals(
            "http://10.0.2.2:11434/v1",
            SettingsRepository.sanitizeCustomProviderBaseUrl("http://10.0.2.2:11434/v1/", allowEmulatorHost = true)
        )
        assertNull(
            SettingsRepository.sanitizeCustomProviderBaseUrl("http://10.0.2.2:11434/v1/", allowEmulatorHost = false)
        )
        assertEquals(
            "http://127.0.0.1:11434/v1",
            SettingsRepository.sanitizeCustomProviderBaseUrl("http://127.0.0.1:11434/v1/", allowEmulatorHost = false)
        )
        assertEquals(
            "http://localhost:11434/v1",
            SettingsRepository.sanitizeCustomProviderBaseUrl("http://localhost:11434/v1/", allowEmulatorHost = false)
        )

        // ExecutionRuntimeManager custom runner normalizer
        assertTrue(
            ExecutionRuntimeManager.normalizeCustomRunnerEndpoints("http://10.0.2.2:8080", allowEmulatorHost = true)
                .isSuccess
        )
        assertTrue(
            ExecutionRuntimeManager.normalizeCustomRunnerEndpoints("http://10.0.2.2:8080", allowEmulatorHost = false)
                .isFailure
        )
        assertTrue(
            ExecutionRuntimeManager.normalizeCustomRunnerEndpoints("http://127.0.0.1:8080", allowEmulatorHost = false)
                .isSuccess
        )

        // MultiProviderAiClient host check
        val aiClient = MultiProviderAiClient.forTesting(secrets = emptyMap(), okHttpClient = OkHttpClient())
        assertTrue(aiClient.isAllowedLocalHttpHost("10.0.2.2", allowEmulatorHost = true))
        assertFalse(aiClient.isAllowedLocalHttpHost("10.0.2.2", allowEmulatorHost = false))
        assertTrue(aiClient.isAllowedLocalHttpHost("127.0.0.1", allowEmulatorHost = false))
        assertTrue(aiClient.isAllowedLocalHttpHost("localhost", allowEmulatorHost = false))

        // BuildConfig configurable backend endpoints
        assertTrue(BuildConfig.DEFAULT_CLOUD_RUNNER_URL.startsWith("https://"))
        assertTrue(BuildConfig.DEFAULT_SOCIAL_API_URL.startsWith("https://"))
        assertTrue(BuildConfig.DEFAULT_COPILOT_BRIDGE_URL.startsWith("https://"))
        assertEquals(
            "${BuildConfig.DEFAULT_COPILOT_BRIDGE_URL.trimEnd('/')}/v1",
            AiProvider.GITHUB_COPILOT.defaultBaseUrl
        )
        assertEquals(
            "${BuildConfig.DEFAULT_COPILOT_BRIDGE_URL.trimEnd('/')}/auth/github",
            AiProvider.COPILOT_BRIDGE_AUTH_URL
        )
        assertEquals(
            "${BuildConfig.DEFAULT_COPILOT_BRIDGE_URL.trimEnd('/')}/health",
            AdminDiagnosticsHelper.resolveCopilotBridgeHealthUrl()
        )
    }

    // -------------------------------------------------------------------------
    // BUG-18b: AppUpdateManager SHA-256 structured warning & requireApkSha256 gate
    // -------------------------------------------------------------------------

    @Test
    fun verifyApkSha256_logsWarningWhenMissing_andRejectsWhenRequiredByMetadata() = runBlocking {
        ShadowLog.clear()
        val apkFile = File(context.cacheDir, "ota-missing-sha-${System.nanoTime()}.apk").apply {
            writeBytes("signed-release-bytes".toByteArray(StandardCharsets.UTF_8))
        }
        try {
            // Optional fallback mode logs structured warning and leaves file for signing-cert verification
            val optionalErr = AppUpdateManager.verifyApkSha256(
                apkFile = apkFile,
                expectedSha256 = null,
                requireExpectedSha256 = false
            )
            assertNull(optionalErr)
            assertTrue(apkFile.exists())
            assertTrue(
                ShadowLog.getLogsForTag("AppUpdateManager").any {
                    it.msg.contains("event=ota_sha256_missing") &&
                        it.msg.contains("require_expected_sha256=false")
                }
            )

            // Required metadata mode deletes unverified APK and returns error
            ShadowLog.clear()
            val requiredErr = AppUpdateManager.verifyApkSha256(
                apkFile = apkFile,
                expectedSha256 = "   ",
                requireExpectedSha256 = true
            )
            assertNotNull(requiredErr)
            assertTrue(requiredErr!!.contains("SHA-256", ignoreCase = true))
            assertFalse("Unverified APK must be deleted when SHA-256 is required", apkFile.exists())
            assertTrue(
                ShadowLog.getLogsForTag("AppUpdateManager").any {
                    it.msg.contains("event=ota_sha256_missing") &&
                        it.msg.contains("require_expected_sha256=true")
                }
            )
        } finally {
            apkFile.delete()
        }
    }

    @Test
    fun checkForUpdate_manifestRequireApkSha256WithoutHash_failsClosedBeforeInstall() = runBlocking {
        val manifestJson = """
            {
              "versionCode": 99999,
              "versionName": "9.9.9",
              "apkFileName": "Codevean-v9.9.9-release-arm64-v8a.apk",
              "apkSha256": "",
              "requireApkSha256": true
            }
        """.trimIndent()
        val releaseJson = """
            {
              "tag_name": "v9.9.9",
              "name": "v9.9.9",
              "body": "Release notes",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "id": 1,
                  "name": "update.json",
                  "url": "https://api.github.com/repos/sidvean/Codevean-new/releases/assets/1",
                  "browser_download_url": "https://github.com/sidvean/Codevean-new/releases/download/v9.9.9/update.json",
                  "size": 128
                },
                {
                  "id": 2,
                  "name": "Codevean-v9.9.9-release-arm64-v8a.apk",
                  "url": "https://api.github.com/repos/sidvean/Codevean-new/releases/assets/2",
                  "browser_download_url": "https://github.com/sidvean/Codevean-new/releases/download/v9.9.9/Codevean-v9.9.9-release-arm64-v8a.apk",
                  "size": 64
                }
              ]
            }
        """.trimIndent()
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                val body = when {
                    url.endsWith("/releases/latest") -> releaseJson
                    url.endsWith("/assets/1") || url.endsWith("/update.json") -> manifestJson
                    else -> """{"error":"unexpected $url"}"""
                }
                val code = if (url.endsWith("/releases/latest") || url.endsWith("/assets/1") || url.endsWith("/update.json")) 200 else 404
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val manager = AppUpdateManager(
            context = context,
            okHttpClient = fakeClient,
            secretVault = SecretVault(context, InMemoryAesKeyProvider()),
            currentVersionCode = 1,
            currentVersionName = "1.0.0",
            updateRepo = "sidvean/Codevean-new",
            tokenProvider = { null },
            preferRelease = true
        )

        manager.checkForUpdate(force = true)
        val state = manager.uiState.value as? UpdateUiState.UpdateAvailable
        assertNotNull("Expected UpdateAvailable state, got ${manager.uiState.value}", state)
        assertTrue(state!!.info.requireExpectedSha256)
        assertNull(state.info.expectedSha256)

        val validationApk = File(context.cacheDir, "ota-manifest-required-${System.nanoTime()}.apk").apply {
            writeBytes("fake-apk-payload".toByteArray(StandardCharsets.UTF_8))
        }
        try {
            val validationError = AppUpdateManager.validateApkForInstall(
                context = context,
                apkFile = validationApk,
                currentVersionCode = 1,
                expectedSha256 = state.info.expectedSha256,
                requireExpectedSha256 = state.info.requireExpectedSha256
            )
            assertNotNull(validationError)
            assertTrue(validationError!!.contains("SHA-256", ignoreCase = true))
            assertFalse(validationApk.exists())
        } finally {
            validationApk.delete()
        }
    }
}
