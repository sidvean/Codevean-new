package com.sidvean.codevean

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubPagesInfo
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.feature.tools.GitHubBuildsScreen
import com.sidvean.codevean.feature.tools.GitHubPagesUiState
import com.sidvean.codevean.feature.tools.GitHubSyncCoordinator
import com.sidvean.codevean.feature.tools.GitHubWorkspaceUiState
import com.sidvean.codevean.feature.tools.PublishWebAppPagesCard
import com.sidvean.codevean.feature.tools.ToolsUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class GitHubPagesPublishTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun stubClient(
        token: String? = "gho_test_pages_token",
        handler: (Request) -> Response
    ): GitHubApiClient {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain -> handler(chain.request()) }
            .build()
        return GitHubApiClient(
            secretVault = null,
            okHttpClient = okHttp,
            tokenProvider = { token }
        )
    }

    private fun jsonResponse(
        request: Request,
        code: Int = 200,
        body: String
    ): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    @Test
    fun getGitHubPagesStatus_http404_returnsDisabledSuccessState() = runTest {
        val client = stubClient { req ->
            assertEquals("GET", req.method)
            assertEquals("/repos/octocat/portfolio/pages", req.url.encodedPath)
            jsonResponse(
                request = req,
                code = 404,
                body = """{"message":"Not Found"}"""
            )
        }

        val result = client.getGitHubPagesStatus("octocat", "portfolio")

        assertTrue(result.isSuccess)
        val info = result.getOrThrow()
        assertFalse(info.isEnabled)
        assertNull(info.htmlUrl)
        assertNull(info.status)
        assertNull(info.branch)
        assertNull(info.path)
    }

    @Test
    fun getGitHubPagesStatus_http200_parsesLiveUrlStatusAndSource() = runTest {
        val payload = """
            {
              "url": "https://api.github.com/repos/octocat/portfolio/pages",
              "status": "built",
              "html_url": "https://octocat.github.io/portfolio/",
              "source": {
                "branch": "main",
                "path": "/docs"
              }
            }
        """.trimIndent()
        val client = stubClient { req ->
            assertEquals("GET", req.method)
            jsonResponse(request = req, code = 200, body = payload)
        }

        val result = client.getGitHubPagesStatus("octocat", "portfolio")

        assertTrue(result.isSuccess)
        val info = result.getOrThrow()
        assertTrue(info.isEnabled)
        assertEquals("https://octocat.github.io/portfolio/", info.htmlUrl)
        assertEquals("built", info.status)
        assertEquals("main", info.branch)
        assertEquals("/docs", info.path)
    }

    @Test
    fun enableGitHubPages_http201_postsSourceBranchAndPathAndParsesResponse() = runTest {
        var capturedMethod: String? = null
        var capturedBody: String? = null
        val client = stubClient { req ->
            capturedMethod = req.method
            val buffer = okio.Buffer()
            req.body?.writeTo(buffer)
            capturedBody = buffer.readUtf8()
            jsonResponse(
                request = req,
                code = 201,
                body = """
                    {
                      "status": "queued",
                      "html_url": "https://octocat.github.io/web-app/",
                      "source": {
                        "branch": "main",
                        "path": "/docs"
                      }
                    }
                """.trimIndent()
            )
        }

        val result = client.enableGitHubPages(
            owner = "octocat",
            repo = "web-app",
            branch = "main",
            path = "docs"
        )

        assertTrue(result.isSuccess)
        assertEquals("POST", capturedMethod)
        assertTrue(capturedBody.orEmpty().contains(""""branch":"main""""))
        assertTrue(capturedBody.orEmpty().contains(""""path":"/docs""""))
        val info = result.getOrThrow()
        assertTrue(info.isEnabled)
        assertEquals("https://octocat.github.io/web-app/", info.htmlUrl)
        assertEquals("queued", info.status)
        assertEquals("main", info.branch)
        assertEquals("/docs", info.path)
    }

    @Test
    fun enableGitHubPages_http409_fallsBackToGetGitHubPagesStatus() = runTest {
        val methods = mutableListOf<String>()
        val client = stubClient { req ->
            methods += req.method
            if (req.method == "POST") {
                jsonResponse(
                    request = req,
                    code = 409,
                    body = """{"message":"Your repository already has Pages enabled."}"""
                )
            } else {
                jsonResponse(
                    request = req,
                    code = 200,
                    body = """
                        {
                          "status": "built",
                          "html_url": "https://octocat.github.io/already-live/",
                          "source": {
                            "branch": "gh-pages",
                            "path": "/"
                          }
                        }
                    """.trimIndent()
                )
            }
        }

        val result = client.enableGitHubPages(
            owner = "octocat",
            repo = "already-live",
            branch = "main",
            path = "/"
        )

        assertTrue(result.isSuccess)
        assertEquals(listOf("POST", "GET"), methods)
        val info = result.getOrThrow()
        assertTrue(info.isEnabled)
        assertEquals("built", info.status)
        assertEquals("https://octocat.github.io/already-live/", info.htmlUrl)
        assertEquals("gh-pages", info.branch)
        assertEquals("/", info.path)
    }

    @Test
    fun enableGitHubPages_http422And403PrivateRepoError_mapsToPagesPlanRestriction() = runTest {
        val client422 = stubClient { req ->
            jsonResponse(
                request = req,
                code = 422,
                body = """{"message":"Your current plan does not support GitHub Pages for private repositories."}"""
            )
        }
        val res422 = client422.enableGitHubPages("octocat", "secret-site", "main", "/")
        assertTrue(res422.isFailure)
        val err422 = res422.exceptionOrNull() as GitHubApiException.PagesPlanRestriction
        assertEquals(GitHubApiClient.PRIVATE_REPO_PAGES_MESSAGE, err422.userMessage)

        val client403 = stubClient { req ->
            jsonResponse(
                request = req,
                code = 403,
                body = """{"message":"Upgrade to GitHub Pro to make private repository pages available."}"""
            )
        }
        val res403 = client403.enableGitHubPages("octocat", "secret-site", "main", "/")
        assertTrue(res403.isFailure)
        val err403 = res403.exceptionOrNull() as GitHubApiException.PagesPlanRestriction
        assertEquals(GitHubApiClient.PRIVATE_REPO_PAGES_MESSAGE, err403.userMessage)
    }

    @Test
    fun detectWebProjectPagesTarget_handlesRootIndexDocsIndexAndNonWebWorkspaces() {
        val tempRoot = Files.createTempDirectory("codevean_pages_detect_").toFile()
        try {
            val rootWebDir = File(tempRoot, "root_web").apply { mkdirs() }
            File(rootWebDir, "index.html").writeText("<h1>Root</h1>")
            val rootTarget = GitHubSyncCoordinator.detectWebProjectPagesTarget(rootWebDir.absolutePath)
            assertTrue(rootTarget.isWebProject)
            assertEquals("/", rootTarget.detectedPagesPath)

            val docsWebDir = File(tempRoot, "docs_web").apply { mkdirs() }
            File(docsWebDir, "docs").apply { mkdirs() }
            File(docsWebDir, "docs/index.html").writeText("<h1>Docs</h1>")
            val docsTarget = GitHubSyncCoordinator.detectWebProjectPagesTarget(docsWebDir.absolutePath)
            assertTrue(docsTarget.isWebProject)
            assertEquals("/docs", docsTarget.detectedPagesPath)

            val bothWebDir = File(tempRoot, "both_web").apply { mkdirs() }
            File(bothWebDir, "index.html").writeText("<h1>Root</h1>")
            File(bothWebDir, "docs").apply { mkdirs() }
            File(bothWebDir, "docs/index.html").writeText("<h1>Docs</h1>")
            val bothTarget = GitHubSyncCoordinator.detectWebProjectPagesTarget(bothWebDir.absolutePath)
            assertTrue(bothTarget.isWebProject)
            assertEquals("/", bothTarget.detectedPagesPath)

            val cWorkspaceDir = File(tempRoot, "c_proj").apply { mkdirs() }
            File(cWorkspaceDir, "main.c").writeText("int main(void) { return 0; }")
            val cTarget = GitHubSyncCoordinator.detectWebProjectPagesTarget(cWorkspaceDir.absolutePath)
            assertFalse(cTarget.isWebProject)

            val missingTarget = GitHubSyncCoordinator.detectWebProjectPagesTarget(File(tempRoot, "missing").absolutePath)
            assertFalse(missingTarget.isWebProject)

            assertEquals(
                "https://octocat.github.io/portfolio/",
                GitHubSyncCoordinator.defaultPagesUrl("OctoCat", "portfolio")
            )
            assertEquals(
                "https://octocat.github.io/",
                GitHubSyncCoordinator.defaultPagesUrl("OctoCat", "octocat.github.io")
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun publishWebAppPagesCard_rendersLiveActionsAndErrorRetry_andHiddenOnNonWebProject() {
        var publishCalls = 0
        val context = ApplicationProvider.getApplicationContext<Application>()

        composeRule.setContent {
            CodeveanTheme {
                PublishWebAppPagesCard(
                    github = GitHubWorkspaceUiState(
                        repoSlug = "octocat/portfolio",
                        isLinkedToGitHub = true,
                        hasGitHubToken = true,
                        currentBranch = "main",
                        pages = GitHubPagesUiState(
                            isWebProject = true,
                            detectedPagesPath = "/",
                            info = GitHubPagesInfo(
                                isEnabled = true,
                                htmlUrl = "https://octocat.github.io/portfolio/",
                                status = "built",
                                branch = "main",
                                path = "/"
                            ),
                            statusMessage = "Live on GitHub Pages"
                        )
                    ),
                    onPublishLive = { publishCalls++ }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("github_publish_web_app_card").assertIsDisplayed()
        composeRule.onNodeWithTag("github_pages_status_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("github_pages_live_url_box").assertIsDisplayed()
        composeRule.onNodeWithText("https://octocat.github.io/portfolio/").assertIsDisplayed()
        composeRule.onNodeWithTag("github_pages_open_button").assertIsDisplayed()
        composeRule.onNodeWithTag("github_pages_copy_button").assertIsDisplayed()
        composeRule.onNodeWithTag("github_pages_share_button").assertIsDisplayed()
        composeRule.onNodeWithTag("github_pages_republish_button").assertIsDisplayed()

        composeRule.onNodeWithTag("github_pages_copy_button").performClick()
        composeRule.waitForIdle()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(
            "https://octocat.github.io/portfolio/",
            clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        )

        composeRule.onNodeWithTag("github_pages_republish_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, publishCalls)
    }

    @Test
    fun gitHubBuildsScreen_hidesPublishWebAppCard_forNonWebProject() {
        composeRule.setContent {
            CodeveanTheme {
                GitHubBuildsScreen(
                    uiState = ToolsUiState(
                        github = GitHubWorkspaceUiState(
                            repoSlug = "octocat/c-lab",
                            isLinkedToGitHub = true,
                            hasGitHubToken = true,
                            currentBranch = "main",
                            pages = GitHubPagesUiState(isWebProject = false)
                        )
                    ),
                    onNavigateBack = {},
                    onOpenTokenEditor = {},
                    onCloseTokenEditor = {},
                    onTokenDraftChanged = {},
                    onSaveToken = {},
                    onRemoveToken = {},
                    onOpenRepoPicker = {},
                    onDismissRepoPicker = {},
                    onLinkRepository = {},
                    onOpenBranchSelector = {},
                    onDismissBranchSelector = {},
                    onSelectBranch = {},
                    onSyncNow = {},
                    onTriggerActionsBuild = {},
                    onDownloadApk = {},
                    onInstallDownloadedApk = {},
                    onOpenCloudShell = {},
                    onDismissCloudShell = {},
                    onStopCodespace = {},
                    onOpenModifiedFileDiff = {},
                    onCommitMessageChanged = {},
                    onCommitAndPush = {},
                    onReconnectGitHub = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("github_publish_web_app_card").assertDoesNotExist()
    }

    @Test
    fun publishWebAppPagesCard_rendersPublishLiveAndErrorRetryStates() {
        var clicks = 0
        composeRule.setContent {
            CodeveanTheme {
                PublishWebAppPagesCard(
                    github = GitHubWorkspaceUiState(
                        repoSlug = "octocat/portfolio",
                        isLinkedToGitHub = true,
                        hasGitHubToken = true,
                        currentBranch = "main",
                        pages = GitHubPagesUiState(
                            isWebProject = true,
                            detectedPagesPath = "/docs",
                            info = GitHubPagesInfo(isEnabled = false),
                            errorMessage = GitHubApiClient.PRIVATE_REPO_PAGES_MESSAGE
                        )
                    ),
                    onPublishLive = { clicks++ }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("github_pages_publish_live_button").assertIsDisplayed()
        composeRule.onNodeWithTag("github_pages_error_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("github_pages_retry_button").assertIsDisplayed()

        composeRule.onNodeWithTag("github_pages_publish_live_button").performClick()
        composeRule.onNodeWithTag("github_pages_retry_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, clicks)
    }
}
