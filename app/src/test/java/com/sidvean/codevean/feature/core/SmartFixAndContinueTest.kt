package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.runtime.ErrorFileHint
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SmartFixAndContinueTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `CoreMessage detects maxToolTurns from explicit flag and persisted warning callout`() {
        val freshExhausted = CoreMessage(
            id = "m1",
            role = CoreMessageRole.ASSISTANT,
            text = "Partial progress.",
            reachedMaxToolTurns = true
        )
        assertTrue(freshExhausted.hasReachedMaxToolTurns)

        val persistedExhausted = CoreMessage(
            id = "m2",
            role = CoreMessageRole.ASSISTANT,
            text = "Partial progress.\n\n> [!WARNING] Reached maximum tool-calling steps (25) for this turn."
        )
        assertTrue(persistedExhausted.hasReachedMaxToolTurns)

        val normalReply = CoreMessage(
            id = "m3",
            role = CoreMessageRole.ASSISTANT,
            text = "All edits applied cleanly."
        )
        assertFalse(normalReply.hasReachedMaxToolTurns)

        assertEquals(
            "Continue from where you stopped and finish the remaining edits without re-reading already inspected files.",
            CoreViewModel.CONTINUE_AGENT_TURN_PROMPT
        )
    }

    @Test
    fun `Fix with Core pins exact workflow file on workflow_dispatch 422 errors`() {
        val prompt = ExecutionRuntimeManager.buildSmartFixWithCorePrompt(
            errorSummary = "HTTP 422: Workflow does not have 'workflow_dispatch' trigger",
            activeWorkflowPath = ".github/workflows/apk-build.yml",
            resolvedRuntime = ExecutionRuntime.ANDROID_APK
        )

        assertTrue(prompt.contains(".github/workflows/apk-build.yml"))
        assertTrue(prompt.contains("Inspect ONLY `.github/workflows/apk-build.yml`"))
        assertTrue(prompt.contains("workflow_dispatch:"))
        assertTrue(prompt.contains("under `on:`"))
    }

    @Test
    fun `Fix with Core auto-discovers workflow in workspace when 422 has no workflow path`() {
        val ws = tempFolder.newFolder("ws_actions")
        val workflowsDir = File(ws, ".github/workflows").apply { mkdirs() }
        File(workflowsDir, "android-release.yml").writeText("name: Build\non:\n  push:\n")

        val prompt = ExecutionRuntimeManager.buildSmartFixWithCorePrompt(
            errorSummary = "Workflow dispatch failed (422 Unprocessable Entity)",
            workspacePath = ws.absolutePath,
            resolvedRuntime = ExecutionRuntime.ANDROID_APK
        )

        assertTrue(prompt.contains(".github/workflows/android-release.yml"))
        assertTrue(prompt.contains("workflow_dispatch:"))
    }

    @Test
    fun `Fix with Core falls back to dot-github workflows dir when filename is unknown`() {
        val prompt = ExecutionRuntimeManager.buildSmartFixWithCorePrompt(
            errorSummary = "GitHub API error 422: Workflow does not have 'workflow_dispatch' trigger",
            resolvedRuntime = ExecutionRuntime.ANDROID_APK
        )

        assertTrue(prompt.contains(".github/workflows/"))
        assertTrue(prompt.contains("workflow_dispatch:"))
        assertTrue(prompt.contains("under `on:`"))
    }

    @Test
    fun `Fix with Core extracts Kotlin, C, and Python file hints capped at 3 and ignores system paths`() {
        val ws = tempFolder.newFolder("ws_multi")
        val pyLogs = """
            Traceback (most recent call last):
              File "/usr/lib/python3.11/json/__init__.py", line 100, in loads
              File "${ws.absolutePath}/src/app.py", line 27, in main
                parse_data()
            ValueError: invalid literal
        """.trimIndent()

        val pyHints = ExecutionRuntimeManager.extractErrorFileReferences(pyLogs, workspacePath = ws.absolutePath)
        assertEquals(listOf(ErrorFileHint("src/app.py", 27)), pyHints)

        val pyPrompt = ExecutionRuntimeManager.buildSmartFixWithCorePrompt(
            errorSummary = pyLogs,
            workspacePath = ws.absolutePath,
            resolvedRuntime = ExecutionRuntime.PYTHON_RUNNER
        )
        val promptHeader = pyPrompt.substringBefore("Error output:")
        assertTrue(promptHeader.contains("`src/app.py` (line 27)"))
        assertFalse(promptHeader.contains("/usr/lib/python3.11"))
        assertTrue(promptHeader.contains("Turn 1"))

        val cLogs = """
            src/a.c:10:5: error: undeclared identifier
            include/b.h:4:1: error: unknown type
            src/c.cpp:88:12: error: missing semicolon
            src/d.c:99:1: error: extra fourth file should be capped
        """.trimIndent()
        val cHints = ExecutionRuntimeManager.extractErrorFileReferences(cLogs, workspacePath = ws.absolutePath)
        assertEquals(3, cHints.size)
        assertEquals(ErrorFileHint("src/a.c", 10), cHints[0])
        assertEquals(ErrorFileHint("include/b.h", 4), cHints[1])
        assertEquals(ErrorFileHint("src/c.cpp", 88), cHints[2])

        val ktLogs = "e: file:///home/runner/work/myrepo/myrepo/app/src/main/java/Main.kt:42:13 Unresolved reference: foo"
        val ktPrompt = ExecutionRuntimeManager.buildSmartFixWithCorePrompt(
            errorSummary = ktLogs,
            resolvedRuntime = ExecutionRuntime.ANDROID_APK
        )
        assertTrue(ktPrompt.contains("`app/src/main/java/Main.kt` (line 42)"))
        assertTrue(ktPrompt.contains("read_file"))
    }

    @Test
    fun `C compiler error on line 422 is not misclassified as workflow 422`() {
        val cLine422 = "main.c:422:5: error: expected ';' before return"
        val prompt = ExecutionRuntimeManager.buildSmartFixWithCorePrompt(
            errorSummary = cLine422,
            resolvedRuntime = ExecutionRuntime.C_RUNNER
        )

        assertFalse(prompt.contains("workflow_dispatch"))
        assertTrue(prompt.contains("`main.c` (line 422)"))
    }
}
