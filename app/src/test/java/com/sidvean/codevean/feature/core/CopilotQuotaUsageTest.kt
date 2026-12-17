package com.sidvean.codevean.feature.core

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.local.CodeveanDatabase
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.di.WorkspaceFileChangeEvent
import com.sidvean.codevean.feature.projects.LocalProjectsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CopilotQuotaUsageTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var database: CodeveanDatabase
    private var viewModelStore: ViewModelStore? = null
    private var activeVmJob: Job? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, CodeveanDatabase::class.java)
            .allowMainThreadQueries()
            .build()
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
        context.getSharedPreferences("codevean_secret_vault", Context.MODE_PRIVATE)
            .edit()
            .remove(SecretVault.KEY_COPILOT_BRIDGE_TOKEN)
            .commit()
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `refreshCopilotUsage loads on init, throttles within 5m, and fails silently when forced`() {
        val usageRequestCount = AtomicInteger(0)
        val shouldFail = AtomicBoolean(false)
        val quotaJson = """
            {
              "copilot_plan": "pro",
              "quota_reset_date": "2027-01-01",
              "quota_snapshots": {
                "premium_interactions": {
                  "entitlement": 300,
                  "remaining": 252,
                  "percent_remaining": 84.0,
                  "unlimited": false
                }
              }
            }
        """.trimIndent()

        val dummyCiphertext = android.util.Base64.encodeToString(
            ByteArray(32) { 0x5A },
            android.util.Base64.NO_WRAP
        )
        context.getSharedPreferences("codevean_secret_vault", Context.MODE_PRIVATE)
            .edit()
            .putString(SecretVault.KEY_COPILOT_BRIDGE_TOKEN, dummyCiphertext)
            .commit()
        val vault = SecretVault(context)
        val settingsRepo = SettingsRepository(context)
        val workspaceFileManager = WorkspaceFileManager(context)
        val checkpointManager = WorkspaceCheckpointManager(
            context = context,
            checkpointDao = database.workspaceCheckpointDao(),
            workspaceFileManager = workspaceFileManager
        )
        val projectsRepository = LocalProjectsRepository(
            projectDao = database.projectDao(),
            workspaceFileManager = workspaceFileManager,
            workspaceCheckpointManager = checkpointManager,
            terminalCommandDao = database.terminalCommandDao()
        )
        val gitHubApiClient = GitHubApiClient(secretVault = vault)
        val runtimeManager = ExecutionRuntimeManager(
            context = context,
            gitHubApiClient = gitHubApiClient,
            workspaceFileManager = workspaceFileManager,
            secretVault = vault,
            settingsRepository = settingsRepo
        )
        val aiClient = MultiProviderAiClient.forTesting(
            secrets = mapOf(SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_test_token"),
            okHttpClient = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    if (chain.request().url.encodedPath.endsWith("/copilot/usage")) {
                        usageRequestCount.incrementAndGet()
                        if (shouldFail.get()) {
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(502)
                                .message("Bad Gateway")
                                .body("{}".toResponseBody("application/json".toMediaType()))
                                .build()
                        } else {
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(quotaJson.toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                    } else {
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("{\"data\":[]}".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                }
                .build()
        )
        val vm = CoreViewModel(
            appContext = context,
            projectsRepository = projectsRepository,
            chatSessionDao = database.chatSessionDao(),
            chatMessageDao = database.chatMessageDao(),
            workspaceFileManager = workspaceFileManager,
            workspaceCheckpointManager = checkpointManager,
            settingsRepository = settingsRepo,
            secretVault = vault,
            multiProviderAiClient = aiClient,
            gitHubApiClient = gitHubApiClient,
            agentEngine = AgentEngine(
                multiProviderAiClient = aiClient,
                workspaceFileManager = workspaceFileManager,
                executionRuntimeManager = runtimeManager,
                projectsRepository = projectsRepository
            ),
            workspaceFileChanges = MutableSharedFlow<WorkspaceFileChangeEvent>(extraBufferCapacity = 8),
            authRepository = null
        )
        activeVmJob = vm.viewModelScope.coroutineContext[Job]
        viewModelStore = ViewModelStore().apply { put("copilot_vm", vm) }

        val deadlineMs = System.currentTimeMillis() + 3_000L
        while (vm.uiState.value.copilotUsage == null && System.currentTimeMillis() < deadlineMs) {
            testDispatcher.scheduler.runCurrent()
            Thread.sleep(20)
        }
        testDispatcher.scheduler.runCurrent()

        val initialUsage = vm.uiState.value.copilotUsage
        assertNotNull(
            "Expected initial Copilot usage snapshot on load (provider=${vm.uiState.value.selectedProvider}, " +
                "hasKey=${vm.uiState.value.hasLocalApiKey}, count=${usageRequestCount.get()}, " +
                "refreshing=${vm.uiState.value.isRefreshingCopilotUsage})",
            initialUsage
        )
        assertEquals(252, initialUsage?.premiumInteractions?.remaining)
        assertEquals("pro", initialUsage?.plan)
        val countAfterInit = usageRequestCount.get()
        assertTrue(countAfterInit >= 1)

        // Automatic refresh within 5 minutes must be throttled
        vm.refreshCopilotUsage(force = false)
        testDispatcher.scheduler.runCurrent()
        Thread.sleep(100)
        testDispatcher.scheduler.runCurrent()
        assertEquals(
            "Automatic refresh within 5-minute cooldown must be skipped",
            countAfterInit,
            usageRequestCount.get()
        )

        // Manual refresh (force = true) must bypass cooldown, and 502 error must fail silently
        shouldFail.set(true)
        vm.refreshCopilotUsage(force = true)
        val forceDeadlineMs = System.currentTimeMillis() + 3_000L
        while (usageRequestCount.get() <= countAfterInit && System.currentTimeMillis() < forceDeadlineMs) {
            testDispatcher.scheduler.runCurrent()
            Thread.sleep(20)
        }
        val finishDeadlineMs = System.currentTimeMillis() + 2_000L
        while (vm.uiState.value.isRefreshingCopilotUsage && System.currentTimeMillis() < finishDeadlineMs) {
            testDispatcher.scheduler.runCurrent()
            Thread.sleep(20)
        }
        testDispatcher.scheduler.runCurrent()

        assertTrue("force = true must bypass cooldown", usageRequestCount.get() > countAfterInit)
        assertFalse(vm.uiState.value.isRefreshingCopilotUsage)
        assertNull("Copilot usage fetch failure must fail silently without inlineError", vm.uiState.value.inlineError)
        assertNull("Copilot usage fetch failure must fail silently without statusMessage", vm.uiState.value.statusMessage)
    }

    @Test
    fun `resolveActiveQuotaDisplay enables refresh only for GitHub Copilot and hides it for Codevean Cloud`() {
        val copilotDisplay = resolveActiveQuotaDisplay(
            selectedProvider = AiProvider.GITHUB_COPILOT,
            copilotUsage = com.sidvean.codevean.core.data.remote.CopilotUsageReport(
                plan = "pro",
                resetDate = "2027-01-01",
                snapshots = mapOf(
                    "premium_interactions" to com.sidvean.codevean.core.data.remote.CopilotQuotaSnapshot(
                        entitlement = 300,
                        remaining = 180,
                        percentRemaining = 60.0,
                        unlimited = false
                    )
                )
            ),
            cloudQuota = null
        )
        assertNotNull(copilotDisplay)
        assertTrue("GitHub Copilot quota popover must allow manual refresh", copilotDisplay!!.canRefresh)

        val cloudDisplay = resolveActiveQuotaDisplay(
            selectedProvider = AiProvider.CODEVEAN_CLOUD,
            copilotUsage = null,
            cloudQuota = com.sidvean.codevean.core.data.preferences.CodeveanCloudQuota(
                usedRequests = 2,
                requestLimit = 20,
                usedTokens = 1_500,
                tokenLimit = 100_000,
                resetAtEpochMs = System.currentTimeMillis() + 3_600_000L
            )
        )
        assertNotNull(cloudDisplay)
        assertFalse("Codevean Cloud quota popover must hide refresh button", cloudDisplay!!.canRefresh)
    }
}
