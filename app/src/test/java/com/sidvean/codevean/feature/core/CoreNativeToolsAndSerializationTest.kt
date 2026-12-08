package com.sidvean.codevean.feature.core

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiClient
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiFunctionCall
import com.sidvean.codevean.core.data.remote.GeminiFunctionResponse
import com.sidvean.codevean.core.data.remote.GeminiGenerateRequest
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.projects.WorkspaceProject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
import java.io.InputStream
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CoreNativeToolsAndSerializationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createClient(): MultiProviderAiClient {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vault = SecretVault(context)
        return MultiProviderAiClient(
            secretVault = vault,
            geminiApiClient = GeminiApiClient(secretVault = vault)
        )
    }

    private fun createAgentEngine(
        projectsRepository: ProjectsRepository? = null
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
        return AgentEngine(
            multiProviderAiClient = createClient(),
            workspaceFileManager = workspaceFileManager,
            executionRuntimeManager = runtimeManager,
            projectsRepository = projectsRepository
        )
    }

    @Test
    fun `buildOpenAiChatPayload emits null content on tool turns, exact tool_call_id, and preserves reasoning details`() {
        val client = createClient()
        val encryptedDetail = buildJsonObject {
            put("type", "reasoning.encrypted")
            put("id", "rs_1")
            put("data", "opaque_sig_payload_xyz")
            put("format", "google-gemini-v1")
        }
        val extraContent = buildJsonObject {
            put(
                "google",
                buildJsonObject {
                    put("thought_signature", "sig_abc_123")
                }
            )
        }

        val request = GeminiGenerateRequest(
            systemInstruction = GeminiContent(parts = listOf(GeminiPart(text = "System prompt"))),
            contents = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Check main.c"))),
                GeminiContent(
                    role = "model",
                    parts = listOf(
                        GeminiPart(
                            functionCall = GeminiFunctionCall(
                                callId = "call_openrouter_42",
                                name = "read_file",
                                args = buildJsonObject { put("relativePath", "main.c") },
                                thoughtSignature = "sig_abc_123",
                                extraContent = extraContent
                            ),
                            thoughtSignature = "sig_abc_123"
                        )
                    ),
                    reasoningDetails = listOf(encryptedDetail)
                ),
                GeminiContent(
                    role = "user",
                    parts = listOf(
                        GeminiPart(
                            functionResponse = GeminiFunctionResponse(
                                callId = "call_openrouter_42",
                                name = "read_file",
                                response = buildJsonObject { put("status", "ok") }
                            )
                        )
                    )
                )
            )
        )

        val payload = client.buildOpenAiChatPayload(
            provider = AiProvider.OPENROUTER,
            modelId = "google/gemini-2.5-pro",
            requestPayload = request,
            enableThinking = true
        )

        val messages = payload["messages"]!!.jsonArray
        assertEquals(4, messages.size)

        val assistantMsg = messages[2].jsonObject
        assertEquals("assistant", assistantMsg["role"]!!.jsonPrimitive.content)
        assertTrue(
            "Expected content to be JsonNull for tool-only assistant message",
            assistantMsg["content"] is JsonNull
        )

        val reasoningDetails = assistantMsg["reasoning_details"]?.jsonArray
        assertNotNull(reasoningDetails)
        assertEquals(1, reasoningDetails!!.size)
        assertEquals("opaque_sig_payload_xyz", reasoningDetails[0].jsonObject["data"]!!.jsonPrimitive.content)

        val toolCalls = assistantMsg["tool_calls"]!!.jsonArray
        assertEquals(1, toolCalls.size)
        val callObj = toolCalls[0].jsonObject
        assertEquals("call_openrouter_42", callObj["id"]!!.jsonPrimitive.content)
        assertEquals("function", callObj["type"]!!.jsonPrimitive.content)
        assertEquals("read_file", callObj["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("sig_abc_123", callObj["thought_signature"]!!.jsonPrimitive.content)
        assertEquals(
            "sig_abc_123",
            callObj["extra_content"]!!.jsonObject["google"]!!.jsonObject["thought_signature"]!!.jsonPrimitive.content
        )

        val toolMsg = messages[3].jsonObject
        assertEquals("tool", toolMsg["role"]!!.jsonPrimitive.content)
        assertEquals("call_openrouter_42", toolMsg["tool_call_id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `parseEmbeddedSseError extracts real provider code and raw metadata error message`() {
        val client = createClient()
        val ssePayload = Json.parseToJsonElement(
            """
            {
              "error": {
                "message": "Provider returned error",
                "code": 400,
                "metadata": {
                  "raw": "{\"error\":{\"message\":\"Function call is missing a thought_signature\",\"status\":\"INVALID_ARGUMENT\"}}",
                  "provider_name": "Google"
                }
              }
            }
            """.trimIndent()
        ).jsonObject

        val parsed = client.parseEmbeddedSseError(AiProvider.OPENROUTER, ssePayload)
        assertNotNull(parsed)
        assertTrue(parsed is GeminiApiException.ServerError)
        val serverErr = parsed as GeminiApiException.ServerError
        assertEquals(400, serverErr.httpCode)
        assertTrue(serverErr.userMessage.contains("thought_signature"))
        assertFalse(serverErr.userTitle.contains("HTTP 0"))
    }

    @Test
    fun `buildSystemPrompt injects workspace metadata, top 25 files, and anti-shell rule`() {
        val engine = createAgentEngine()
        val files = (1..30).map { idx -> "src/File$idx.kt" }
        val prompt = engine.buildSystemPrompt(
            workspaceName = "AlphaApp",
            permissionMode = CorePermissionMode.DEFAULT,
            projectTemplate = "Python",
            topWorkspaceFiles = files,
            activeFilePath = "src/File1.kt",
            executionBackend = "Cloud Runner configured (https://sidvean-codevean-runner.hf.space)",
            hasRawShellTool = false
        )

        assertTrue(prompt.contains("Project name: AlphaApp"))
        assertTrue(prompt.contains("Template / stack: Python"))
        assertTrue(prompt.contains("Active Weave file: src/File1.kt"))
        assertTrue(prompt.contains("Active execution backend: Cloud Runner configured"))
        assertTrue(prompt.contains("src/File25.kt"))
        assertFalse(prompt.contains("src/File26.kt"))
        assertTrue(prompt.contains("NEVER use shell commands"))
        assertTrue(prompt.contains("rename_project"))
        assertTrue(prompt.contains("run_code"))
    }

    @Test
    fun `declaredTools gates run_command and exposes native zero-terminal tools`() {
        val engine = createAgentEngine()
        val withoutShell = engine.declaredTools(includeRunCommand = false).map { it.name }.toSet()
        assertFalse("run_command" in withoutShell)
        assertTrue("rename_project" in withoutShell)
        assertTrue("create_directory" in withoutShell)
        assertTrue("get_diagnostics" in withoutShell)
        assertTrue("list_checkpoints" in withoutShell)
        assertTrue("restore_checkpoint" in withoutShell)
        assertTrue("run_code" in withoutShell)

        val withShell = engine.declaredTools(includeRunCommand = true).map { it.name }.toSet()
        assertTrue("run_command" in withShell)
    }

    @Test
    fun `native tools create_directory, get_diagnostics, and rename_project execute cleanly without shell`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspaceDir = File(
            WorkspaceFileManager(context).workspacesRoot,
            "native_ws_${System.nanoTime()}"
        ).apply { mkdirs() }
        File(workspaceDir, "broken.kt").writeText("fun demo() {\n    val x = 1\n")

        var renamedId: String? = null
        var renamedValue: String? = null
        val fakeRepo = object : ProjectsRepository {
            override fun observeAllProjects(): Flow<List<WorkspaceProject>> = emptyFlow()
            override fun observeRecentProject(): Flow<WorkspaceProject?> = emptyFlow()
            override fun searchProjects(query: String): Flow<List<WorkspaceProject>> = emptyFlow()
            override suspend fun createLocalProject(name: String, template: LanguageTemplate): WorkspaceProject =
                throw UnsupportedOperationException()
            override suspend fun registerClonedGitHubProject(
                name: String,
                owner: String,
                repo: String,
                branch: String,
                template: LanguageTemplate,
                workspaceDir: File
            ): WorkspaceProject = throw UnsupportedOperationException()
            override suspend fun updateProjectBranch(projectId: String, branch: String) = Unit
            override suspend fun linkProjectToGitHub(projectId: String, remoteSlug: String, branch: String) = Unit
            override suspend fun markProjectOpened(projectId: String) = Unit
            override suspend fun deleteProject(project: WorkspaceProject) = Unit
            override suspend fun exportProjectToZip(project: WorkspaceProject, outputStream: OutputStream): Int = 0
            override suspend fun renameProject(projectId: String, newName: String) {
                renamedId = projectId
                renamedValue = newName
            }
            override suspend fun duplicateProject(project: WorkspaceProject): WorkspaceProject =
                throw UnsupportedOperationException()
            override suspend fun importProjectFromZip(displayName: String, zipInputStream: InputStream): WorkspaceProject =
                throw UnsupportedOperationException()
        }

        val engine = createAgentEngine(projectsRepository = fakeRepo)
        val callbacks = RecordingCallbacks()

        // 1. create_directory (confined success + traversal rejection)
        val mkdirRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "create_directory",
                args = buildJsonObject { put("path", "src/utils") }
            ),
            workspaceName = "OldName",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            projectId = "proj_1"
        )
        assertEquals("created", mkdirRes["status"]!!.jsonPrimitive.content)
        assertTrue(File(workspaceDir, "src/utils").isDirectory)

        val escapeRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "create_directory",
                args = buildJsonObject { put("path", "../outside") }
            ),
            workspaceName = "OldName",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            projectId = "proj_1"
        )
        assertEquals("error", escapeRes["status"]!!.jsonPrimitive.content)

        // 2. get_diagnostics
        val diagRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "get_diagnostics",
                args = buildJsonObject { put("path", "broken.kt") }
            ),
            workspaceName = "OldName",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            projectId = "proj_1"
        )
        assertEquals("ok", diagRes["status"]!!.jsonPrimitive.content)
        assertTrue(diagRes["totalDiagnostics"]!!.jsonPrimitive.int > 0)

        // 3. rename_project
        val renameRes = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "rename_project",
                args = buildJsonObject { put("new_name", "NewCoolApp") }
            ),
            workspaceName = "OldName",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.AUTO_EDIT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = mutableSetOf(),
            callbacks = callbacks,
            projectId = "proj_1"
        )
        assertEquals("renamed", renameRes["status"]!!.jsonPrimitive.content)
        assertEquals("proj_1", renamedId)
        assertEquals("NewCoolApp", renamedValue)
        assertEquals("NewCoolApp", callbacks.lastRenamedProject)
        assertTrue("Workspace directory on disk must stay intact", workspaceDir.exists())
    }

    @Test
    fun `failed run_command never caches session allowance and emits FAILED status`() = runBlocking {
        val workspaceDir = tempFolder.newFolder("cmd_fail_ws")
        val engine = createAgentEngine()
        val sessionAllowed = mutableSetOf<String>()
        val callbacks = RecordingCallbacks(executeDecision = ExecuteGateDecision.ALLOW_FOR_SESSION)

        val result = engine.executeToolCall(
            call = GeminiFunctionCall(
                name = "run_command",
                args = buildJsonObject { put("command", "echo hello") }
            ),
            workspaceName = "Demo",
            workspacePath = workspaceDir.absolutePath,
            permissionMode = CorePermissionMode.DEFAULT,
            inspectedPaths = linkedSetOf(),
            sessionAllowedCommands = sessionAllowed,
            callbacks = callbacks,
            projectId = "proj_1"
        )

        assertEquals("runtime_unavailable", result["status"]!!.jsonPrimitive.content)
        assertTrue(
            "Failed command must never be added to sessionAllowedCommands",
            sessionAllowed.isEmpty()
        )
        assertEquals(ExecuteGateStatus.FAILED, callbacks.lastExecuteStatus)
    }

    @Test
    fun `core stream failure helper omits interrupted alert on zero-text tool turns and resolves unbound chips`() {
        assertEquals("", CoreViewModel.resolveStreamFailureText(""))
        assertEquals("", CoreViewModel.resolveStreamFailureText("   \n  "))
        assertTrue(
            CoreViewModel.resolveStreamFailureText("Partial answer")
                .endsWith(CoreViewModel.STREAM_INTERRUPTED_MARKER)
        )

        val chips = CoreViewModel.resolveEffectiveContextChips(
            rawPrompt = "Please inspect @file and check @folder layout; mail me at dev@file.com",
            selectedChips = emptySet()
        )
        assertTrue(ComposerContextChip.FILE in chips)
        assertTrue(ComposerContextChip.FOLDER in chips)
        assertFalse(ComposerContextChip.TERMINAL in chips)

        val emailOnly = CoreViewModel.resolveEffectiveContextChips(
            rawPrompt = "Contact dev@file.com or info@folder.org",
            selectedChips = emptySet()
        )
        assertTrue(emailOnly.isEmpty())
    }

    private class RecordingCallbacks(
        private val executeDecision: ExecuteGateDecision = ExecuteGateDecision.RUN_ONCE
    ) : AgentGateCallbacks {
        var lastRenamedProject: String? = null
        var lastExecuteStatus: ExecuteGateStatus? = null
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
            executeDecision
        override fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String) {
            lastExecuteStatus = status
        }
        override suspend fun onWorkspaceFilePatched(relativePath: String) = Unit
        override fun onProjectRenamed(newName: String) {
            lastRenamedProject = newName
        }
    }
}
