package com.sidvean.codevean.feature.core

import androidx.compose.ui.text.font.FontStyle
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.designsystem.CodeveanColors
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Batch3CoreHardeningTest {

    private val colors = CodeveanColors()

    @Test
    fun inlineRichText_doesNotCorruptMultiplicationOrPointers() {
        val expr = formatInlineRichText("Compute a * b * c and int *p, *q; plus 2*3*4", colors)
        assertEquals("Compute a * b * c and int *p, *q; plus 2*3*4", expr.text)
        assertTrue(
            "Expected no italic spans for arithmetic/pointer asterisks",
            expr.spanStyles.none { it.item.fontStyle == FontStyle.Italic }
        )

        val validItalic = formatInlineRichText("Use *italic* and (*parenthesized*) emphasis", colors)
        assertEquals("Use italic and (parenthesized) emphasis", validItalic.text)
        val italicSpans = validItalic.spanStyles.filter { it.item.fontStyle == FontStyle.Italic }
        assertEquals(2, italicSpans.size)
        assertEquals("italic", validItalic.text.substring(italicSpans[0].start, italicSpans[0].end))
        assertEquals("parenthesized", validItalic.text.substring(italicSpans[1].start, italicSpans[1].end))
    }

    @Test
    fun highlightCodeSnippet_handlesCppIncludeAndPointerWithoutCommentMisclassification() {
        val cCode = """
            #include <stdio.h>
            int main() {
                int x = 1;
                int *ptr = &x;
                return *ptr;
            }
        """.trimIndent()
        val highlighted = highlightCodeSnippet(cCode, colors, language = "c")
        assertEquals(cCode, highlighted.text)

        val includeSpan = highlighted.spanStyles.firstOrNull {
            highlighted.text.substring(it.start, it.end) == "#include"
        }
        assertNotNull("#include should be highlighted as a C preprocessor directive", includeSpan)
        assertEquals(colors.codeBlue, includeSpan!!.item.color)

        val commentColor = colors.textMuted
        val ptrIndex = cCode.indexOf("*ptr")
        val commentOverPtr = highlighted.spanStyles.any {
            it.start <= ptrIndex && it.end > ptrIndex && it.item.color == commentColor
        }
        assertFalse("*ptr must not be highlighted as a comment", commentOverPtr)

        val pyCode = "# python comment\nx = 1"
        val pyHighlighted = highlightCodeSnippet(pyCode, colors, language = "python")
        val pyCommentSpan = pyHighlighted.spanStyles.firstOrNull {
            pyHighlighted.text.substring(it.start, it.end) == "# python comment"
        }
        assertNotNull("Python # comments should still be highlighted", pyCommentSpan)
        assertEquals(commentColor, pyCommentSpan!!.item.color)
    }

    @Test
    fun toolIntentRouter_routesRunAndFixToGeneralSoEditToolsStayAvailable() {
        assertEquals(
            ToolIntent.GENERAL,
            ToolIntentRouter.classify("Run main.py and fix the crash")
        )
        assertEquals(
            ToolIntent.GENERAL,
            ToolIntentRouter.classify("Run the tests and update the broken assertion")
        )
        assertEquals(
            ToolIntent.RUN_CODE,
            ToolIntentRouter.classify("Run main.py")
        )
    }

    @Test
    fun gitSyncBaselineStore_tracksAndDeletesBinaryFileHashes() = runBlocking {
        val tempDir: File = Files.createTempDirectory("codevean_bin_baseline_test").toFile()
        try {
            val projectId = "proj_bin_1"
            val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            val expectedHash = GitSyncBaselineStore.computeBinarySha256(pngBytes)

            GitSyncBaselineStore.applyCommittedDelta(
                filesDir = tempDir,
                projectId = projectId,
                committedTextFiles = mapOf("README.md" to "# Hello"),
                deletedPaths = emptySet(),
                headSha = "abc123",
                committedBinaryHashes = mapOf("assets/logo.png" to expectedHash)
            )

            val loadedText = GitSyncBaselineStore.loadBaselineMap(tempDir, projectId)
            val loadedBin = GitSyncBaselineStore.loadBinaryBaselineHashes(tempDir, projectId)
            assertEquals("# Hello", loadedText?.get("README.md"))
            assertEquals(expectedHash, loadedBin["assets/logo.png"])

            // Deleting the binary removes its hash cleanly on next commit
            GitSyncBaselineStore.applyCommittedDelta(
                filesDir = tempDir,
                projectId = projectId,
                committedTextFiles = emptyMap(),
                deletedPaths = setOf("assets/logo.png"),
                headSha = "def456",
                committedBinaryHashes = emptyMap()
            )
            val afterDeleteBin = GitSyncBaselineStore.loadBinaryBaselineHashes(tempDir, projectId)
            assertNull(afterDeleteBin["assets/logo.png"])
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun unifiedDiffEngine_recomputesAlignedSideBySideLinesAfterUserEdit() {
        val original = "val a = 1\nval b = 2\nval c = 3"
        val edited = "val a = 1\nval b = 42\nval c = 3\nval d = 4"
        val diff = UnifiedDiffEngine.generateDiff(original, edited)

        assertEquals(diff.unifiedLines.size, diff.beforeLines.size)
        assertEquals(diff.unifiedLines.size, diff.proposedLines.size)
        assertTrue(diff.proposedLines.contains("val b = 42"))
        assertTrue(diff.proposedLines.contains("val d = 4"))
        assertFalse(diff.proposedLines.contains("val b = 2"))
    }

    @Test
    fun coreUiState_resolvesCustomReviewWriteApprovalById() {
        val customApproval = WriteApprovalData(
            id = "git_diff_1",
            filePath = "src/Main.kt",
            fileName = "Main.kt",
            shortSummary = "Diff preview",
            beforeLines = listOf("old"),
            proposedLines = listOf("new"),
            unifiedLines = listOf(
                DiffLine(DiffLineKind.REMOVED, "old"),
                DiffLine(DiffLineKind.ADDED, "new")
            )
        )
        val state = CoreUiState(
            activeReviewWriteId = "git_diff_1",
            customReviewWriteApproval = customApproval
        )
        assertEquals("git_diff_1", state.activeReviewWriteApproval?.id)
    }
}
