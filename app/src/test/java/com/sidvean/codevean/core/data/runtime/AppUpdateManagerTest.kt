package com.sidvean.codevean.core.data.runtime

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.security.SecretVault
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AppUpdateManagerTest {

    @Test
    fun `buildConfig exposes expected UPDATE_REPO`() {
        assertEquals("sidvean/Codevean-new", BuildConfig.UPDATE_REPO)
    }

    @Test
    fun `checkForUpdate parses update json, throttles launch checks, and downloads apk to updates cache`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("codevean_app_updates", Context.MODE_PRIVATE).edit().clear().commit()
        val vault = SecretVault(context)
        val releaseHits = AtomicInteger(0)
        val fakeApkPayload = buildSyntheticApkBytes(160 * 1024)

        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val baseUrl = "http://127.0.0.1:$port"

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
                        val path = requestLine.split(" ").getOrNull(1).orEmpty()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }

                        val out = client.getOutputStream()
                        when {
                            path == "/repos/sidvean/Codevean-new/releases/latest" -> {
                                releaseHits.incrementAndGet()
                                val body = """
                                    {
                                      "tag_name": "v1.0.55",
                                      "name": "Codevean v1.0.55",
                                      "body": "Fallback release notes",
                                      "assets": [
                                        {
                                          "id": 10,
                                          "name": "update.json",
                                          "url": "$baseUrl/assets/10",
                                          "browser_download_url": "$baseUrl/download/update.json",
                                          "size": 128
                                        },
                                        {
                                          "id": 20,
                                          "name": "Codevean-v1.0.55-arm64-v8a.apk",
                                          "url": "$baseUrl/assets/20",
                                          "browser_download_url": "$baseUrl/download/Codevean-v1.0.55-arm64-v8a.apk",
                                          "size": ${fakeApkPayload.size}
                                        }
                                      ]
                                    }
                                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(body)
                            }
                            path == "/download/update.json" -> {
                                val body = """
                                    {
                                      "versionCode": 155,
                                      "versionName": "1.0.55",
                                      "changelog": "Fix OpenRouter tool turns & add OTA updates",
                                      "apkFileName": "Codevean-v1.0.55-arm64-v8a.apk"
                                    }
                                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(body)
                            }
                            path == "/download/Codevean-v1.0.55-arm64-v8a.apk" -> {
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\nContent-Length: ${fakeApkPayload.size}\r\nConnection: close\r\n\r\n")
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(fakeApkPayload)
                            }
                            else -> {
                                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                            }
                        }
                        out.flush()
                    }
                }
            } catch (_: Exception) {
                // Server closed at end of test
            }
        }

        try {
            val nowMs = AtomicLong(1_000_000L)
            var installedFile: File? = null
            var returnPermissionNeeded = true

            val manager = AppUpdateManager(
                context = context,
                okHttpClient = OkHttpClient(),
                secretVault = vault,
                currentVersionCode = 110,
                currentVersionName = "1.0.10",
                updateRepo = "sidvean/Codevean-new",
                apiBaseUrl = baseUrl,
                clockMs = { nowMs.get() },
                apkInstaller = { _, file ->
                    installedFile = file
                    if (returnPermissionNeeded) {
                        ApkInstallResult.PermissionSettingsOpened
                    } else {
                        ApkInstallResult.LaunchedInstaller
                    }
                },
                apkValidator = { _, _ -> null }
            )

            // 1. Silent check discovers newer release
            manager.checkForUpdate(force = false)
            val available = manager.uiState.value as UpdateUiState.UpdateAvailable
            assertFalse(available.isDismissed)
            assertEquals(155, available.info.remoteVersionCode)
            assertEquals("1.0.55", available.info.remoteVersionName)
            assertEquals("Fix OpenRouter tool turns & add OTA updates", available.info.changelog)
            assertEquals(1, releaseHits.get())

            // 2. Second silent check within 30 minutes is throttled
            nowMs.addAndGet(5L * 60L * 1000L)
            manager.checkForUpdate(force = false)
            assertEquals(1, releaseHits.get())

            // 3. Force check bypasses throttle
            manager.checkForUpdate(force = true)
            assertEquals(2, releaseHits.get())

            // 4. Dismiss & reopen
            manager.dismissUpdatePrompt()
            assertTrue((manager.uiState.value as UpdateUiState.UpdateAvailable).isDismissed)
            manager.reopenUpdatePrompt()
            assertFalse((manager.uiState.value as UpdateUiState.UpdateAvailable).isDismissed)

            // 5. Download streams APK to cacheDir/updates/codevean-update.apk and hands off to ApkInstaller
            manager.downloadAndInstallUpdate()
            val ready = manager.uiState.value as UpdateUiState.ReadyToInstall
            assertTrue(ready.needsUnknownSourcesPermission)
            assertEquals("codevean-update.apk", ready.apkFile.name)
            assertEquals("updates", ready.apkFile.parentFile?.name)
            assertEquals(fakeApkPayload.size.toLong(), ready.apkFile.length())
            assertEquals(ready.apkFile, installedFile)

            // 6. Re-installing after permission granted launches installer directly
            returnPermissionNeeded = false
            manager.installDownloadedUpdate()
            val readyAfterPerm = manager.uiState.value as UpdateUiState.ReadyToInstall
            assertFalse(readyAfterPerm.needsUnknownSourcesPermission)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun `asset selection and tag version inference fallback work when update json is absent`() {
        val assets = listOf(
            GitHubReleaseAssetDto(name = "checksums.txt", browser_download_url = "https://example.com/c"),
            GitHubReleaseAssetDto(name = "Codevean-universal.apk", browser_download_url = "https://example.com/u.apk"),
            GitHubReleaseAssetDto(name = "Codevean-v1.0.42-arm64-v8a.apk", browser_download_url = "https://example.com/arm64.apk")
        )
        val picked = AppUpdateManager.selectApkAsset(assets, preferredFileName = null)
        assertEquals("Codevean-v1.0.42-arm64-v8a.apk", picked?.name)
        assertEquals(142, AppUpdateManager.inferVersionCodeFromTag("v1.0.42"))
    }

    @Test
    fun `checkForUpdate falls back to latest successful GitHub Actions workflow artifact and extracts inner debug apk from zip`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("codevean_app_updates", Context.MODE_PRIVATE).edit().clear().commit()
        val vault = SecretVault(context)

        val innerApkBytes = buildSyntheticApkBytes(48 * 1024)
        val artifactZipBytes = java.io.ByteArrayOutputStream().use { baos ->
            java.util.zip.ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("update.json"))
                zos.write("""{"versionCode":180,"versionName":"1.1.80"}""".toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()

                zos.putNextEntry(java.util.zip.ZipEntry("Codevean-v1.1.80-debug.apk"))
                zos.write(innerApkBytes)
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val baseUrl = "http://127.0.0.1:$port"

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
                        val path = requestLine.split(" ").getOrNull(1).orEmpty()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }

                        val out = client.getOutputStream()
                        when {
                            path == "/repos/sidvean/Codevean-new/releases/latest" ||
                                path == "/repos/sidvean/Codevean-new/releases?per_page=5" -> {
                                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                            }
                            path.startsWith("/repos/sidvean/Codevean-new/actions/runs?") -> {
                                val body = """
                                    {
                                      "workflow_runs": [
                                        {
                                          "id": 7001,
                                          "name": "Android Debug Build",
                                          "run_number": 80,
                                          "status": "completed",
                                          "conclusion": "success",
                                          "head_branch": "main",
                                          "head_sha": "abcdef1234567890",
                                          "updated_at": "2026-12-08T10:30:00Z"
                                        }
                                      ]
                                    }
                                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(body)
                            }
                            path == "/repos/sidvean/Codevean-new/actions/runs/7001/artifacts" -> {
                                val body = """
                                    {
                                      "artifacts": [
                                        {
                                          "id": 8800,
                                          "name": "codevean-debug-v1.1.80",
                                          "size_in_bytes": ${artifactZipBytes.size},
                                          "archive_download_url": "$baseUrl/repos/sidvean/Codevean-new/actions/artifacts/8800/zip",
                                          "expired": false,
                                          "updated_at": "2026-12-08T10:30:05Z"
                                        }
                                      ]
                                    }
                                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(body)
                            }
                            path.startsWith("/repos/sidvean/Codevean-new/commits?") -> {
                                val body = """
                                    [
                                      {"sha":"abcdef1234567890","commit":{"message":"Merge pull request #12 from dev"}},
                                      {"sha":"1111111","commit":{"message":"Add live onboarding theme morph\n\nDetailed body"}},
                                      {"sha":"2222222","commit":{"message":"Polish Core diff viewer"}}
                                    ]
                                """.trimIndent().toByteArray(StandardCharsets.UTF_8)
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n")
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(body)
                            }
                            path == "/repos/sidvean/Codevean-new/actions/artifacts/8800/zip" -> {
                                out.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Length: ${artifactZipBytes.size}\r\nConnection: close\r\n\r\n")
                                        .toByteArray(StandardCharsets.UTF_8)
                                )
                                out.write(artifactZipBytes)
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
            // Default behavior (receiveNightlyCiBuilds = false): Releases-only; does NOT fall back to CI Actions artifacts
            val releasesOnlyManager = AppUpdateManager(
                context = context,
                okHttpClient = OkHttpClient(),
                secretVault = vault,
                currentVersionCode = 110,
                currentVersionName = "1.1.0",
                updateRepo = "sidvean/Codevean-new",
                apiBaseUrl = baseUrl,
                tokenProvider = { "ghp_WorkflowArtifactUpdateToken123456" },
                nightlyBaseUrl = baseUrl,
                apkValidator = { _, _ -> null }
            )
            releasesOnlyManager.checkForUpdate(force = true)
            assertTrue(
                "Default Releases-only mode must report UpToDate when no GitHub Release exists, got ${releasesOnlyManager.uiState.value}",
                releasesOnlyManager.uiState.value is UpdateUiState.UpToDate
            )

            // Nightly CI enabled (receiveNightlyCiBuilds = true): falls back to latest Actions workflow artifact
            var installedFile: File? = null
            val simulatedInstallTimeMs = AtomicLong(1_700_000_000_000L)
            val manager = AppUpdateManager(
                context = context,
                okHttpClient = OkHttpClient(),
                secretVault = vault,
                currentVersionCode = 110,
                currentVersionName = "1.1.0",
                updateRepo = "sidvean/Codevean-new",
                apiBaseUrl = baseUrl,
                apkInstaller = { _, file ->
                    installedFile = file
                    ApkInstallResult.LaunchedInstaller
                },
                tokenProvider = { "ghp_WorkflowArtifactUpdateToken123456" },
                nightlyBaseUrl = baseUrl,
                installedPackageUpdateTimeMsProvider = { simulatedInstallTimeMs.get() },
                apkValidator = { _, _ -> null },
                includeNightlyBuildsProvider = { true }
            )

            manager.checkForUpdate(force = true)
            val available = manager.uiState.value as UpdateUiState.UpdateAvailable
            assertEquals("1.1.80", available.info.remoteVersionName)
            assertEquals(7001L, available.info.remoteRunId)
            assertEquals(80, available.info.remoteBuildNumber)
            assertEquals(
                "- Add live onboarding theme morph\n- Polish Core diff viewer",
                available.info.changelog
            )
            assertTrue(available.info.remoteVersionCode > 110)

            manager.downloadAndInstallUpdate()
            val ready = manager.uiState.value as UpdateUiState.ReadyToInstall
            assertEquals(innerApkBytes.size.toLong(), ready.apkFile.length())
            assertEquals(ready.apkFile, installedFile)

            // If user cancels the OS package installer, lastUpdateTime has NOT advanced:
            // re-checking for updates must preserve ReadyToInstall for the same version so the user
            // does not lose their already-downloaded APK.
            manager.checkForUpdate(force = true)
            assertTrue(
                "Cancelled OS install must preserve ReadyToInstall for the same downloaded version",
                manager.uiState.value is UpdateUiState.ReadyToInstall
            )

            // Once the OS actually installs the APK, PackageInfo.lastUpdateTime advances:
            // re-checking promotes the pending marker and reports UpToDate.
            simulatedInstallTimeMs.set(1_700_000_060_000L)
            manager.checkForUpdate(force = true)
            assertTrue(
                "Completed OS install must promote pending marker and report UpToDate",
                manager.uiState.value is UpdateUiState.UpToDate
            )
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun parseSha256FromReleaseBody_extractsHexCaseInsensitively() {
        val hex = "A1B2C3D4E5F60718293A4B5C6D7E8F90123456789ABCDEF0123456789ABCDEF0"
        val body = """
            ### Codevean v1.2.0 (Build 120)
            Install `Codevean-v1.2.0-debug.apk` directly.

            SHA-256: `$hex`
        """.trimIndent()
        assertEquals(hex.lowercase(), AppUpdateManager.parseSha256FromReleaseBody(body))
        assertEquals(null, AppUpdateManager.parseSha256FromReleaseBody("No checksum here"))
    }

    @Test
    fun validateApkForInstall_rejectsAndDeletesFileOnSha256Mismatch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File.createTempFile("codevean-sha-test", ".apk")
        tempFile.writeBytes(buildSyntheticApkBytes(payloadSize = 512))
        assertTrue(tempFile.exists())

        val wrongSha = "0".repeat(64)
        val err = AppUpdateManager.validateApkForInstall(
            context = context,
            apkFile = tempFile,
            currentVersionCode = 110,
            expectedSha256 = wrongSha
        )
        assertTrue("Expected SHA-256 mismatch error, got: $err", err?.contains("SHA-256", ignoreCase = true) == true)
        assertFalse("Mismatched APK must be deleted", tempFile.exists())
    }

    @Test
    fun checkForUpdate_preservesRealRemoteVersionCodeWithoutSyntheticBump() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("codevean_app_updates", Context.MODE_PRIVATE).edit().clear().commit()
        val vault = SecretVault(context)
        val apkBytes = buildSyntheticApkBytes(payloadSize = 512)
        val actualSha = File.createTempFile("codevean-real-vc", ".apk").let { tmp ->
            try {
                tmp.writeBytes(apkBytes)
                AppUpdateManager.computeFileSha256(tmp)
            } finally {
                tmp.delete()
            }
        }
        val server = ServerSocket(0)
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val releaseJson = """
            {
              "tag_name": "v1.2.0",
              "name": "Codevean v1.2.0",
              "body": "Release notes\n\nSHA-256: `$actualSha`",
              "published_at": "2026-04-01T12:00:00Z",
              "assets": [
                {
                  "id": 9001,
                  "name": "Codevean-v1.2.0-debug.apk",
                  "url": "$baseUrl/api/assets/9001",
                  "browser_download_url": "$baseUrl/download/Codevean-v1.2.0-debug.apk",
                  "size": ${apkBytes.size},
                  "content_type": "application/vnd.android.package-archive"
                },
                {
                  "id": 9002,
                  "name": "update.json",
                  "url": "$baseUrl/api/assets/9002",
                  "browser_download_url": "$baseUrl/download/update.json",
                  "size": 120,
                  "content_type": "application/json"
                }
              ]
            }
        """.trimIndent()
        val manifestJson = """
            {
              "versionCode": 105,
              "versionName": "1.2.0",
              "apkFileName": "Codevean-v1.2.0-debug.apk",
              "changelog": "Real versionCode check"
            }
        """.trimIndent()

        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    socket.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val requestLine = reader.readLine().orEmpty()
                        while (true) {
                            val header = reader.readLine()
                            if (header.isNullOrEmpty()) break
                        }
                        val out = s.getOutputStream()
                        when {
                            requestLine.contains("/releases/latest") -> {
                                val bytes = releaseJson.toByteArray(StandardCharsets.UTF_8)
                                out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                                out.write(bytes)
                            }
                            requestLine.contains("/download/update.json") -> {
                                val bytes = manifestJson.toByteArray(StandardCharsets.UTF_8)
                                out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                                out.write(bytes)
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
            val manager = AppUpdateManager(
                context = context,
                okHttpClient = OkHttpClient(),
                secretVault = vault,
                currentVersionCode = 110,
                currentVersionName = "1.1.0",
                updateRepo = "sidvean/Codevean-new",
                apiBaseUrl = baseUrl,
                tokenProvider = { null },
                apkValidator = { _, _ -> null }
            )
            manager.checkForUpdate(force = true)
            val available = manager.uiState.value as UpdateUiState.UpdateAvailable
            assertEquals(105, available.info.remoteVersionCode)
            assertEquals(actualSha, available.info.expectedSha256)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun downloadAndInstallUpdate_stagesApkWithDotApkExtensionBeforeValidation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("codevean_app_updates", Context.MODE_PRIVATE).edit().clear().commit()
        val vault = SecretVault(context)
        val apkBytes = buildSyntheticApkBytes(payloadSize = 1024)
        val actualSha = File.createTempFile("codevean-stage-test", ".apk").let { tmp ->
            try {
                tmp.writeBytes(apkBytes)
                AppUpdateManager.computeFileSha256(tmp)
            } finally {
                tmp.delete()
            }
        }
        val server = ServerSocket(0)
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val releaseJson = """
            {
              "tag_name": "v1.2.1",
              "name": "Codevean v1.2.1",
              "body": "SHA-256: `$actualSha`",
              "published_at": "2026-04-02T12:00:00Z",
              "assets": [
                {
                  "id": 9101,
                  "name": "Codevean-v1.2.1-release.apk",
                  "url": "$baseUrl/api/assets/9101",
                  "browser_download_url": "$baseUrl/download/Codevean-v1.2.1-release.apk",
                  "size": ${apkBytes.size},
                  "content_type": "application/vnd.android.package-archive"
                }
              ]
            }
        """.trimIndent()

        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    socket.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val requestLine = reader.readLine().orEmpty()
                        while (true) {
                            val header = reader.readLine()
                            if (header.isNullOrEmpty()) break
                        }
                        val out = s.getOutputStream()
                        when {
                            requestLine.contains("/releases/latest") -> {
                                val bytes = releaseJson.toByteArray(StandardCharsets.UTF_8)
                                out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                                out.write(bytes)
                            }
                            requestLine.contains("/download/Codevean-v1.2.1-release.apk") -> {
                                out.write("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\nContent-Length: ${apkBytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                                out.write(apkBytes)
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
            var validatedFileName: String? = null
            var validatedAsValidApkFile = false
            val manager = AppUpdateManager(
                context = context,
                okHttpClient = OkHttpClient(),
                secretVault = vault,
                currentVersionCode = 100,
                currentVersionName = "1.1.0",
                updateRepo = "sidvean/Codevean-new",
                apiBaseUrl = baseUrl,
                tokenProvider = { null },
                apkInstaller = { _, _ -> ApkInstallResult.LaunchedInstaller },
                apkValidator = { _, file ->
                    validatedFileName = file.name
                    validatedAsValidApkFile = ApkInstaller.isValidApkFile(file)
                    null
                }
            )
            manager.checkForUpdate(force = true)
            manager.downloadAndInstallUpdate()

            assertTrue(
                "APK passed to validator must end with .apk so PackageManager.getPackageArchiveInfo can parse it, got: $validatedFileName",
                validatedFileName?.endsWith(".apk", ignoreCase = true) == true
            )
            assertTrue(
                "APK passed to validator must pass ApkInstaller.isValidApkFile()",
                validatedAsValidApkFile
            )
            assertTrue(
                "Expected ReadyToInstall state, got ${manager.uiState.value}",
                manager.uiState.value is UpdateUiState.ReadyToInstall
            )
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    @Test
    fun checkForUpdate_prefersNewerGitHubReleaseOverNewerWorkflowArtifact() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("codevean_app_updates", Context.MODE_PRIVATE).edit().clear().commit()
        val vault = SecretVault(context)
        val server = ServerSocket(0)
        val baseUrl = "http://127.0.0.1:${server.localPort}"

        val releaseJson = """
            {
              "tag_name": "v1.2.0",
              "name": "Codevean v1.2.0",
              "body": "- Flagship Onboarding & Profile\n- OTA Changelog polish",
              "published_at": "2026-12-01T12:00:00Z",
              "assets": [
                {
                  "id": 9101,
                  "name": "Codevean-v1.2.0-release.apk",
                  "url": "$baseUrl/api/assets/9101",
                  "browser_download_url": "$baseUrl/download/Codevean-v1.2.0-release.apk",
                  "size": 1024,
                  "content_type": "application/vnd.android.package-archive"
                }
              ]
            }
        """.trimIndent()
        val runsJson = """
            {
              "workflow_runs": [
                {
                  "id": 9901,
                  "name": "Android Release Build",
                  "run_number": 95,
                  "status": "completed",
                  "conclusion": "success",
                  "head_branch": "main",
                  "head_sha": "deadbeef1234567",
                  "updated_at": "2026-12-10T12:00:00Z"
                }
              ]
            }
        """.trimIndent()
        val artifactsJson = """
            {
              "artifacts": [
                {
                  "id": 9902,
                  "name": "codevean-release-v1.1.95",
                  "size_in_bytes": 2048,
                  "archive_download_url": "$baseUrl/artifacts/9902/zip",
                  "expired": false,
                  "updated_at": "2026-12-10T12:01:00Z"
                }
              ]
            }
        """.trimIndent()

        val serverThread = thread(isDaemon = true) {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    socket.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val requestLine = reader.readLine().orEmpty()
                        while (true) {
                            val header = reader.readLine()
                            if (header.isNullOrEmpty()) break
                        }
                        val out = s.getOutputStream()
                        val body = when {
                            requestLine.contains("/releases/latest") -> releaseJson
                            requestLine.contains("/actions/runs?") -> runsJson
                            requestLine.contains("/actions/runs/9901/artifacts") -> artifactsJson
                            requestLine.contains("/commits?") -> """[{"sha":"deadbeef1234567","commit":{"message":"Internal CI tweak"}}]"""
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
                // Server closed
            }
        }

        try {
            val manager = AppUpdateManager(
                context = context,
                okHttpClient = OkHttpClient(),
                secretVault = vault,
                currentVersionCode = 100,
                currentVersionName = "1.0.0",
                updateRepo = "sidvean/Codevean-new",
                apiBaseUrl = baseUrl,
                preferRelease = true,
                includeNightlyBuildsProvider = { true }
            )
            manager.checkForUpdate(force = true)
            val available = manager.uiState.value as UpdateUiState.UpdateAvailable
            assertEquals("1.2.0", available.info.remoteVersionName)
            assertEquals("- Flagship Onboarding & Profile\n- OTA Changelog polish", available.info.changelog)
            assertEquals(0L, available.info.remoteRunId)
        } finally {
            runCatching { server.close() }
            serverThread.join(1000)
        }
    }

    private fun buildSyntheticApkBytes(payloadSize: Int): ByteArray =
        java.io.ByteArrayOutputStream().use { baos ->
            java.util.zip.ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("AndroidManifest.xml"))
                zos.write("manifest".toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()

                zos.putNextEntry(java.util.zip.ZipEntry("classes.dex"))
                zos.write(ByteArray(payloadSize) { idx -> (idx % 251).toByte() })
                zos.closeEntry()
            }
            baos.toByteArray()
        }
}

