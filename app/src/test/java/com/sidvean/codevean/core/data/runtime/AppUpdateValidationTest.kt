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
