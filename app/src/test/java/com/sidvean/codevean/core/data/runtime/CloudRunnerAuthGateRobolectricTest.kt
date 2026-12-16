package com.sidvean.codevean.core.data.runtime

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.ProjectSource
import com.sidvean.codevean.feature.projects.WorkspaceProject
import com.sidvean.codevean.feature.tools.RunBuildSheet
import com.sidvean.codevean.feature.weave.RunBuildState
import com.sidvean.codevean.feature.weave.RunBuildStatus
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CloudRunnerAuthGateRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createManagers(
        context: Application,
        signedIn: Boolean
    ): Pair<ExecutionRuntimeManager, BackgroundJobClient> {
        val vault = SecretVault(context)
        val settings = SettingsRepository(context)
        val okHttp = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
        val gitHub = GitHubApiClient(secretVault = vault, okHttpClient = okHttp)
        val fileMgr = WorkspaceFileManager(context)
        val offlineMgr = OfflineRuntimeManager(
            nativeLibDir = File(context.filesDir, "no_native_libs").apply { mkdirs() },
            filesDir = File(context.filesDir, "no_offline_files").apply { mkdirs() },
            openAsset = { null }
        )
        val runtimeManager = ExecutionRuntimeManager(
            context = context,
            gitHubApiClient = gitHub,
            workspaceFileManager = fileMgr,
            secretVault = vault,
            settingsRepository = settings,
            okHttpClient = okHttp,
            offlineRuntimeManager = offlineMgr,
            isSignedInProvider = { signedIn }
        )
        val jobClient = BackgroundJobClient(
            settingsRepository = settings,
            secretVault = vault,
            okHttpClient = okHttp,
            fcmTokenProvider = { null },
            isSignedInProvider = { signedIn }
        )
        return runtimeManager to jobClient
    }

    @Test
    fun `signed out ExecutionRuntimeManager blocks Codevean Cloud Runner across batch interactive and health checks`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val (runtimeManager, _) = createManagers(context, signedIn = false)

            // Batch run blocked on empty override and default URL
            val batchEmpty = runtimeManager.executeViaCustomRunner(
                language = "python",
                code = "print(1)",
                customRunnerUrlOverride = ""
            )
            assertTrue(batchEmpty is CustomRunnerResult.Failure)
            assertEquals(
                ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
                (batchEmpty as CustomRunnerResult.Failure).message
            )

            val batchDefault = runtimeManager.executeViaCustomRunner(
                language = "c",
                code = "int main(){return 0;}",
                customRunnerUrlOverride = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
            )
            assertTrue(batchDefault is CustomRunnerResult.Failure)
            assertEquals(
                ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
                (batchDefault as CustomRunnerResult.Failure).message
            )

            // Interactive run blocked
            val interactiveDefault = runtimeManager.executeInteractiveViaCustomRunner(
                language = "python",
                code = "print(1)",
                customRunnerUrlOverride = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
            )
            assertTrue(interactiveDefault is CustomRunnerResult.Failure)
            assertEquals(
                ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
                (interactiveDefault as CustomRunnerResult.Failure).message
            )

            // Health test blocked for Codevean Cloud Runner
            val healthBlocked = runtimeManager.testCustomRunnerHealth(
                rawUrl = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
            )
            assertTrue(healthBlocked.isFailure)
            assertEquals(
                ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
                healthBlocked.exceptionOrNull()?.message
            )

            // Third-party custom runner URL still passes health test even while signed out
            val thirdPartyServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
            val port = thirdPartyServer.localPort
            val worker = thread(isDaemon = true) {
                runCatching {
                    thirdPartyServer.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n{\"status\":\"ok\"}"
                        socket.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
                        socket.getOutputStream().flush()
                    }
                }
            }
            try {
                val thirdPartyHealth = runtimeManager.testCustomRunnerHealth("http://127.0.0.1:$port")
                assertTrue(thirdPartyHealth.isSuccess)
            } finally {
                runCatching { thirdPartyServer.close() }
                worker.join(1000L)
            }
        }

    @Test
    fun `signed out BackgroundJobClient refuses Codevean Cloud Runner job calls`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val (_, jobClient) = createManagers(context, signedIn = false)

        val dispatch = jobClient.dispatchJob("agent_task", "Test", "{}")
        assertTrue(dispatch.isFailure)
        assertEquals(
            ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
            dispatch.exceptionOrNull()?.message
        )

        val list = jobClient.listJobs()
        assertTrue(list.isFailure)
        assertEquals(
            ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
            list.exceptionOrNull()?.message
        )

        val get = jobClient.getJob("job_1")
        assertTrue(get.isFailure)
        assertEquals(
            ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
            get.exceptionOrNull()?.message
        )

        val approval = jobClient.respondToJobApproval("job_1", approved = true)
        assertTrue(approval.isFailure)
        assertEquals(
            ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
            approval.exceptionOrNull()?.message
        )
    }

    @Test
    fun `RunBuildSheet shows Sign in button when requiresCloudRunnerSignIn is true and triggers onOpenSignIn`() {
        var signInClicked = false
        var dismissed = false
        val project = WorkspaceProject(
            id = "proj_py",
            name = "PyLab",
            template = LanguageTemplate.PYTHON,
            source = ProjectSource.LOCAL,
            branch = "main",
            workspacePath = "/tmp/pylab",
            lastOpenedLabel = "Just now"
        )
        composeRule.setContent {
            CodeveanTheme {
                RunBuildSheet(
                    project = project,
                    state = RunBuildState(
                        visible = true,
                        status = RunBuildStatus.FAILED,
                        resolvedRuntime = ExecutionRuntime.PYTHON_RUNNER,
                        targetFilePath = "main.py",
                        runtimeNotice = ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
                        requiresCloudRunnerSignIn = true
                    ),
                    onDismiss = { dismissed = true },
                    onSelectTab = {},
                    onStopBuild = {},
                    onRerunCheck = {},
                    onInstallDebugApk = {},
                    onShareApk = {},
                    onJumpToFileLine = { _, _ -> },
                    onOpenSignIn = { signInClicked = true }
                )
            }
        }

        composeRule.onNodeWithTag("run_build_setup_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("run_build_sign_in_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(dismissed)
        assertTrue(signInClicked)
    }
}
