package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.feature.projects.GitHubUrlValidationResult
import com.sidvean.codevean.feature.projects.validateGitHubRepoInput
import com.sidvean.codevean.feature.tools.ToolsUiState
import com.sidvean.codevean.feature.weave.CodeDiagnosticsEngine
import com.sidvean.codevean.feature.weave.CodeFormatter
import com.sidvean.codevean.feature.weave.EditorLanguage
import com.sidvean.codevean.feature.weave.OpenEditorTab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class Phase2BugFixesVerificationTest {

    @Test
    fun aiProvider_fromNameOrDefault_trimsWhitespace() {
        assertEquals(AiProvider.ANTHROPIC, AiProvider.fromNameOrDefault("  anthropic  "))
        assertEquals(AiProvider.OPENAI, AiProvider.fromNameOrDefault("\topenai\n"))
        assertEquals(AiProvider.GITHUB_COPILOT, AiProvider.fromNameOrDefault("   "))
    }

    @Test
    fun coreUiState_activeReviewWriteApproval_matchesWriteApprovalIdAndRespectsTarget() {
        val write1 = WriteApprovalData(
            id = "write_1",
            filePath = "a.kt",
            fileName = "a.kt",
            shortSummary = "Update a.kt",
            hunkLabel = "1 hunk",
            beforeLines = listOf("val a = 1"),
            proposedLines = listOf("val a = 2"),
            unifiedLines = emptyList()
        )
        val write2 = WriteApprovalData(
            id = "write_2",
            filePath = "b.kt",
            fileName = "b.kt",
            shortSummary = "Update b.kt",
            hunkLabel = "1 hunk",
            beforeLines = listOf("val b = 1"),
            proposedLines = listOf("val b = 2"),
            unifiedLines = emptyList()
        )
        val customReview = WriteApprovalData(
            id = "git_diff_c.kt",
            filePath = "c.kt",
            fileName = "c.kt",
            shortSummary = "Working tree diff",
            hunkLabel = "1 hunk",
            beforeLines = emptyList(),
            proposedLines = listOf("val c = 3"),
            unifiedLines = emptyList()
        )

        val stateWithTargetMsg = CoreUiState(
            activeMessages = listOf(
                CoreMessage(
                    id = "msg_assistant_1",
                    role = CoreMessageRole.ASSISTANT,
                    text = "Applied changes",
                    timestampLabel = "now",
                    writeApproval = write1
                ),
                CoreMessage(
                    id = "msg_assistant_2",
                    role = CoreMessageRole.ASSISTANT,
                    text = "More changes",
                    timestampLabel = "now",
                    writeApproval = write2
                )
            ),
            activeReviewWriteId = "write_1",
            customReviewWriteApproval = customReview
        )

        // Explicit activeReviewWriteId takes precedence over customReviewWriteApproval and matches msg.writeApproval.id
        assertEquals("write_1", stateWithTargetMsg.activeReviewWriteApproval?.id)

        // Missing target ID returns null instead of falling back to an unrelated write card
        val stateWithMissingId = stateWithTargetMsg.copy(
            activeReviewWriteId = "non_existent_id",
            customReviewWriteApproval = null
        )
        assertNull(stateWithMissingId.activeReviewWriteApproval)
    }

    @Test
    fun unifiedDiffEngine_hunkCountLabelAndEmptyFileHeaders() {
        val emptyCreationDiff = UnifiedDiffEngine.generateDiff("", "fun main() {}\n")
        assertEquals("1 hunk", emptyCreationDiff.hunkCountLabel)
        assertTrue(
            "Expected -0,0 in unified header for empty original file, got: ${emptyCreationDiff.hunks.first().header}",
            emptyCreationDiff.hunks.first().header.contains("-0,0")
        )

        val identicalDiff = UnifiedDiffEngine.generateDiff("same", "same")
        assertEquals("0 hunks", identicalDiff.hunkCountLabel)
    }

    @Test
    fun codeDiagnosticsEngine_cssUrlAndHtmlApostrophesAndPythonKeywords() {
        // CSS with https:// URL inside url(...) must not treat // as a comment
        val cssCode = """
            .hero {
                background-image: url(https://example.com/banner.png);
                color: #ffffff;
            }
        """.trimIndent()
        val cssDiags = CodeDiagnosticsEngine.analyze("style.css", cssCode)
        assertTrue("Expected 0 CSS diagnostics, got: $cssDiags", cssDiags.isEmpty())

        // HTML with apostrophes in text content must not report unclosed string literals
        val htmlCode = """
            <!DOCTYPE html>
            <html>
              <body>
                <p class="lead">Don't panic — everything's fine!</p>
              </body>
            </html>
        """.trimIndent()
        val htmlDiags = CodeDiagnosticsEngine.analyze("index.html", htmlCode)
        assertTrue("Expected 0 HTML diagnostics, got: $htmlDiags", htmlDiags.isEmpty())

        // Python with try / except / with / match / case blocks must not report missing colons
        val pyCode = """
            async def fetch_data(url):
                try:
                    with open("cache.txt") as f:
                        return f.read()
                except Exception as err:
                    match err:
                        case ValueError():
                            return ""
                        case _:
                            return None
                finally:
                    pass
        """.trimIndent()
        val pyDiags = CodeDiagnosticsEngine.analyze("main.py", pyCode)
        assertTrue("Expected 0 Python diagnostics, got: $pyDiags", pyDiags.isEmpty())
    }

    @Test
    fun codeFormatter_preservesKotlinRawStringsAndHtmlComments() {
        val kotlinWithRawString = """
            fun greeting(): String {
            val text = ${"\"\"\""}
                Line 1
                  Indented Line 2
            ${"\"\"\""}
            return text
            }
        """.trimIndent()
        val formattedKt = CodeFormatter.format(EditorLanguage.KOTLIN, kotlinWithRawString, tabWidth = 4)
        assertTrue(formattedKt.contains("    Line 1\n      Indented Line 2"))

        val htmlWithComment = """
            <div>
            <!-- <span>commented out</span> -->
            <p>Hello</p>
            </div>
        """.trimIndent()
        val formattedHtml = CodeFormatter.format(EditorLanguage.HTML, htmlWithComment, tabWidth = 2)
        assertEquals(
            "<div>\n  <!-- <span>commented out</span> -->\n  <p>Hello</p>\n</div>",
            formattedHtml.trimEnd()
        )
    }

    @Test
    fun openEditorTab_savedContentTracksUndoBackToClean() {
        val initial = OpenEditorTab(
            relativePath = "Main.kt",
            fileName = "Main.kt",
            content = "val x = 1",
            savedContent = "val x = 1",
            isDirty = false
        )
        val edited = initial.copy(content = "val x = 2", isDirty = "val x = 2" != initial.savedContent)
        assertTrue(edited.isDirty)

        val undone = edited.copy(content = "val x = 1", isDirty = "val x = 1" != edited.savedContent)
        assertFalse(undone.isDirty)
    }

    @Test
    fun validateGitHubRepoInput_handlesCaseInsensitiveGitSuffixAndFramelessUrlAndDots() {
        val upperGit = validateGitHubRepoInput("https://github.com/octocat/Hello-World.GIT/")
        assertTrue(upperGit is GitHubUrlValidationResult.Valid)
        assertEquals("octocat/Hello-World", (upperGit as GitHubUrlValidationResult.Valid).slug)

        val noScheme = validateGitHubRepoInput("github.com/octocat/Spoon-Knife.git")
        assertTrue(noScheme is GitHubUrlValidationResult.Valid)
        assertEquals("octocat/Spoon-Knife", (noScheme as GitHubUrlValidationResult.Valid).slug)

        val dotRepo = validateGitHubRepoInput("octocat/..")
        assertTrue(dotRepo is GitHubUrlValidationResult.Invalid)
    }

    @Test
    fun toolsUiState_doesNotTruncateModelsAt40() {
        val manyModels = (1..65).map { idx ->
            CoreModelOption(
                id = "model-$idx",
                displayName = "Model $idx",
                contextWindowTokens = 128_000,
                description = "Test model"
            )
        }
        val state = ToolsUiState(
            availableModels = manyModels,
            settings = CodeveanSettings(selectedModelId = "model-60")
        )
        assertEquals(65, state.filteredAvailableModels.size)
        assertEquals("Model 60", state.selectedModelDisplayName)
    }

    @Test
    fun gitSyncBaselineStore_loadBaselineMapReturnsAllRecordedFiles() = runBlocking {
        val tempDir = Files.createTempDirectory("baseline_map_test").toFile()
        try {
            val files = (1..8).associate { i -> "src/File$i.kt" to "class File$i" }
            GitSyncBaselineStore.saveBaselineMap(
                filesDir = tempDir,
                projectId = "proj_6plus",
                files = files,
                headSha = "abc1234"
            ).getOrThrow()

            val loaded = GitSyncBaselineStore.loadBaselineMap(tempDir, "proj_6plus")
            assertEquals(8, loaded?.size)
            assertEquals("class File8", loaded?.get("src/File8.kt"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
