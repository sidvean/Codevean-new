package com.sidvean.codevean.core.data.workspace

import com.sidvean.codevean.feature.weave.OpenEditorTab
import com.sidvean.codevean.feature.weave.WeaveUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkspaceFileManagerGuardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun validateAndReadEditorFile_acceptsValidUtf8AndEmptyFiles() {
        val dir = tempFolder.newFolder("utf8_ok")
        val kotlinFile = File(dir, "Main.kt").apply {
            writeText("fun main() = println(\"Hello 🚀 日本語\")\n", Charsets.UTF_8)
        }
        val emptyFile = File(dir, "empty.txt").apply { writeBytes(ByteArray(0)) }

        val res = WorkspaceFileManager.validateAndReadEditorFile(kotlinFile, "Main.kt")
        assertTrue(res is EditorFileLoadResult.Success)
        assertTrue((res as EditorFileLoadResult.Success).text.contains("🚀"))

        val emptyRes = WorkspaceFileManager.validateAndReadEditorFile(emptyFile, "empty.txt")
        assertTrue(emptyRes is EditorFileLoadResult.Success)
        assertEquals("", (emptyRes as EditorFileLoadResult.Success).text)
    }

    @Test
    fun validateAndReadEditorFile_blocksFilesOverOneMegabyte() {
        val dir = tempFolder.newFolder("large_file")
        val bigFile = File(dir, "bundle.js")
        val payload = ByteArray(WorkspaceFileManager.MAX_EDITOR_FILE_BYTES.toInt() + 16) { 'a'.code.toByte() }
        bigFile.writeBytes(payload)

        val res = WorkspaceFileManager.validateAndReadEditorFile(bigFile, "bundle.js")
        assertTrue(res is EditorFileLoadResult.TooLarge)
        val tooLarge = res as EditorFileLoadResult.TooLarge
        assertEquals(WorkspaceFileManager.MAX_EDITOR_FILE_BYTES, tooLarge.limitBytes)
        assertTrue(tooLarge.sizeBytes > tooLarge.limitBytes)
    }

    @Test
    fun validateAndReadEditorFile_blocksBinaryAndMalformedUtf8() {
        val dir = tempFolder.newFolder("binary_files")

        val pngFile = File(dir, "icon.png").apply { writeText("not even png bytes") }
        val pngRes = WorkspaceFileManager.validateAndReadEditorFile(pngFile, "icon.png")
        assertTrue(pngRes is EditorFileLoadResult.BinaryOrInvalidUtf8)

        val nulFile = File(dir, "data.dat").apply {
            writeBytes(byteArrayOf(0x48, 0x65, 0x00, 0x6C, 0x6F))
        }
        val nulRes = WorkspaceFileManager.validateAndReadEditorFile(nulFile, "data.dat")
        assertTrue(nulRes is EditorFileLoadResult.BinaryOrInvalidUtf8)

        val badUtf8 = File(dir, "broken.txt").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte(), 0x81.toByte()))
        }
        val badRes = WorkspaceFileManager.validateAndReadEditorFile(badUtf8, "broken.txt")
        assertTrue(badRes is EditorFileLoadResult.BinaryOrInvalidUtf8)
    }

    @Test
    fun weaveUiState_tracksPerTabDirtyStateAndScrollCoordinates() {
        val cleanTab = OpenEditorTab(
            relativePath = "a.kt",
            fileName = "a.kt",
            content = "val a = 1",
            isDirty = false,
            cursorLine = 4,
            cursorColumn = 9,
            scrollX = 12,
            scrollY = 340
        )
        val dirtyTab = OpenEditorTab(
            relativePath = "b.kt",
            fileName = "b.kt",
            content = "val b = 2",
            isDirty = true
        )

        val cleanState = WeaveUiState(openTabs = listOf(cleanTab), activeTabPath = "a.kt")
        assertFalse(cleanState.hasUnsavedChanges)
        assertEquals(0, cleanState.unsavedTabCount)
        assertEquals(340, cleanState.activeTab?.scrollY)

        val dirtyState = WeaveUiState(openTabs = listOf(cleanTab, dirtyTab), activeTabPath = "b.kt")
        assertTrue(dirtyState.hasUnsavedChanges)
        assertEquals(1, dirtyState.unsavedTabCount)
        assertTrue(dirtyTab.hasUnsavedChanges)
    }
}
