package com.sidvean.codevean.core.data.workspace

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkspaceSearchEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun search_literalAndCaseSensitivity_matchesAcrossSubdirectories() = runBlocking {
        val ws = tempFolder.newFolder("ws_literal")
        File(ws, "main.kt").writeText("fun CalculateTotal() {\n    val calculateTotal = 1\n}\n")
        File(ws, "src/util.kt").apply {
            parentFile?.mkdirs()
            writeText("// helper calculateTotal()\n")
        }

        val insensitive = WorkspaceSearchEngine.search(
            workspacePath = ws.absolutePath,
            query = "CalculateTotal",
            useRegex = false,
            caseSensitive = false
        )
        assertNull(insensitive.error)
        assertEquals(2, insensitive.filesSearched)
        assertEquals(3, insensitive.matches.size)

        val sensitive = WorkspaceSearchEngine.search(
            workspacePath = ws.absolutePath,
            query = "CalculateTotal",
            useRegex = false,
            caseSensitive = true
        )
        assertEquals(1, sensitive.matches.size)
        assertEquals("main.kt", sensitive.matches.single().relativePath)
        assertEquals(1, sensitive.matches.single().lineNumber)
        assertEquals(5, sensitive.matches.single().columnNumber)
    }

    @Test
    fun search_regexAndInvalidRegex_handleMatchesAndReportErrorCleanly() = runBlocking {
        val ws = tempFolder.newFolder("ws_regex")
        File(ws, "notes.txt").writeText("error_401 token\nerror_502 gateway\nwarning_200 ok\n")

        val regexRes = WorkspaceSearchEngine.search(
            workspacePath = ws.absolutePath,
            query = "error_\\d{3}",
            useRegex = true,
            caseSensitive = true
        )
        assertNull(regexRes.error)
        assertEquals(2, regexRes.matches.size)
        assertEquals(listOf(1, 2), regexRes.matches.map { it.lineNumber })

        val badRegex = WorkspaceSearchEngine.search(
            workspacePath = ws.absolutePath,
            query = "[unclosed(",
            useRegex = true
        )
        assertNotNull(badRegex.error)
        assertTrue(badRegex.error!!.contains("Invalid regex"))
        assertTrue(badRegex.matches.isEmpty())
    }

    @Test
    fun search_skipsBinaryFilesIgnoredDirsAndOversizedFiles() = runBlocking {
        val ws = tempFolder.newFolder("ws_filters")
        // Binary PNG-like bytes containing NUL
        File(ws, "icon.png").writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x00, 0x66, 0x69, 0x6E, 0x64))
        // Ignored VCS & build dirs
        File(ws, ".git/config").apply { parentFile?.mkdirs(); writeText("find_me = true\n") }
        File(ws, "build/generated.kt").apply { parentFile?.mkdirs(); writeText("val find_me = 1\n") }
        File(ws, "node_modules/pkg/index.js").apply { parentFile?.mkdirs(); writeText("find_me()\n") }
        // Oversized > 512 KB file
        val hugeText = "padding_".repeat(70_000) + "\nfind_me\n"
        assertTrue(hugeText.toByteArray().size > 512 * 1024)
        File(ws, "huge.log").writeText(hugeText)
        // Normal UTF-8 file that should be found
        File(ws, "app.py").writeText("def find_me():\n    return 42\n")

        val res = WorkspaceSearchEngine.search(
            workspacePath = ws.absolutePath,
            query = "find_me",
            caseSensitive = true
        )
        assertNull(res.error)
        assertEquals(2, res.filesSearched)
        assertEquals(listOf("app.py"), res.matches.map { it.relativePath })
    }

    @Test
    fun search_blocksDirectoryTraversalEscapeAndRespectsMaxMatchesLimit() = runBlocking {
        val parent = tempFolder.newFolder("sandbox_parent")
        val outside = File(parent, "secret.txt").apply { writeText("top_secret_token\n") }
        val ws = File(parent, "project").apply { mkdirs() }
        File(ws, "data.txt").writeText((1..30).joinToString("\n") { "match_line_$it" })
        assertTrue(outside.exists())

        val escapeRes = WorkspaceSearchEngine.search(
            workspacePath = ws.absolutePath,
            query = "top_secret_token",
            subDirectory = "../"
        )
        assertNotNull(escapeRes.error)
        assertTrue(escapeRes.error!!.contains("escapes"))
        assertTrue(escapeRes.matches.isEmpty())

        val limited = WorkspaceSearchEngine.search(
            workspacePath = ws.absolutePath,
            query = "match_line_",
            maxMatches = 5
        )
        assertEquals(5, limited.matches.size)
        assertTrue(limited.truncated)
    }

    @Test
    fun replaceAllInWorkspace_handlesLiteralDollarSignsAndRegexCaptureGroups() = runBlocking {
        val ws = tempFolder.newFolder("ws_replace")
        val mainFile = File(ws, "Config.kt")
        mainFile.writeText("val price = OLD_PRICE\nval second = OLD_PRICE\n")
        val subFile = File(ws, "src/Items.kt").apply {
            parentFile?.mkdirs()
            writeText("id_10 id_20\n")
        }

        // Literal replacement with '$' must not throw or treat '$99' as regex group
        val literalReplace = WorkspaceSearchEngine.replaceAllInWorkspace(
            workspacePath = ws.absolutePath,
            query = "OLD_PRICE",
            replacement = "\$99.00",
            useRegex = false,
            caseSensitive = true
        )
        assertNull(literalReplace.error)
        assertEquals(listOf("Config.kt"), literalReplace.filesModified)
        assertEquals(2, literalReplace.totalReplacements)
        assertFalse(literalReplace.modifiedPaths.isEmpty())
        assertEquals("val price = \$99.00\nval second = \$99.00\n", mainFile.readText())

        // Regex capture group replacement scoped to subDirectory
        val regexReplace = WorkspaceSearchEngine.replaceAllInWorkspace(
            workspacePath = ws.absolutePath,
            query = "id_(\\d+)",
            replacement = "item_$1",
            useRegex = true,
            subDirectory = "src"
        )
        assertNull(regexReplace.error)
        assertEquals(listOf("src/Items.kt"), regexReplace.filesModified)
        assertEquals(2, regexReplace.totalReplacements)
        assertEquals("item_10 item_20\n", subFile.readText())
    }
}
