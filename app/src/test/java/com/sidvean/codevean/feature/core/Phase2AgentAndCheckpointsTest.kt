package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.workspace.WorkspaceSearchEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Phase2AgentAndCheckpointsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `WorkspaceSearchEngine finds plain text and regex matches across nested files`() = runBlocking {
        val root = tempFolder.newFolder("ws")
        File(root, "src").mkdirs()
        File(root, "src/Main.kt").writeText(
            """
            package demo
            fun greet(name: String) = "Hello, ${'$'}name"
            fun greetLoud(name: String) = "HELLO, ${'$'}name"
            """.trimIndent()
        )
        File(root, "src/Helper.kt").writeText("val target = greet(\"World\")\n")
        File(root, ".git").mkdirs()
        File(root, ".git/config").writeText("greet should be skipped")

        val plain = WorkspaceSearchEngine.search(
            workspacePath = root.absolutePath,
            query = "greet",
            useRegex = false,
            caseSensitive = true
        )
        assertEquals(3, plain.matches.size)
        assertFalse(plain.matches.any { it.relativePath.startsWith(".git") })

        val regex = WorkspaceSearchEngine.search(
            workspacePath = root.absolutePath,
            query = "fun\\s+greet\\w*",
            useRegex = true,
            caseSensitive = true
        )
        assertEquals(2, regex.matches.size)
        assertEquals("src/Main.kt", regex.matches.first().relativePath)
    }

    @Test
    fun `WorkspaceSearchEngine replaceAllInWorkspace updates matching files cleanly`() = runBlocking {
        val root = tempFolder.newFolder("ws_replace")
        val a = File(root, "a.kt").apply { writeText("val foo = 1\nval bar = foo + 2\n") }
        val b = File(root, "b.kt").apply { writeText("val unchanged = 3\n") }

        val summary = WorkspaceSearchEngine.replaceAllInWorkspace(
            workspacePath = root.absolutePath,
            query = "foo",
            replacement = "baz",
            useRegex = false,
            caseSensitive = true
        )

        assertEquals(listOf("a.kt"), summary.filesModified)
        assertEquals(2, summary.totalReplacements)
        assertTrue(a.readText().contains("val baz = 1"))
        assertTrue(a.readText().contains("val bar = baz + 2"))
        assertEquals("val unchanged = 3\n", b.readText())
    }
}
