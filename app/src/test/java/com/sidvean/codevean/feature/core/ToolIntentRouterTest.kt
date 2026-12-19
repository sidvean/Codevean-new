package com.sidvean.codevean.feature.core

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.local.IssueDao
import com.sidvean.codevean.core.data.local.IssueEntity
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GeminiApiClient
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiFunctionCall
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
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
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ToolIntentRouterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createAgentEngine(
        gitHubApiClient: GitHubApiClient? = null,
        baselineFilesDir: File? = null,
        issueDao: IssueDao? = null
    ): AgentEngine {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = SecretVault(context)
        val workspaceFileManager = WorkspaceFileManager(context)
        val effectiveGitHubClient = gitHubApiClient ?: GitHubApiClient(secretVault = vault)
        val settingsRepository = SettingsRepository(context)
        val runtimeManager = ExecutionRuntimeManager(
            context = context,
            gitHubApiClient = effectiveGitHubClient,
            workspaceFileManager = workspaceFileManager,
            secretVault = vault,
            settingsRepository = settingsRepository
        )
        return AgentEngine(
            multiProviderAiClient = MultiProviderAiClient(
                secretVault = vault,
                geminiApiClient = GeminiApiClient(secretVault = vault)
            ),
            workspaceFileManager = workspaceFileManager,
            executionRuntimeManager = runtimeManager,
            gitHubApiClient = effectiveGitHubClient,
            baselineFilesDir = baselineFilesDir,
            issueDao = issueDao
        )
    }

    @Test
    fun `classify maps user prompts to deterministic ToolIntent values`() {
        assertEquals(ToolIntent.RENAME_PROJECT, ToolIntentRouter.classify("name this project Nova"))
        assertEquals(ToolIntent.RENAME_PROJECT, ToolIntentRouter.classify("Please rename project to Atlas"))
        assertEquals(ToolIntent.RENAME_PROJECT, ToolIntentRouter.classify("change the workspace name to Orbit"))
        assertEquals(ToolIntent.GENERAL, ToolIntentRouter.classify("rename Main.kt to App.kt"))

        assertEquals(ToolIntent.CREATE_DIRECTORY, ToolIntentRouter.classify("create a folder src/models"))
        assertEquals(ToolIntent.CREATE_DIRECTORY, ToolIntentRouter.classify("make a new directory assets/icons"))
        assertEquals(
            ToolIntent.GENERAL,
            ToolIntentRouter.classify("create a folder src and write src/main.py")
        )

        assertEquals(ToolIntent.DIAGNOSTICS_FIX, ToolIntentRouter.classify("check for syntax errors in main.c"))
        assertEquals(ToolIntent.DIAGNOSTICS_FIX, ToolIntentRouter.classify("fix the compile errors in App.kt"))

        assertEquals(ToolIntent.SEARCH_CODE, ToolIntentRouter.classify("find all usages of AuthRepository"))
        assertEquals(ToolIntent.SEARCH_CODE, ToolIntentRouter.classify("where is TokenManager defined?"))
        assertEquals(
            ToolIntent.GENERAL,
            ToolIntentRouter.classify("find AuthRepository and refactor its login method")
        )

        assertEquals(ToolIntent.CHECKPOINT_OP, ToolIntentRouter.classify("list checkpoints"))
        assertEquals(ToolIntent.CHECKPOINT_OP, ToolIntentRouter.classify("undo last changes"))
        assertEquals(ToolIntent.CHECKPOINT_OP, ToolIntentRouter.classify("restore previous snapshot"))

        assertEquals(ToolIntent.RUN_CODE, ToolIntentRouter.classify("run main.py"))
        assertEquals(ToolIntent.RUN_CODE, ToolIntentRouter.classify("open web preview"))

        assertEquals(ToolIntent.GENERAL, ToolIntentRouter.classify("explain how Kotlin coroutines work"))
    }

    @Test
    fun `extractLatestUserPrompt ignores attached context XML blocks`() {
        val history = listOf(
            GeminiContent(
                role = "user",
                parts = listOf(
                    GeminiPart(
                        text = """
                        <attached_file path="README.md">
                        Do not rename this project or run mkdir here.
                        </attached_file>
                        <attached_workspace_tree path="." />
                        find all references of SecretVault
                        """.trimIndent()
                    )
                )
            )
        )

        val extracted = ToolIntentRouter.extractLatestUserPrompt(history)
        assertEquals("find all references of SecretVault", extracted)
        assertEquals(ToolIntent.SEARCH_CODE, ToolIntentRouter.classify(extracted))
    }

    @Test
    fun `requestsRawShellExecution only triggers on explicit shell or CLI prompts`() {
        assertTrue(ToolIntentRouter.requestsRawShellExecution("run ./gradlew test in Termux"))
        assertTrue(ToolIntentRouter.requestsRawShellExecution("execute git status in terminal"))
        assertFalse(ToolIntentRouter.requestsRawShellExecution("name this project Nova"))
        assertFalse(ToolIntentRouter.requestsRawShellExecution("run main.py"))
        assertFalse(ToolIntentRouter.requestsRawShellExecution("create a folder src/utils"))
    }

    @Test
    fun `declaredTools filters tool schema by intent and excludes run_command on native intents`() {
        val engine = createAgentEngine()

        val renameTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.RENAME_PROJECT)
            .map { it.name }.toSet()
        assertTrue("rename_project" in renameTools)
        assertTrue("read_file" in renameTools)
        assertTrue("list_files" in renameTools)
        assertFalse("run_command" in renameTools)

        val mkdirTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.CREATE_DIRECTORY)
            .map { it.name }.toSet()
        assertTrue("create_directory" in mkdirTools)
        assertTrue("list_files" in mkdirTools)
        assertTrue("read_file" in mkdirTools)
        assertFalse("run_command" in mkdirTools)

        val searchTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.SEARCH_CODE)
            .map { it.name }.toSet()
        assertTrue("search_files" in searchTools)
        assertTrue("list_files" in searchTools)
        assertTrue("read_file" in searchTools)
        assertFalse("run_command" in searchTools)

        val checkpointTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.CHECKPOINT_OP)
            .map { it.name }.toSet()
        assertTrue("list_checkpoints" in checkpointTools)
        assertTrue("restore_checkpoint" in checkpointTools)
        assertTrue("read_file" in checkpointTools)
        assertFalse("run_command" in checkpointTools)

        val diagTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.DIAGNOSTICS_FIX)
            .map { it.name }.toSet()
        assertTrue("get_diagnostics" in diagTools)
        assertFalse("run_command" in diagTools)

        val runTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.RUN_CODE)
            .map { it.name }.toSet()
        assertTrue("run_code" in runTools)
        assertFalse("run_command" in runTools)

        val generalWithoutShell = engine.declaredTools(includeRunCommand = false, intent = ToolIntent.GENERAL)
            .map { it.name }.toSet()
        assertFalse("run_command" in generalWithoutShell)

        val generalWithShell = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.GENERAL)
            .map { it.name }.toSet()
        assertTrue("run_command" in generalWithShell)
    }

    @Test
    fun `interceptShellCommand reroutes project rename, mkdir, file writes, and allows real CLI commands`() {
        val projectMv = ToolIntentRouter.interceptShellCommand(
            command = "mv ../OldApp ../NovaApp",
            workspaceName = "OldApp",
            workspacePath = "/data/workspaces/OldApp"
        )
        assertNotNull(projectMv)
        assertEquals(AgentEngine.TOOL_RENAME_PROJECT, projectMv!!.recommendedTool)

        val fileMv = ToolIntentRouter.interceptShellCommand(
            command = "mv src/Old.kt src/New.kt",
            workspaceName = "Demo",
            workspacePath = "/data/workspaces/demo_ws"
        )
        assertNotNull(fileMv)
        assertEquals(AgentEngine.TOOL_RENAME_FILE, fileMv!!.recommendedTool)

        val mkdirHit = ToolIntentRouter.interceptShellCommand("mkdir -p src/models")
        assertNotNull(mkdirHit)
        assertEquals(AgentEngine.TOOL_CREATE_DIRECTORY, mkdirHit!!.recommendedTool)

        val echoRedirect = ToolIntentRouter.interceptShellCommand("echo 'hi' > notes.txt")
        assertNotNull(echoRedirect)
        assertEquals(AgentEngine.TOOL_PROPOSE_EDIT, echoRedirect!!.recommendedTool)

        val heredocWrite = ToolIntentRouter.interceptShellCommand("cat <<EOF > main.py\nprint(1)\nEOF")
        assertNotNull(heredocWrite)
        assertEquals(AgentEngine.TOOL_PROPOSE_EDIT, heredocWrite!!.recommendedTool)

        val teeWrite = ToolIntentRouter.interceptShellCommand("printf 'abc' | tee out.txt")
        assertNotNull(teeWrite)
        assertEquals(AgentEngine.TOOL_PROPOSE_EDIT, teeWrite!!.recommendedTool)

        val rmHit = ToolIntentRouter.interceptShellCommand("rm old_file.txt")
        assertNotNull(rmHit)
        assertEquals(AgentEngine.TOOL_DELETE_FILE, rmHit!!.recommendedTool)

        assertNull(ToolIntentRouter.interceptShellCommand("echo hello"))
        assertNull(ToolIntentRouter.interceptShellCommand("./gradlew :app:testDebugUnitTest"))
        assertNull(ToolIntentRouter.interceptShellCommand("git status"))
    }

    @Test
    fun `executeToolCall blocks wrong-tool run_command before approval gate and returns reroute_required`() = runBlocking {
        val workspaceDir = tempFolder.newFolder("OldProject")
        val engine = createAgentEngine()
        var executeApprovalPrompted = false
        val traceSteps = mutableListOf<AgentTraceStep>()

        val callbacks = object : AgentGateCallbacks {
            override fun onTraceStepAdded(step: AgentTraceStep) {
                traceSteps += step
            }
            override fun onTextDelta(accumulatedText: String) = Unit
            override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) = Unit
            override fun onReadActivity(inspectedPaths: List<String>) = Unit
            override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) = Unit
            override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision =
                WriteGateDecision.Accept()
            override fun onWriteResolved(
                writeGateId: String,
                status: WriteGateStatus,
                updatedProposedContent: String?,
                message: String
            ) = Unit
            override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision {
                executeApprovalPrompted = true
                return ExecuteGateDecision.RUN_ONCE
            }
            override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) = Unit
            override suspend fun onWorkspaceFilePatched(relativePath: String) = Unit
        }

        val mvResult = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "run_command",
                args = buildJsonObject {
                    put("command", "mv ../OldProject ../NovaProject")
                    put("reason", "Rename project folder")
                }
            ),
            workspaceName = "OldProject",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            projectId = "proj_1"
        )

        assertFalse("Intercepted shell command must not trigger Execute approval gate", executeApprovalPrompted)
        assertEquals("reroute_required", mvResult["status"]!!.jsonPrimitive.content)
        assertFalse(mvResult["executed"]!!.jsonPrimitive.boolean)
        assertEquals("rename_project", mvResult["recommendedTool"]!!.jsonPrimitive.content)
        assertTrue(mvResult["error"]!!.jsonPrimitive.content.contains("rename_project"))
        assertTrue(traceSteps.any { it is AgentTraceStep.FileOperation && it.path == "Use rename_project" })

        val writeResult = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "run_command",
                args = buildJsonObject {
                    put("command", "echo \"print('hi')\" > main.py")
                }
            ),
            workspaceName = "OldProject",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            projectId = "proj_1"
        )

        assertFalse(executeApprovalPrompted)
        assertEquals("reroute_required", writeResult["status"]!!.jsonPrimitive.content)
        assertEquals("propose_edit", writeResult["recommendedTool"]!!.jsonPrimitive.content)

        val mkdirResult = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "run_command",
                args = buildJsonObject {
                    put("command", "mkdir -p src/components")
                }
            ),
            workspaceName = "OldProject",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            projectId = "proj_1"
        )

        assertFalse(executeApprovalPrompted)
        assertEquals("reroute_required", mkdirResult["status"]!!.jsonPrimitive.content)
        assertEquals("create_directory", mkdirResult["recommendedTool"]!!.jsonPrimitive.content)
    }

    @Test
    fun `ToolIntentRouter classifies GIT_OPS and BUILD_LOGS and filters schemas without run_command`() {
        assertEquals(ToolIntent.GIT_OPS, ToolIntentRouter.classify("show git diff"))
        assertEquals(ToolIntent.GIT_OPS, ToolIntentRouter.classify("what uncommitted changes do I have?"))
        assertEquals(ToolIntent.GIT_OPS, ToolIntentRouter.classify("draft a commit message for my local edits"))

        assertEquals(ToolIntent.BUILD_LOGS, ToolIntentRouter.classify("why did the GitHub Actions build fail?"))
        assertEquals(ToolIntent.BUILD_LOGS, ToolIntentRouter.classify("check workflow logs for the latest run"))
        assertEquals(ToolIntent.BUILD_LOGS, ToolIntentRouter.classify("inspect Gradle errors from CI"))

        val engine = createAgentEngine()
        val gitTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.GIT_OPS)
            .map { it.name }.toSet()
        assertTrue("git_status" in gitTools)
        assertTrue("git_diff" in gitTools)
        assertTrue("get_file_symbols" in gitTools)
        assertFalse("run_command" in gitTools)

        val buildTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.BUILD_LOGS)
            .map { it.name }.toSet()
        assertTrue("get_build_logs" in buildTools)
        assertTrue("get_diagnostics" in buildTools)
        assertTrue("replace_in_workspace" in buildTools)
        assertFalse("run_command" in buildTools)

        val generalTools = engine.declaredTools(includeRunCommand = false, intent = ToolIntent.GENERAL)
            .map { it.name }.toSet()
        assertTrue("get_file_symbols" in generalTools)
        assertTrue("replace_in_workspace" in generalTools)
        assertTrue("git_status" in generalTools)
        assertTrue("git_diff" in generalTools)
        assertTrue("get_build_logs" in generalTools)
        assertFalse("run_command" in generalTools)
    }

    @Test
    fun `Wave 1 get_file_symbols and replace_in_workspace work with Write gate and Weave refresh`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspaceDir = File(
            WorkspaceFileManager(context).workspacesRoot,
            "wave1_ws_${System.nanoTime()}"
        ).apply { mkdirs() }
        val srcDir = File(workspaceDir, "src").apply { mkdirs() }
        File(srcDir, "Model.kt").writeText(
            """
            package demo

            data class LegacyConfig(val timeoutMs: Int)

            fun loadLegacyConfig(): LegacyConfig = LegacyConfig(1000)
            """.trimIndent()
        )
        File(srcDir, "native.c").writeText(
            """
            struct Point {
                int x;
                int y;
            };

            int sum_point(int a, int b) {
                return a + b;
            }
            """.trimIndent()
        )
        File(workspaceDir, "README.md").writeText("LegacyConfig docs outside src")

        val engine = createAgentEngine()
        val patchedFiles = mutableListOf<String>()
        var writeApprovalDecision: WriteGateDecision = WriteGateDecision.Reject
        var writeApprovalCount = 0

        val callbacks = object : AgentGateCallbacks {
            override fun onTextDelta(accumulatedText: String) = Unit
            override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) = Unit
            override fun onReadActivity(inspectedPaths: List<String>) = Unit
            override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) = Unit
            override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision {
                writeApprovalCount++
                return writeApprovalDecision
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
            override suspend fun onWorkspaceFilePatched(relativePath: String) {
                patchedFiles += relativePath
            }
        }

        // 1. get_file_symbols on Kotlin and C files
        val ktSymbols = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "get_file_symbols",
                args = buildJsonObject { put("path", "src/Model.kt") }
            ),
            workspaceName = "Wave1",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("ok", ktSymbols["status"]!!.jsonPrimitive.content)
        val ktNames = ktSymbols["symbols"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue("LegacyConfig" in ktNames)
        assertTrue("loadLegacyConfig()" in ktNames)

        val cSymbols = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "get_file_symbols",
                args = buildJsonObject { put("path", "src/native.c") }
            ),
            workspaceName = "Wave1",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("ok", cSymbols["status"]!!.jsonPrimitive.content)
        val cNames = cSymbols["symbols"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertTrue("Point" in cNames)
        assertTrue("sum_point()" in cNames)

        // 2. replace_in_workspace rejects traversal & respects Write rejection
        val escapeRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "replace_in_workspace",
                args = buildJsonObject {
                    put("query", "LegacyConfig")
                    put("replacement", "ModernConfig")
                    put("sub_dir", "../outside")
                }
            ),
            workspaceName = "Wave1",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("error", escapeRes["status"]!!.jsonPrimitive.content)

        val rejectedRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "replace_in_workspace",
                args = buildJsonObject {
                    put("query", "LegacyConfig")
                    put("replacement", "ModernConfig")
                    put("sub_dir", "src")
                }
            ),
            workspaceName = "Wave1",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("rejected", rejectedRes["status"]!!.jsonPrimitive.content)
        assertEquals(1, writeApprovalCount)
        assertTrue(File(srcDir, "Model.kt").readText().contains("LegacyConfig"))

        // 3. replace_in_workspace applies on approval and notifies Weave
        writeApprovalDecision = WriteGateDecision.Accept()
        val appliedRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "replace_in_workspace",
                args = buildJsonObject {
                    put("query", "LegacyConfig")
                    put("replacement", "ModernConfig")
                    put("sub_dir", "src")
                }
            ),
            workspaceName = "Wave1",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("applied", appliedRes["status"]!!.jsonPrimitive.content)
        assertEquals(1, appliedRes["filesModifiedCount"]!!.jsonPrimitive.int)
        assertTrue(File(srcDir, "Model.kt").readText().contains("ModernConfig"))
        assertTrue(File(workspaceDir, "README.md").readText().contains("LegacyConfig"))
        assertTrue("src/Model.kt" in patchedFiles)
    }

    @Test
    fun `Wave 1 git_status and git_diff compare workspace against GitSyncBaselineStore`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspaceDir = File(
            WorkspaceFileManager(context).workspacesRoot,
            "wave1_git_${System.nanoTime()}"
        ).apply { mkdirs() }
        val baselineDir = tempFolder.newFolder("git_baselines")
        val projectId = "proj_git_wave1"

        File(workspaceDir, "Main.kt").writeText("fun main() {\n    println(\"v2\")\n}\n")
        File(workspaceDir, "Added.kt").writeText("val added = true\n")

        GitSyncBaselineStore.saveBaselineMap(
            filesDir = baselineDir,
            projectId = projectId,
            files = mapOf(
                "Main.kt" to "fun main() {\n    println(\"v1\")\n}\n",
                "Deleted.kt" to "val gone = 1\n"
            ),
            headSha = "abcdef1234567890"
        ).getOrThrow()

        val engine = createAgentEngine(baselineFilesDir = baselineDir)
        val callbacks = object : AgentGateCallbacks {
            override fun onTextDelta(accumulatedText: String) = Unit
            override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) = Unit
            override fun onReadActivity(inspectedPaths: List<String>) = Unit
            override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) = Unit
            override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision =
                WriteGateDecision.Accept()
            override fun onWriteResolved(
                writeGateId: String,
                status: WriteGateStatus,
                updatedProposedContent: String?,
                message: String
            ) = Unit
            override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision =
                ExecuteGateDecision.DENY
            override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) = Unit
            override suspend fun onWorkspaceFilePatched(relativePath: String) = Unit
        }

        val statusRes = engine.executeToolCall(
            call = GeminiFunctionCall(name = "git_status", args = buildJsonObject {}),
            projectId = projectId,
            workspaceName = "GitDemo",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.PLAN_READ_ONLY,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("ok", statusRes["status"]!!.jsonPrimitive.content)
        assertTrue(statusRes["hasBaseline"]!!.jsonPrimitive.boolean)
        assertEquals(listOf("Added.kt"), statusRes["added"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("Main.kt"), statusRes["modified"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("Deleted.kt"), statusRes["deleted"]!!.jsonArray.map { it.jsonPrimitive.content })

        val diffRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "git_diff",
                args = buildJsonObject { put("path", "Main.kt") }
            ),
            projectId = projectId,
            workspaceName = "GitDemo",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.PLAN_READ_ONLY,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("ok", diffRes["status"]!!.jsonPrimitive.content)
        val diffText = diffRes["diff"]!!.jsonPrimitive.content
        assertTrue(diffText.contains("--- a/Main.kt"))
        assertTrue(diffText.contains("+++ b/Main.kt"))
        assertTrue(diffText.contains("-    println(\"v1\")"))
        assertTrue(diffText.contains("+    println(\"v2\")"))
    }

    @Test
    fun `Wave 1 get_build_logs fetches failed workflow job logs and scrubs any GitHub token`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = SecretVault(context)
        val testToken = "ghp_SecretTestTokenValue1234567890abcd"

        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val (code, contentType, body) = when {
                    url.endsWith("/actions/runs?per_page=5") -> Triple(
                        200,
                        "application/json",
                        """
                        {
                          "workflow_runs": [
                            {
                              "id": 9001,
                              "name": "Release APK",
                              "workflow_id": 11,
                              "run_number": 42,
                              "status": "completed",
                              "conclusion": "failure",
                              "head_branch": "main",
                              "html_url": "https://github.com/sidvean/Codevean-new/actions/runs/9001"
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                    url.endsWith("/actions/runs/9001/jobs") -> Triple(
                        200,
                        "application/json",
                        """
                        {
                          "jobs": [
                            {
                              "id": 777,
                              "name": "build-release",
                              "status": "completed",
                              "conclusion": "failure",
                              "steps": [
                                {"name": "Checkout", "status": "completed", "conclusion": "success", "number": 1},
                                {"name": "Build Release APK", "status": "completed", "conclusion": "failure", "number": 2}
                              ]
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                    url.endsWith("/actions/jobs/777/logs") -> Triple(
                        200,
                        "text/plain",
                        """
                        2026-12-08T05:00:00.000Z > Task :app:compileReleaseKotlin FAILED
                        2026-12-08T05:00:01.000Z e: file:///app/Main.kt:12:5 Unresolved reference: foo
                        2026-12-08T05:00:02.000Z Authorization: Bearer $testToken
                        2026-12-08T05:00:03.000Z FAILURE: Build failed with an exception.
                        """.trimIndent()
                    )
                    else -> Triple(404, "application/json", """{"message":"Not Found"}""")
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody(contentType.toMediaType()))
                    .build()
            }
            .build()

        val engine = createAgentEngine(
            gitHubApiClient = GitHubApiClient(
                secretVault = vault,
                okHttpClient = mockClient,
                tokenProvider = { testToken }
            )
        )
        val callbacks = object : AgentGateCallbacks {
            override fun onTextDelta(accumulatedText: String) = Unit
            override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) = Unit
            override fun onReadActivity(inspectedPaths: List<String>) = Unit
            override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) = Unit
            override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision =
                WriteGateDecision.Accept()
            override fun onWriteResolved(
                writeGateId: String,
                status: WriteGateStatus,
                updatedProposedContent: String?,
                message: String
            ) = Unit
            override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision =
                ExecuteGateDecision.DENY
            override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) = Unit
            override suspend fun onWorkspaceFilePatched(relativePath: String) = Unit
        }

        val logsRes = engine.executeToolCall(
            call = GeminiFunctionCall(name = "get_build_logs", args = buildJsonObject {}),
            workspaceName = "Codevean",
            workspacePath = null,
            permissionMode = CorePermissionMode.PLAN_READ_ONLY,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            remoteSlug = "sidvean/Codevean-new"
        )

        assertEquals("ok", logsRes["status"]!!.jsonPrimitive.content)
        assertEquals("failure", logsRes["conclusion"]!!.jsonPrimitive.content)
        assertEquals(42, logsRes["runNumber"]!!.jsonPrimitive.int)
        val failedJobs = logsRes["failedJobs"]!!.jsonArray
        assertEquals(1, failedJobs.size)
        assertEquals("build-release", failedJobs[0].jsonObject["name"]!!.jsonPrimitive.content)
        val excerpt = logsRes["logExcerpt"]!!.jsonPrimitive.content
        assertTrue(excerpt.contains("Unresolved reference: foo"))
        assertFalse("GitHub token must never appear in tool output", excerpt.contains(testToken))
        assertFalse("Serialized tool output must never expose token", logsRes.toString().contains(testToken))
    }

    private class FakeIssueDao : IssueDao {
        private val itemsFlow = MutableStateFlow<List<IssueEntity>>(emptyList())

        override fun observeByProject(projectId: String): Flow<List<IssueEntity>> =
            itemsFlow.map { list ->
                list.filter { it.projectId == projectId }
                    .sortedWith(compareBy<IssueEntity> { it.isDone }.thenByDescending { it.updatedAt })
            }

        override suspend fun insert(issue: IssueEntity) {
            itemsFlow.value = itemsFlow.value.filterNot { it.id == issue.id } + issue
        }

        override suspend fun setDone(issueId: String, isDone: Boolean, updatedAt: Long) {
            itemsFlow.value = itemsFlow.value.map { existing ->
                if (existing.id == issueId) existing.copy(isDone = isDone, updatedAt = updatedAt) else existing
            }
        }

        override suspend fun deleteById(issueId: String) {
            itemsFlow.value = itemsFlow.value.filterNot { it.id == issueId }
        }
    }

    @Test
    fun `Wave 2 ToolIntentRouter routes git push and apk build prompts and exposes Wave 2 schemas`() {
        assertEquals(ToolIntent.GIT_OPS, ToolIntentRouter.classify("commit and push my changes to GitHub"))
        assertEquals(ToolIntent.BUILD_LOGS, ToolIntentRouter.classify("trigger an APK build on main"))
        assertEquals(ToolIntent.RUN_CODE, ToolIntentRouter.classify("start live web preview"))

        val engine = createAgentEngine()

        val gitTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.GIT_OPS)
            .map { it.name }.toSet()
        assertTrue("git_commit_and_push" in gitTools)
        assertFalse("run_command" in gitTools)

        val runTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.RUN_CODE)
            .map { it.name }.toSet()
        assertTrue("start_web_preview" in runTools)
        assertFalse("run_command" in runTools)

        val buildTools = engine.declaredTools(includeRunCommand = true, intent = ToolIntent.BUILD_LOGS)
            .map { it.name }.toSet()
        assertTrue("trigger_apk_build" in buildTools)
        assertFalse("run_command" in buildTools)

        val generalNoShell = engine.declaredTools(includeRunCommand = false, intent = ToolIntent.GENERAL)
            .map { it.name }.toSet()
        assertTrue("git_commit_and_push" in generalNoShell)
        assertTrue("manage_issues" in generalNoShell)
        assertTrue("start_web_preview" in generalNoShell)
        assertTrue("trigger_apk_build" in generalNoShell)
        assertFalse("run_command" in generalNoShell)
    }

    @Test
    fun `Wave 2 git_commit_and_push pushes raw text and binary bytes, updates baseline, and enforces Execute gate`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = SecretVault(context)
        val workspaceDir = File(
            WorkspaceFileManager(context).workspacesRoot,
            "wave2_push_${System.nanoTime()}"
        ).apply { mkdirs() }
        val baselineDir = tempFolder.newFolder("wave2_baselines")
        val projectId = "proj_wave2_push"
        val testToken = "ghp_Wave2PushSecretToken9876543210abcd"

        File(workspaceDir, "Main.kt").writeText("fun main() = println(\"v2\")\n")
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x01, 0x7F)
        File(workspaceDir, "icon.png").writeBytes(pngBytes)

        GitSyncBaselineStore.saveBaselineMap(
            filesDir = baselineDir,
            projectId = projectId,
            files = mapOf("Main.kt" to "fun main() = println(\"v1\")\n"),
            headSha = "oldheadsha000111222"
        ).getOrThrow()

        val uploadedBlobs = mutableListOf<ByteArray>()
        var commitCount = 0
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                val bodyText = req.body?.let { body ->
                    val buf = Buffer()
                    body.writeTo(buf)
                    buf.readUtf8()
                }.orEmpty()

                val (code, respBody) = when {
                    req.method == "GET" && url.endsWith("/git/ref/heads/main") ->
                        200 to """{"object":{"sha":"oldheadsha000111222"}}"""
                    req.method == "GET" && url.endsWith("/git/commits/oldheadsha000111222") ->
                        200 to """{"sha":"oldheadsha000111222","tree":{"sha":"basetreesha111"}}"""
                    req.method == "POST" && url.endsWith("/git/blobs") -> {
                        val parsed = Json.parseToJsonElement(bodyText).jsonObject
                        val decoded = Base64.getDecoder().decode(parsed["content"]!!.jsonPrimitive.content)
                        uploadedBlobs += decoded
                        201 to """{"sha":"blobsha_${uploadedBlobs.size}"}"""
                    }
                    req.method == "POST" && url.endsWith("/git/trees") ->
                        201 to """{"sha":"newtreesha222"}"""
                    req.method == "POST" && url.endsWith("/git/commits") -> {
                        commitCount++
                        201 to """{"sha":"newcommitsha999888777","tree":{"sha":"newtreesha222"}}"""
                    }
                    req.method == "PATCH" && url.endsWith("/git/refs/heads/main") ->
                        200 to """{"object":{"sha":"newcommitsha999888777"}}"""
                    else -> 404 to """{"message":"Unexpected request $url"}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(respBody.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val engine = createAgentEngine(
            gitHubApiClient = GitHubApiClient(
                secretVault = vault,
                okHttpClient = mockClient,
                tokenProvider = { testToken }
            ),
            baselineFilesDir = baselineDir
        )

        var execDecision = ExecuteGateDecision.DENY
        val callbacks = object : AgentGateCallbacks {
            override fun onTextDelta(accumulatedText: String) = Unit
            override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) = Unit
            override fun onReadActivity(inspectedPaths: List<String>) = Unit
            override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) = Unit
            override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision =
                WriteGateDecision.Accept()
            override fun onWriteResolved(
                writeGateId: String,
                status: WriteGateStatus,
                updatedProposedContent: String?,
                message: String
            ) = Unit
            override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision =
                execDecision
            override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) = Unit
            override suspend fun onWorkspaceFilePatched(relativePath: String) = Unit
        }

        // Denied by Execute gate
        val deniedRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "git_commit_and_push",
                args = buildJsonObject { put("message", "Add v2 and icon") }
            ),
            projectId = projectId,
            workspaceName = "Wave2Push",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            remoteSlug = "sidvean/Codevean-new",
            branch = "main"
        )
        assertEquals("denied", deniedRes["status"]!!.jsonPrimitive.content)
        assertEquals(0, commitCount)

        // Approved by Execute gate
        execDecision = ExecuteGateDecision.RUN_ONCE
        val pushedRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "git_commit_and_push",
                args = buildJsonObject { put("message", "Add v2 and icon") }
            ),
            projectId = projectId,
            workspaceName = "Wave2Push",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            remoteSlug = "sidvean/Codevean-new",
            branch = "main"
        )
        assertEquals("pushed", pushedRes["status"]!!.jsonPrimitive.content)
        assertEquals("newcommitsha999888777", pushedRes["commitSha"]!!.jsonPrimitive.content)
        assertEquals(2, pushedRes["filesCommitted"]!!.jsonPrimitive.int)
        assertTrue("Binary bytes must be uploaded intact", uploadedBlobs.any { it.contentEquals(pngBytes) })
        assertEquals("newcommitsha999888777", GitSyncBaselineStore.loadHeadSha(baselineDir, projectId))
        assertFalse(pushedRes.toString().contains(testToken))
    }

    @Test
    fun `Wave 2 manage_issues enforces Read gate on list and Write gate on create, update_status, and delete`() = runBlocking {
        val fakeDao = FakeIssueDao()
        val engine = createAgentEngine(issueDao = fakeDao)
        var writeDecision: WriteGateDecision = WriteGateDecision.Reject
        val callbacks = object : AgentGateCallbacks {
            override fun onTextDelta(accumulatedText: String) = Unit
            override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) = Unit
            override fun onReadActivity(inspectedPaths: List<String>) = Unit
            override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) = Unit
            override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision =
                writeDecision
            override fun onWriteResolved(
                writeGateId: String,
                status: WriteGateStatus,
                updatedProposedContent: String?,
                message: String
            ) = Unit
            override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision =
                ExecuteGateDecision.DENY
            override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) = Unit
            override suspend fun onWorkspaceFilePatched(relativePath: String) = Unit
        }

        // Read-only mode allows list, blocks create
        val emptyList = engine.executeToolCall(
            call = GeminiFunctionCall(name = "manage_issues", args = buildJsonObject { put("action", "list") }),
            projectId = "proj_issues",
            workspaceName = "IssuesDemo",
            workspacePath = null,
            permissionMode = CorePermissionMode.PLAN_READ_ONLY,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("ok", emptyList["status"]!!.jsonPrimitive.content)
        assertEquals(0, emptyList["total"]!!.jsonPrimitive.int)

        val blockedCreate = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "manage_issues",
                args = buildJsonObject {
                    put("action", "create")
                    put("title", "Fix null pointer")
                }
            ),
            projectId = "proj_issues",
            workspaceName = "IssuesDemo",
            workspacePath = null,
            permissionMode = CorePermissionMode.PLAN_READ_ONLY,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("blocked", blockedCreate["status"]!!.jsonPrimitive.content)

        // Rejected Write approval
        val rejectedCreate = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "manage_issues",
                args = buildJsonObject {
                    put("action", "create")
                    put("title", "Fix null pointer")
                }
            ),
            projectId = "proj_issues",
            workspaceName = "IssuesDemo",
            workspacePath = null,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("rejected", rejectedCreate["status"]!!.jsonPrimitive.content)

        // Accepted create, update_status, list, and delete
        writeDecision = WriteGateDecision.Accept()
        val created = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "manage_issues",
                args = buildJsonObject {
                    put("action", "create")
                    put("title", "Fix null pointer in MainActivity")
                }
            ),
            projectId = "proj_issues",
            workspaceName = "IssuesDemo",
            workspacePath = null,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("created", created["status"]!!.jsonPrimitive.content)
        val createdId = created["id"]!!.jsonPrimitive.long

        val updated = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "manage_issues",
                args = buildJsonObject {
                    put("action", "update_status")
                    put("id", createdId)
                    put("status", "closed")
                }
            ),
            projectId = "proj_issues",
            workspaceName = "IssuesDemo",
            workspacePath = null,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("updated", updated["status"]!!.jsonPrimitive.content)
        assertTrue(updated["isDone"]!!.jsonPrimitive.boolean)

        val listed = engine.executeToolCall(
            call = GeminiFunctionCall(name = "manage_issues", args = buildJsonObject { put("action", "list") }),
            projectId = "proj_issues",
            workspaceName = "IssuesDemo",
            workspacePath = null,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals(1, listed["closedCount"]!!.jsonPrimitive.int)

        val deleted = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "manage_issues",
                args = buildJsonObject {
                    put("action", "delete")
                    put("id", createdId)
                }
            ),
            projectId = "proj_issues",
            workspaceName = "IssuesDemo",
            workspacePath = null,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("deleted", deleted["status"]!!.jsonPrimitive.content)

        val finalList = engine.executeToolCall(
            call = GeminiFunctionCall(name = "manage_issues", args = buildJsonObject { put("action", "list") }),
            projectId = "proj_issues",
            workspaceName = "IssuesDemo",
            workspacePath = null,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals(0, finalList["total"]!!.jsonPrimitive.int)
    }

    @Test
    fun `Wave 2 start_web_preview starts loopback 127_0_0_1 server and respects Execute gate`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspaceDir = File(
            WorkspaceFileManager(context).workspacesRoot,
            "wave2_preview_${System.nanoTime()}"
        ).apply { mkdirs() }
        File(workspaceDir, "index.html").writeText("<!doctype html><html><body><h1>Hello Wave 2</h1></body></html>")

        val engine = createAgentEngine()
        var execDecision = ExecuteGateDecision.DENY
        val callbacks = object : AgentGateCallbacks {
            override fun onTextDelta(accumulatedText: String) = Unit
            override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) = Unit
            override fun onReadActivity(inspectedPaths: List<String>) = Unit
            override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) = Unit
            override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision =
                WriteGateDecision.Accept()
            override fun onWriteResolved(
                writeGateId: String,
                status: WriteGateStatus,
                updatedProposedContent: String?,
                message: String
            ) = Unit
            override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision =
                execDecision
            override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) = Unit
            override suspend fun onWorkspaceFilePatched(relativePath: String) = Unit
        }

        val denied = engine.executeToolCall(
            call = GeminiFunctionCall(name = "start_web_preview", args = buildJsonObject {}),
            workspaceName = "PreviewDemo",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("denied", denied["status"]!!.jsonPrimitive.content)

        execDecision = ExecuteGateDecision.RUN_ONCE
        val started = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "start_web_preview",
                args = buildJsonObject { put("entry_html", "index.html") }
            ),
            workspaceName = "PreviewDemo",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks
        )
        assertEquals("preview_ready", started["status"]!!.jsonPrimitive.content)
        val liveUrl = started["url"]!!.jsonPrimitive.content
        assertTrue("Live preview URL must bind to 127.0.0.1, got: $liveUrl", liveUrl.startsWith("http://127.0.0.1:"))
        assertTrue(liveUrl.endsWith("/index.html"))
    }

    @Test
    fun `Wave 2 trigger_apk_build records previousLatestRunId before dispatch and tracks new run`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = SecretVault(context)
        val testToken = "ghp_Wave2ApkBuildToken1234567890abcd"
        val callSequence = mutableListOf<String>()
        var dispatched = false

        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                callSequence += "${req.method} ${req.url.encodedPath}"
                val (code, body) = when {
                    req.method == "GET" && url.endsWith("/actions/workflows") -> 200 to """
                        {
                          "workflows": [
                            {"id": 101, "name": "Build Release APK", "path": ".github/workflows/release-apk.yml", "state": "active"}
                          ]
                        }
                    """.trimIndent()
                    req.method == "GET" && url.contains("/actions/runs") -> {
                        val runsJson = if (!dispatched) {
                            """[{"id": 5000, "name": "Build Release APK", "workflow_id": 101, "run_number": 12, "status": "completed", "conclusion": "success", "head_branch": "main", "html_url": "https://github.com/sidvean/Codevean-new/actions/runs/5000"}]"""
                        } else {
                            """[{"id": 5001, "name": "Build Release APK", "workflow_id": 101, "run_number": 13, "status": "queued", "conclusion": null, "head_branch": "main", "html_url": "https://github.com/sidvean/Codevean-new/actions/runs/5001"}]"""
                        }
                        200 to """{"workflow_runs": $runsJson}"""
                    }
                    req.method == "POST" && url.endsWith("/actions/workflows/101/dispatches") -> {
                        dispatched = true
                        204 to ""
                    }
                    else -> 404 to """{"message":"Not Found"}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val engine = createAgentEngine(
            gitHubApiClient = GitHubApiClient(
                secretVault = vault,
                okHttpClient = mockClient,
                tokenProvider = { testToken }
            )
        )
        val callbacks = object : AgentGateCallbacks {
            override fun onTextDelta(accumulatedText: String) = Unit
            override fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int) = Unit
            override fun onReadActivity(inspectedPaths: List<String>) = Unit
            override fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String) = Unit
            override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision =
                WriteGateDecision.Accept()
            override fun onWriteResolved(
                writeGateId: String,
                status: WriteGateStatus,
                updatedProposedContent: String?,
                message: String
            ) = Unit
            override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision =
                ExecuteGateDecision.RUN_ONCE
            override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) = Unit
            override suspend fun onWorkspaceFilePatched(relativePath: String) = Unit
        }

        val triggered = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "trigger_apk_build",
                args = buildJsonObject { put("branch", "main") }
            ),
            workspaceName = "Codevean",
            workspacePath = null,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            remoteSlug = "sidvean/Codevean-new"
        )

        assertEquals("triggered", triggered["status"]!!.jsonPrimitive.content)
        assertEquals(5000L, triggered["previousLatestRunId"]!!.jsonPrimitive.long)
        assertEquals(5001L, triggered["runId"]!!.jsonPrimitive.long)
        assertEquals("queued", triggered["runStatus"]!!.jsonPrimitive.content)
        val preListIdx = callSequence.indexOfFirst { it.startsWith("GET") && it.endsWith("/actions/runs") }
        val dispatchIdx = callSequence.indexOfFirst { it.startsWith("POST") && it.endsWith("/dispatches") }
        assertTrue("Previous latest runId must be queried BEFORE workflow dispatch", preListIdx in 0 until dispatchIdx)
        assertFalse(triggered.toString().contains(testToken))
    }

    @Test
    fun `fetchFailedWorkflowLogs extracts failed step logs from ZIP archive and strips ANSI codes and tokens`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = SecretVault(context)
        val testToken = "ghp_SecretZipLogToken9876543210abcdef"

        val zipBytes = java.io.ByteArrayOutputStream().use { baos ->
            java.util.zip.ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("build-debug/1_Set up job.txt"))
                zos.write("2026-12-08T09:00:00.0000000Z Runner starting\n".toByteArray())
                zos.closeEntry()

                zos.putNextEntry(java.util.zip.ZipEntry("build-debug/4_Assemble Debug APK.txt"))
                val logContent = buildString {
                    appendLine("2026-12-08T09:01:00.1234567Z \u001B[32m> Task :app:preBuild UP-TO-DATE\u001B[0m")
                    appendLine("2026-12-08T09:01:02.1234567Z \u001B[31me: file:///workspace/app/src/main/java/com/sidvean/codevean/Main.kt:44:13 Unresolved reference: brokenSymbol\u001B[0m")
                    appendLine("2026-12-08T09:01:03.1234567Z Authorization: Bearer $testToken")
                    appendLine("2026-12-08T09:01:04.1234567Z FAILURE: Build failed with an exception.")
                    appendLine("2026-12-08T09:01:05.1234567Z * What went wrong:")
                    appendLine("2026-12-08T09:01:06.1234567Z Execution failed for task ':app:compileDebugKotlin'.")
                }
                zos.write(logContent.toByteArray())
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                when {
                    url.endsWith("/actions/runs/9100") -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """
                            {
                              "id": 9100,
                              "name": "Android CI",
                              "workflow_id": 12,
                              "run_number": 88,
                              "status": "completed",
                              "conclusion": "failure",
                              "head_branch": "main",
                              "head_sha": "deadbeef12345678",
                              "html_url": "https://github.com/sidvean/Codevean-new/actions/runs/9100"
                            }
                            """.trimIndent().toResponseBody("application/json".toMediaType())
                        )
                        .build()

                    url.endsWith("/actions/runs/9100/jobs") -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """
                            {
                              "jobs": [
                                {
                                  "id": 8801,
                                  "name": "build-debug",
                                  "status": "completed",
                                  "conclusion": "failure",
                                  "steps": [
                                    {"name": "Checkout", "status": "completed", "conclusion": "success", "number": 1},
                                    {"name": "Assemble Debug APK", "status": "completed", "conclusion": "failure", "number": 4}
                                  ]
                                }
                              ]
                            }
                            """.trimIndent().toResponseBody("application/json".toMediaType())
                        )
                        .build()

                    url.endsWith("/actions/runs/9100/logs") -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(zipBytes.toResponseBody("application/zip".toMediaType()))
                        .build()

                    else -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"message":"Not Found"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val client = GitHubApiClient(
            secretVault = vault,
            okHttpClient = mockClient,
            tokenProvider = { testToken }
        )

        val report = client.fetchFailedWorkflowLogs(
            owner = "sidvean",
            repo = "Codevean-new",
            runId = 9100L,
            token = testToken,
            maxLines = 60
        ).getOrThrow()

        assertEquals(9100L, report.runId)
        assertEquals(88, report.runNumber)
        assertEquals("Android CI", report.workflowName)
        assertEquals(1, report.failedJobs.size)
        assertEquals("build-debug", report.failedJobs.first().jobName)
        assertEquals(listOf("Assemble Debug APK"), report.failedJobs.first().failedStepNames)
        assertTrue(report.logExcerpt.contains("Unresolved reference: brokenSymbol"))
        assertTrue(report.logExcerpt.contains("Execution failed for task ':app:compileDebugKotlin'"))
        assertFalse("ANSI escape sequences must be stripped", report.logExcerpt.contains("\u001B["))
        assertFalse("GitHub token must be redacted from log excerpt", report.logExcerpt.contains(testToken))

        val prompt = CoreViewModel.buildWorkflowFailureDiagnosisPrompt(report)
        assertTrue(prompt.contains("Android CI"))
        assertTrue(prompt.contains("Assemble Debug APK"))
        assertTrue(prompt.contains("Unresolved reference: brokenSymbol"))
        assertFalse("GitHub token must never appear in Core diagnosis prompt", prompt.contains(testToken))

        val (failedTitle, failedBody) = com.sidvean.codevean.core.notifications.CodeveanMessagingService
            .formatWorkflowNotificationCopy(
                workflowName = report.workflowName,
                status = "completed",
                conclusion = "failure",
                branch = report.branch,
                runNumber = report.runNumber,
                failedStepHint = "build-debug · Assemble Debug APK"
            )
        assertTrue(failedTitle.contains("failed", ignoreCase = true))
        assertTrue(failedBody.contains("build-debug"))
        assertTrue(failedBody.contains("Assemble Debug APK"))
    }
}

