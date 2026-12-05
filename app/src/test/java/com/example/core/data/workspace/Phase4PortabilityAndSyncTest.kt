package com.example.core.data.workspace

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class Phase4PortabilityAndSyncTest {

    @Test
    fun `ZipArchiveManager exports and imports workspace files cleanly`() = runBlocking {
        val srcDir = Files.createTempDirectory("codevean_zip_src").toFile()
        val dstDir = Files.createTempDirectory("codevean_zip_dst").toFile()
        try {
            srcDir.resolve("src/Main.kt").apply {
                parentFile.mkdirs()
                writeText("fun main() = println(\"Codevean\")")
            }
            srcDir.resolve("README.md").writeText("# Readme")
            // Excluded dir should not be exported
            srcDir.resolve(".git/config").apply {
                parentFile.mkdirs()
                writeText("secret")
            }

            val baos = ByteArrayOutputStream()
            val exportedCount = ZipArchiveManager.exportWorkspaceToStream(srcDir, baos).getOrThrow()
            assertEquals(2, exportedCount)

            val importRes = ZipArchiveManager.importZipFromStream(
                inputStream = ByteArrayInputStream(baos.toByteArray()),
                targetWorkspaceDir = dstDir
            ).getOrThrow()

            assertEquals(2, importRes.extractedFileCount)
            assertEquals(
                "fun main() = println(\"Codevean\")",
                dstDir.resolve("src/Main.kt").readText()
            )
            assertTrue(!dstDir.resolve(".git/config").exists())
        } finally {
            srcDir.deleteRecursively()
            dstDir.deleteRecursively()
        }
    }

    @Test
    fun `ZipArchiveManager blocks Zip-Slip path traversal entries`() = runBlocking {
        val dstDir = Files.createTempDirectory("codevean_zip_slip").toFile()
        try {
            val maliciousZip = ByteArrayOutputStream().also { out ->
                ZipOutputStream(out).use { zos ->
                    zos.putNextEntry(ZipEntry("../../evil.sh"))
                    zos.write("echo pwned".toByteArray())
                    zos.closeEntry()
                }
            }.toByteArray()

            val result = ZipArchiveManager.importZipFromStream(
                inputStream = ByteArrayInputStream(maliciousZip),
                targetWorkspaceDir = dstDir
            )
            assertTrue("Expected Zip-Slip entry to be rejected", result.isFailure)
        } finally {
            dstDir.deleteRecursively()
        }
    }

    @Test
    fun `GitSyncBaselineStore computeLineDiff identifies added and modified lines`() {
        val baseline = "line1\nline2\nline3"
        val current = "line1\nline2_modified\nline3\nline4_added"
        val diff = GitSyncBaselineStore.computeLineDiff(
            baselineText = baseline,
            currentText = current
        )
        assertTrue(diff.hasChanges)
        assertTrue(2 in diff.modifiedLines || 2 in diff.addedLines)
        assertTrue(4 in diff.addedLines)
    }
}
