package com.sidvean.codevean.feature.core

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GeminiApiClient
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiFunctionCall
import com.sidvean.codevean.core.data.remote.GeminiFunctionResponse
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AgentEngineUpgradeTest {

    private val createdWorkspaces = mutableListOf<File>()

    @After
    fun tearDown() {
        createdWorkspaces.forEach { it.deleteRecursively() }
        createdWorkspaces.clear()
    }

    private fun newWorkspaceDir(prefix: String): File {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return File(
            WorkspaceFileManager(context).workspacesRoot,
            "${prefix}_${System.nanoTime()}"
        ).apply {
            mkdirs()
            createdWorkspaces += this
        }
    }

    private fun createEngine(): AgentEngine {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = SecretVault(context)
        val workspaceFileManager = WorkspaceFileManager(context)
        val gitHubApiClient = GitHubApiClient(secretVault = vault)
        val settingsRepository = SettingsRepository(context)
        val runtimeManager = ExecutionRuntimeManager(
            context = context,
            gitHubApiClient = gitHubApiClient,
            workspaceFileManager = workspaceFileManager,
            secretVault = vault,
            settingsRepository = settingsRepository
        )
        val aiClient = MultiProviderAiClient(
            secretVault = vault,
            geminiApiClient = GeminiApiClient(secretVault = vault)
        )
        return AgentEngine(
            multiProviderAiClient = aiClient,
            workspaceFileManager = workspaceFileManager,
            executionRuntimeManager = runtimeManager
        )
    }

    private class RecordingCallbacks(
        private val writeDecision: WriteGateDecision = WriteGateDecision.Accept()
    ) : AgentGateCallbacks {
        val checkpointLabels = mutableListOf<String>()
        val patchedPaths = mutableListOf<String>()
        val writeApprovalsAwaited = mutableListOf<WriteApprovalData>()
        val readActivitySnapshots = mutableListOf<List<String>>()
        val planSnapshots = mutableListOf<List<CorePlanStep>>()

        override fun onTextDelta(accumulatedText: String) = Unit
        override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) = Unit
        override fun onReadActivity(inspectedPaths: List<String>) {
            readActivitySnapshots += inspectedPaths
        }
        override fun onPlanUpdated(steps: List<CorePlanStep>) {
            planSnapshots += steps
        }
        override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) = Unit
        override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision {
            writeApprovalsAwaited += writeApproval
            return writeDecision
        }
        override fun onWriteResolved(
            writeGateId: String,
            status: WriteGateStatus,
            updatedProposedContent: String?,
            message: String
        ) = Unit
        override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision =
            ExecuteGateDecision.DENY
        override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) = Unit
        override suspend fun onBeforeWorkspaceWrite(relativePaths: List<String>, label: String) {
            checkpointLabels += label
        }
        override suspend fun onWorkspaceFilePatched(relativePath: String) {
            patchedPaths += relativePath
        }
    }

    @Test
    fun `turn budget constants and read-only classification match spec`() {
        assertEquals(25, AgentEngine.MAX_TOOL_TURNS)
        assertEquals(8, AgentEngine.CODEVEAN_CLOUD_MAX_TOOL_TURNS)

        val expectedReadOnly = listOf(
            "read_file",
            "read_files",
            "list_files",
            "search_files",
            "get_diagnostics",
            "get_file_symbols",
            "git_status",
            "git_diff",
            "list_checkpoints"
        )
        expectedReadOnly.forEach { tool ->
            assertTrue("Expected $tool to be read-only", AgentEngine.isReadOnlyTool(tool))
        }
        assertFalse(AgentEngine.isReadOnlyTool(AgentEngine.TOOL_PATCH_FILE))
        assertFalse(AgentEngine.isReadOnlyTool(AgentEngine.TOOL_PROPOSE_EDIT))
        assertFalse(AgentEngine.isReadOnlyTool(AgentEngine.TOOL_RUN_CODE))
        assertFalse(AgentEngine.isReadOnlyTool(AgentEngine.TOOL_GIT_COMMIT_AND_PUSH))
    }

    @Test
    fun `patch_file applies unique verbatim match through checkpoint and write gate`() = runBlocking {
        val workspace = newWorkspaceDir("ws_patch_ok")
        val target = File(workspace, "app.kt")
        target.writeText("fun greet(): String {\n    return \"hi\"\n}\n")

        val engine = createEngine()
        val callbacks = RecordingCallbacks()
        val result = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PATCH_FILE,
                args = buildJsonObject {
                    put("relativePath", "app.kt")
                    put("oldString", "return \"hi\"")
                    put("newString", "return \"hello\"")
                    put("explanation", "Update greeting")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = mutableSetOf("app.kt"),
            callbacks = callbacks
        )

        assertEquals("applied", result["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("true", result["diskVerified"]?.jsonPrimitive?.contentOrNull)
        assertEquals("fun greet(): String {\n    return \"hello\"\n}\n", target.readText())
        assertEquals(1, callbacks.checkpointLabels.size)
        assertEquals(listOf("app.kt"), callbacks.patchedPaths)
    }

    @Test
    fun `patch_file returns nearby line hints on 0 matches and enforces ambiguity and replaceAll`() = runBlocking {
        val workspace = newWorkspaceDir("ws_patch_edge")
        val target = File(workspace, "calc.py")
        target.writeText("x = 1\ny = x + 1\nz = x + 1\n")

        val engine = createEngine()
        val callbacks = RecordingCallbacks()

        // 0 matches -> error with nearbyLines
        val miss = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PATCH_FILE,
                args = buildJsonObject {
                    put("relativePath", "calc.py")
                    put("oldString", "y = x + 999")
                    put("newString", "y = x + 2")
                    put("explanation", "Bad match")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = mutableSetOf("calc.py"),
            callbacks = callbacks
        )
        assertEquals("error", miss["status"]?.jsonPrimitive?.contentOrNull)
        assertTrue(miss["nearbyLines"]!!.jsonArray.isNotEmpty())

        // >1 matches with replaceAll=false -> error with matchCount
        val ambiguous = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PATCH_FILE,
                args = buildJsonObject {
                    put("relativePath", "calc.py")
                    put("oldString", "x + 1")
                    put("newString", "x + 2")
                    put("explanation", "Ambiguous match")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = mutableSetOf("calc.py"),
            callbacks = callbacks
        )
        assertEquals("error", ambiguous["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals(2, ambiguous["matchCount"]?.jsonPrimitive?.int)

        // >1 matches with replaceAll=true -> applies cleanly
        val replacedAll = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PATCH_FILE,
                args = buildJsonObject {
                    put("relativePath", "calc.py")
                    put("oldString", "x + 1")
                    put("newString", "x + 2")
                    put("replaceAll", true)
                    put("explanation", "Replace both")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = mutableSetOf("calc.py"),
            callbacks = callbacks
        )
        assertEquals("applied", replacedAll["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("x = 1\ny = x + 2\nz = x + 2\n", target.readText())
    }

    @Test
    fun `patch_file respects Plan Read-Only, Ask rejection, and workspace confinement`() = runBlocking {
        val workspace = newWorkspaceDir("ws_patch_gates")
        val target = File(workspace, "notes.txt")
        target.writeText("alpha\nbeta\n")

        val engine = createEngine()

        // Plan Read-Only blocks write
        val planResult = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PATCH_FILE,
                args = buildJsonObject {
                    put("relativePath", "notes.txt")
                    put("oldString", "alpha")
                    put("newString", "ALPHA")
                    put("explanation", "Uppercase")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.PLAN_READ_ONLY,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = mutableSetOf(),
            callbacks = RecordingCallbacks()
        )
        assertEquals("blocked", planResult["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("alpha\nbeta\n", target.readText())

        // Ask mode with Reject leaves disk untouched
        val rejectCallbacks = RecordingCallbacks(writeDecision = WriteGateDecision.Reject)
        val askResult = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PATCH_FILE,
                args = buildJsonObject {
                    put("relativePath", "notes.txt")
                    put("oldString", "alpha")
                    put("newString", "ALPHA")
                    put("explanation", "Uppercase")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = mutableSetOf("notes.txt"),
            callbacks = rejectCallbacks
        )
        assertEquals("rejected", askResult["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals(1, rejectCallbacks.writeApprovalsAwaited.size)
        assertEquals("alpha\nbeta\n", target.readText())

        // Path traversal rejected
        val traversalResult = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PATCH_FILE,
                args = buildJsonObject {
                    put("relativePath", "../escape.txt")
                    put("oldString", "a")
                    put("newString", "b")
                    put("explanation", "Escape attempt")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = mutableSetOf(),
            callbacks = RecordingCallbacks()
        )
        assertEquals("error", traversalResult["status"]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun `read_files batches up to 8 files, records inspectedPaths, and isolates invalid paths`() = runBlocking {
        val workspace = newWorkspaceDir("ws_batch_read")
        for (i in 1..9) {
            File(workspace, "f$i.txt").writeText("line-$i\n" + "a".repeat(800))
        }
        File(workspace, "bin.dat").writeBytes(byteArrayOf(0, 1, 2, 0, 3))

        val engine = createEngine()
        val inspectedPaths = mutableSetOf<String>()
        val callbacks = RecordingCallbacks()

        val result = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_READ_FILES,
                args = buildJsonObject {
                    put(
                        "relativePaths",
                        buildJsonArray {
                            add(JsonPrimitive("f1.txt"))
                            add(JsonPrimitive("f2.txt"))
                            add(JsonPrimitive("../outside.txt"))
                            add(JsonPrimitive("bin.dat"))
                            add(JsonPrimitive("f3.txt"))
                            add(JsonPrimitive("f4.txt"))
                            add(JsonPrimitive("f5.txt"))
                            add(JsonPrimitive("f6.txt"))
                            add(JsonPrimitive("f7.txt"))
                        }
                    )
                    put("maxCharsPerFile", 600)
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = inspectedPaths,
            callbacks = callbacks
        )

        assertEquals("ok", result["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals(8, result["requestedCount"]?.jsonPrimitive?.int)
        assertEquals(6, result["succeededCount"]?.jsonPrimitive?.int)
        assertEquals(2, result["failedCount"]?.jsonPrimitive?.int)
        assertNotNull(result["truncationNotice"])
        assertTrue(inspectedPaths.containsAll(listOf("f1.txt", "f2.txt", "f3.txt", "f4.txt", "f5.txt", "f6.txt")))
        assertFalse(inspectedPaths.contains("f7.txt"))
        assertFalse(inspectedPaths.contains("../outside.txt"))
    }

    @Test
    fun `canonicalArgsHash is key-order invariant and stale compaction preserves recent 4 rounds and errors`() {
        val hashA = AgentEngine.canonicalArgsHash(
            buildJsonObject {
                put("relativePath", "a.kt")
                put("start_line", 1)
            }
        )
        val hashB = AgentEngine.canonicalArgsHash(
            buildJsonObject {
                put("start_line", 1)
                put("relativePath", "a.kt")
            }
        )
        assertEquals(hashA, hashB)

        val workingContents = mutableListOf<GeminiContent>()
        val indices = mutableListOf<Int>()
        for (round in 0 until 7) {
            val part = when (round) {
                0 -> GeminiPart(
                    functionResponse = GeminiFunctionResponse(
                        name = "read_file",
                        response = buildJsonObject {
                            put("status", "ok")
                            put("relativePath", "r0.kt")
                            put("totalLines", 120)
                            put("includedLines", 120)
                            put("content", "x".repeat(2000))
                        }
                    )
                )
                1 -> GeminiPart(
                    functionResponse = GeminiFunctionResponse(
                        name = "read_file",
                        response = buildJsonObject {
                            put("status", "error")
                            put("error", "file missing")
                        }
                    )
                )
                2 -> GeminiPart(
                    functionResponse = GeminiFunctionResponse(
                        name = AgentEngine.TOOL_PATCH_FILE,
                        response = buildJsonObject {
                            put("status", "applied")
                            put("relativePath", "r0.kt")
                        }
                    )
                )
                else -> GeminiPart(
                    functionResponse = GeminiFunctionResponse(
                        name = "read_file",
                        response = buildJsonObject {
                            put("status", "ok")
                            put("relativePath", "r$round.kt")
                            put("totalLines", 50)
                            put("includedLines", 50)
                            put("content", "recent-$round")
                        }
                    )
                )
            }
            workingContents += GeminiContent(role = "user", parts = listOf(part))
            indices += workingContents.lastIndex
        }

        AgentEngine.compactStaleToolResponsesInPlace(workingContents, indices)

        // Round 0 (stale ok read_file) compacted
        val r0Resp = workingContents[0].parts.first().functionResponse!!.response
        assertEquals("compacted", r0Resp["status"]?.jsonPrimitive?.contentOrNull)
        assertFalse(r0Resp.containsKey("content"))

        // Round 1 (error) preserved intact
        val r1Resp = workingContents[1].parts.first().functionResponse!!.response
        assertEquals("error", r1Resp["status"]?.jsonPrimitive?.contentOrNull)

        // Round 2 (write) preserved intact
        val r2Resp = workingContents[2].parts.first().functionResponse!!.response
        assertEquals("applied", r2Resp["status"]?.jsonPrimitive?.contentOrNull)

        // Rounds 3..6 (most recent 4 rounds) preserved intact
        for (r in 3..6) {
            val resp = workingContents[r].parts.first().functionResponse!!.response
            assertEquals("ok", resp["status"]?.jsonPrimitive?.contentOrNull)
            assertEquals("recent-$r", resp["content"]?.jsonPrimitive?.contentOrNull)
        }
    }

    @Test
    fun `update_plan updates active checklist via callback and works in Plan Read-Only mode`() = runBlocking {
        val engine = createEngine()
        val callbacks = RecordingCallbacks()

        val result = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_UPDATE_PLAN,
                args = buildJsonObject {
                    put(
                        "steps",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("id", "s1")
                                    put("label", "Inspect failing files")
                                    put("status", "completed")
                                }
                            )
                            add(
                                buildJsonObject {
                                    put("id", "s2")
                                    put("label", "Apply surgical patch")
                                    put("status", "in_progress")
                                }
                            )
                            add(
                                buildJsonObject {
                                    put("id", "s3")
                                    put("label", "Verify diagnostics")
                                    put("status", "pending")
                                }
                            )
                        }
                    )
                }
            ),
            workspaceName = "Demo",
            workspacePath = null,
            permissionMode = CorePermissionMode.PLAN_READ_ONLY,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = mutableSetOf(),
            callbacks = callbacks
        )

        assertEquals("ok", result["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals(3, result["totalSteps"]?.jsonPrimitive?.int)
        assertEquals(1, result["completedSteps"]?.jsonPrimitive?.int)
        assertEquals(1, result["inProgressSteps"]?.jsonPrimitive?.int)
        assertEquals(1, callbacks.planSnapshots.size)
        assertEquals(
            listOf(
                CorePlanStep("s1", "Inspect failing files", PlanStepStatus.COMPLETED),
                CorePlanStep("s2", "Apply surgical patch", PlanStepStatus.IN_PROGRESS),
                CorePlanStep("s3", "Verify diagnostics", PlanStepStatus.PENDING)
            ),
            callbacks.planSnapshots.last()
        )

        val cleared = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_UPDATE_PLAN,
                args = buildJsonObject { put("steps", buildJsonArray {}) }
            ),
            workspaceName = "Demo",
            workspacePath = null,
            permissionMode = CorePermissionMode.PLAN_READ_ONLY,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("ok", cleared["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals(0, cleared["totalSteps"]?.jsonPrimitive?.int)
        assertTrue(callbacks.planSnapshots.last().isEmpty())
    }

    @Test
    fun `auto-verify diagnostics returns clean for valid code and error prompt for broken code`() = runBlocking {
        val workspace = newWorkspaceDir("ws_auto_verify")
        File(workspace, "Valid.kt").writeText("fun ok(): Int {\n    return 42\n}\n")
        File(workspace, "Broken.kt").writeText("fun broken(): Int {\n    return (1 + 2\n}\n")

        val engine = createEngine()
        val callbacks = RecordingCallbacks()
        val inspectedPaths = mutableSetOf<String>()

        val editedPaths = linkedSetOf<String>()
        AgentEngine.recordEditedPathsFromToolOutput(
            toolName = AgentEngine.TOOL_PATCH_FILE,
            toolArgs = buildJsonObject { put("relativePath", "Valid.kt") },
            toolOutput = buildJsonObject {
                put("status", "applied")
                put("relativePath", "Valid.kt")
            },
            editedPaths = editedPaths
        )
        assertEquals(setOf("Valid.kt"), editedPaths)

        val cleanReport = engine.runAutoVerifyDiagnostics(
            workspacePath = workspace.absolutePath,
            editedPaths = listOf("Valid.kt"),
            activeFilePath = null,
            inspectedPaths = inspectedPaths,
            callbacks = callbacks
        )
        assertEquals(listOf("Valid.kt"), cleanReport.scannedFiles)
        assertEquals(0, cleanReport.errorCount)

        val brokenReport = engine.runAutoVerifyDiagnostics(
            workspacePath = workspace.absolutePath,
            editedPaths = listOf("Broken.kt"),
            activeFilePath = null,
            inspectedPaths = inspectedPaths,
            callbacks = callbacks
        )
        assertEquals(listOf("Broken.kt"), brokenReport.scannedFiles)
        assertTrue("Expected syntax error in Broken.kt", brokenReport.errorCount > 0)
        val feedback = AgentEngine.formatAutoVerifyFeedbackPrompt(brokenReport)
        assertTrue(feedback.contains("Broken.kt"))
        assertTrue(feedback.contains("error"))

        File(workspace, "Empty.kt").writeText("")
        val missingOrEmptyReport = engine.runAutoVerifyDiagnostics(
            workspacePath = workspace.absolutePath,
            editedPaths = listOf("Missing.kt", "Empty.kt"),
            activeFilePath = null,
            inspectedPaths = inspectedPaths,
            callbacks = callbacks
        )
        assertEquals(2, missingOrEmptyReport.errorCount)
        assertTrue(missingOrEmptyReport.errorLines.any { it.contains("missing on disk") })
        assertTrue(missingOrEmptyReport.errorLines.any { it.contains("empty (0 bytes)") })
    }

    @Test
    fun `patch_file requires reading target file first and reports post-edit diagnostics`() = runBlocking {
        val workspace = newWorkspaceDir("ws_read_before_edit")
        val target = File(workspace, "main.kt")
        target.writeText("fun calc(): Int {\n    return 1\n}\n")

        val engine = createEngine()
        val callbacks = RecordingCallbacks()
        val sessionInspected = mutableSetOf<String>()

        val blocked = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PATCH_FILE,
                args = buildJsonObject {
                    put("relativePath", "main.kt")
                    put("oldString", "return 1")
                    put("newString", "return (1")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = sessionInspected,
            callbacks = callbacks
        )
        assertEquals("error", blocked["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("read_before_edit_required", blocked["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals("fun calc(): Int {\n    return 1\n}\n", target.readText())

        val readResult = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "read_file",
                args = buildJsonObject { put("relativePath", "main.kt") }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = sessionInspected,
            callbacks = callbacks
        )
        assertEquals("ok", readResult["status"]?.jsonPrimitive?.contentOrNull)

        val appliedWithDiag = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PATCH_FILE,
                args = buildJsonObject {
                    put("relativePath", "main.kt")
                    put("oldString", "return 1")
                    put("newString", "return (1")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = sessionInspected,
            callbacks = callbacks
        )
        assertEquals("applied", appliedWithDiag["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("true", appliedWithDiag["diskVerified"]?.jsonPrimitive?.contentOrNull)
        assertTrue((appliedWithDiag["diagnosticErrorCount"]?.jsonPrimitive?.int ?: 0) > 0)
        assertTrue(appliedWithDiag["diagnosticErrors"]?.jsonArray?.isNotEmpty() == true)
    }

    @Test
    fun `propose_edit blocks unread existing file, allows new file creation, and auto-verify exempts intentional empty markers`() = runBlocking {
        val workspace = newWorkspaceDir("ws_propose_edit_guard")
        val existing = File(workspace, "Service.kt")
        existing.writeText("class Service {\n    fun ping() = 1\n}\n")

        val engine = createEngine()
        val callbacks = RecordingCallbacks()
        val sessionInspected = mutableSetOf<String>()

        val blocked = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PROPOSE_EDIT,
                args = buildJsonObject {
                    put("relativePath", "Service.kt")
                    put("proposedContent", "class Service {\n    fun ping() = 2\n}\n")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = sessionInspected,
            callbacks = callbacks
        )
        assertEquals("error", blocked["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("read_before_edit_required", blocked["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals("class Service {\n    fun ping() = 1\n}\n", existing.readText())

        // Brand-new file creation (including intentionally empty marker files) is allowed without prior read_file
        val createInit = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PROPOSE_EDIT,
                args = buildJsonObject {
                    put("relativePath", "pkg/__init__.py")
                    put("proposedContent", "")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = sessionInspected,
            callbacks = callbacks
        )
        assertEquals("applied", createInit["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("true", createInit["intentionallyEmpty"]?.jsonPrimitive?.contentOrNull)
        assertTrue(File(workspace, "pkg/__init__.py").isFile)

        File(workspace, ".gitkeep").writeText("")
        File(workspace, ".nomedia").writeText("")
        File(workspace, "NewEmpty.txt").writeText("")

        val markerReport = engine.runAutoVerifyDiagnostics(
            workspacePath = workspace.absolutePath,
            editedPaths = listOf("pkg/__init__.py", ".gitkeep", ".nomedia", "NewEmpty.txt"),
            activeFilePath = null,
            inspectedPaths = sessionInspected,
            callbacks = callbacks,
            intentionallyEmptyPaths = setOf("NewEmpty.txt")
        )
        assertEquals(0, markerReport.errorCount)

        // Reading Service.kt unlocks propose_edit on the existing file
        val readRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "read_file",
                args = buildJsonObject { put("relativePath", "Service.kt") }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = sessionInspected,
            callbacks = callbacks
        )
        assertEquals("ok", readRes["status"]?.jsonPrimitive?.contentOrNull)

        val appliedExisting = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = AgentEngine.TOOL_PROPOSE_EDIT,
                args = buildJsonObject {
                    put("relativePath", "Service.kt")
                    put("proposedContent", "class Service {\n    fun ping() = 2\n}\n")
                }
            ),
            workspaceName = "Demo",
            workspacePath = workspace.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            sessionAllowedCommands = mutableSetOf(),
            inspectedPaths = sessionInspected,
            callbacks = callbacks
        )
        assertEquals("applied", appliedExisting["status"]?.jsonPrimitive?.contentOrNull)
        assertTrue(existing.readText().contains("fun ping() = 2"))
    }
}
