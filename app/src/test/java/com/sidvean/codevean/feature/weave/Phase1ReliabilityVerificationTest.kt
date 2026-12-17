package com.sidvean.codevean.feature.weave

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.local.CodeveanDatabase
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.AppUpdateInfo
import com.sidvean.codevean.core.data.runtime.BackgroundJobClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.core.di.WorkspaceFileChangeEvent
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.LocalProjectsRepository
import com.sidvean.codevean.feature.tools.AdminToolsModalSheet
import com.sidvean.codevean.feature.tools.ToolsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class Phase1ReliabilityVerificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var database: CodeveanDatabase
    private lateinit var settingsRepo: SettingsRepository
    private var viewModelStore: ViewModelStore? = null
    private var activeVmJob: Job? = null
    private val createdProjectDirs = mutableListOf<File>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, CodeveanDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settingsRepo = SettingsRepository(context)
        runBlocking {
            settingsRepo.setCustomRunnerUrl("")
            settingsRepo.setAutoSave(false)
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
            settingsRepo.setCustomRunnerUrl("")
            settingsRepo.setAutoSave(false)
        }
        createdProjectDirs.forEach { runCatching { it.deleteRecursively() } }
        createdProjectDirs.clear()
        database.close()
        Dispatchers.resetMain()
    }

    private fun awaitCondition(
        timeoutMs: Long = 5_000L,
        advanceIdle: Boolean = true,
        message: () -> String = { "Timed out waiting for condition" },
        condition: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (advanceIdle) {
                testDispatcher.scheduler.advanceUntilIdle()
            } else {
                testDispatcher.scheduler.runCurrent()
            }
            if (condition()) return
            Thread.sleep(15L)
        }
        if (advanceIdle) {
            testDispatcher.scheduler.advanceUntilIdle()
        } else {
            testDispatcher.scheduler.runCurrent()
        }
        assertTrue(message(), condition())
    }

    private fun buildWeaveViewModel(
        okHttpClient: OkHttpClient = OkHttpClient()
    ): Triple<WeaveViewModel, LocalProjectsRepository, WorkspaceFileManager> {
        val vault = SecretVault(context)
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
        val gitHubApiClient = GitHubApiClient(secretVault = vault)
        val runtimeManager = ExecutionRuntimeManager(
            context = context,
            gitHubApiClient = gitHubApiClient,
            workspaceFileManager = workspaceFileManager,
            secretVault = vault,
            settingsRepository = settingsRepo,
            okHttpClient = okHttpClient,
            isSignedInProvider = { true }
        )
        val vm = WeaveViewModel(
            appContext = context,
            projectsRepository = projectsRepo,
            workspaceFileManager = workspaceFileManager,
            settingsRepository = settingsRepo,
            workspaceFileChanges = MutableSharedFlow(extraBufferCapacity = 8),
            executionRuntimeManager = runtimeManager,
            terminalCommandDao = database.terminalCommandDao(),
            secretVault = vault,
            multiProviderAiClient = MultiProviderAiClient.forTesting(
                secrets = emptyMap(),
                okHttpClient = okHttpClient
            )
        )
        viewModelStore = ViewModelStore().also { store ->
            store.put("weave", vm)
            activeVmJob = vm.viewModelScope.coroutineContext[Job]
        }
        return Triple(vm, projectsRepo, workspaceFileManager)
    }

    @Test
    fun weaveViewModel_runSavedCopy_executesSavedDiskSqlInsteadOfDirtyTabBuffer() {
        val (vm, projectsRepo, workspaceFileManager) = buildWeaveViewModel()

        val diskSql = "SELECT 'SAVED_DISK_COPY' AS src;"
        val dirtySql = "SELECT 'DIRTY_BUFFER_COPY' AS src;"

        val project = runBlocking {
            val proj = projectsRepo.createLocalProjectWithFiles(
                name = "SqlSavedCopyTest",
                template = LanguageTemplate.SQL,
                files = mapOf("lab.sql" to diskSql)
            )
            createdProjectDirs += File(proj.workspacePath)
            settingsRepo.setActiveWorkspaceId(proj.id)
            proj
        }

        awaitCondition { vm.uiState.value.activeProject?.id == project.id }
        vm.openFile("lab.sql")
        awaitCondition { vm.uiState.value.activeTab?.relativePath == "lab.sql" }

        vm.onEditorTextChanged("lab.sql", dirtySql)
        awaitCondition { vm.uiState.value.activeTab?.hasUnsavedChanges == true }

        vm.startRunAndBuild(RunExecutionScope.THIS_FILE)
        awaitCondition { vm.uiState.value.unsavedChangesPrompt is UnsavedChangesPrompt.RunBuild }

        vm.confirmUnsavedPromptDiscard()
        awaitCondition(timeoutMs = 8_000L) {
            vm.uiState.value.runBuild.visible &&
                vm.uiState.value.runBuild.status == RunBuildStatus.PASSED
        }

        val logsText = vm.uiState.value.runBuild.logs.joinToString("\n") { it.text }
        assertTrue("Expected disk SQL output, got:\n$logsText", logsText.contains("SAVED_DISK_COPY"))
        assertFalse("Dirty editor buffer must not execute on Run Saved Copy:\n$logsText", logsText.contains("DIRTY_BUFFER_COPY"))
        val diskAfter = runBlocking { workspaceFileManager.readFileText(project.workspacePath, "lab.sql") }
        assertEquals(diskSql, diskAfter)
        assertEquals(dirtySql, vm.uiState.value.activeTab?.content)
    }

    @Test
    fun weaveViewModel_submitShellCommand_routesCppJavaAndNodeToDistinctRunners() {
        val capturedPayloads = mutableListOf<Pair<String, String>>()
        val jsonParser = Json { ignoreUnknownKeys = true }
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val encodedPath = req.url.encodedPath
                if (encodedPath.endsWith("/health")) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val buf = Buffer()
                    req.body?.writeTo(buf)
                    val bodyObj = jsonParser.parseToJsonElement(buf.readUtf8()).jsonObject
                    val lang = bodyObj["language"]?.jsonPrimitive?.content.orEmpty()
                    val entry = bodyObj["entry"]?.jsonPrimitive?.content.orEmpty()
                    synchronized(capturedPayloads) {
                        capturedPayloads += (lang to entry)
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """{"exit_code":0,"stdout":"ran-$lang","stderr":""}"""
                                .toResponseBody("application/json".toMediaType())
                        )
                        .build()
                }
            }
            .build()

        runBlocking {
            settingsRepo.setCustomRunnerUrl("https://custom-runner.example.com")
        }
        val (vm, projectsRepo, _) = buildWeaveViewModel(okHttpClient = mockClient)

        val project = runBlocking {
            val proj = projectsRepo.createLocalProjectWithFiles(
                name = "PolyglotShellTest",
                template = LanguageTemplate.WEB,
                files = mapOf(
                    "app.cpp" to "int main() { return 0; }",
                    "Main.java" to "class Main { public static void main(String[] a) {} }",
                    "index.js" to "console.log('hi');"
                )
            )
            createdProjectDirs += File(proj.workspacePath)
            settingsRepo.setActiveWorkspaceId(proj.id)
            proj
        }

        awaitCondition { vm.uiState.value.activeProject?.id == project.id }

        vm.onShellInputChanged("g++ app.cpp")
        vm.submitShellCommand()
        awaitCondition { synchronized(capturedPayloads) { capturedPayloads.size == 1 } }

        vm.onShellInputChanged("java Main.java")
        vm.submitShellCommand()
        awaitCondition { synchronized(capturedPayloads) { capturedPayloads.size == 2 } }

        vm.onShellInputChanged("node index.js")
        vm.submitShellCommand()
        awaitCondition { synchronized(capturedPayloads) { capturedPayloads.size == 3 } }

        val recorded = synchronized(capturedPayloads) { capturedPayloads.toList() }
        assertEquals(
            listOf(
                "cpp" to "app.cpp",
                "java" to "Main.java",
                "javascript" to "index.js"
            ),
            recorded
        )
    }

    @Test
    fun weaveViewModel_dismissRunBuildSheet_cancelsActiveNonInteractiveJob() {
        val runRequestStarted = CountDownLatch(1)
        val allowResponseToFinish = CountDownLatch(1)
        val observedCanceled = AtomicBoolean(false)
        val wsServer = java.net.ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"))
        val wsAcceptThread = Thread {
            while (!wsServer.isClosed) {
                val sock = runCatching { wsServer.accept() }.getOrNull() ?: break
                runCatching {
                    sock.use { s ->
                        val reader = s.getInputStream().bufferedReader()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val out = s.getOutputStream()
                        out.write(
                            ("HTTP/1.1 404 Not Found\r\n" +
                                "Content-Length: 2\r\n" +
                                "Connection: close\r\n\r\n{}").toByteArray()
                        )
                        out.flush()
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val encodedPath = req.url.encodedPath
                if (encodedPath.endsWith("/run")) {
                    runRequestStarted.countDown()
                    allowResponseToFinish.await(10, TimeUnit.SECONDS)
                    if (chain.call().isCanceled()) {
                        observedCanceled.set(true)
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """{"exit_code":0,"stdout":"late response","stderr":""}"""
                                .toResponseBody("application/json".toMediaType())
                        )
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        try {
            runBlocking {
                settingsRepo.setCustomRunnerUrl("http://127.0.0.1:${wsServer.localPort}")
            }
            val (vm, projectsRepo, _) = buildWeaveViewModel(okHttpClient = mockClient)

            val project = runBlocking {
                val proj = projectsRepo.createLocalProjectWithFiles(
                    name = "CancelRunJobTest",
                    template = LanguageTemplate.WEB,
                    files = mapOf("app.cpp" to "int main() { return 0; }")
                )
                createdProjectDirs += File(proj.workspacePath)
                settingsRepo.setActiveWorkspaceId(proj.id)
                proj
            }

            awaitCondition { vm.uiState.value.activeProject?.id == project.id }
            vm.openFile("app.cpp")
            awaitCondition { vm.uiState.value.activeTab?.relativePath == "app.cpp" }

            vm.startRunAndBuild(RunExecutionScope.THIS_FILE)
            awaitCondition(
                timeoutMs = 5_000L,
                advanceIdle = false,
                message = {
                    "Expected HTTP /run request to start (status=${vm.uiState.value.runBuild.status}, " +
                        "notice=${vm.uiState.value.runBuild.runtimeNotice}, " +
                        "logs=${vm.uiState.value.runBuild.logs.map { it.text }})"
                }
            ) {
                runRequestStarted.count == 0L
            }
            awaitCondition(advanceIdle = false) {
                vm.uiState.value.runBuild.visible && vm.uiState.value.runBuild.status == RunBuildStatus.RUNNING
            }

            vm.dismissRunBuildSheet()
            allowResponseToFinish.countDown()

            awaitCondition(advanceIdle = false) { !vm.uiState.value.runBuild.visible }
            Thread.sleep(60L)
            testDispatcher.scheduler.advanceUntilIdle()

            assertFalse(vm.uiState.value.runBuild.visible)
            assertEquals(RunBuildStatus.IDLE, vm.uiState.value.runBuild.status)
            assertTrue("Expected OkHttp /run call to be canceled on dismiss", observedCanceled.get())
        } finally {
            allowResponseToFinish.countDown()
            runCatching { wsServer.close() }
            wsAcceptThread.join(500L)
        }
    }

    @Test
    fun toolsViewModel_refreshBackgroundJobs_shortCircuitsAfter404UntilForced() {
        val jobRequestsCount = AtomicInteger(0)
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                if (!req.url.encodedPath.endsWith("/jobs")) {
                    return@addInterceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                val count = jobRequestsCount.incrementAndGet()
                if (count == 1) {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":"not found"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"jobs":[]}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        runBlocking {
            settingsRepo.setCustomRunnerUrl("https://custom-runner.example.com")
        }

        val vault = SecretVault(context)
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
        val gitHubApiClient = GitHubApiClient(secretVault = vault)
        val runtimeManager = ExecutionRuntimeManager(
            context = context,
            gitHubApiClient = gitHubApiClient,
            workspaceFileManager = workspaceFileManager,
            secretVault = vault,
            settingsRepository = settingsRepo
        )
        val bgClient = BackgroundJobClient(
            settingsRepository = settingsRepo,
            secretVault = vault,
            okHttpClient = mockClient,
            fcmTokenProvider = { null },
            isSignedInProvider = { true }
        )
        val toolsVm = ToolsViewModel(
            appContext = context,
            projectsRepository = projectsRepo,
            settingsRepository = settingsRepo,
            secretVault = vault,
            multiProviderAiClient = MultiProviderAiClient.forTesting(
                secrets = emptyMap(),
                okHttpClient = OkHttpClient()
            ),
            gitHubApiClient = gitHubApiClient,
            authRepository = AuthRepository(context, vault, gitHubApiClient),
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

        awaitCondition(
            timeoutMs = 5_000L,
            message = {
                "ToolsViewModel initial probe did not settle: url=${toolsVm.uiState.value.settings.customRunnerUrl}, " +
                    "reqs=${jobRequestsCount.get()}, loading=${toolsVm.uiState.value.isLoadingBackgroundJobs}, " +
                    "unsupported=${toolsVm.uiState.value.backgroundJobsUnsupported}, " +
                    "error=${toolsVm.uiState.value.backgroundJobsError}"
            }
        ) {
            toolsVm.uiState.value.settings.customRunnerUrl == "https://custom-runner.example.com" &&
                jobRequestsCount.get() == 1 &&
                !toolsVm.uiState.value.isLoadingBackgroundJobs &&
                toolsVm.uiState.value.backgroundJobsUnsupported
        }

        toolsVm.refreshBackgroundJobs(force = false)
        testDispatcher.scheduler.advanceUntilIdle()
        Thread.sleep(50L)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("Passive refresh must short-circuit after 404", 1, jobRequestsCount.get())

        toolsVm.refreshBackgroundJobs(force = true)
        awaitCondition {
            jobRequestsCount.get() == 2 &&
                !toolsVm.uiState.value.isLoadingBackgroundJobs &&
                !toolsVm.uiState.value.backgroundJobsUnsupported
        }
    }

    @Test
    fun adminToolsModalSheet_otaRow_opensPromptWhenUpdateAvailableAndForcesCheckWhenIdle() {
        var openPromptCalls by mutableIntStateOf(0)
        var forceCheckCalls by mutableIntStateOf(0)
        val sampleUpdateInfo = AppUpdateInfo(
            currentVersionCode = 1,
            currentVersionName = "1.0.0",
            remoteVersionCode = 2,
            remoteVersionName = "1.1.0",
            changelog = "Bug fixes",
            apkFileName = "codevean-1.1.0.apk",
            apkBrowserDownloadUrl = "https://example.com/codevean.apk",
            apkApiAssetUrl = "https://api.example.com/assets/1",
            apkSizeBytes = 1024L
        )
        var updateState by mutableStateOf<UpdateUiState>(UpdateUiState.UpdateAvailable(sampleUpdateInfo))

        composeRule.setContent {
            CodeveanTheme {
                AdminToolsModalSheet(
                    uiState = com.sidvean.codevean.feature.tools.ToolsUiState(),
                    updateUiState = updateState,
                    projectsCount = 1,
                    activeThemeSummary = "Amber Dark",
                    isFounderAccount = false,
                    onDismiss = {},
                    onReplayOnboarding = {},
                    onPingAzureServices = {},
                    onForceOtaCheck = { forceCheckCalls++ },
                    onOpenUpdatePrompt = { openPromptCalls++ }
                )
            }
        }

        composeRule.onNodeWithTag("admin_force_ota_row").performClick()
        assertEquals(1, openPromptCalls)
        assertEquals(0, forceCheckCalls)

        composeRule.runOnUiThread {
            updateState = UpdateUiState.Idle
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("admin_force_ota_row").performClick()
        assertEquals(1, openPromptCalls)
        assertEquals(1, forceCheckCalls)
    }
}
