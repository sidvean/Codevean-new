package com.sidvean.codevean.feature.core

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiFunctionCall
import com.sidvean.codevean.core.data.remote.GeminiFunctionResponse
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.feature.core.engine.AgentEngineDefaults
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AgentEngineRunTurnTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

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

    @org.junit.After
    fun tearDown() {
        createdWorkspaces.forEach { runCatching { it.deleteRecursively() } }
        createdWorkspaces.clear()
    }

    private class ScriptedCallbacks : AgentGateCallbacks {
        val traceSteps = mutableListOf<AgentTraceStep>()
        val textDeltas = mutableListOf<String>()
        val patchedPaths = mutableListOf<String>()
        override fun onTextDelta(accumulatedText: String) {
            textDeltas += accumulatedText
        }
        override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) {}
        override fun onReadActivity(inspectedPaths: List<String>) {}
        override fun onTraceStepAdded(step: AgentTraceStep) {
            traceSteps += step
        }
        override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) {}
        override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision =
            WriteGateDecision.Accept()
        override fun onWriteResolved(
            writeGateId: String,
            status: WriteGateStatus,
            updatedProposedContent: String?,
            message: String
        ) {}
        override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision =
            ExecuteGateDecision.RUN_ONCE
        override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) {}
        override suspend fun onWorkspaceFilePatched(relativePath: String) {
            patchedPaths += relativePath
        }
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

    private fun createScriptedEngine(
        sseScript: List<String>,
        capturedRequests: MutableList<JsonObject> = mutableListOf()
    ): AgentEngine {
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
        val turnIdx = AtomicInteger(0)
        val okHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req: Request = chain.request()
                val bodyBuf = Buffer()
                req.body?.writeTo(bodyBuf)
                val bodyStr = bodyBuf.readUtf8()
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
            okHttpClient = okHttpClient
        )
        return AgentEngine(
            multiProviderAiClient = aiClient,
            workspaceFileManager = workspaceFileManager,
            executionRuntimeManager = runtimeManager
        )
    }

    private fun extractToolResponses(req: JsonObject): List<JsonObject> {
        val msgs = req["messages"]?.jsonArray ?: return emptyList()
        return msgs.mapNotNull { el ->
            val obj = el.jsonObject
            if (obj["role"]?.jsonPrimitive?.contentOrNull == "tool") {
                val contentStr = obj["content"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                runCatching { json.parseToJsonElement(contentStr).jsonObject }.getOrNull()
            } else {
                null
            }
        }
    }

    @Test
    fun `1_threeConsecutiveCachedReadsTripCircuitBreakerAndForceSynthesisTurn`() = runBlocking {
        val ws = newWorkspaceDir("ws_breaker_reads")
        File(ws, "App.kt").writeText("fun main() = println(\"hello\")\n")

        val captured = mutableListOf<JsonObject>()
        val engine = createScriptedEngine(
            sseScript = listOf(
                sseToolCall("c1", "read_file", """{"relativePath":"App.kt"}"""),
                sseToolCall("c2", "read_file", """{"relativePath":"./App.kt"}"""),
                sseToolCall("c3", "read_files", """{"relativePaths":["App.kt"]}"""),
                sseToolCall("c4", "read_file", """{"relativePath":"App.kt"}"""),
                sseText("Circuit breaker summary complete.")
            ),
            capturedRequests = captured
        )

        val result = engine.runAgentTurn(
            provider = AiProvider.OPENAI,
            modelId = "gpt-4.1",
            workspaceName = "ws",
            workspacePath = ws.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            conversationHistory = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Check App.kt")))
            ),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = ScriptedCallbacks()
        )

        assertEquals(5, captured.size)
        // 5th request (synthesis turn after 3rd duplicate read) must have zero tools
        val finalTools = captured[4]["tools"]?.jsonArray ?: JsonArray(emptyList())
        assertTrue("Expected tools stripped on circuit-breaker synthesis turn", finalTools.isEmpty())
        assertTrue(result.finalText.contains("Circuit breaker summary complete."))
        assertFalse(result.reachedMaxToolTurns)

        // Verify progressive loop warnings sent back to model
        val toolResponses = extractToolResponses(captured[4])
        assertTrue(toolResponses.any { it["hint"]?.jsonPrimitive?.contentOrNull?.contains("Already in context") == true })
        assertTrue(toolResponses.any { it["hint"]?.jsonPrimitive?.contentOrNull?.contains("LOOP_WARNING") == true })
    }

    @Test
    fun `2_writingIndexHtmlDoesNotEvictMainJavaFromReadCache`() = runBlocking {
        val ws = newWorkspaceDir("ws_selective_invalidation")
        val mainJavaContent = (1..21).joinToString("\n") { "    int line$it = $it;" }
        File(ws, "Main.java").writeText("class Main {\n$mainJavaContent\n}\n")

        val captured = mutableListOf<JsonObject>()
        val engine = createScriptedEngine(
            sseScript = listOf(
                sseToolCall("c1", "read_file", """{"relativePath":"Main.java"}"""),
                sseToolCall(
                    "c2",
                    "propose_edit",
                    """{"relativePath":"index.html","proposedContent":"<!doctype html><html><body>new</body></html>\n"}"""
                ),
                // Re-reading Main.java after writing index.html MUST hit the read cache
                sseToolCall("c3", "read_file", """{"relativePath":"Main.java"}"""),
                sseText("Updated index.html; Main.java remained cached.")
            ),
            capturedRequests = captured
        )

        engine.runAgentTurn(
            provider = AiProvider.OPENAI,
            modelId = "gpt-4.1",
            workspaceName = "ws",
            workspacePath = ws.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            conversationHistory = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Update index.html")))
            ),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = ScriptedCallbacks()
        )

        val responses = extractToolResponses(captured[3])
        assertEquals(3, responses.size)
        assertEquals("ok", responses[0]["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("applied", responses[1]["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals(
            "Main.java must stay cached after editing unrelated index.html",
            "cached",
            responses[2]["status"]?.jsonPrimitive?.contentOrNull
        )
    }

    @Test
    fun `3_smallFilesSurviveRound7CompactionWithoutStripping`() {
        val workingContents = mutableListOf<GeminiContent>()
        val indices = mutableListOf<Int>()
        val smallJava = (1..21).joinToString("\n") { "int x$it = $it;" }
        val bigFile = (1..120).joinToString("\n") { "val veryLongLine_$it = \"${"x".repeat(40)}\";" }

        for (round in 0 until 7) {
            val resp = when (round) {
                0 -> buildJsonObject {
                    put("status", "ok")
                    put("relativePath", "Main.java")
                    put("totalLines", 21)
                    put("includedLines", 21)
                    put("content", smallJava)
                }
                1 -> buildJsonObject {
                    put("status", "ok")
                    put("relativePath", "Big.kt")
                    put("totalLines", 120)
                    put("includedLines", 120)
                    put("content", bigFile)
                }
                else -> buildJsonObject {
                    put("status", "ok")
                    put("relativePath", "recent$round.kt")
                    put("totalLines", 10)
                    put("includedLines", 10)
                    put("content", "fun r$round() {}")
                }
            }
            workingContents += GeminiContent(
                role = "user",
                parts = listOf(GeminiPart(functionResponse = GeminiFunctionResponse("read_file", resp)))
            )
            indices += workingContents.lastIndex
        }

        val compactedRounds = AgentEngine.compactStaleToolResponsesInPlace(workingContents, indices)

        // Round 0 (small 21-line Main.java) MUST survive compaction untouched and NOT be in compactedRounds
        val r0 = workingContents[0].parts.first().functionResponse!!.response
        assertEquals("ok", r0["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals(smallJava, r0["content"]?.jsonPrimitive?.contentOrNull)
        assertFalse(0 in compactedRounds)

        // Round 1 (large 120-line Big.kt) MUST be compacted and marked in compactedRounds
        val r1 = workingContents[1].parts.first().functionResponse!!.response
        assertEquals("compacted", r1["status"]?.jsonPrimitive?.contentOrNull)
        assertFalse(r1.containsKey("content"))
        assertTrue(1 in compactedRounds)
    }

    @Test
    fun `4_failedRunCodeAndDiagnosticsWithErrorsDoNotMarkVerifiedAfterLastEdit`() = runBlocking {
        val ws = newWorkspaceDir("ws_strict_verify")
        // Intentionally introduce a syntax error (unclosed brace) in broken.kt
        File(ws, "broken.kt").writeText("fun ok() {\n}\n")

        val captured = mutableListOf<JsonObject>()
        val engine = createScriptedEngine(
            sseScript = listOf(
                sseToolCall("c1", "read_file", """{"relativePath":"broken.kt"}"""),
                sseToolCall(
                    "c2",
                    "propose_edit",
                    """{"relativePath":"broken.kt","proposedContent":"fun broken() {\n    println(1\n"}"""
                ),
                // Failing run_code (unsupported/runtime_error) MUST NOT mark verified
                sseToolCall("c3", "run_code", """{"filePath":"broken.kt"}"""),
                // Diagnostics reports errorCount > 0 -> MUST NOT mark verified
                sseToolCall("c4", "get_diagnostics", """{"path":"broken.kt"}"""),
                // Model tries to stop -> strict auto-verify gate MUST trigger feedback prompt!
                sseText("Finished editing."),
                sseToolCall(
                    "c5",
                    "propose_edit",
                    """{"relativePath":"broken.kt","proposedContent":"fun broken() {\n    println(1)\n}\n"}"""
                ),
                sseText("Fixed broken.kt cleanly.")
            ),
            capturedRequests = captured
        )

        val result = engine.runAgentTurn(
            provider = AiProvider.OPENAI,
            modelId = "gpt-4.1",
            workspaceName = "ws",
            workspacePath = ws.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            conversationHistory = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Edit broken.kt")))
            ),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = ScriptedCallbacks()
        )

        // Because neither failed run_code nor errorCount > 0 diagnostics marked verified,
        // auto-verify MUST have pushed feedback and caused turn 6 (index 5) to execute!
        assertTrue(
            "Expected auto-verify feedback turn after unverified broken edit (saw ${captured.size} calls)",
            captured.size >= 6
        )
        assertTrue(result.finalText.contains("Fixed broken.kt cleanly."))
    }

    @Test
    fun `5_malformedToolCallJsonReturnsRecoverableErrorInsteadOfCrashing`() = runBlocking {
        val ws = newWorkspaceDir("ws_malformed_json")
        File(ws, "App.kt").writeText("fun app() {}\n")

        val captured = mutableListOf<JsonObject>()
        val engine = createScriptedEngine(
            sseScript = listOf(
                // Truncated invalid JSON in tool call arguments
                sseToolCall("c1", "patch_file", """{"relativePath":"App.kt","old_string":"broken"""),
                sseText("Recovered after retrying with valid arguments.")
            ),
            capturedRequests = captured
        )

        val result = engine.runAgentTurn(
            provider = AiProvider.CODEVEAN_CLOUD,
            modelId = "auto",
            workspaceName = "ws",
            workspacePath = ws.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            conversationHistory = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Patch App.kt")))
            ),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = ScriptedCallbacks()
        )

        assertEquals(2, captured.size)
        val responses = extractToolResponses(captured[1])
        assertEquals(1, responses.size)
        assertEquals("error", responses[0]["status"]?.jsonPrimitive?.contentOrNull)
        assertEquals("malformed_tool_args", responses[0]["code"]?.jsonPrimitive?.contentOrNull)
        assertEquals("true", responses[0]["recoverable"]?.jsonPrimitive?.contentOrNull)
        assertTrue(result.finalText.contains("Recovered"))
    }

    @Test
    fun `6_continueAgentTurnPreservesInspectedPathsSoPatchFileSucceedsWithoutReRead`() = runBlocking {
        val ws = newWorkspaceDir("ws_continuation")
        File(ws, "App.kt").writeText("fun greet(): String {\n    return \"hi\"\n}\n")

        val continuation = TurnContinuationState(
            inspectedPaths = setOf("App.kt"),
            modifiedPaths = emptySet(),
            activePlanSteps = listOf(
                CorePlanStep(id = "1", label = "Update greet()", status = PlanStepStatus.IN_PROGRESS)
            ),
            recentToolSummaries = listOf("read_file(App.kt): ok")
        )

        val captured = mutableListOf<JsonObject>()
        val engine = createScriptedEngine(
            sseScript = listOf(
                sseToolCall(
                    "c1",
                    "patch_file",
                    """{"relativePath":"App.kt","oldString":"return \"hi\"","newString":"return \"hello\""}"""
                ),
                sseText("Patched App.kt without re-reading.")
            ),
            capturedRequests = captured
        )

        val result = engine.runAgentTurn(
            provider = AiProvider.OPENAI,
            modelId = "gpt-4.1",
            workspaceName = "ws",
            workspacePath = ws.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            conversationHistory = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = CoreContextPromptBuilder.CONTINUE_AGENT_TURN_PROMPT)))
            ),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = ScriptedCallbacks(),
            initialContinuationState = continuation
        )

        val patchResp = extractToolResponses(captured[1]).firstOrNull()
        assertNotNull(patchResp)
        assertEquals("applied", patchResp!!["status"]?.jsonPrimitive?.contentOrNull)
        assertTrue(File(ws, "App.kt").readText().contains("return \"hello\""))
        assertTrue(result.continuationState?.modifiedPaths?.contains("App.kt") == true)
    }

    @Test
    fun `7_windUpTurnStripsToolsCleanlyAndPreservesPureFunctionResponsePairing`() = runBlocking {
        val ws = newWorkspaceDir("ws_windup")
        for (i in 0 until 10) {
            File(ws, "f$i.kt").writeText("fun f$i() = $i\n")
        }

        val script = (0 until 7).map { i ->
            sseToolCall("c$i", "read_file", """{"relativePath":"f$i.kt"}""")
        } + listOf(sseText("Final clean wind-up summary."))

        val captured = mutableListOf<JsonObject>()
        val engine = createScriptedEngine(
            sseScript = script,
            capturedRequests = captured
        )

        val result = engine.runAgentTurn(
            provider = AiProvider.CODEVEAN_CLOUD,
            modelId = "auto",
            workspaceName = "ws",
            workspacePath = ws.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            conversationHistory = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Inspect all files")))
            ),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = ScriptedCallbacks()
        )

        assertEquals(8, captured.size)
        // Final turn (index 7 = maxToolTurns - 1) MUST have empty tools list
        val finalTools = captured[7]["tools"]?.jsonArray ?: JsonArray(emptyList())
        assertTrue("Final wind-up turn must strip tools", finalTools.isEmpty())

        // Verify wind-up nudge was delivered via system message, never polluting tool response messages
        val finalMessages = captured[7]["messages"]?.jsonArray.orEmpty()
        val systemMsg = finalMessages.firstOrNull {
            it.jsonObject["role"]?.jsonPrimitive?.contentOrNull == "system"
        }?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
        assertTrue(systemMsg.contains("Final turn. Tools are disabled"))

        val prevSystemMsg = captured[7]["messages"]?.jsonArray
            ?.filter { it.jsonObject["role"]?.jsonPrimitive?.contentOrNull == "tool" }
            .orEmpty()
        assertTrue(prevSystemMsg.isNotEmpty())
        assertTrue(
            "Tool messages must remain pure JSON without appended wind-up text",
            prevSystemMsg.none {
                it.jsonObject["content"]?.jsonPrimitive?.contentOrNull?.contains("1 tool turn remaining") == true
            }
        )
        assertTrue(result.finalText.contains("Final clean wind-up summary."))
        assertTrue(result.reachedMaxToolTurns)
    }

    @Test
    fun `8_turnCapConstantsCanonicalReadKeySearchPrefixAndProviderBudgets`() {
        assertEquals(40, AgentEngine.MAX_TOOL_TURNS)
        assertEquals(8, AgentEngine.CODEVEAN_CLOUD_MAX_TOOL_TURNS)

        // Canonical ReadKey matches App.kt, ./App.kt, and read_files(["App.kt"])
        val k1 = AgentEngineDefaults.readCacheKeys(
            "read_file",
            buildJsonObject { put("relativePath", "App.kt") }
        ).single()
        val k2 = AgentEngineDefaults.readCacheKeys(
            "read_file",
            buildJsonObject { put("path", ".//App.kt") }
        ).single()
        val k3 = AgentEngineDefaults.readCacheKeys(
            "read_files",
            buildJsonObject {
                put("paths", JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("App.kt"))))
            }
        ).single()
        assertEquals(k1, k2)
        assertEquals(k1, k3)

        // Provider-aware context budgets
        val engine = createScriptedEngine(listOf(sseText("ok")))
        assertEquals(48_000, engine.maxPromptCharBudget(AiProvider.CODEVEAN_CLOUD))
        assertEquals(112_000, engine.maxPromptCharBudget(AiProvider.GITHUB_COPILOT, 64_000))
        assertEquals(240_000, engine.maxPromptCharBudget(AiProvider.GITHUB_COPILOT, 128_000))
        assertEquals(448_000, engine.maxPromptCharBudget(AiProvider.OPENAI, 200_000))
        assertEquals(560_000, engine.maxPromptCharBudget(AiProvider.GEMINI, 1_048_576))
    }
}
