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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CoreStreamingRecoveryTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var database: CodeveanDatabase
    private lateinit var viewModelStore: ViewModelStore
    private lateinit var viewModel: CoreViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, CodeveanDatabase::class.java)
            .allowMainThreadQueries()
            .build()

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
            secrets = emptyMap(),
            okHttpClient = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(502)
                        .message("Bad Gateway")
                        .body("<html><body>502 Bad Gateway</body></html>".toResponseBody("text/html".toMediaType()))
                        .build()
                }
                .build()
        )
        val agentEngine = AgentEngine(
            multiProviderAiClient = aiClient,
            workspaceFileManager = workspaceFileManager,
            executionRuntimeManager = runtimeManager,
            projectsRepository = projectsRepository
        )

        viewModel = CoreViewModel(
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
            agentEngine = agentEngine,
            workspaceFileChanges = MutableSharedFlow<WorkspaceFileChangeEvent>(extraBufferCapacity = 8),
            authRepository = null
        )
        viewModelStore = ViewModelStore()
        viewModelStore.put("core_vm", viewModel)
        testDispatcher.scheduler.runCurrent()
    }

    @After
    fun tearDown() {
        val vmJob = viewModel.viewModelScope.coroutineContext[Job]
        viewModel.stopStreaming()
        viewModelStore.clear()
        val deadline = System.currentTimeMillis() + 2_000L
        while (vmJob != null && !vmJob.isCompleted && System.currentTimeMillis() < deadline) {
            testDispatcher.scheduler.advanceUntilIdle()
            if (!vmJob.isCompleted) Thread.sleep(10L)
        }
        testDispatcher.scheduler.advanceUntilIdle()
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `stopStreaming unconditionally resets streaming flag, tokens, and pending gate deferreds`() {
        viewModel.simulateStaleStreamLockForTest(
            token = "stream_tok_active",
            assistantMsgId = "msg_assistant_99",
            deadJob = Job(),
            pendingWriteGateId = "write_gate_1",
            pendingExecuteGateId = "exec_gate_1"
        )

        assertTrue(viewModel.uiState.value.isStreaming)
        assertEquals("stream_tok_active", viewModel.activeStreamTokenForTest())
        assertEquals("msg_assistant_99", viewModel.activeStreamAssistantMsgIdForTest())
        assertTrue(viewModel.hasPendingGateDeferredsForTest())

        viewModel.stopStreaming()
        testDispatcher.scheduler.runCurrent()

        assertFalse("stopStreaming must immediately clear isStreaming", viewModel.uiState.value.isStreaming)
        assertNull("stopStreaming must clear activeStreamToken", viewModel.activeStreamTokenForTest())
        assertNull("stopStreaming must clear activeStreamAssistantMsgId", viewModel.activeStreamAssistantMsgIdForTest())
        assertFalse("stopStreaming must cancel and clear pending gate deferreds", viewModel.hasPendingGateDeferredsForTest())
    }

    @Test
    fun `sendMessage watchdog self-heals when isStreaming is stuck with null streamingJob`() {
        viewModel.selectProvider(AiProvider.GEMINI)
        viewModel.onComposerInputChanged("Fix the layout crash")
        testDispatcher.scheduler.runCurrent()

        viewModel.simulateStaleStreamLockForTest(
            token = "orphaned_stream_token",
            assistantMsgId = "orphaned_msg_1",
            deadJob = null,
            pendingWriteGateId = "stale_write_gate"
        )
        assertTrue(viewModel.uiState.value.isStreaming)
        assertEquals("orphaned_stream_token", viewModel.activeStreamTokenForTest())
        assertTrue(viewModel.hasPendingGateDeferredsForTest())

        // Without watchdog self-healing, sendMessage() would early-return and stay permanently locked.
        viewModel.sendMessage()
        testDispatcher.scheduler.runCurrent()

        assertFalse("Watchdog must clear stale isStreaming lock", viewModel.uiState.value.isStreaming)
        assertNull("Watchdog must clear stale activeStreamToken", viewModel.activeStreamTokenForTest())
        assertNull("Watchdog must clear stale activeStreamAssistantMsgId", viewModel.activeStreamAssistantMsgIdForTest())
        assertFalse("Watchdog must clear stale pending gate deferreds", viewModel.hasPendingGateDeferredsForTest())
        assertTrue(
            "sendMessage() must proceed into turn execution after healing the stale lock",
            viewModel.uiState.value.inlineError != null ||
                viewModel.uiState.value.screenState is CoreScreenState.Error
        )
    }

    @Test
    fun `sendMessage watchdog self-heals when streamingJob is already cancelled or completed`() {
        viewModel.selectProvider(AiProvider.GEMINI)
        viewModel.onComposerInputChanged("Retry after dropped stream")
        testDispatcher.scheduler.runCurrent()

        val deadJob = Job().apply { cancel() }
        viewModel.simulateStaleStreamLockForTest(
            token = "dead_job_token",
            assistantMsgId = "dead_msg_2",
            deadJob = deadJob,
            pendingExecuteGateId = "stale_exec_gate"
        )

        viewModel.sendMessage()
        testDispatcher.scheduler.runCurrent()

        assertFalse(viewModel.uiState.value.isStreaming)
        assertNull(viewModel.activeStreamTokenForTest())
        assertNull(viewModel.activeStreamAssistantMsgIdForTest())
        assertFalse(viewModel.hasPendingGateDeferredsForTest())
        assertTrue(
            viewModel.uiState.value.inlineError != null ||
                viewModel.uiState.value.screenState is CoreScreenState.Error
        )
    }

    @Test
    fun `formatWorkedDuration formats seconds under 60s and minutes plus seconds at or above 60s`() {
        assertEquals("1s", formatWorkedDuration(0L))
        assertEquals("14s", formatWorkedDuration(14_000L))
        assertEquals("18s", formatWorkedDuration(18_200L))
        assertEquals("1m 0s", formatWorkedDuration(60_000L))
        assertEquals("1m 12s", formatWorkedDuration(72_000L))
    }

    @Test
    fun `TimeoutCancellationException transitions streaming message to clean recoverable error`() {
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
        val timeoutClient = MultiProviderAiClient.forTesting(
            secrets = mapOf(SecretVault.KEY_GEMINI_API_KEY to "AIzaFakeKeyForTimeoutTest"),
            okHttpClient = OkHttpClient.Builder()
                .addInterceptor {
                    runBlocking {
                        withTimeout(1L) {
                            delay(250L)
                        }
                    }
                    error("Unreachable")
                }
                .build()
        )
        val timeoutVm = CoreViewModel(
            appContext = context,
            projectsRepository = projectsRepository,
            chatSessionDao = database.chatSessionDao(),
            chatMessageDao = database.chatMessageDao(),
            workspaceFileManager = workspaceFileManager,
            workspaceCheckpointManager = checkpointManager,
            settingsRepository = settingsRepo,
            secretVault = vault,
            multiProviderAiClient = timeoutClient,
            gitHubApiClient = gitHubApiClient,
            agentEngine = AgentEngine(
                multiProviderAiClient = timeoutClient,
                workspaceFileManager = workspaceFileManager,
                executionRuntimeManager = runtimeManager,
                projectsRepository = projectsRepository
            ),
            workspaceFileChanges = MutableSharedFlow<WorkspaceFileChangeEvent>(extraBufferCapacity = 8),
            authRepository = null
        )
        val localStore = ViewModelStore().apply { put("timeout_vm", timeoutVm) }
        val timeoutVmJob = timeoutVm.viewModelScope.coroutineContext[Job]
        try {
            runBlocking {
                settingsRepo.setCustomProviderBaseUrl("https://mock-openai.example.com/v1")
            }
            timeoutVm.selectProvider(AiProvider.CUSTOM_OPENAI)
            val setupDeadline = System.currentTimeMillis() + 2_000L
            while (
                (timeoutVm.uiState.value.selectedProvider != AiProvider.CUSTOM_OPENAI ||
                    timeoutVm.uiState.value.customBaseUrl.isBlank()) &&
                System.currentTimeMillis() < setupDeadline
            ) {
                testDispatcher.scheduler.advanceUntilIdle()
                Thread.sleep(10L)
            }
            timeoutVm.onComposerInputChanged("Explain why this hangs")
            testDispatcher.scheduler.runCurrent()

            timeoutVm.sendMessage()
            val deadline = System.currentTimeMillis() + 3_000L
            while (
                (timeoutVm.uiState.value.isStreaming ||
                    (timeoutVm.uiState.value.inlineError == null &&
                        timeoutVm.uiState.value.screenState !is CoreScreenState.Error)) &&
                System.currentTimeMillis() < deadline
            ) {
                testDispatcher.scheduler.runCurrent()
                Thread.sleep(15L)
            }
            testDispatcher.scheduler.runCurrent()

            val state = timeoutVm.uiState.value
            val errorTitle = state.inlineError?.title ?: (state.screenState as? CoreScreenState.Error)?.title
            val errorDetail = state.inlineError?.message ?: (state.screenState as? CoreScreenState.Error)?.message
            assertFalse("TimeoutCancellationException must reset isStreaming", state.isStreaming)
            assertTrue(
                "No assistant message may remain stuck streaming or thinking",
                state.activeMessages.none { it.isStreaming || it.isThinking }
            )
            assertFalse("Pending gate deferreds must be cleared on timeout", timeoutVm.hasPendingGateDeferredsForTest())
            assertEquals("Unexpected error detail: $errorDetail", "Core request timed out", errorTitle)
        } finally {
            localStore.clear()
            runBlocking {
                settingsRepo.setCustomProviderBaseUrl("")
            }
            val stopDeadline = System.currentTimeMillis() + 2_000L
            while (timeoutVmJob != null && !timeoutVmJob.isCompleted && System.currentTimeMillis() < stopDeadline) {
                testDispatcher.scheduler.advanceUntilIdle()
                if (!timeoutVmJob.isCompleted) Thread.sleep(10L)
            }
            testDispatcher.scheduler.advanceUntilIdle()
        }
    }

    @Test
    fun `classifyStreamExceptionTitleAndMessage maps UnknownHostException and ConnectException cleanly`() {
        val (offlineTitle, offlineMsg) = CoreViewModel.classifyStreamExceptionTitleAndMessage(
            RuntimeException("wrapped", java.net.UnknownHostException("api.githubcopilot.com"))
        )
        assertEquals("Offline — no internet connection", offlineTitle)
        assertTrue(offlineMsg.contains("offline", ignoreCase = true))

        val (connectTitle, connectMsg) = CoreViewModel.classifyStreamExceptionTitleAndMessage(
            java.net.ConnectException("Connection refused")
        )
        assertEquals("Connection failed", connectTitle)
        assertTrue(connectMsg.contains("connect", ignoreCase = true))
    }

    @Test
    fun `ViewModelStore clear triggers onCleared and cancels active streaming state and gate deferreds`() {
        viewModel.simulateStaleStreamLockForTest(
            token = "tok_clear",
            assistantMsgId = "msg_clear",
            deadJob = Job(),
            pendingWriteGateId = "gate_w",
            pendingExecuteGateId = "gate_e"
        )
        assertTrue(viewModel.hasPendingGateDeferredsForTest())

        viewModelStore.clear()

        assertNull(viewModel.activeStreamTokenForTest())
        assertNull(viewModel.activeStreamAssistantMsgIdForTest())
        assertFalse(viewModel.hasPendingGateDeferredsForTest())
    }
}
