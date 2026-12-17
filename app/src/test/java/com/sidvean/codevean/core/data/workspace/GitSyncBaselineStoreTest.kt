package com.sidvean.codevean.core.data.workspace

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class GitSyncBaselineStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun recordAndResetBaseline_skipsGitDirAndPersistsAcrossWorkspaceFolderRename() = runBlocking {
        val context: Application = ApplicationProvider.getApplicationContext()
        val filesDir = tempFolder.newFolder("files_dir")
        val fileManager = WorkspaceFileManager(context)
        val oldWorkspace = File(fileManager.workspacesRoot, "proj_original_test").apply {
            deleteRecursively()
            mkdirs()
        }
        val renamedWorkspace = File(fileManager.workspacesRoot, "proj_renamed_test").apply {
            deleteRecursively()
        }
        try {
            File(oldWorkspace, "main.c").writeText("#include <stdio.h>\nint main(){return 0;}\n")
            File(oldWorkspace, ".git/HEAD").apply {
                parentFile?.mkdirs()
                writeText("ref: refs/heads/main\n")
            }
            val binBytes = byteArrayOf(0x00, 0x01, 0x02, 0x7F)
            File(oldWorkspace, "asset.bin").writeBytes(binBytes)

            val projectId = "proj_stable_id"

            GitSyncBaselineStore.recordWorkspaceBaseline(
                filesDir = filesDir,
                projectId = projectId,
                workspacePath = oldWorkspace.absolutePath,
                workspaceFileManager = fileManager,
                headSha = "deadbeef1234"
            ).getOrThrow()

            // Rename workspace directory to simulate project folder rename; baseline keyed by projectId remains readable
            assertTrue(oldWorkspace.renameTo(renamedWorkspace))

            val loadedMap = GitSyncBaselineStore.loadBaselineMap(filesDir, projectId)
            assertNotNull(loadedMap)
            assertTrue("main.c" in loadedMap!!)
            assertFalse(".git/HEAD" in loadedMap)
            assertEquals(
                loadedMap["main.c"],
                GitSyncBaselineStore.loadBaselineFileContent(filesDir, projectId, "\\main.c")
            )
            assertEquals("deadbeef1234", GitSyncBaselineStore.loadHeadSha(filesDir, projectId))

            val binHashes = GitSyncBaselineStore.loadBinaryBaselineHashes(filesDir, projectId)
            assertEquals(GitSyncBaselineStore.computeBinarySha256(binBytes), binHashes["asset.bin"])

            // Delete/reset baseline removes persisted state cleanly
            GitSyncBaselineStore.deleteBaseline(filesDir, projectId).getOrThrow()
            assertNull(GitSyncBaselineStore.loadBaselineMap(filesDir, projectId))
            assertNull(GitSyncBaselineStore.loadHeadSha(filesDir, projectId))
            assertTrue(GitSyncBaselineStore.loadBinaryBaselineHashes(filesDir, projectId).isEmpty())
        } finally {
            oldWorkspace.deleteRecursively()
            renamedWorkspace.deleteRecursively()
        }
    }

    @Test
    fun corruptJsonBaseline_recoversSafelyOnReadsAndRefusesDestructivePartialOverwrite() = runBlocking {
        val filesDir = tempFolder.newFolder("files_corrupt")
        val projectId = "proj_corrupt"
        val baselineDir = File(filesDir, "codevean_git_baselines").apply { mkdirs() }
        val baselineFile = File(baselineDir, "$projectId.json")
        baselineFile.writeText("{ invalid json !!!")

        // Reads recover gracefully without crashing
        assertNull(GitSyncBaselineStore.loadBaselineMap(filesDir, projectId))
        assertNull(GitSyncBaselineStore.loadBaselineFileContent(filesDir, projectId, "main.py"))
        assertNull(GitSyncBaselineStore.loadHeadSha(filesDir, projectId))
        assertTrue(GitSyncBaselineStore.loadBinaryBaselineHashes(filesDir, projectId).isEmpty())

        // Partial mutations refuse to clobber corrupt JSON silently
        val deltaResult = GitSyncBaselineStore.applyCommittedDelta(
            filesDir = filesDir,
            projectId = projectId,
            committedTextFiles = mapOf("main.py" to "print(1)"),
            deletedPaths = emptySet(),
            headSha = "abc"
        )
        assertTrue(deltaResult.isFailure)

        val headResult = GitSyncBaselineStore.saveHeadSha(filesDir, projectId, "abc")
        assertTrue(headResult.isFailure)

        // Full snapshot save overwrites corrupt file and restores clean baseline
        GitSyncBaselineStore.saveBaselineMap(
            filesDir = filesDir,
            projectId = projectId,
            files = mapOf("main.py" to "print(1)"),
            headSha = "fresh_sha"
        ).getOrThrow()
        assertEquals("fresh_sha", GitSyncBaselineStore.loadHeadSha(filesDir, projectId))
        assertEquals("print(1)", GitSyncBaselineStore.loadBaselineFileContent(filesDir, projectId, "main.py"))
    }

    @Test
    fun computeLineDiff_handlesNullBaselineCrlfAndHugeFilesWithoutOverflow() {
        // Null baseline marks all lines as added
        val newFileDiff = GitSyncBaselineStore.computeLineDiff(
            baselineText = null,
            currentText = "a\r\nb\r\nc"
        )
        assertEquals(setOf(1, 2, 3), newFileDiff.addedLines)
        assertTrue(newFileDiff.modifiedLines.isEmpty())

        // Identical files produce empty diff
        assertFalse(
            GitSyncBaselineStore.computeLineDiff(baselineText = "same", currentText = "same").hasChanges
        )

        // Huge file exceeding MAX_LCS_CELLS uses O(N) positional fallback safely
        val oldBig = (1..600).joinToString("\n") { "line_$it" }
        val newBig = (1..602).joinToString("\n") { idx ->
            when (idx) {
                10 -> "line_10_changed"
                601, 602 -> "line_new_$idx"
                else -> "line_$idx"
            }
        }
        val bigDiff = GitSyncBaselineStore.computeLineDiff(baselineText = oldBig, currentText = newBig)
        assertEquals(setOf(10), bigDiff.modifiedLines)
        assertEquals(setOf(601, 602), bigDiff.addedLines)
    }

    @Test(expected = IllegalArgumentException::class)
    fun sanitizeProjectId_neutralizesTraversalAndRejectsEmptyId() {
        assertEquals("___secret", GitSyncBaselineStore.sanitizeProjectId("../secret"))
        assertEquals("__", GitSyncBaselineStore.sanitizeProjectId(".."))
        GitSyncBaselineStore.sanitizeProjectId("   ")
    }
}
