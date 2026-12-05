package com.example.feature.core

import com.example.core.data.preferences.CorePermissionMode
import com.example.core.data.remote.AiProvider
import com.example.core.data.remote.GeminiContent
import com.example.core.data.remote.GeminiFunctionCall
import com.example.core.data.remote.GeminiFunctionDeclaration
import com.example.core.data.remote.GeminiFunctionResponse
import com.example.core.data.remote.GeminiGenerateRequest
import com.example.core.data.remote.GeminiGenerationConfig
import com.example.core.data.remote.GeminiPart
import com.example.core.data.remote.GeminiStreamEvent
import com.example.core.data.remote.GeminiTool
import com.example.core.data.remote.MultiProviderAiClient
import com.example.core.data.runtime.ExecutionRuntimeManager
import com.example.core.data.runtime.TermuxExecutionResult
import com.example.core.data.workspace.WorkspaceFileManager
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

sealed interface WriteGateDecision {
    data class Accept(val overrideContent: String? = null) : WriteGateDecision
    data object Reject : WriteGateDecision
}

enum class ExecuteGateDecision {
    DENY,
    RUN_ONCE,
    ALLOW_FOR_SESSION
}

data class AgentRunResult(
    val finalText: String,
    val totalTokens: Int
)

/**
 * Callbacks bridging [AgentEngine]'s multi-step tool loop to [CoreViewModel]'s UI state
 * and human-in-the-loop permission gates.
 */
interface AgentGateCallbacks {
    fun onTextDelta(accumulatedText: String)
    fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int)
    fun onReadActivity(inspectedPaths: List<String>)
    fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String)
    suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision
    fun onWriteResolved(writeGateId: String, status: WriteGateStatus, updatedProposedContent: String?, message: String)
    suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision
    fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String)
    suspend fun onWorkspaceFilePatched(relativePath: String)
}

/**
 * 3-Gate Tool-Calling Agent Engine backed by [GeminiApiClient] (SSE) + [WorkspaceFileManager]
 * + [UnifiedDiffEngine].
 *
 * Declared Gemini tools:
 * - `list_files(relativePath)` — Read Gate (auto-allowed)
 * - `read_file(relativePath)` — Read Gate (auto-allowed)
 * - `propose_edit(relativePath, proposedContent, explanation)` — Write Gate (real diff + hash check)
 * - `run_command(command, reason)` — Execute Gate (always explicit approval unless session allow-listed)
 */
