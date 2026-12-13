package com.sidvean.codevean.core.data.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AppUpdateValidationTest {

    @Test
    fun `resolveApkDownloadAcceptHeader uses exact octet-stream for GitHub release API assets`() {
        val assetUrl = "https://api.github.com/repos/sidvean/Codevean-new/releases/assets/123456"
        assertEquals(
            "application/octet-stream",
            AppUpdateManager.resolveApkDownloadAcceptHeader(assetUrl, isApiAsset = true)
        )
        assertEquals(
            "application/octet-stream",
            AppUpdateManager.resolveApkDownloadAcceptHeader(
                "https://github.com/sidvean/Codevean-new/releases/download/v1.1.39/Codevean-v1.1.39-debug.apk",
                isApiAsset = false
            )
        )
        assertEquals(
            "application/vnd.github+json",
            AppUpdateManager.resolveApkDownloadAcceptHeader(
                "https://api.github.com/repos/sidvean/Codevean-new/actions/artifacts/999/zip",
                isApiAsset = true
            )
        )
    }

    @Test
    fun `isNonBinaryContentType rejects JSON and HTML error payloads while allowing binary APKs`() {
        assertTrue(AppUpdateManager.isNonBinaryContentType("application/json; charset=utf-8"))
        assertTrue(AppUpdateManager.isNonBinaryContentType("application/json"))
        assertTrue(AppUpdateManager.isNonBinaryContentType("text/html; charset=utf-8"))
        assertTrue(AppUpdateManager.isNonBinaryContentType("text/plain"))
        assertFalse(AppUpdateManager.isNonBinaryContentType("application/octet-stream"))
        assertFalse(AppUpdateManager.isNonBinaryContentType("application/vnd.android.package-archive"))
        assertFalse(AppUpdateManager.isNonBinaryContentType("application/zip"))
        assertFalse(AppUpdateManager.isNonBinaryContentType(null))
    }

    @Test
    fun `isValidApkArchive rejects GitHub JSON metadata and truncated files and accepts valid APKs`() {
        val tempDir = Files.createTempDirectory("codevean_apk_val_").toFile()
        try {
            // 1. JSON metadata mistakenly saved as .apk (previous bug!)
            val jsonAsApk = File(tempDir, "json_as_apk.apk").apply {
                writeText("""{"url":"https://api.github.com/repos/sidvean/Codevean-new/releases/assets/1","name":"Codevean-v1.1.39-debug.apk"}""")
            }
            assertFalse("JSON payload must not pass APK validation", AppUpdateManager.isValidApkArchive(jsonAsApk))

            // 2. Non-APK zip (missing AndroidManifest.xml)
            val plainZip = File(tempDir, "plain.apk").apply {
                writeBytes(zipEntries("README.txt" to "hello".toByteArray()))
            }
            assertFalse("ZIP without AndroidManifest.xml must be rejected", AppUpdateManager.isValidApkArchive(plainZip))

            // 3. Valid APK structure containing AndroidManifest.xml
            val validApkBytes = zipEntries(
                "AndroidManifest.xml" to "manifest-bytes".toByteArray(),
                "classes.dex" to ByteArray(256) { it.toByte() }
            )
            val validApk = File(tempDir, "valid.apk").apply { writeBytes(validApkBytes) }
            assertTrue("Valid APK archive must pass validation", AppUpdateManager.isValidApkArchive(validApk))

            // 4. Truncated APK (missing ZIP central directory)
            val truncatedApk = File(tempDir, "truncated.apk").apply {
                writeBytes(validApkBytes.copyOf(validApkBytes.size / 2))
            }
            assertFalse("Truncated APK must be rejected", AppUpdateManager.isValidApkArchive(truncatedApk))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `extractInnerApkIfWrapperZip extracts debug apk from wrapper zip and leaves direct apk untouched`() {
        val tempDir = Files.createTempDirectory("codevean_apk_extract_").toFile()
        try {
            val innerDebugApk = zipEntries(
                "AndroidManifest.xml" to "debug-manifest".toByteArray(),
                "classes.dex" to ByteArray(128) { 7 }
            )
            val wrapperZip = File(tempDir, "artifact.zip").apply {
                writeBytes(
                    zipEntries(
                        "update.json" to """{"versionName":"1.1.39"}""".toByteArray(StandardCharsets.UTF_8),
                        "Codevean-v1.1.39-debug.apk" to innerDebugApk
                    )
                )
            }
            val extracted = File(tempDir, "extracted.apk")
            assertTrue(AppUpdateManager.extractInnerApkIfWrapperZip(wrapperZip, extracted))
            assertTrue(AppUpdateManager.isValidApkArchive(extracted))
            assertEquals(innerDebugApk.size.toLong(), extracted.length())

            // Direct APK should return false (no extraction needed)
            val directDest = File(tempDir, "should_not_exist.apk")
            assertFalse(AppUpdateManager.extractInnerApkIfWrapperZip(extracted, directDest))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `parseSha256FromReleaseBody extracts lowercase sha256 hex and verifyApkSha256 enforces checksum`() {
        val tempDir = Files.createTempDirectory("codevean_apk_sha_").toFile()
        try {
            val apkFile = File(tempDir, "update.apk").apply {
                writeBytes(
                    zipEntries(
                        "AndroidManifest.xml" to "manifest-bytes".toByteArray(),
                        "classes.dex" to ByteArray(256) { (it * 3).toByte() }
                    )
                )
            }
            val expectedHex = AppUpdateManager.computeFileSha256(apkFile)
            assertEquals(64, expectedHex.length)

            val body = "### Codevean v1.2.0\n\nSHA-256: `${expectedHex.uppercase()}`"
            assertEquals(expectedHex, AppUpdateManager.parseSha256FromReleaseBody(body))
            assertEquals(null, AppUpdateManager.parseSha256FromReleaseBody("No checksum present"))

            // Matching digest passes (case-insensitive) and preserves file
            assertEquals(null, AppUpdateManager.verifyApkSha256(apkFile, expectedHex.uppercase()))
            assertTrue("Valid APK must remain on disk", apkFile.exists())

            // Mismatched digest returns clear error and deletes the file
            val wrongHex = "0".repeat(64)
            val err = AppUpdateManager.verifyApkSha256(apkFile, wrongHex)
            assertTrue("Expected SHA-256 mismatch error, got: $err", err?.contains("SHA-256", ignoreCase = true) == true)
            assertFalse("Tampered/mismatched APK must be deleted", apkFile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `selectApkAsset and selectWorkflowApkArtifact match release vs debug build variant`() {
        val assets = listOf(
            GitHubReleaseAssetDto(name = "Codevean-v1.2.0-release-unsigned.apk", browser_download_url = "https://example.com/unsigned.apk"),
            GitHubReleaseAssetDto(name = "Codevean-v1.2.0-debug.apk", browser_download_url = "https://example.com/debug.apk"),
            GitHubReleaseAssetDto(name = "Codevean-v1.2.0-release.apk", browser_download_url = "https://example.com/release.apk")
        )
        assertEquals(
            "Codevean-v1.2.0-release.apk",
            AppUpdateManager.selectApkAsset(assets, preferredFileName = null, preferRelease = true)?.name
        )
        assertEquals(
            "Codevean-v1.2.0-debug.apk",
            AppUpdateManager.selectApkAsset(assets, preferredFileName = null, preferRelease = false)?.name
        )
        assertEquals(
            "Codevean-v1.2.0-release.apk",
            AppUpdateManager.selectApkAsset(assets, preferredFileName = "Codevean-v1.2.0-release.apk", preferRelease = false)?.name
        )

        val artifacts = listOf(
            GitHubActionsArtifactDto(id = 1L, name = "codevean-debug-v1.2.0", archive_download_url = "https://example.com/1/zip"),
            GitHubActionsArtifactDto(id = 2L, name = "codevean-release-v1.2.0", archive_download_url = "https://example.com/2/zip")
        )
        assertEquals(
            "codevean-release-v1.2.0",
            AppUpdateManager.selectWorkflowApkArtifact(artifacts, preferRelease = true)?.name
        )
        assertEquals(
            "codevean-debug-v1.2.0",
            AppUpdateManager.selectWorkflowApkArtifact(artifacts, preferRelease = false)?.name
        )
    }

    @Test
    fun `staged update apk filename passes ApkInstaller isValidApkFile unlike dot-part or dot-extracted`() {
        val tempDir = Files.createTempDirectory("codevean_apk_stage_").toFile()
        try {
            val validApkBytes = zipEntries(
                "AndroidManifest.xml" to "manifest-bytes".toByteArray(),
                "classes.dex" to ByteArray(64) { it.toByte() }
            )
            val partFile = File(tempDir, "codevean-update.apk.part").apply { writeBytes(validApkBytes) }
            val extractedFile = File(tempDir, "codevean-update.apk.extracted").apply { writeBytes(validApkBytes) }
            val stagedFile = File(tempDir, "codevean-update-staged.apk").apply { writeBytes(validApkBytes) }

            assertFalse("Temporary .part file must fail .apk extension check", ApkInstaller.isValidApkFile(partFile))
            assertFalse("Temporary .extracted file must fail .apk extension check", ApkInstaller.isValidApkFile(extractedFile))
            assertTrue("Staged .apk file must pass ApkInstaller.isValidApkFile", ApkInstaller.isValidApkFile(stagedFile))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `release OTA strictly skips Android Debug Build runs and never falls back to debug APKs`() {
        val debugRun = GitHubActionsRunDto(
            id = 101L,
            name = "Android Debug Build",
            run_number = 55,
            status = "completed",
            conclusion = "success"
        )
        val releaseRun = GitHubActionsRunDto(
            id = 102L,
            name = "Release APK",
            run_number = 32,
            status = "completed",
            conclusion = "success"
        )
        assertFalse(AppUpdateManager.isWorkflowRunEligibleForVariant(debugRun, preferRelease = true))
        assertTrue(AppUpdateManager.isWorkflowRunEligibleForVariant(releaseRun, preferRelease = true))
        assertTrue(AppUpdateManager.isWorkflowRunEligibleForVariant(debugRun, preferRelease = false))
        assertFalse(AppUpdateManager.isWorkflowRunEligibleForVariant(releaseRun, preferRelease = false))

        val debugOnlyArtifacts = listOf(
            GitHubActionsArtifactDto(id = 1L, name = "codevean-app-debug", archive_download_url = "https://example.com/1/zip")
        )
        assertEquals(
            null,
            AppUpdateManager.selectWorkflowApkArtifact(debugOnlyArtifacts, preferRelease = true)
        )
        assertEquals(
            "codevean-app-debug",
            AppUpdateManager.selectWorkflowApkArtifact(debugOnlyArtifacts, preferRelease = false)?.name
        )

        val debugOnlyAssets = listOf(
            GitHubReleaseAssetDto(name = "Codevean-v1.1.55-debug.apk", browser_download_url = "https://example.com/debug.apk")
        )
        assertEquals(
            null,
            AppUpdateManager.selectApkAsset(debugOnlyAssets, preferredFileName = "Codevean-v1.1.55-debug.apk", preferRelease = true)
        )
        assertEquals(
            "Codevean-v1.1.55-debug.apk",
            AppUpdateManager.selectApkAsset(debugOnlyAssets, preferredFileName = null, preferRelease = false)?.name
        )
    }

    @Test
    fun `formatCommitChangelogBullets skips merge commits, trims multi-line messages, deduplicates, and caps at 5`() {
        val commits = listOf(
            GitHubCommitListItemDto(commit = GitHubCommitDetailDto("Merge pull request #99 from sidvean/main")),
            GitHubCommitListItemDto(commit = GitHubCommitDetailDto("Polish onboarding and settings\n\nDetails body")),
            GitHubCommitListItemDto(commit = GitHubCommitDetailDto("Fix OTA changelog bullets")),
            GitHubCommitListItemDto(commit = GitHubCommitDetailDto("Fix OTA changelog bullets")),
            GitHubCommitListItemDto(commit = GitHubCommitDetailDto("   ")),
            GitHubCommitListItemDto(commit = GitHubCommitDetailDto("Wire support email & issues")),
            GitHubCommitListItemDto(commit = GitHubCommitDetailDto("Replace sparkle icon with CoreHex")),
            GitHubCommitListItemDto(commit = GitHubCommitDetailDto("Standardize 18dp card geometry")),
            GitHubCommitListItemDto(commit = GitHubCommitDetailDto("Sixth item should be capped"))
        )
        assertEquals(
            "- Polish onboarding and settings\n" +
                "- Fix OTA changelog bullets\n" +
                "- Wire support email & issues\n" +
                "- Replace sparkle icon with CoreHex\n" +
                "- Standardize 18dp card geometry",
            AppUpdateManager.formatCommitChangelogBullets(commits)
        )
        assertEquals(
            null,
            AppUpdateManager.formatCommitChangelogBullets(
                listOf(GitHubCommitListItemDto(commit = GitHubCommitDetailDto("Merge branch 'main'")))
            )
        )
    }

    private fun zipEntries(vararg entries: Pair<String, ByteArray>): ByteArray =
        ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                entries.forEach { (name, data) ->
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(data)
                    zos.closeEntry()
                }
            }
            baos.toByteArray()
        }
}
