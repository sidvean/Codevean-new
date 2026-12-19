package com.sidvean.codevean.feature.core

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.local.WorkspaceCheckpointDao
import com.sidvean.codevean.core.data.local.WorkspaceCheckpointEntity
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiFunctionCall
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.feature.core.engine.AgentEngineDefaults
import com.sidvean.codevean.feature.core.engine.AgentPromptBuilder
import com.sidvean.codevean.feature.core.engine.AgentWorkspaceTools
import com.sidvean.codevean.feature.core.engine.ToolIntent
import com.sidvean.codevean.feature.core.engine.ToolIntentRouter
import com.sidvean.codevean.feature.core.engine.ToolPermissionDecision
import com.sidvean.codevean.feature.core.engine.ToolPermissionGate
import com.sidvean.codevean.feature.core.engine.ToolTier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class Phase13BUpgradeTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val createdWorkspaces = mutableListOf<File>()

    private fun newWorkspaceDir(name: String): File {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return File(
            WorkspaceFileManager(context).workspacesRoot,
            "${name}_${System.nanoTime()}"
        ).apply {
            mkdirs()
            createdWorkspaces += this
        }
    }

    @After
    fun tearDown() {
        createdWorkspaces.forEach { runCatching { it.deleteRecursively() } }
        createdWorkspaces.clear()
    }

    private class FakeCheckpointDao : WorkspaceCheckpointDao {
        private val state = MutableStateFlow<List<WorkspaceCheckpointEntity>>(emptyList())

        override fun observeByProject(projectId: String): Flow<List<WorkspaceCheckpointEntity>> =
            state.map { list ->
                list.filter { it.projectId == projectId }.sortedByDescending { it.createdAt }
            }

        override suspend fun getByProjectOnce(projectId: String): List<WorkspaceCheckpointEntity> =
            state.value.filter { it.projectId == projectId }.sortedByDescending { it.createdAt }

        override suspend fun getById(id: String): WorkspaceCheckpointEntity? =
            state.value.firstOrNull { it.id == id }

        override suspend fun insert(checkpoint: WorkspaceCheckpointEntity) {
            state.value = state.value.filterNot { it.id == checkpoint.id } + checkpoint
        }

        override suspend fun deleteById(id: String) {
            state.value = state.value.filterNot { it.id == id }
        }
    }

    private class RecordingCallbacks(
        private val approveWrites: Boolean = true
    ) : AgentGateCallbacks {
        val planSnapshots = mutableListOf<List<CorePlanStep>>()
        val traceSteps = mutableListOf<AgentTraceStep>()
        val writeApprovalRequests = mutableListOf<WriteApprovalData>()

        override fun onTextDelta(accumulatedText: String) {}
        override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) {}
        override fun onReadActivity(inspectedPaths: List<String>) {}
        override fun onPlanUpdated(steps: List<CorePlanStep>) {
            planSnapshots += steps
        }
        override fun onTraceStepAdded(step: AgentTraceStep) {
            traceSteps += step
        }
        override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) {}
        override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision {
            writeApprovalRequests += writeApproval
            return if (approveWrites) WriteGateDecision.Accept() else WriteGateDecision.Reject
        }
        override fun onWriteResolved(
            writeGateId: String,
            status: WriteGateStatus,
            updatedProposedContent: String?,
            message: String
        ) {}
        override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision =
            ExecuteGateDecision.RUN_ONCE
        override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) {}
        override suspend fun onWorkspaceFilePatched(relativePath: String) {}
    }

    private fun sseToolCall(id: String, name: String, rawArgsJson: String): String = buildString {
        val escapedArgs = rawArgsJson
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"$id\",\"type\":\"function\",\"function\":{\"name\":\"$name\",\"arguments\":\"$escapedArgs\"}}]},\"finish_reason\":null}]}\n\n")
        append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n")
        append("data: [DONE]\n\n")
    }

    private fun sseText(text: String): String = buildString {
        val escaped = text
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
        append("data: {\"choices\":[{\"delta\":{\"content\":\"$escaped\"},\"finish_reason\":null}]}\n\n")
        append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n")
        append("data: [DONE]\n\n")
    }

    private fun createEngineAndDeps(
        sseScript: List<String> = listOf(sseText("ok")),
        capturedRequests: MutableList<JsonObject> = mutableListOf()
    ): Triple<AgentEngine, WorkspaceFileManager, ExecutionRuntimeManager> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = SecretVault(context)
        val wfm = WorkspaceFileManager(context)
        val gh = GitHubApiClient(secretVault = vault)
        val settings = SettingsRepository(context)
        val runtime = ExecutionRuntimeManager(context, gh, wfm, vault, settings)
        val turnIdx = AtomicInteger(0)
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req: Request = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                val bodyStr = buf.readUtf8()
                if (bodyStr.isNotBlank()) {
                    runCatching { json.parseToJsonElement(bodyStr).jsonObject }.getOrNull()?.let {
                        capturedRequests += it
                    }
                }
                val idx = turnIdx.getAndIncrement().coerceAtMost(sseScript.lastIndex)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Type", "text/event-stream")
                    .body(sseScript[idx].toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }
            .build()
        val aiClient = MultiProviderAiClient.forTesting(
            secrets = mapOf(
                SecretVault.KEY_GITHUB_OAUTH_TOKEN to "gho_test_token",
                SecretVault.KEY_OPENAI_API_KEY to "sk-test-token"
            ),
            okHttpClient = okHttp
        )
        val engine = AgentEngine(
            multiProviderAiClient = aiClient,
            workspaceFileManager = wfm,
            executionRuntimeManager = runtime
        )
        return Triple(engine, wfm, runtime)
    }

    @Test
    fun `1_toolPermissionGateClassifiesTiersAndEvaluatesAllModes`() {
        assertEquals(ToolTier.READ_ONLY, ToolPermissionGate.classifyTier("read_file"))
        assertEquals(ToolTier.READ_ONLY, ToolPermissionGate.classifyTier("get_build_logs"))
        assertEquals(ToolTier.SAFE_EDIT, ToolPermissionGate.classifyTier("patch_file"))
        assertEquals(ToolTier.SAFE_EDIT, ToolPermissionGate.classifyTier("update_plan"))
        assertEquals(ToolTier.DESTRUCTIVE_OR_WIDE, ToolPermissionGate.classifyTier("delete_file"))
        assertEquals(ToolTier.DESTRUCTIVE_OR_WIDE, ToolPermissionGate.classifyTier("replace_in_workspace"))
        assertEquals(ToolTier.DESTRUCTIVE_OR_WIDE, ToolPermissionGate.classifyTier("save_user_memory"))

        val empty = buildJsonObject {}
        val listIssues = buildJsonObject { put("action", "list") }
        val createIssue = buildJsonObject { put("action", "create") }

        // Read-only modes allow READ_ONLY, update_plan, and manage_issues(list)
        for (mode in listOf(CorePermissionMode.PLAN_READ_ONLY, CorePermissionMode.LEARN)) {
            assertEquals(ToolPermissionDecision.Allow, ToolPermissionGate.evaluate("read_file", empty, mode))
            assertEquals(ToolPermissionDecision.Allow, ToolPermissionGate.evaluate("get_build_logs", empty, mode))
            assertEquals(ToolPermissionDecision.Allow, ToolPermissionGate.evaluate("update_plan", empty, mode))
            assertEquals(ToolPermissionDecision.Allow, ToolPermissionGate.evaluate("manage_issues", listIssues, mode))
            assertTrue(ToolPermissionGate.evaluate("patch_file", empty, mode) is ToolPermissionDecision.Deny)
            assertTrue(ToolPermissionGate.evaluate("delete_file", empty, mode) is ToolPermissionDecision.Deny)
            assertTrue(ToolPermissionGate.evaluate("save_user_memory", empty, mode) is ToolPermissionDecision.Deny)
            assertTrue(ToolPermissionGate.evaluate("delete_user_memory", empty, mode) is ToolPermissionDecision.Deny)
            assertTrue(ToolPermissionGate.evaluate("manage_issues", createIssue, mode) is ToolPermissionDecision.Deny)
        }

        // AUTO_EDIT allows safe edits but always confirms destructive/wide/exec/memory-delete tools
        assertEquals(ToolPermissionDecision.Allow, ToolPermissionGate.evaluate("patch_file", empty, CorePermissionMode.AUTO_EDIT))
        assertEquals(ToolPermissionDecision.Allow, ToolPermissionGate.evaluate("propose_edit", empty, CorePermissionMode.AUTO_EDIT))
        assertEquals(ToolPermissionDecision.Allow, ToolPermissionGate.evaluate("save_user_memory", empty, CorePermissionMode.AUTO_EDIT))
        for (tool in listOf(
            "delete_file",
            "replace_in_workspace",
            "restore_checkpoint",
            "delete_user_memory",
            "run_code",
            "run_command",
            "git_commit_and_push",
            "trigger_apk_build",
            "start_web_preview",
            "dispatch_background_job"
        )) {
            assertEquals(
                "Expected AUTO_EDIT to require approval for $tool",
                ToolPermissionDecision.RequireApproval,
                ToolPermissionGate.evaluate(tool, empty, CorePermissionMode.AUTO_EDIT)
            )
        }

        // DEFAULT requires approval for edits and allows save_user_memory
        assertEquals(ToolPermissionDecision.RequireApproval, ToolPermissionGate.evaluate("patch_file", empty, CorePermissionMode.DEFAULT))
        assertEquals(ToolPermissionDecision.Allow, ToolPermissionGate.evaluate("save_user_memory", empty, CorePermissionMode.DEFAULT))
    }

    @Test
    fun `2_readOnlySchemaStrippingRemovesMutationsAndMemoryTools`() {
        val (engine, _, _) = createEngineAndDeps()
        val toolNames = engine.declaredTools(
            includeRunCommand = true,
            includeMemoryTools = true,
            readOnlyLocked = true
        ).map { it.name }.toSet()

        assertTrue(toolNames.contains("read_file"))
        assertTrue(toolNames.contains("get_build_logs"))
        assertTrue(toolNames.contains("update_plan"))
        assertTrue("No stripped tools should be declared in read-only mode", toolNames.intersect(ToolPermissionGate.READ_ONLY_STRIPPED_TOOLS).isEmpty())
        assertFalse(toolNames.contains("save_user_memory"))
        assertFalse(toolNames.contains("delete_user_memory"))
        assertFalse(toolNames.contains("patch_file"))
        assertFalse(toolNames.contains("propose_edit"))
        assertFalse(toolNames.contains("run_command"))
    }

    @Test
    fun `3_executeToolCallCentrallyBlocksMutationsAndMemoryInLearnAndPlanModes`() = runBlocking {
        val ws = newWorkspaceDir("ws_central_gate")
        val (engine, _, _) = createEngineAndDeps()
        val cb = RecordingCallbacks()

        for (mode in listOf(CorePermissionMode.LEARN, CorePermissionMode.PLAN_READ_ONLY)) {
            val saveMemRes = engine.executeToolCall(
                call = GeminiFunctionCall("save_user_memory", buildJsonObject { put("fact", "likes kotlin") }),
                workspaceName = "ws",
                workspacePath = ws.absolutePath,
                permissionMode = mode,
                sessionAllowedCommands = mutableSetOf(),
                inspectedPaths = mutableSetOf(),
                callbacks = cb
            )
            assertEquals("blocked", saveMemRes["status"]?.jsonPrimitive?.contentOrNull)

            val delMemRes = engine.executeToolCall(
                call = GeminiFunctionCall("delete_user_memory", buildJsonObject { put("query", "kotlin") }),
                workspaceName = "ws",
                workspacePath = ws.absolutePath,
                permissionMode = mode,
                sessionAllowedCommands = mutableSetOf(),
                inspectedPaths = mutableSetOf(),
                callbacks = cb
            )
            assertEquals("blocked", delMemRes["status"]?.jsonPrimitive?.contentOrNull)

            val patchRes = engine.executeToolCall(
                call = GeminiFunctionCall(
                    "patch_file",
                    buildJsonObject {
                        put("relativePath", "App.kt")
                        put("oldString", "a")
                        put("newString", "b")
                    }
                ),
                workspaceName = "ws",
                workspacePath = ws.absolutePath,
                permissionMode = mode,
                sessionAllowedCommands = mutableSetOf(),
                inspectedPaths = mutableSetOf("App.kt"),
                callbacks = cb
            )
            assertEquals("blocked", patchRes["status"]?.jsonPrimitive?.contentOrNull)
            assertEquals("App.kt", patchRes["relativePath"]?.jsonPrimitive?.contentOrNull)
            if (mode == CorePermissionMode.LEARN) {
                assertEquals(
                    AgentEngineDefaults.LEARN_MODE_READ_ONLY_REASON,
                    patchRes["reason"]?.jsonPrimitive?.contentOrNull
                )
            }
        }
    }

    @Test
    fun `4_updatePlanReducerPreservesLabelsOnPartialPatchAndParsesFailedStatus`() {
        val (_, wfm, _) = createEngineAndDeps()
        val tools = AgentWorkspaceTools(wfm)
        val cb = RecordingCallbacks()

        // Step 1: full plan creation
        val initRes = tools.handleUpdatePlan(
            args = buildJsonObject {
                put(
                    "steps",
                    buildJsonArray {
                        add(buildJsonObject { put("id", "1"); put("label", "Inspect code"); put("status", "in_progress") })
                        add(buildJsonObject { put("id", "2"); put("label", "Patch bug"); put("status", "pending") })
                        add(buildJsonObject { put("id", "3"); put("label", "Verify fix"); put("status", "pending") })
                    }
                )
            },
            callbacks = cb
        )
        assertEquals("ok", initRes["status"]?.jsonPrimitive?.contentOrNull)
        val initialPlan = cb.planSnapshots.last()
        assertEquals(3, initialPlan.size)

        // Step 2: partial patch [{id, status}] without label preserves existing labels and supports 'failed'
        val patchRes = tools.handleUpdatePlan(
            args = buildJsonObject {
                put(
                    "steps",
                    buildJsonArray {
                        add(buildJsonObject { put("id", "1"); put("status", "completed") })
                        add(buildJsonObject { put("id", "2"); put("status", "failed") })
                    }
                )
            },
            callbacks = cb,
            existingSteps = initialPlan
        )
        assertEquals("ok", patchRes["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals(1, patchRes["completedSteps"]?.jsonPrimitive?.intOrNull)

        val updated = cb.planSnapshots.last()
        assertEquals(3, updated.size)
        assertEquals("Inspect code", updated[0].label)
        assertEquals(PlanStepStatus.COMPLETED, updated[0].status)
        assertEquals("Patch bug", updated[1].label)
        assertEquals(PlanStepStatus.FAILED, updated[1].status)
        assertEquals("Verify fix", updated[2].label)
        assertEquals(PlanStepStatus.PENDING, updated[2].status)
    }

    @Test
    fun `5_updatePlanNudgeFiresOnceAndReconcilesOnCleanAndFailureExit`() = runBlocking {
        val ws = newWorkspaceDir("ws_plan_nudge")
        File(ws, "a.kt").writeText("fun a() = 1\n")
        File(ws, "b.kt").writeText("fun b() = 2\n")

        val captured = mutableListOf<JsonObject>()
        val (engine, _, _) = createEngineAndDeps(
            sseScript = listOf(
                sseToolCall(
                    "p1",
                    "update_plan",
                    """{"steps":[{"id":"1","label":"Edit files","status":"in_progress"},{"id":"2","label":"Verify","status":"pending"}]}"""
                ),
                sseToolCall("e1", "propose_edit", """{"relativePath":"a.kt","proposedContent":"fun a() = 10\n"}"""),
                sseToolCall("e2", "propose_edit", """{"relativePath":"b.kt","proposedContent":"fun b() = 20\n"}"""),
                sseToolCall("d1", "get_diagnostics", """{"path":"a.kt"}"""),
                sseText("All done.")
            ),
            capturedRequests = captured
        )
        val cb = RecordingCallbacks()
        engine.runAgentTurn(
            provider = AiProvider.OPENAI,
            modelId = "gpt-4.1",
            workspaceName = "ws",
            workspacePath = ws.absolutePath,
            activeFilePath = "a.kt",
            attachedFilePaths = listOf("b.kt"),
            permissionMode = CorePermissionMode.AUTO_EDIT,
            conversationHistory = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Update a.kt and b.kt")))
            ),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = cb
        )

        // Verify the 1-time plan progress nudge was emitted in tool output hint after >= 2 mutating calls with 0 completed
        val sawNudge = captured.any { req ->
            req["messages"]?.jsonArray.orEmpty().any { msg ->
                msg.jsonObject["role"]?.jsonPrimitive?.contentOrNull == "tool" &&
                    msg.jsonObject["content"]?.jsonPrimitive?.contentOrNull?.contains("Plan progress reminder: call update_plan") == true
            }
        }
        assertTrue("Expected 1-time update_plan progress nudge after 2 mutating calls", sawNudge)

        // Clean exit after diagnostics should reconcile lingering IN_PROGRESS -> COMPLETED
        val finalPlan = cb.planSnapshots.last()
        assertEquals(PlanStepStatus.COMPLETED, finalPlan.first { it.id == "1" }.status)
    }

    @Test
    fun `6_circuitBreakerReconcilesInProgressPlanStepToFailed`() = runBlocking {
        val ws = newWorkspaceDir("ws_plan_failed_reconcile")
        File(ws, "App.kt").writeText("fun main() {}\n")

        val (engine, _, _) = createEngineAndDeps(
            sseScript = listOf(
                sseToolCall("p1", "update_plan", """{"steps":[{"id":"1","label":"Check app","status":"in_progress"}]}"""),
                sseToolCall("r1", "read_file", """{"relativePath":"App.kt"}"""),
                sseToolCall("r2", "read_file", """{"relativePath":"./App.kt"}"""),
                sseToolCall("r3", "read_file", """{"relativePath":"App.kt"}"""),
                sseToolCall("r4", "read_file", """{"relativePath":"App.kt"}"""),
                sseText("Stopped due to loop.")
            )
        )
        val cb = RecordingCallbacks()
        engine.runAgentTurn(
            provider = AiProvider.OPENAI,
            modelId = "gpt-4.1",
            workspaceName = "ws",
            workspacePath = ws.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            conversationHistory = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Inspect App.kt")))
            ),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = cb
        )

        val finalPlan = cb.planSnapshots.last()
        assertEquals(PlanStepStatus.FAILED, finalPlan.first { it.id == "1" }.status)
    }

    @Test
    fun `7_additiveToolIntentRouterUnionsCoreAndDomainToolsOnCompoundPrompt`() {
        val prompt = "check git status and fix the crash"
        val intents = ToolIntentRouter.classifyAdditive(prompt)
        assertTrue(ToolIntent.GIT_OPS in intents)

        val (engine, _, _) = createEngineAndDeps()
        val toolNames = engine.declaredTools(
            includeRunCommand = false,
            intent = ToolIntentRouter.classify(prompt),
            additionalIntents = intents
        ).map { it.name }.toSet()

        // Protected Core Set stays available even on GIT_OPS prompt
        assertTrue(toolNames.contains("read_file"))
        assertTrue(toolNames.contains("read_files"))
        assertTrue(toolNames.contains("patch_file"))
        assertTrue(toolNames.contains("propose_edit"))
        assertTrue(toolNames.contains("list_files"))
        assertTrue(toolNames.contains("search_files"))
        assertTrue(toolNames.contains("get_diagnostics"))
        // Domain tools unioned on top
        assertTrue(toolNames.contains("git_status"))
        assertTrue(toolNames.contains("git_diff"))
        assertTrue(toolNames.contains("git_commit_and_push"))
    }

    @Test
    fun `8_richUiFormattingStrippedForCodingPromptsAndKeptForLearnOrVisualPrompts`() {
        assertFalse(ToolIntentRouter.wantsRichVisualFormatting("Fix the NullPointerException in Main.kt", CorePermissionMode.AUTO_EDIT))
        assertTrue(ToolIntentRouter.wantsRichVisualFormatting("Fix the NullPointerException in Main.kt", CorePermissionMode.LEARN))
        assertTrue(ToolIntentRouter.wantsRichVisualFormatting("Draw a mermaid flowchart of the auth flow", CorePermissionMode.AUTO_EDIT))
        assertTrue(ToolIntentRouter.wantsRichVisualFormatting("Explain how binary search works", CorePermissionMode.DEFAULT))

        val (_, wfm, runtime) = createEngineAndDeps()
        val pb = AgentPromptBuilder(wfm, runtime)
        val codingPrompt = pb.buildSystemPrompt(
            workspaceName = "ws",
            permissionMode = CorePermissionMode.AUTO_EDIT,
            includeRichUiFormatting = false
        )
        val visualPrompt = pb.buildSystemPrompt(
            workspaceName = "ws",
            permissionMode = CorePermissionMode.AUTO_EDIT,
            includeRichUiFormatting = true
        )
        assertFalse(codingPrompt.contains("NEVER draw ASCII art diagrams"))
        assertTrue(visualPrompt.contains("NEVER draw ASCII art diagrams"))
    }

    @Test
    fun `9_activeFilePreSeedCentersOnCursorAndSkipsMinifiedFiles`() = runBlocking {
        val ws = newWorkspaceDir("ws_preseed")
        val longContent = (1..300).joinToString("\n") { "val line_$it = $it" }
        File(ws, "LongFile.kt").writeText(longContent)
        val minified = (1..3).joinToString("\n") { "a".repeat(260) }
        File(ws, "bundle.min.js").writeText(minified)

        val (_, wfm, runtime) = createEngineAndDeps()
        val pb = AgentPromptBuilder(wfm, runtime)

        val snippet = pb.loadCompactActiveFileSnippet(
            workspacePath = ws.absolutePath,
            activeFilePath = "LongFile.kt",
            cursorLine = 200
        )
        assertNotNull(snippet)
        assertTrue(snippet!!.contains("lines 110-289 of 300"))
        assertTrue(snippet.contains("val line_200 = 200"))

        val skippedMinified = pb.loadCompactActiveFileSnippet(
            workspacePath = ws.absolutePath,
            activeFilePath = "bundle.min.js"
        )
        assertNull(skippedMinified)
    }

    @Test
    fun `10_collectTopWorkspaceFilesEnforcesDepthCapEntriesCapAndCacheInvalidation`() = runBlocking {
        val ws = newWorkspaceDir("ws_tree_cache")
        // Create deep file at depth 5 (beyond maxDepth=4)
        File(ws, "a/b/c/d/e/deep.txt").apply {
            parentFile?.mkdirs()
            writeText("too deep")
        }
        // Create 95 files at root (exceeds maxEntries=80)
        for (i in 1..95) {
            File(ws, "file_%03d.txt".format(i)).writeText("ok")
        }

        val (_, wfm, _) = createEngineAndDeps()
        val tools = AgentWorkspaceTools(wfm)
        val t0 = 1_000_000L
        val first = tools.collectTopWorkspaceFiles(ws.absolutePath, nowMs = t0)
        assertEquals(80, first.size)
        assertFalse(first.any { it.contains("deep.txt") })

        // Add a new file inside TTL window -> cache hit returns old list
        File(ws, "000_new.txt").writeText("new")
        val cached = tools.collectTopWorkspaceFiles(ws.absolutePath, nowMs = t0 + 5_000L)
        assertFalse(cached.contains("000_new.txt"))

        // Invalidate cache -> new file appears
        tools.invalidateWorkspaceTreeCache(ws.absolutePath)
        val refreshed = tools.collectTopWorkspaceFiles(ws.absolutePath, nowMs = t0 + 6_000L)
        assertTrue(refreshed.contains("000_new.txt"))
    }

    @Test
    fun `11_turnScopedCheckpointsCoalescePinExemptAndWarnOnOversizedFile`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ws = newWorkspaceDir("ws_turn_chk")
        val f1 = File(ws, "one.txt").apply { writeText("v0_one") }
        val f2 = File(ws, "two.txt").apply { writeText("v0_two") }
        val huge = File(ws, "huge.bin").apply { writeBytes(ByteArray((2 * 1024 * 1024) + 128)) }

        val dao = FakeCheckpointDao()
        val wfm = WorkspaceFileManager(context)
        val mgr = WorkspaceCheckpointManager(context, dao, wfm)
        val projectId = "proj_turn_${System.nanoTime()}"

        // Turn starts: capture f1 + oversized huge.bin
        val base1 = mgr.captureOrExtendTurnBaseline(
            projectId = projectId,
            workspacePath = ws.absolutePath,
            turnId = "turn_A",
            label = "Turn baseline",
            relativePaths = listOf(f1.name, huge.name)
        ).getOrThrow()
        assertNotNull(base1.skippedFilesWarning)
        assertTrue(base1.skippedFilesWarning!!.contains("huge.bin"))
        assertEquals(listOf("one.txt"), base1.touchedFiles)

        // Mutate f1 and extend baseline with f1 + f2 -> must coalesce into SAME checkpoint ID and preserve v0_one!
        f1.writeText("v1_one")
        val base2 = mgr.captureOrExtendTurnBaseline(
            projectId = projectId,
            workspacePath = ws.absolutePath,
            turnId = "turn_A",
            label = "Turn baseline",
            relativePaths = listOf(f1.name, f2.name)
        ).getOrThrow()
        assertEquals(base1.id, base2.id)
        assertEquals(listOf("one.txt", "two.txt"), base2.touchedFiles)
        f2.writeText("v1_two")

        // Create 12 more standalone checkpoints while turn_A is pinned -> turn_A baseline must NOT be evicted
        repeat(12) { idx ->
            mgr.captureBeforeMutation(
                projectId = projectId,
                workspacePath = ws.absolutePath,
                label = "other_$idx",
                relativePaths = listOf(f1.name)
            ).getOrThrow()
        }
        assertNotNull("Pinned turn baseline must survive FIFO eviction", dao.getById(base1.id))

        // Restore verifies original v0_one and v0_two bytes were kept immutable
        mgr.restoreCheckpoint(base1.id, ws.absolutePath, projectId).getOrThrow()
        assertEquals("v0_one", f1.readText())
        assertEquals("v0_two", f2.readText())

        // Release pin -> overflow pruning removes oldest unpinned checkpoint (now base1.id)
        mgr.releaseTurnPin(projectId, "turn_A")
        assertEquals(WorkspaceCheckpointManager.MAX_CHECKPOINTS_PER_PROJECT, dao.getByProjectOnce(projectId).size)
        mgr.deleteProjectCheckpoints(projectId)
        Unit
    }

    @Test
    fun `12_unifiedDiffNormalizesCrlfAndPreservesOriginalLineEndings`() = runBlocking {
        val diff = UnifiedDiffEngine.generateDiff("a\r\nb\r\nc\r\n", "a\nb\nc\n")
        assertFalse("CRLF vs LF only must not produce spurious diff lines", diff.hasChanges)

        val ws = newWorkspaceDir("ws_crlf")
        val file = File(ws, "win.txt").apply { writeBytes("alpha\r\nbeta\r\n".toByteArray(Charsets.UTF_8)) }
        val hash = UnifiedDiffEngine.sha256Hex(file)
        val res = UnifiedDiffEngine.applyPatchSafely(
            file = file,
            expectedOriginalHash = hash,
            proposedContent = "alpha\ngamma\n",
            expectedExisted = true
        )
        assertTrue(res is PatchApplyResult.Applied)
        assertEquals("alpha\r\ngamma\r\n", file.readText(Charsets.UTF_8))
    }

    @Test
    fun `13_readFilesParallelAndShellInterceptionsAndBuildLogsReadOnly`() = runBlocking {
        val ws = newWorkspaceDir("ws_batch_read")
        val names = (1..6).map { "f$it.kt" }
        names.forEachIndexed { idx, name -> File(ws, name).writeText("val v$idx = $idx\n") }

        val (_, wfm, _) = createEngineAndDeps()
        val tools = AgentWorkspaceTools(wfm)
        val res = tools.handleReadFiles(
            args = buildJsonObject {
                put("relativePaths", JsonArray(names.map { JsonPrimitive(it) }))
            },
            workspacePath = ws.absolutePath,
            inspectedPaths = mutableSetOf(),
            callbacks = RecordingCallbacks()
        )
        assertEquals("ok", res["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals(6, res["succeededCount"]?.jsonPrimitive?.intOrNull)

        // mv hint uses oldRelativePath / newRelativePath
        val mvIntercept = ToolIntentRouter.interceptShellCommand("mv Old.kt New.kt", "ws", ws.absolutePath)
        assertNotNull(mvIntercept)
        assertEquals("rename_file", mvIntercept!!.recommendedTool)
        assertTrue(mvIntercept.errorMessage.contains("oldRelativePath"))
        assertTrue(mvIntercept.errorMessage.contains("newRelativePath"))

        // sed -i and cp intercepted
        val sedIntercept = ToolIntentRouter.interceptShellCommand("sed -i 's/foo/bar/g' App.kt", "ws", ws.absolutePath)
        assertNotNull(sedIntercept)
        assertEquals("patch_file", sedIntercept!!.recommendedTool)

        val cpIntercept = ToolIntentRouter.interceptShellCommand("cp A.kt B.kt", "ws", ws.absolutePath)
        assertNotNull(cpIntercept)
        assertEquals("propose_edit", cpIntercept!!.recommendedTool)

        // get_build_logs is in READ_ONLY_TOOLS
        assertTrue(AgentEngineDefaults.READ_ONLY_TOOLS.contains(AgentEngineDefaults.TOOL_GET_BUILD_LOGS))
    }
}
