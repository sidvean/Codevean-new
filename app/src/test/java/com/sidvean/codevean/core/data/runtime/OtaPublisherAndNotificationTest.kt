package com.sidvean.codevean.core.data.runtime

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.feature.tools.FounderOtaPublisherState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class OtaPublisherAndNotificationTest {

    @Test
    fun `buildConfig exposes expected DEFAULT_COPILOT_BRIDGE_URL`() {
        assertEquals("https://65-52-164-114.sslip.io", BuildConfig.DEFAULT_COPILOT_BRIDGE_URL)
    }

    @Test
    fun `founder version suggestion and normalization advance cleanly`() {
        assertEquals("v1.6.0", FounderOtaPublisherState.suggestNextVersionTag("1.5.0"))
        assertEquals("v1.5.3", FounderOtaPublisherState.suggestNextVersionTag("1.5.2"))
        assertEquals("v1.7.0", FounderOtaPublisherState.normalizeVersionTag("1.7.0", "1.5.0"))
        assertEquals("v1.6.0", FounderOtaPublisherState.normalizeVersionTag("   ", "1.5.0"))
    }

    @Test
    fun `structured whatsNew and whatsFixed sanitize hashes and workflow names`() {
        val resolved = AppUpdateManager.resolveStructuredOtaNotes(
            manifestWhatsNew = listOf(
                "- Added instant Main Page update popup (a1b2c3d4)",
                "Updated release-apk.yml and Photo Stories polish"
            ),
            manifestWhatsFixed = listOf(
                "Fixed QR scanner shearing on Galaxy devices (deadbeef1234567)"
            ),
            manifestChangelog = null,
            manifestReleaseNotes = null,
            releaseBody = null,
            fallbackSummary = "General performance and stability improvements."
        )
        assertEquals(2, resolved.whatsNew.size)
        assertEquals(1, resolved.whatsFixed.size)
        assertFalse(resolved.whatsNew.joinToString("\n").contains("a1b2c3d4"))
        assertFalse(resolved.whatsNew.joinToString("\n").contains("release-apk.yml"))
        assertFalse(resolved.whatsFixed.joinToString("\n").contains("deadbeef1234567"))
    }

    @Test
    fun `settings repository persists dismissedUpdateVersionCode and lastNotifiedVersionCode and gates popup`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SettingsRepository(context)
        repo.setDismissedUpdateVersionCode(0)
        repo.setLastNotifiedVersionCode(0)

        val update160 = AppUpdateInfo(
            currentVersionCode = 150,
            currentVersionName = "1.5.0",
            remoteVersionCode = 160,
            remoteVersionName = "1.6.0",
            changelog = "Added offline Polish",
            apkFileName = "Codevean-v1.6.0-arm64-v8a.apk",
            apkBrowserDownloadUrl = "https://example.com/160.apk",
            apkApiAssetUrl = "",
            apkSizeBytes = 1024L,
            whatsNew = listOf("Main Page OTA Update Popup"),
            whatsFixed = listOf("Faster editor scrolling"),
            isOfficialRelease = true
        )

        assertTrue(AppUpdateManager.shouldAutoShowMainPagePopup(update160, 150, repo.settingsFlow.first().dismissedUpdateVersionCode))
        assertTrue(AppUpdateManager.shouldPostUpdateNotification(update160, 150, repo.settingsFlow.first().lastNotifiedVersionCode))

        // Dismiss v160 -> Main Page popup suppressed for v160, re-shown for v161
        repo.setDismissedUpdateVersionCode(160)
        assertEquals(160, repo.settingsFlow.first().dismissedUpdateVersionCode)
        assertFalse(AppUpdateManager.shouldAutoShowMainPagePopup(update160, 150, 160))
        assertTrue(
            AppUpdateManager.shouldAutoShowMainPagePopup(
                update160.copy(remoteVersionCode = 161, remoteVersionName = "1.6.1"),
                150,
                160
            )
        )

        // Notified v160 -> suppressed for duplicate v160, allowed for v161
        repo.setLastNotifiedVersionCode(160)
        assertEquals(160, repo.settingsFlow.first().lastNotifiedVersionCode)
        assertFalse(AppUpdateManager.shouldPostUpdateNotification(update160, 150, 160))
        assertTrue(
            AppUpdateManager.shouldPostUpdateNotification(
                update160.copy(remoteVersionCode = 161),
                150,
                160
            )
        )

        // Non-official CI artifact never auto-shows popup or posts release notification
        val ciArtifact = update160.copy(isOfficialRelease = false)
        assertFalse(AppUpdateManager.shouldAutoShowMainPagePopup(ciArtifact, 150, 0))
        assertFalse(AppUpdateManager.shouldPostUpdateNotification(ciArtifact, 150, 0))
    }

    @Test
    fun `checkForUpdate skips prereleases, parses structured update json, and notifies once per versionCode`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("codevean_app_updates", Context.MODE_PRIVATE).edit().clear().commit()
        val vault = SecretVault(context)

        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    socket.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))
                        val requestLine = reader.readLine().orEmpty()
                        while (true) {
                            val header = reader.readLine()
                            if (header.isNullOrEmpty()) break
                        }
                        val out = s.getOutputStream()
                        val body = when {
                            requestLine.contains("/releases/latest") -> """
                                {
                                  "tag_name": "v1.6.1-beta",
                                  "name": "Beta",
                                  "prerelease": true,
                                  "draft": false,
                                  "assets": [
                                    {
                                      "id": 1,
                                      "name": "Codevean-v1.6.1-beta-release.apk",
                                      "url": "$baseUrl/api/assets/1",
                                      "browser_download_url": "$baseUrl/download/beta.apk",
                                      "size": 100
                                    }
                                  ]
                                }
                            """.trimIndent()
                            requestLine.contains("/releases?per_page=5") -> """
                                [
                                  {
                                    "tag_name": "v1.6.1-rc1",
                                    "prerelease": true,
                                    "draft": false,
                                    "assets": [{"id": 2, "name": "Codevean-rc1.apk", "url": "", "browser_download_url": "$baseUrl/rc1.apk", "size": 100}]
                                  },
                                  {
                                    "tag_name": "v1.6.0",
                                    "name": "Codevean v1.6.0",
                                    "prerelease": false,
                                    "draft": false,
                                    "body": "Official release",
                                    "assets": [
                                      {"id": 10, "name": "update.json", "url": "$baseUrl/api/assets/10", "browser_download_url": "$baseUrl/download/update.json", "size": 200},
                                      {"id": 20, "name": "Codevean-v1.6.0-arm64-v8a-release.apk", "url": "$baseUrl/api/assets/20", "browser_download_url": "$baseUrl/download/1.6.0.apk", "size": 2048}
                                    ]
                                  }
                                ]
                            """.trimIndent()
                            requestLine.contains("/download/update.json") -> """
                                {
                                  "versionCode": 160,
                                  "versionName": "1.6.0",
                                  "whatsNew": ["Added photo stories", "Added Main Page update popup"],
                                  "whatsFixed": ["Fixed QR camera stride shearing"],
                                  "apkFileName": "Codevean-v1.6.0-arm64-v8a-release.apk",
                                  "runId": 4242
                                }
                            """.trimIndent()
                            else -> null
                        }
                        if (body != null) {
                            val bytes = body.toByteArray(StandardCharsets.UTF_8)
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                            out.write(bytes)
                        } else {
                            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                        }
                        out.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }

        try {
            val notifiedCount = AtomicInteger(0)
            val lastNotified = AtomicInteger(0)
            val manager = AppUpdateManager(
                context = context,
                okHttpClient = OkHttpClient(),
                secretVault = vault,
                currentVersionCode = 150,
                currentVersionName = "1.5.0",
                updateRepo = "sidvean/Codevean-new",
                apiBaseUrl = baseUrl,
                tokenProvider = { null },
                lastNotifiedVersionCodeProvider = { lastNotified.get() },
                onNotifyNewRelease = { info ->
                    notifiedCount.incrementAndGet()
                    lastNotified.set(info.remoteVersionCode)
                    true
                }
            )

            manager.checkForUpdate(force = true)
            val state = manager.uiState.value as UpdateUiState.UpdateAvailable
            assertEquals("1.6.0", state.info.remoteVersionName)
            assertEquals(160, state.info.remoteVersionCode)
            assertEquals(listOf("Added photo stories", "Added Main Page update popup"), state.info.whatsNew)
            assertEquals(listOf("Fixed QR camera stride shearing"), state.info.whatsFixed)
            assertEquals(1, notifiedCount.get())

            // Re-checking must NOT notify twice for v160
            manager.checkForUpdate(force = true)
            assertEquals(1, notifiedCount.get())
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `notification helper creates channel, checks permission safely, and attaches open popup extra`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val info = AppUpdateInfo(
            currentVersionCode = 150,
            currentVersionName = "1.5.0",
            remoteVersionCode = 160,
            remoteVersionName = "1.6.0",
            changelog = "Bug fixes",
            apkFileName = "Codevean.apk",
            apkBrowserDownloadUrl = "https://example.com/app.apk",
            apkApiAssetUrl = "",
            apkSizeBytes = 1024L,
            whatsNew = listOf("Main Page update card with live progress"),
            whatsFixed = emptyList(),
            isOfficialRelease = true
        )

        // When permission denied on Android 13+, returns false safely without crashing
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(AppUpdateNotificationHelper.showUpdateReadyNotification(context, info))

        // Grant permission and verify notification + channel + PendingIntent extra
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val posted = AppUpdateNotificationHelper.showUpdateReadyNotification(context, info)
        assertTrue(posted)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = nm.getNotificationChannel(AppUpdateNotificationHelper.CHANNEL_ID_OTA_UPDATES)
            assertNotNull(channel)
        }

        val activeNotifications = shadowOf(nm).allNotifications
        assertEquals(1, activeNotifications.size)
        val notification = activeNotifications.first()
        val extras = notification.extras
        assertEquals("Codevean 1.6.0 is ready", extras.getString(android.app.Notification.EXTRA_TITLE))
        assertEquals("Main Page update card with live progress", extras.getString(android.app.Notification.EXTRA_TEXT))

        val pendingIntent = notification.contentIntent
        assertNotNull(pendingIntent)
        val shadowPi = shadowOf(pendingIntent)
        assertTrue(shadowPi.savedIntent.getBooleanExtra(AppUpdateNotificationHelper.EXTRA_OPEN_UPDATE_POPUP, false))
    }

    @Test
    fun `github commit filter strips merges, workflow commits, and commit hashes`() {
        val filtered = GitHubApiClient.filterUserFacingCommitMessages(
            listOf(
                "Merge pull request #42 from feature/ota",
                "ci: tweak .github/workflows/release-apk.yml",
                "Add Photo Stories compression pipeline (a1b2c3d)",
                "Fix QR code camera stride crash 9f8e7d6c5b4a",
                "Update workflow release-apk.yml inputs"
            )
        )
        assertEquals(
            listOf(
                "Add Photo Stories compression pipeline",
                "Fix QR code camera stride crash"
            ),
            filtered
        )
    }

    @Test
    fun `copilot bridge release note writer parses strict JSON and strips forbidden artifacts`() = runBlocking {
        val capturedAuth = AtomicReference<String?>()
        val capturedBody = AtomicReference<String?>()
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"

        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    socket.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))
                        val requestLine = reader.readLine().orEmpty()
                        var contentLength = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Authorization:", ignoreCase = true)) {
                                capturedAuth.set(line.substringAfter(":").trim())
                            }
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLength > 0) {
                            val buf = CharArray(contentLength)
                            var read = 0
                            while (read < contentLength) {
                                val r = reader.read(buf, read, contentLength - read)
                                if (r < 0) break
                                read += r
                            }
                            capturedBody.set(String(buf, 0, read))
                        }

                        val responseJson = """
                            {
                              "id": "chatcmpl-123",
                              "choices": [
                                {
                                  "message": {
                                    "role": "assistant",
                                    "content": "{\"whatsNew\":[\"Photo Stories in your feed (abc1234)\",\"Main Page update alerts\"],\"whatsFixed\":[\"Fixed QR scanner focus in release-apk.yml\"]}"
                                  }
                                }
                              ]
                            }
                        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                        val out = s.getOutputStream()
                        if (requestLine.contains("/v1/chat/completions")) {
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${responseJson.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                            out.write(responseJson)
                        } else {
                            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                        }
                        out.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }

        try {
            val client = MultiProviderAiClient.forTesting(
                secrets = mapOf(SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_test_bridge_token"),
                okHttpClient = OkHttpClient(),
                copilotBridgeBaseUrl = baseUrl
            )
            val result = client.draftReleaseNotesWithCopilot(
                commitMessages = listOf("Add Photo Stories", "Fix QR scanner"),
                versionTag = "v1.6.0",
                bridgeBaseUrl = baseUrl
            )
            assertTrue(result.isSuccess)
            val notes = result.getOrThrow()
            assertEquals("Bearer cvb1_test_bridge_token", capturedAuth.get())
            assertTrue(capturedBody.get()?.contains("\"stream\":false") == true)
            assertEquals(listOf("Photo Stories in your feed", "Main Page update alerts"), notes.whatsNew)
            assertEquals(listOf("Fixed QR scanner focus in"), notes.whatsFixed)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `github listRecentCommits fetches commits and triggerWorkflowDispatch forwards ota inputs`() = runBlocking {
        val capturedRequests = mutableListOf<Pair<Request, String>>()
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val reqBody = req.body?.let { body ->
                    Buffer().apply { body.writeTo(this) }.readUtf8()
                }.orEmpty()
                capturedRequests += req to reqBody
                when {
                    req.url.encodedPath.endsWith("/commits") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """
                            [
                              {"sha":"abcdef123456","commit":{"message":"Add Photo Stories upload pipeline"}},
                              {"sha":"998877665544","commit":{"message":"Merge pull request #15"}}
                            ]
                            """.trimIndent().toResponseBody("application/json".toMediaType())
                        )
                        .build()
                    req.url.encodedPath.endsWith("/dispatches") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(204)
                        .message("No Content")
                        .body("".toResponseBody(null))
                        .build()
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("".toResponseBody(null))
                        .build()
                }
            }
            .build()

        val client = GitHubApiClient(
            secretVault = null,
            okHttpClient = okHttp,
            tokenProvider = { "gho_test_token" }
        )

        val commits = client.listRecentCommits("sidvean", "Codevean-new", perPage = 10).getOrThrow()
        assertEquals(2, commits.size)
        assertEquals("Add Photo Stories upload pipeline", commits.first().message)

        val dispatch = client.triggerWorkflowDispatch(
            owner = "sidvean",
            repo = "Codevean-new",
            workflowId = "release-apk.yml",
            ref = "main",
            inputs = mapOf(
                "publish_ota" to "true",
                "release_tag" to "v1.6.0",
                "whats_new" to "Added Main Page update popup",
                "whats_fixed" to "Fixed QR scanner shearing"
            )
        )
        assertTrue(dispatch.isSuccess)
        val dispatchPayload = capturedRequests.last().second
        assertTrue(dispatchPayload.contains("\"ref\":\"main\""))
        assertTrue(dispatchPayload.contains("\"publish_ota\":\"true\""))
        assertTrue(dispatchPayload.contains("\"release_tag\":\"v1.6.0\""))
        assertTrue(dispatchPayload.contains("\"whats_new\":\"Added Main Page update popup\""))
        assertTrue(dispatchPayload.contains("\"whats_fixed\":\"Fixed QR scanner shearing\""))
    }

    @Test
    fun `triggerWorkflowDispatch explains missing workflow scope cleanly on 403`() = runBlocking {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .header("X-OAuth-Scopes", "repo, read:user")
                    .body("""{"message":"Resource not accessible by integration"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val client = GitHubApiClient(
            secretVault = null,
            okHttpClient = okHttp,
            tokenProvider = { "gho_no_workflow_scope" }
        )
        val result = client.triggerWorkflowDispatch(
            owner = "sidvean",
            repo = "Codevean-new",
            workflowId = "release-apk.yml",
            ref = "main",
            inputs = mapOf("publish_ota" to "true")
        )
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as? GitHubApiException.Unauthorized
        assertNotNull(err)
        assertTrue(err!!.userMessage.contains("workflow", ignoreCase = true))
    }
}
