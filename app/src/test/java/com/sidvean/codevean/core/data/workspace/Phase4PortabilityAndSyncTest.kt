package com.sidvean.codevean.core.data.workspace

import com.sidvean.codevean.core.data.remote.GitHubApiClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                parentFile?.mkdirs()
                writeText("fun main() = println(\"Codevean\")")
            }
            srcDir.resolve("README.md").writeText("# Readme")
            // Excluded dir should not be exported
            srcDir.resolve(".git/config").apply {
                parentFile?.mkdirs()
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

    @Test
    fun `GitHubApiClient distinguishes empty repository 409 from branch conflict`() {
        assertTrue(GitHubApiClient.isEmptyRepositoryMessage("Git Repository is empty."))
        assertTrue(GitHubApiClient.isEmptyRepositoryMessage("{\"message\":\"Git Repository is empty.\"}"))
        assertFalse(GitHubApiClient.isEmptyRepositoryMessage("Update is not a fast forward"))
    }

    @Test
    fun `GitSyncBaselineStore persists and loads initial branch HEAD SHA`() = runBlocking {
        val wsDir = Files.createTempDirectory("codevean_baseline_sha").toFile()
        try {
            GitSyncBaselineStore.saveHeadSha(wsDir, "proj-1", "abc1234def5678")
            assertEquals("abc1234def5678", GitSyncBaselineStore.loadHeadSha(wsDir, "proj-1"))
        } finally {
            wsDir.deleteRecursively()
        }
    }

    @Test
    fun `GitSyncBaselineStore applyCommittedDelta preserves untracked local files as ADDED after pull`() = runBlocking {
        val filesDir = Files.createTempDirectory("codevean_pull_delta").toFile()
        try {
            GitSyncBaselineStore.saveBaselineMap(
                filesDir = filesDir,
                projectId = "proj-pull",
                files = mapOf(
                    "README.md" to "v1",
                    "obsolete.txt" to "remove me"
                ),
                headSha = "sha-old"
            ).getOrThrow()

            // Simulate a clean pull that updates README.md, adds src/Remote.kt, deletes obsolete.txt,
            // and advances HEAD to sha-new, while local workspace also has an untracked notes.md.
            GitSyncBaselineStore.applyCommittedDelta(
                filesDir = filesDir,
                projectId = "proj-pull",
                committedTextFiles = mapOf(
                    "README.md" to "v2",
                    "src/Remote.kt" to "fun remote() = Unit"
                ),
                deletedPaths = setOf("obsolete.txt"),
                headSha = "sha-new"
            ).getOrThrow()

            assertEquals("sha-new", GitSyncBaselineStore.loadHeadSha(filesDir, "proj-pull"))

            val baselineAfterPull = GitSyncBaselineStore.loadBaselineMap(filesDir, "proj-pull")
            val workingTreeAfterPull = mapOf(
                "README.md" to "v2",
                "src/Remote.kt" to "fun remote() = Unit",
                "local/untracked.md" to "draft notes"
            )
            val changes = GitSyncBaselineStore.computeWorkingTreeChanges(
                baselineFiles = baselineAfterPull,
                currentFiles = workingTreeAfterPull
            )

            assertEquals(1, changes.size)
            assertEquals("local/untracked.md", changes.single().relativePath)
            assertEquals(WorkingTreeChangeKind.ADDED, changes.single().kind)
        } finally {
            filesDir.deleteRecursively()
        }
    }
}