class AgentEngine(
    private val multiProviderAiClient: MultiProviderAiClient,
    private val workspaceFileManager: WorkspaceFileManager,
    private val executionRuntimeManager: ExecutionRuntimeManager
) {

    suspend fun runAgentTurn(
        provider: AiProvider = AiProvider.GEMINI,
        modelId: String,
        customBaseUrl: String? = null,
        workspaceName: String,
        workspacePath: String?,
        permissionMode: CorePermissionMode,
        conversationHistory: List<GeminiContent>,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): AgentRunResult {
        val workingContents = conversationHistory.toMutableList()
        val tools = listOf(GeminiTool(functionDeclarations = declaredTools()))
        val systemInstruction = GeminiContent(
            parts = listOf(
                GeminiPart(text = buildSystemPrompt(workspaceName, permissionMode))
            )
        )

        val accumulatedAssistantText = StringBuilder()
        var latestTotalTokens = 0
        val inspectedPaths = linkedSetOf<String>()

        for (turn in 0 until MAX_TOOL_TURNS) {
            val request = GeminiGenerateRequest(
                systemInstruction = systemInstruction,
                contents = workingContents,
                tools = tools,
                generationConfig = GeminiGenerationConfig(
                    temperature = 0.25,
                    maxOutputTokens = 8192
                )
            )

            val turnText = StringBuilder()
            val turnCalls = mutableListOf<GeminiFunctionCall>()

            multiProviderAiClient.streamGenerateContent(
                provider = provider,
                modelId = modelId,
                requestPayload = request,
                customBaseUrl = customBaseUrl
            ).collect { event ->
                when (event) {
                    is GeminiStreamEvent.TextDelta -> {
                        if (accumulatedAssistantText.isNotEmpty() && turnText.isEmpty()) {
                            accumulatedAssistantText.append("\n\n")
                        }
                        turnText.append(event.text)
                        accumulatedAssistantText.append(event.text)
                        callbacks.onTextDelta(accumulatedAssistantText.toString())
                    }
                    is GeminiStreamEvent.FunctionCallReceived -> {
                        turnCalls += event.call
                    }
                    is GeminiStreamEvent.UsageUpdated -> {
                        if (event.totalTokens > 0) {
                            latestTotalTokens = event.totalTokens
                        }
                        callbacks.onUsageUpdated(
                            promptTokens = event.promptTokens,
                            candidatesTokens = event.candidatesTokens,
                            totalTokens = latestTotalTokens
                        )
                    }
                    is GeminiStreamEvent.Completed -> Unit
                }
            }

            // Record model turn in conversation history
            val modelParts = buildList {
                if (turnText.isNotEmpty()) add(GeminiPart(text = turnText.toString()))
                turnCalls.forEach { add(GeminiPart(functionCall = it)) }
            }
            if (modelParts.isNotEmpty()) {
                workingContents += GeminiContent(role = "model", parts = modelParts)
            }

            // Stop looping if model finished without invoking tools
            if (turnCalls.isEmpty()) {
                break
            }

            // Execute each tool call through the strict 3-gate policy
            val responseParts = mutableListOf<GeminiPart>()
            for (call in turnCalls) {
                val toolOutput = executeToolCall(
                    call = call,
                    workspaceName = workspaceName,
                    workspacePath = workspacePath,
                    permissionMode = permissionMode,
                    sessionAllowedCommands = sessionAllowedCommands,
                    inspectedPaths = inspectedPaths,
                    callbacks = callbacks
                )
                responseParts += GeminiPart(
                    functionResponse = GeminiFunctionResponse(
                        name = call.name,
                        response = toolOutput,
                        callId = call.callId
                    )
                )
            }

            workingContents += GeminiContent(role = "user", parts = responseParts)
        }

        return AgentRunResult(
            finalText = accumulatedAssistantText.toString().trim(),
            totalTokens = latestTotalTokens
        )
    }

    private suspend fun executeToolCall(
        call: GeminiFunctionCall,
        workspaceName: String,
        workspacePath: String?,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        if (workspacePath.isNullOrBlank()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "No active local workspace is open on disk.")
            }
        }

        return when (call.name) {
            TOOL_LIST_FILES -> handleListFiles(
                args = call.args,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_READ_FILE -> handleReadFile(
                args = call.args,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_PROPOSE_EDIT -> handleProposeEdit(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                callbacks = callbacks
            )
            TOOL_RUN_COMMAND -> handleRunCommand(
                args = call.args,
                workspaceName = workspaceName,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
                callbacks = callbacks
            )
            else -> buildJsonObject {
                put("status", "error")
                put("error", "Unknown tool '${call.name}'.")
            }
        }
    }

    private suspend fun handleListFiles(
        args: JsonObject,
        workspacePath: String,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val relativePath = args["relativePath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        return runCatching {
            val nodes = workspaceFileManager.listRelativeEntries(workspacePath, relativePath)
            val label = if (relativePath.isEmpty() || relativePath == ".") "./" else "$relativePath/"
            inspectedPaths += label
            callbacks.onReadActivity(inspectedPaths.toList())

            buildJsonObject {
                put("status", "ok")
                put("basePath", relativePath.ifEmpty { "." })
                put(
                    "entries",
                    JsonArray(
                        nodes.take(MAX_LIST_ENTRIES).map { node ->
                            buildJsonObject {
                                put("path", node.relativePath)
                                put("isDirectory", node.isDirectory)
                                put("sizeBytes", node.sizeBytes)
                            }
                        }
                    )
                )
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to list workspace files.")
            }
        }
    }

    private suspend fun handleReadFile(
        args: JsonObject,
        workspacePath: String,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val relativePath = args["relativePath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (relativePath.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "relativePath is required.")
            }
        }
        return runCatching {
            val raw = workspaceFileManager.readFileText(workspacePath, relativePath)
            inspectedPaths += relativePath
            callbacks.onReadActivity(inspectedPaths.toList())

            val truncated = raw.length > MAX_READ_CHARS
            val content = if (truncated) raw.take(MAX_READ_CHARS) else raw
            buildJsonObject {
                put("status", "ok")
                put("relativePath", relativePath)
                put("sha256", UnifiedDiffEngine.sha256Hex(raw))
                put("truncated", truncated)
                put("content", content)
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to read '$relativePath'.")
            }
        }
    }

    private suspend fun handleProposeEdit(
        args: JsonObject,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val relativePath = args["relativePath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val proposedContent = args["proposedContent"]?.jsonPrimitive?.contentOrNull
        val explanation = args["explanation"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

        if (relativePath.isEmpty() || proposedContent == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "relativePath and proposedContent are required.")
            }
        }

        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("relativePath", relativePath)
                put("reason", "Plan / Read-Only mode is active. Explain the edit in markdown instead of modifying files.")
            }
        }

        val targetFile = runCatching {
            workspaceFileManager.resolveConfinedFile(workspacePath, relativePath)
        }.getOrElse { err ->
            return buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Invalid path outside workspace boundary.")
            }
        }

        val existingContent = if (targetFile.exists() && targetFile.isFile) {
            runCatching { workspaceFileManager.readFileText(workspacePath, relativePath) }
                .getOrDefault("")
        } else {
            ""
        }

        val diffResult = UnifiedDiffEngine.generateDiff(existingContent, proposedContent)
        if (!diffResult.hasChanges) {
            return buildJsonObject {
                put("status", "no_op")
                put("relativePath", relativePath)
                put("message", "Proposed content is identical to the file currently on disk.")
            }
        }

        val gateId = "write_${System.nanoTime()}"
        val fileName = relativePath.substringAfterLast('/')
        val writeApproval = WriteApprovalData(
            id = gateId,
            filePath = relativePath,
            fileName = fileName,
            shortSummary = explanation.ifBlank { diffResult.summaryLabel },
            hunkLabel = diffResult.hunkCountLabel,
            beforeLines = diffResult.beforeLines,
            proposedLines = diffResult.proposedLines,
            unifiedLines = diffResult.unifiedLines,
            originalContent = existingContent,
            proposedContent = proposedContent,
            originalHash = diffResult.originalHash,
            explanation = explanation,
            status = WriteGateStatus.PENDING,
            isExpandedInline = false
        )

        // Auto-edit mode applies immediately after hash verification
        if (permissionMode == CorePermissionMode.AUTO_EDIT) {
            return when (
                val applyResult = UnifiedDiffEngine.applyPatchSafely(
                    file = targetFile,
                    expectedOriginalHash = diffResult.originalHash,
                    proposedContent = proposedContent
                )
            ) {
                is PatchApplyResult.Applied -> {
                    callbacks.onWorkspaceFilePatched(relativePath)
                    callbacks.onWriteAutoApplied(
                        writeApproval = writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                        resultMessage = "Auto-applied edit to $fileName (${diffResult.summaryLabel})."
                    )
                    buildJsonObject {
                        put("status", "applied")
                        put("relativePath", relativePath)
                        put("newHash", applyResult.newHash)
                        put("bytesWritten", applyResult.bytesWritten)
                    }
                }
                is PatchApplyResult.Conflict -> {
                    callbacks.onWriteAutoApplied(
                        writeApproval = writeApproval.copy(status = WriteGateStatus.REJECTED),
                        resultMessage = applyResult.message
                    )
                    buildJsonObject {
                        put("status", "conflict")
                        put("error", applyResult.message)
                    }
                }
                is PatchApplyResult.Failure -> {
                    buildJsonObject {
                        put("status", "error")
                        put("error", applyResult.message)
                    }
                }
            }
        }

        // Default ("Ask before edits") mode pauses for explicit user Accept / Reject / Edit
        val decision = callbacks.awaitWriteApproval(writeApproval)
        return when (decision) {
            is WriteGateDecision.Reject -> {
                callbacks.onWriteResolved(
                    writeGateId = gateId,
                    status = WriteGateStatus.REJECTED,
                    updatedProposedContent = null,
                    message = "Rejected edit to $fileName. File unchanged on disk."
                )
                buildJsonObject {
                    put("status", "rejected")
                    put("relativePath", relativePath)
                    put("message", "User rejected the proposed edit. File was left byte-for-byte unchanged.")
                }
            }
            is WriteGateDecision.Accept -> {
                val finalContent = decision.overrideContent ?: proposedContent
                when (
                    val applyResult = UnifiedDiffEngine.applyPatchSafely(
                        file = targetFile,
                        expectedOriginalHash = diffResult.originalHash,
                        proposedContent = finalContent
                    )
                ) {
                    is PatchApplyResult.Applied -> {
                        callbacks.onWorkspaceFilePatched(relativePath)
                        callbacks.onWriteResolved(
                            writeGateId = gateId,
                            status = WriteGateStatus.ACCEPTED,
                            updatedProposedContent = finalContent,
                            message = "Patched $fileName on disk (${applyResult.bytesWritten} bytes)."
                        )
                        buildJsonObject {
                            put("status", "applied")
                            put("relativePath", relativePath)
                            put("newHash", applyResult.newHash)
                            put("bytesWritten", applyResult.bytesWritten)
                        }
                    }
                    is PatchApplyResult.Conflict -> {
                        callbacks.onWriteResolved(
                            writeGateId = gateId,
                            status = WriteGateStatus.REJECTED,
                            updatedProposedContent = null,
                            message = applyResult.message
                        )
                        buildJsonObject {
                            put("status", "conflict")
                            put("error", applyResult.message)
                        }
                    }
                    is PatchApplyResult.Failure -> {
                        callbacks.onWriteResolved(
                            writeGateId = gateId,
                            status = WriteGateStatus.REJECTED,
                            updatedProposedContent = null,
                            message = applyResult.message
                        )
                        buildJsonObject {
                            put("status", "error")
                            put("error", applyResult.message)
                        }
                    }
                }
            }
        }
    }

    private suspend fun handleRunCommand(
        args: JsonObject,
        workspaceName: String,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val command = args["command"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reason = args["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

        if (command.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "command is required.")
            }
        }

        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("command", command)
                put("reason", "Plan / Read-Only mode prohibits command execution.")
            }
        }

        val workingDirLabel = "~/${workspaceName.replace(" ", "")}"
        val gateId = "exec_${System.nanoTime()}"
        val safetyNote = buildString {
            append("Runs in $workingDirLabel via Termux RUN_COMMAND.")
            if (reason.isNotEmpty()) {
                append(" $reason")
            }
        }
        val executeCard = ExecuteApprovalData(
            id = gateId,
            command = command,
            workingDirectoryLabel = workingDirLabel,
            safetyNote = safetyNote,
            status = ExecuteGateStatus.PENDING
        )

        val decision = if (command in sessionAllowedCommands) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            callbacks.awaitExecuteApproval(executeCard)
        }

        return when (decision) {
            ExecuteGateDecision.DENY -> {
                callbacks.onExecuteResolved(
                    executeGateId = gateId,
                    status = ExecuteGateStatus.DENIED,
                    outputMessage = "Execution denied by user."
                )
                buildJsonObject {
                    put("status", "denied")
                    put("executed", false)
                    put("command", command)
                    put("message", "User denied command execution.")
                }
            }
            ExecuteGateDecision.RUN_ONCE, ExecuteGateDecision.ALLOW_FOR_SESSION -> {
                if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                    sessionAllowedCommands += command
                }
                val resolvedStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                    ExecuteGateStatus.ALLOWED_FOR_SESSION
                } else {
                    ExecuteGateStatus.RAN_ONCE
                }

                when (val exec = executionRuntimeManager.executeViaTermux(command, workspacePath)) {
                    is TermuxExecutionResult.Completed -> {
                        val summary = buildString {
                            append("Termux exited with code ${exec.exitCode}.")
                            if (exec.stdout.isNotBlank()) {
                                append(" Output: ${exec.stdout.lines().first().take(120)}")
                            } else if (exec.stderr.isNotBlank()) {
                                append(" Stderr: ${exec.stderr.lines().first().take(120)}")
                            }
                        }
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = resolvedStatus,
                            outputMessage = summary
                        )
                        buildJsonObject {
                            put("status", if (exec.exitCode == 0) "executed" else "command_failed")
                            put("executed", true)
                            put("command", command)
                            put("exitCode", exec.exitCode)
                            put("stdout", exec.stdout)
                            put("stderr", exec.stderr)
                            put("sessionAllowed", decision == ExecuteGateDecision.ALLOW_FOR_SESSION)
                        }
                    }

                    is TermuxExecutionResult.NotInstalled -> {
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = resolvedStatus,
                            outputMessage = exec.message
                        )
                        buildJsonObject {
                            put("status", "runtime_unavailable")
                            put("executed", false)
                            put("command", command)
                            put("message", exec.message)
                        }
                    }

                    is TermuxExecutionResult.PermissionMissing -> {
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = resolvedStatus,
                            outputMessage = exec.message
                        )
                        buildJsonObject {
                            put("status", "runtime_permission_missing")
                            put("executed", false)
                            put("command", command)
                            put("message", exec.message)
                        }
                    }

                    is TermuxExecutionResult.Failure -> {
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = resolvedStatus,
                            outputMessage = exec.message
                        )
                        buildJsonObject {
                            put("status", "runtime_error")
                            put("executed", false)
                            put("command", command)
                            put("message", exec.message)
                        }
                    }
                }
            }
        }
    }

    private fun buildSystemPrompt(
        workspaceName: String,
        permissionMode: CorePermissionMode
    ): String {
        val modeGuidance = when (permissionMode) {
            CorePermissionMode.DEFAULT ->
                "Ask before edits: inspect files with list_files/read_file first, then call propose_edit with the full updated file content. Shell/build commands require run_command."
            CorePermissionMode.AUTO_EDIT ->
                "Auto-edit mode: inspect files first, then call propose_edit to apply verified edits. Shell/build commands still require explicit user approval via run_command."
            CorePermissionMode.PLAN_READ_ONLY ->
                "Plan / Read-Only mode: inspect files with list_files/read_file and present clear plans without calling propose_edit or run_command."
        }
        return """
            You are Core, the native coding assistant inside Codevean IDE for workspace "$workspaceName".
            Be concise, accurate, and grounded strictly in files read from this workspace.
            Permission policy: $modeGuidance

            Formatting rules:
            - Use clean Markdown, inline code backticks, and fenced code blocks with language tags.
            - Use semantic callouts (`> [!INFO]`, `> [!PASS]`, `> [!ERROR]`, `> [!ALERT]`) sparingly when highlighting key diagnostics or status.
            - Emit fenced ```mermaid```, ```chart``` (JSON: {"type":"bar"|"line","title":"...","unit":"...","points":[{"label":"...","value":12,"highlight":false}]}), or ```quiz``` (JSON: {"question":"...","options":["..."],"correctIndex":0,"explanation":"..."}) blocks ONLY when they genuinely clarify an explanation, architecture flow, metrics breakdown, or Learn Mode walkthrough.
            - Never invent command output if a tool returns `runtime_unavailable` or `runtime_permission_missing`; state the exact setup requirement returned by the tool.
        """.trimIndent()
    }

    private fun declaredTools(): List<GeminiFunctionDeclaration> = listOf(
        GeminiFunctionDeclaration(
            name = TOOL_LIST_FILES,
            description = "List files and directories inside the active local workspace.",
            parameters = buildJsonObject {
                put("type", "OBJECT")
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "relativePath",
                            buildJsonObject {
                                put("type", "STRING")
                                put("description", "Optional workspace-relative subdirectory path. Use empty string for workspace root.")
                            }
                        )
                    }
                )
            }
        ),
        GeminiFunctionDeclaration(
            name = TOOL_READ_FILE,
            description = "Read UTF-8 text content of a file inside the active workspace.",
            parameters = buildJsonObject {
                put("type", "OBJECT")
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "relativePath",
                            buildJsonObject {
                                put("type", "STRING")
                                put("description", "Workspace-relative path to the file, e.g. MainScreen.kt")
                            }
                        )
                    }
                )
                put("required", JsonArray(listOf(JsonPrimitive("relativePath"))))
            }
        ),
        GeminiFunctionDeclaration(
            name = TOOL_PROPOSE_EDIT,
            description = "Propose a full-file edit for a workspace file. Generates a real unified diff and requests Write approval.",
            parameters = buildJsonObject {
                put("type", "OBJECT")
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "relativePath",
                            buildJsonObject {
                                put("type", "STRING")
                                put("description", "Workspace-relative path of the file to edit or create.")
                            }
                        )
                        put(
                            "proposedContent",
                            buildJsonObject {
                                put("type", "STRING")
                                put("description", "Complete updated UTF-8 file contents.")
                            }
                        )
                        put(
                            "explanation",
                            buildJsonObject {
                                put("type", "STRING")
                                put("description", "Concise one-line summary of the proposed edit.")
                            }
                        )
                    }
                )
                put(
                    "required",
                    JsonArray(
                        listOf(
                            JsonPrimitive("relativePath"),
                            JsonPrimitive("proposedContent"),
                            JsonPrimitive("explanation")
                        )
                    )
                )
            }
        ),
        GeminiFunctionDeclaration(
            name = TOOL_RUN_COMMAND,
            description = "Request user approval to run a workspace shell or Gradle command.",
            parameters = buildJsonObject {
                put("type", "OBJECT")
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "command",
                            buildJsonObject {
                                put("type", "STRING")
                                put("description", "Exact command to execute, e.g. ./gradlew :app:assembleDebug")
                            }
                        )
                        put(
                            "reason",
                            buildJsonObject {
                                put("type", "STRING")
                                put("description", "Short explanation of why this command is needed.")
                            }
                        )
                    }
                )
                put(
                    "required",
                    JsonArray(listOf(JsonPrimitive("command"), JsonPrimitive("reason")))
                )
            }
        )
    )

    companion object {
        private const val TOOL_LIST_FILES = "list_files"
        private const val TOOL_READ_FILE = "read_file"
        private const val TOOL_PROPOSE_EDIT = "propose_edit"
        private const val TOOL_RUN_COMMAND = "run_command"
        private const val MAX_TOOL_TURNS = 6
        private const val MAX_READ_CHARS = 32_000
        private const val MAX_LIST_ENTRIES = 120
    }
}
