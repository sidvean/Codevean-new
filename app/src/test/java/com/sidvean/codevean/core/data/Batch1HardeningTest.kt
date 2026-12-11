package com.sidvean.codevean.core.data

import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.runtime.AppUpdateInfo
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.workspace.WorkspaceSearchEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Batch1HardeningTest {

    @Test
    fun replaceAllInWorkspaceSkipsInvalidUtf8FilesWithoutCorruptingThem() = runBlocking {
        val workspaceDir = Files.createTempDirectory("codevean_utf8_replace_test").toFile()
        try {
            val validFile = File(workspaceDir, "Main.kt")
            validFile.writeText("val title = \"oldValue\"\n", StandardCharsets.UTF_8)

            // Raw bytes containing "oldValue" alongside invalid UTF-8 sequences (0xFF, 0xFE, 0x80).
            val invalidUtf8File = File(workspaceDir, "legacy.dat")
            val originalBytes = byteArrayOf(
                0x6F, 0x6C, 0x64, 0x56, 0x61, 0x6C, 0x75, 0x65, // "oldValue"
                0xFF.toByte(), 0xFE.toByte(), 0x80.toByte(), 0x81.toByte()
            )
            invalidUtf8File.writeBytes(originalBytes)

            val summary = WorkspaceSearchEngine.replaceAllInWorkspace(
                workspacePath = workspaceDir.absolutePath,
                query = "oldValue",
                replacement = "newValue"
            )

            assertEquals(listOf("Main.kt"), summary.filesModified)
            assertEquals(1, summary.totalReplacements)
            assertEquals("val title = \"newValue\"\n", validFile.readText(StandardCharsets.UTF_8))
            assertArrayEquals(
                "Invalid UTF-8 file must remain byte-for-byte untouched",
                originalBytes,
                invalidUtf8File.readBytes()
            )
        } finally {
            workspaceDir.deleteRecursively()
        }
    }

    @Test
    fun extractInnerApkIfWrapperZipEnforcesMaxByteCapAndCancellation() {
        val tempDir = Files.createTempDirectory("codevean_apk_zip_cap_test").toFile()
        try {
            val wrapperZip = File(tempDir, "artifact.zip")
            ZipOutputStream(wrapperZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("app-debug.apk"))
                zos.write(ByteArray(32 * 1024) { 0x41 })
                zos.closeEntry()
            }

            // 1. Enforce max extracted byte cap.
            val destApk = File(tempDir, "extracted.apk")
            try {
                AppUpdateManager.extractInnerApkIfWrapperZip(
                    downloadedFile = wrapperZip,
                    destApkFile = destApk,
                    maxExtractedBytes = 8 * 1024L
                )
                fail("Expected IOException when inner APK exceeds maxExtractedBytes cap")
            } catch (err: IOException) {
                assertTrue(err.message.orEmpty().contains("safety limit", ignoreCase = true))
            }

            // 2. Enforce cooperative cancellation check while streaming.
            try {
                AppUpdateManager.extractInnerApkIfWrapperZip(
                    downloadedFile = wrapperZip,
                    destApkFile = destApk,
                    maxExtractedBytes = 1024 * 1024L,
                    checkCancelled = { throw CancellationException("Cancelled in test") }
                )
                fail("Expected CancellationException to propagate immediately")
            } catch (_: CancellationException) {
                // Expected
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun isSameUpdateVersionMatchesSameVersionAndRejectsNewerVersion() {
        val v1 = AppUpdateInfo(
            currentVersionCode = 1100,
            currentVersionName = "1.1.0",
            remoteVersionName = "1.2.0",
            remoteVersionCode = 1200,
            changelog = "",
            apkFileName = "a.apk",
            apkBrowserDownloadUrl = "https://example.com/a.apk",
            apkApiAssetUrl = "https://api.example.com/a.apk",
            apkSizeBytes = 1024L,
            remoteRunId = 55L
        )
        val v1Same = v1.copy(changelog = "Updated notes")
        val v2NewerRun = v1.copy(remoteRunId = 56L)
        val v2NewerCode = v1.copy(remoteVersionCode = 1201, remoteRunId = 0L)

        assertTrue(AppUpdateManager.isSameUpdateVersion(v1, v1Same))
        assertFalse(AppUpdateManager.isSameUpdateVersion(v1, v2NewerRun))
        assertFalse(AppUpdateManager.isSameUpdateVersion(v1, v2NewerCode))
    }

    @Test
    fun downloadRepoZipballAtomicSwapRemovesGhostFilesAndReplacesFileDirectoryTypeChanges() = runBlocking {
        val tempRoot = Files.createTempDirectory("codevean_atomic_zipball_test").toFile()
        try {
            val destDir = File(tempRoot, "repo-workspace").apply { mkdirs() }
            // Pre-existing ghost file that no longer exists remotely:
            File(destDir, "ghost.kt").writeText("ghost", StandardCharsets.UTF_8)
            // Pre-existing file at path "docs" which becomes a directory in the new remote archive:
            File(destDir, "docs").writeText("old file named docs", StandardCharsets.UTF_8)

            val zipBytes = ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("owner-repo-sha/README.md"))
                    zos.write("# Fresh Repo\n".toByteArray(StandardCharsets.UTF_8))
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("owner-repo-sha/docs/guide.md"))
                    zos.write("Guide content\n".toByteArray(StandardCharsets.UTF_8))
                    zos.closeEntry()
                }
                baos.toByteArray()
            }

            val okHttp = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("Content-Type", "application/zip")
                        .body(zipBytes.toResponseBody("application/zip".toMediaType()))
                        .build()
                })
                .build()

            val client = GitHubApiClient(
                secretVault = null,
                okHttpClient = okHttp,
                tokenProvider = { "gho_test_token" }
            )

            val result = client.downloadRepoZipball(
                owner = "owner",
                repo = "repo",
                branch = "main",
                destDir = destDir
            )

            assertTrue("Expected downloadRepoZipball to succeed: ${result.exceptionOrNull()}", result.isSuccess)
            assertFalse("Deleted remote file must not remain as a ghost", File(destDir, "ghost.kt").exists())
            assertTrue("New file must exist", File(destDir, "README.md").isFile)
            assertTrue("File-to-directory type change must succeed", File(destDir, "docs").isDirectory)
            assertEquals(
                "Guide content\n",
                File(destDir, "docs/guide.md").readText(StandardCharsets.UTF_8)
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
