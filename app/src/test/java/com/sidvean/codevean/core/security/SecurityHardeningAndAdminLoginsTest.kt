package com.sidvean.codevean.core.security

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.social.AdminLoginEvent
import com.sidvean.codevean.core.data.social.LoginEventRequest
import com.sidvean.codevean.core.data.social.SocialApiClient
import com.sidvean.codevean.core.data.social.deduplicateAdminLoginUsers
import com.sidvean.codevean.core.ui.SecureWindowGuard
import com.sidvean.codevean.feature.tools.formatRelativeLoginTimestamp
import com.sidvean.codevean.feature.tools.formatUserLastActiveStatusLine
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SecurityHardeningAndAdminLoginsTest {

    // -------------------------------------------------------------------------
    // OTA Update SHA-256 & Signing Certificate Verification
    // -------------------------------------------------------------------------

    @Test
    fun `verifyApkSha256 accepts matching digest and deletes apk on mismatch or malformed hash`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val validApk = File(context.cacheDir, "ota-valid-sha.apk").apply {
            writeBytes("codevean-release-payload-v16".toByteArray(StandardCharsets.UTF_8))
        }
        val expectedSha = AppUpdateManager.computeFileSha256(validApk)

        assertNull(AppUpdateManager.verifyApkSha256(validApk, expectedSha))
        assertTrue(validApk.exists())

        val mismatchApk = File(context.cacheDir, "ota-mismatch-sha.apk").apply {
            writeBytes("tampered-apk-payload".toByteArray(StandardCharsets.UTF_8))
        }
        val mismatchError = AppUpdateManager.verifyApkSha256(mismatchApk, expectedSha)
        assertNotNull(mismatchError)
        assertTrue(mismatchError!!.contains("SHA-256", ignoreCase = true))
        assertFalse("Tampered APK must be deleted immediately", mismatchApk.exists())

        val malformedApk = File(context.cacheDir, "ota-malformed-sha.apk").apply {
            writeBytes("payload".toByteArray(StandardCharsets.UTF_8))
        }
        val malformedError = AppUpdateManager.verifyApkSha256(malformedApk, "not-a-valid-sha256")
        assertNotNull(malformedError)
        assertFalse("APK with malformed hash metadata must be deleted", malformedApk.exists())

        validApk.delete()
    }

    @Test
    fun `verifyApkSigningCertificate allows matching cert and aborts plus deletes apk on mismatch or missing cert`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val releaseCert = "a".repeat(64)
        val attackerCert = "f".repeat(64)

        val validApk = File(context.cacheDir, "ota-valid-cert.apk").apply {
            writeBytes("signed-release-apk".toByteArray(StandardCharsets.UTF_8))
        }
        val okResult = AppUpdateManager.verifyApkSigningCertificate(
            context = context,
            apkFile = validApk,
            installedCertsProvider = { setOf(releaseCert) },
            archiveCertsProvider = { _, _ -> setOf(releaseCert) }
        )
        assertNull(okResult)
        assertTrue(validApk.exists())
        validApk.delete()

        val mismatchApk = File(context.cacheDir, "ota-wrong-cert.apk").apply {
            writeBytes("attacker-signed-apk".toByteArray(StandardCharsets.UTF_8))
        }
        val mismatchError = AppUpdateManager.verifyApkSigningCertificate(
            context = context,
            apkFile = mismatchApk,
            installedCertsProvider = { setOf(releaseCert) },
            archiveCertsProvider = { _, _ -> setOf(attackerCert) }
        )
        assertNotNull(mismatchError)
        assertTrue(mismatchError!!.contains("signing certificate", ignoreCase = true))
        assertFalse("Mismatched-cert APK must be deleted", mismatchApk.exists())

        val unsignedApk = File(context.cacheDir, "ota-unsigned-cert.apk").apply {
            writeBytes("unsigned-apk".toByteArray(StandardCharsets.UTF_8))
        }
        val missingCertError = AppUpdateManager.verifyApkSigningCertificate(
            context = context,
            apkFile = unsignedApk,
            installedCertsProvider = { setOf(releaseCert) },
            archiveCertsProvider = { _, _ -> emptySet() }
        )
        assertNotNull(missingCertError)
        assertFalse("Unsigned APK must be deleted", unsignedApk.exists())
    }

    @Test
    fun `extractSigningCertSha256s computes deterministic sha256 from PackageInfo signatures`() {
        val pkgInfo = PackageInfo().apply {
            @Suppress("DEPRECATION")
            signatures = arrayOf(Signature(byteArrayOf(0x30, 0x82.toByte(), 0x01, 0x0A)))
        }
        val hashes = AppUpdateManager.extractSigningCertSha256s(pkgInfo)
        assertEquals(1, hashes.size)
        val hash = hashes.first()
        assertEquals(64, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun `isTrustedGitHubApiOrigin strictly permits api github com over https only`() {
        assertTrue(AppUpdateManager.isTrustedGitHubApiOrigin("https://api.github.com/repos/sidvean/Codevean-new/releases/latest"))
        assertFalse(AppUpdateManager.isTrustedGitHubApiOrigin("http://api.github.com/repos/sidvean/Codevean-new/releases/latest"))
        assertFalse(AppUpdateManager.isTrustedGitHubApiOrigin("https://evil.example.com/repos/sidvean/Codevean-new/releases/latest"))
        assertFalse(AppUpdateManager.isTrustedGitHubApiOrigin("https://api.github.com.attacker.invalid/releases"))
    }

    // -------------------------------------------------------------------------
    // FLAG_SECURE Window Guard
    // -------------------------------------------------------------------------

    @Test
    fun `SecureWindowGuard sets FLAG_SECURE on acquire and clears it cleanly on final release`() {
        val controller = Robolectric.buildActivity(Activity::class.java).create().start().resume()
        val window = controller.get().window
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)

        assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)

        // Nested acquire (e.g., overlapping sensitive dialogs)
        SecureWindowGuard.acquire(window)
        assertTrue((window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0)
        SecureWindowGuard.acquire(window)
        assertEquals(2, SecureWindowGuard.activeHoldCount(window))

        // First release keeps FLAG_SECURE active
        SecureWindowGuard.release(window)
        assertTrue((window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0)
        assertEquals(1, SecureWindowGuard.activeHoldCount(window))

        // Final release clears FLAG_SECURE
        SecureWindowGuard.release(window)
        assertEquals(0, window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
        assertEquals(0, SecureWindowGuard.activeHoldCount(window))
    }

    // -------------------------------------------------------------------------
    // AdminLoginEvent JSON Parsing & SocialApiClient Login Endpoints
    // -------------------------------------------------------------------------

    @Test
    fun `parseAdminLoginEventsResponse parses wrapped logins envelope and camelCase fields`() {
        val raw = """
            {
              "logins": [
                {
                  "id": "evt_101",
                  "githubId": 424242,
                  "githubLogin": "sidvean",
                  "handle": "@sid",
                  "displayName": "Sid Vean",
                  "avatarUrl": "https://avatars.githubusercontent.com/u/424242",
                  "appVersion": "1.6.0",
                  "versionCode": 160,
                  "deviceModel": "Google Pixel 9 Pro",
                  "androidApi": 35,
                  "createdAtEpochMs": 1765000000000
                }
              ]
            }
        """.trimIndent()

        val events = SocialApiClient.parseAdminLoginEventsResponse(raw)
        assertEquals(1, events.size)
        val first = events.first()
        assertEquals("evt_101", first.id)
        assertEquals(424242L, first.githubId)
        assertEquals("sidvean", first.githubLogin)
        assertEquals("sid", first.handle)
        assertEquals("Sid Vean", first.displayName)
        assertEquals("https://avatars.githubusercontent.com/u/424242", first.avatarUrl)
        assertEquals("1.6.0", first.appVersion)
        assertEquals(160, first.versionCode)
        assertEquals("Google Pixel 9 Pro", first.deviceModel)
        assertEquals(35, first.androidApi)
        assertEquals(1765000000000L, first.createdAtEpochMs)
    }

    @Test
    fun `parseAdminLoginEventsResponse parses top level array with snake_case keys and ISO timestamp`() {
        val raw = """
            [
              {
                "id": 9901,
                "github_id": "778899",
                "github_login": "octocat",
                "display_name": "The Octocat",
                "avatar_url": "https://avatars.githubusercontent.com/u/778899",
                "app_version": "1.5.2",
                "version_code": 152,
                "device_model": "Samsung SM-S928B",
                "android_api": 34,
                "created_at": "2026-12-10T12:30:00Z"
              }
            ]
        """.trimIndent()

        val events = SocialApiClient.parseAdminLoginEventsResponse(raw)
        assertEquals(1, events.size)
        val first = events.first()
        assertEquals("9901", first.id)
        assertEquals(778899L, first.githubId)
        assertEquals("octocat", first.githubLogin)
        assertEquals("octocat", first.handle)
        assertEquals("The Octocat", first.displayName)
        assertEquals("1.5.2", first.appVersion)
        assertEquals(152, first.versionCode)
        assertEquals("Samsung SM-S928B", first.deviceModel)
        assertEquals(34, first.androidApi)
        assertTrue(first.createdAtEpochMs > 1_700_000_000_000L)
    }

    @Test
    fun `SocialApiClient postLoginEvent and getAdminLoginEvents enforce bearer auth and trusted origin`() = runBlocking {
        val capturedPostAuth = AtomicReference<String?>(null)
        val capturedPostBody = AtomicReference<String?>(null)
        val capturedGetPath = AtomicReference<String?>(null)
        val capturedGetAuth = AtomicReference<String?>(null)

        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"

        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    socket.use { client ->
                        val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))
                        val requestLine = reader.readLine() ?: return@use
                        val parts = requestLine.split(" ")
                        val method = parts.getOrNull(0).orEmpty()
                        val path = parts.getOrNull(1).orEmpty()

                        var authHeader: String? = null
                        var contentLength = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Authorization:", ignoreCase = true)) {
                                authHeader = line.substringAfter(':').trim()
                            } else if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val bodyChars = if (contentLength > 0) {
                            CharArray(contentLength).also { buf ->
                                var offset = 0
                                while (offset < contentLength) {
                                    val read = reader.read(buf, offset, contentLength - offset)
                                    if (read < 0) break
                                    offset += read
                                }
                            }.concatToString()
                        } else {
                            ""
                        }

                        val out = client.getOutputStream()
                        when {
                            method == "POST" && path == "/me/login-event" -> {
                                capturedPostAuth.set(authHeader)
                                capturedPostBody.set(bodyChars)
                                val resp = """{"ok":true}""".toByteArray(StandardCharsets.UTF_8)
                                out.write(
                                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${resp.size}\r\nConnection: close\r\n\r\n"
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(resp)
                            }
                            method == "GET" && path.startsWith("/admin/logins") -> {
                                capturedGetPath.set(path)
                                capturedGetAuth.set(authHeader)
                                val resp = """
                                    {
                                      "events": [
                                        {
                                          "id": "login-1",
                                          "githubId": 12345,
                                          "githubLogin": "builder",
                                          "handle": "builder",
                                          "displayName": "Builder Dev",
                                          "avatarUrl": "https://avatars.githubusercontent.com/u/12345",
                                          "appVersion": "1.6.0",
                                          "versionCode": 160,
                                          "deviceModel": "OnePlus 13",
                                          "androidApi": 35,
                                          "createdAtEpochMs": 1765123456000
                                        }
                                      ]
                                    }
                                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                                out.write(
                                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${resp.size}\r\nConnection: close\r\n\r\n"
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(resp)
                            }
                            else -> {
                                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                            }
                        }
                        out.flush()
                    }
                }
            } catch (_: Exception) {
                // Server closed
            }
        }

        try {
            val trustedClient = SocialApiClient(
                okHttpClient = OkHttpClient(),
                tokenProvider = { "gho_test_secret_token_123456" },
                baseUrl = baseUrl,
                trustedBaseUrl = baseUrl
            )

            val pingResult = trustedClient.postLoginEvent(
                LoginEventRequest(
                    appVersion = "1.6.0",
                    versionCode = 160,
                    deviceModel = "Google Pixel 9",
                    androidApi = 35
                )
            )
            assertTrue(pingResult.isSuccess)
            assertEquals("Bearer gho_test_secret_token_123456", capturedPostAuth.get())
            assertTrue(capturedPostBody.get().orEmpty().contains("\"appVersion\":\"1.6.0\""))
            assertTrue(capturedPostBody.get().orEmpty().contains("\"versionCode\":160"))
            assertTrue(capturedPostBody.get().orEmpty().contains("\"deviceModel\":\"Google Pixel 9\""))
            assertTrue(capturedPostBody.get().orEmpty().contains("\"androidApi\":35"))

            val loginsResult = trustedClient.getAdminLoginEvents(limit = 50)
            assertTrue(loginsResult.isSuccess)
            assertEquals("/admin/logins?limit=50", capturedGetPath.get())
            assertEquals("Bearer gho_test_secret_token_123456", capturedGetAuth.get())
            assertEquals(1, loginsResult.getOrThrow().size)
            assertEquals("builder", loginsResult.getOrThrow().first().githubLogin)

            // Untrusted origin must reject authenticated calls without leaking the Bearer token
            val untrustedClient = SocialApiClient(
                okHttpClient = OkHttpClient(),
                tokenProvider = { "gho_test_secret_token_123456" },
                baseUrl = "https://untrusted.example.invalid",
                trustedBaseUrl = baseUrl
            )
            val blocked = untrustedClient.getAdminLoginEvents(limit = 50)
            assertTrue(blocked.isFailure)
            assertFalse(SocialApiClient.isTrustedSocialOrigin("https://untrusted.example.invalid/admin/logins".toHttpUrl(), baseUrl))
        } finally {
            server.close()
            serverThread.interrupt()
        }
    }

    @Test
    fun `formatRelativeLoginTimestamp formats common intervals cleanly`() {
        val now = 1_800_000_000_000L
        assertEquals("Unknown", formatRelativeLoginTimestamp(0L, now))
        assertEquals("Just now", formatRelativeLoginTimestamp(now - 10_000L, now))
        assertEquals("5m ago", formatRelativeLoginTimestamp(now - 5 * 60_000L, now))
        assertEquals("3h ago", formatRelativeLoginTimestamp(now - 3 * 3_600_000L, now))
        assertEquals("4d ago", formatRelativeLoginTimestamp(now - 4 * 86_400_000L, now))
    }

    @Test
    fun `formatUserLastActiveStatusLine formats single clean activity and device line`() {
        val now = 1_800_000_000_000L
        val activeThreeMin = AdminLoginEvent(
            id = "u1",
            githubId = 101L,
            githubLogin = "alice",
            deviceModel = "SM-A236E",
            createdAtEpochMs = now - 3 * 60_000L
        )
        assertEquals("Active 3m ago · SM-A236E", formatUserLastActiveStatusLine(activeThreeMin, now))

        val activeJustNow = activeThreeMin.copy(
            deviceModel = "Pixel 9",
            createdAtEpochMs = now - 10_000L
        )
        assertEquals("Active just now · Pixel 9", formatUserLastActiveStatusLine(activeJustNow, now))

        val noDevice = activeThreeMin.copy(deviceModel = "  ")
        assertEquals("Active 3m ago", formatUserLastActiveStatusLine(noDevice, now))

        val unknownTime = activeThreeMin.copy(createdAtEpochMs = 0L)
        assertEquals("Active recently · SM-A236E", formatUserLastActiveStatusLine(unknownTime, now))
    }

    @Test
    fun `deduplicateAdminLoginUsers keeps most recent record per githubId or githubLogin`() {
        val events = listOf(
            AdminLoginEvent(id = "e1", githubId = 100L, githubLogin = "Alice", deviceModel = "OldPhone", createdAtEpochMs = 1_000L),
            AdminLoginEvent(id = "e2", githubId = 200L, githubLogin = "bob", deviceModel = "Pixel 8", createdAtEpochMs = 3_000L),
            AdminLoginEvent(id = "e3", githubId = 100L, githubLogin = "alice", deviceModel = "SM-A236E", createdAtEpochMs = 5_000L),
            AdminLoginEvent(id = "e4", githubId = 0L, githubLogin = "BOB", deviceModel = "OldBob", createdAtEpochMs = 2_000L),
            AdminLoginEvent(id = "e5", githubId = 0L, githubLogin = "charlie", deviceModel = "OnePlus 13", createdAtEpochMs = 4_000L)
        )

        val deduped = deduplicateAdminLoginUsers(events)
        assertEquals(3, deduped.size)
        assertEquals("e3", deduped[0].id)
        assertEquals("e5", deduped[1].id)
        assertEquals("e2", deduped[2].id)
    }

    @Test
    fun `parseAdminLoginEventsResponse parses users envelope and lastActive timestamps`() {
        val raw = """
            {
              "users": [
                {
                  "id": "usr_1",
                  "githubId": 555,
                  "githubLogin": "devone",
                  "deviceModel": "SM-A236E",
                  "lastActiveEpochMs": 1766000000000,
                  "createdAtEpochMs": 1765000000000
                },
                {
                  "id": "usr_2",
                  "github_id": 556,
                  "github_login": "devtwo",
                  "device_model": "Pixel 9",
                  "last_active_at": "2026-12-11T10:00:00Z"
                }
              ]
            }
        """.trimIndent()

        val parsed = SocialApiClient.parseAdminLoginEventsResponse(raw)
        assertEquals(2, parsed.size)
        assertEquals(1766000000000L, parsed[0].createdAtEpochMs)
        assertEquals("SM-A236E", parsed[0].deviceModel)
        assertTrue(parsed[1].createdAtEpochMs > 1_765_000_000_000L)
        assertEquals("Pixel 9", parsed[1].deviceModel)
    }
}
