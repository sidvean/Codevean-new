package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiFunctionCall
import com.sidvean.codevean.core.data.remote.GeminiFunctionDeclaration
import com.sidvean.codevean.core.data.remote.GeminiFunctionResponse
import com.sidvean.codevean.core.data.remote.GeminiGenerateRequest
import com.sidvean.codevean.core.data.remote.GeminiGenerationConfig
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GeminiStreamEvent
import com.sidvean.codevean.core.data.remote.GeminiTool
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.BackgroundJobClient
import com.sidvean.codevean.core.data.runtime.CustomRunnerResult
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.TermuxExecutionResult
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.WorkspaceSearchEngine
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.weave.CodeDiagnosticsEngine
import com.sidvean.codevean.feature.weave.DiagnosticSeverity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.Base64
import java.util.Locale

data class ContextTruncationResult(
    val content: String,
    val wasTruncated: Boolean,
    val totalLines: Int,
    val includedLines: Int,
    val totalChars: Int,
    val includedChars: Int,
    val notice: String?
)

/**
 * Pure line- and character-bounded truncation helper shared by Core's `@file` / `@folder` / `@terminal`
 * context injector and `AgentEngine` tool reads so oversized workspace data never wastes quota.
 */
object CoreContextBudget {
    const val MAX_FILE_CONTEXT_LINES = 300
    const val MAX_FILE_CONTEXT_CHARS = 12_000
    const val MAX_FOLDER_ENTRIES = 60
    const val MAX_FOLDER_CHARS = 4_000
    const val MAX_TERMINAL_DIAGNOSTIC_LINES = 40
    const val MAX_TERMINAL_CHARS = 4_000
    const val MAX_TOOL_READ_LINES = 400
    const val MAX_TOOL_READ_CHARS = 24_000

    fun truncate(
        rawText: String,
        maxLines: Int,
        maxChars: Int,
        unitLabel: String = "lines"
    ): ContextTruncationResult {
        if (rawText.isEmpty()) {
            return ContextTruncationResult(
                content = "",
                wasTruncated = false,
                totalLines = 0,
                includedLines = 0,
                totalChars = 0,
                includedChars = 0,
                notice = null
            )
        }

        val normalized = rawText.replace("\r\n", "\n")
        val allLines = normalized.split("\n")
        val totalLines = allLines.size
        val totalChars = normalized.length

        val sb = StringBuilder(minOf(totalChars, maxChars))
        var includedLines = 0
        var truncatedByLineOrChar = false

        for (i in allLines.indices) {
            if (i >= maxLines) {
                truncatedByLineOrChar = true
                break
            }
            val line = allLines[i]
            val separatorLen = if (sb.isEmpty()) 0 else 1
            val remaining = maxChars - sb.length - separatorLen
            if (remaining <= 0) {
                truncatedByLineOrChar = true
                break
            }
            if (separatorLen == 1) sb.append('\n')
            if (line.length <= remaining) {
                sb.append(line)
                includedLines++
            } else {
                sb.append(line, 0, remaining)
                includedLines++
                truncatedByLineOrChar = true
                break
            }
        }

        if (!truncatedByLineOrChar && (includedLines < totalLines || sb.length < totalChars)) {
            truncatedByLineOrChar = true
        }

        val includedChars = sb.length
        val notice = if (truncatedByLineOrChar) {
            "[... truncated: showing $includedLines of $totalLines $unitLabel ($includedChars / $totalChars chars)]"
        } else {
            null
        }
        val finalContent = if (notice != null) {
            "${sb}\n$notice"
        } else {
            sb.toString()
        }

        return ContextTruncationResult(
            content = finalContent,
            wasTruncated = truncatedByLineOrChar,
            totalLines = totalLines,
            includedLines = includedLines,
            totalChars = totalChars,
            includedChars = includedChars,
            notice = notice
        )
    }
}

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
    fun onThoughtDelta(accumulatedThought: String) {}
    fun onThinkingStateChanged(isThinking: Boolean, durationMs: Long) {}
    fun onTraceStepAdded(step: AgentTraceStep) {}
    fun onTextDelta(accumulatedText: String)
    fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int)
    fun onReadActivity(inspectedPaths: List<String>)
    fun onWriteAutoApplied(writeApproval: WriteApprovalData, resultMessage: String)
    suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision
    fun onWriteResolved(writeGateId: String, status: WriteGateStatus, updatedProposedContent: String?, message: String)
    suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision
    fun onExecuteResolved(executeGateId: String, status: ExecuteGateStatus, outputMessage: String)
    suspend fun onBeforeWorkspaceWrite(relativePaths: List<String>, label: String) {}
    suspend fun onWorkspaceFilePatched(relativePath: String)
    fun onProjectRenamed(newName: String) {}
    fun onCheckpointsRestored(restoredPaths: List<String>) {}
}

/**
 * 3-Gate Tool-Calling Agent Engine backed by [MultiProviderAiClient] (SSE) + [WorkspaceFileManager]
 * + [UnifiedDiffEngine] + [CodeDiagnosticsEngine] + [WorkspaceCheckpointManager] + [ExecutionRuntimeManager].
 */
class AgentEngine(
    private val multiProviderAiClient: MultiProviderAiClient,
    private val workspaceFileManager: WorkspaceFileManager,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val backgroundJobClient: BackgroundJobClient? = null,
    private val projectsRepository: ProjectsRepository? = null,
    private val workspaceCheckpointManager: WorkspaceCheckpointManager? = null
) {

    suspend fun runAgentTurn(
        provider: AiProvider = AiProvider.GEMINI,
        modelId: String,
        customBaseUrl: String? = null,
        enableThinking: Boolean = true,
        workspaceName: String,
        workspacePath: String?,
        permissionMode: CorePermissionMode,
        conversationHistory: List<GeminiContent>,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks,
        projectId: String? = null,
        projectTemplate: String? = null,
        activeFilePath: String? = null,
        workspaceFilesPreview: List<String>? = null,
        executionBackend: String? = null,
        allowRawShellCommand: Boolean? = null
    ): AgentRunResult {
        val workingContents = conversationHistory.toMutableList()
        val effectiveAllowRawShell = allowRawShellCommand ?: runCatching {
            executionRuntimeManager.isTermuxInstalled() &&
                executionRuntimeManager.hasTermuxRunCommandPermission()
        }.getOrDefault(false)
        val topWorkspaceFiles = (workspaceFilesPreview ?: collectTopWorkspaceFiles(workspacePath))
            .take(MAX_PROMPT_WORKSPACE_FILES)
        val effectiveBackend = executionBackend?.takeIf { it.isNotBlank() }
            ?: resolveExecutionBackendLabel(
                workspacePath = workspacePath,
                activeFilePath = activeFilePath,
                projectTemplate = projectTemplate,
                termuxReady = effectiveAllowRawShell
            )
        var currentWorkspaceName = workspaceName

        val tools = listOf(
            GeminiTool(functionDeclarations = declaredTools(includeRunCommand = effectiveAllowRawShell))
        )
        val systemInstruction = GeminiContent(
            parts = listOf(
                GeminiPart(
                    text = buildSystemPrompt(
                        workspaceName = currentWorkspaceName,
                        permissionMode = permissionMode,
                        projectTemplate = projectTemplate,
                        topWorkspaceFiles = topWorkspaceFiles,
                        activeFilePath = activeFilePath,
                        executionBackend = effectiveBackend,
                        hasRawShellTool = effectiveAllowRawShell
                    )
                )
            )
        )

        val accumulatedAssistantText = StringBuilder()
        val accumulatedThoughtText = StringBuilder()
        var latestTotalTokens = 0
        val inspectedPaths = linkedSetOf<String>()

        var isCurrentlyThinking = false
        var thinkingStartedAtMs: Long? = null
        var accumulatedThinkingMs = 0L

        fun freezeThinkingIfActive() {
            if (!isCurrentlyThinking) return
            val elapsed = (System.currentTimeMillis() - (thinkingStartedAtMs ?: System.currentTimeMillis()))
                .coerceAtLeast(0L)
            accumulatedThinkingMs += elapsed
            thinkingStartedAtMs = null
            isCurrentlyThinking = false
            callbacks.onThinkingStateChanged(isThinking = false, durationMs = accumulatedThinkingMs)
        }

        var exhaustedToolTurns = false
        try {
            for (turn in 0 until MAX_TOOL_TURNS) {
                currentCoroutineContext().ensureActive()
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
                val turnThought = StringBuilder()
                val turnCalls = mutableListOf<GeminiFunctionCall>()
                val turnReasoningDetails = mutableListOf<JsonElement>()

                multiProviderAiClient.streamGenerateContent(
                    provider = provider,
                    modelId = modelId,
                    requestPayload = request,
                    customBaseUrl = customBaseUrl,
                    enableThinking = enableThinking
                ).collect { event ->
                    currentCoroutineContext().ensureActive()
                    when (event) {
                        is GeminiStreamEvent.ThoughtChunk -> {
                            if (event.text.isNotEmpty()) {
                                if (!isCurrentlyThinking) {
                                    isCurrentlyThinking = true
                                    thinkingStartedAtMs = System.currentTimeMillis()
                                    callbacks.onThinkingStateChanged(
                                        isThinking = true,
                                        durationMs = accumulatedThinkingMs
                                    )
                                }
                                if (accumulatedThoughtText.isNotEmpty() && turnThought.isEmpty()) {
                                    accumulatedThoughtText.append("\n\n")
                                }
                                turnThought.append(event.text)
                                accumulatedThoughtText.append(event.text)
                                callbacks.onThoughtDelta(accumulatedThoughtText.toString())
                            }
                        }
                        is GeminiStreamEvent.TextChunk -> {
                            if (event.text.isNotEmpty()) {
                                freezeThinkingIfActive()
                                if (accumulatedAssistantText.isNotEmpty() && turnText.isEmpty()) {
                                    accumulatedAssistantText.append("\n\n")
                                }
                                turnText.append(event.text)
                                accumulatedAssistantText.append(event.text)
                                callbacks.onTextDelta(accumulatedAssistantText.toString())
                            }
                        }
                        is GeminiStreamEvent.FunctionCallReceived -> {
                            freezeThinkingIfActive()
                            turnCalls += event.call
                        }
                        is GeminiStreamEvent.ReasoningDetailsReceived -> {
                            if (event.details.isNotEmpty()) {
                                turnReasoningDetails.addAll(event.details)
                            }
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
                        is GeminiStreamEvent.Completed -> {
                            freezeThinkingIfActive()
                        }
                    }
                }

                freezeThinkingIfActive()

                val normalizedTurnCalls = turnCalls.mapIndexed { idx, call ->
                    val stableId = call.callId?.takeIf { it.isNotBlank() }
                        ?: "call_${turn}_$idx"
                    if (stableId == call.callId) call else call.copy(callId = stableId)
                }

                // Record model turn in conversation history with exact call IDs and reasoning metadata
                val modelParts = buildList {
                    if (turnText.isNotEmpty()) add(GeminiPart(text = turnText.toString()))
                    normalizedTurnCalls.forEach { call ->
                        add(
                            GeminiPart(
                                functionCall = call,
                                thoughtSignature = call.thoughtSignature
                            )
                        )
                    }
                }
                if (modelParts.isNotEmpty() || turnReasoningDetails.isNotEmpty()) {
                    workingContents += GeminiContent(
                        role = "model",
                        parts = modelParts,
                        reasoningDetails = turnReasoningDetails.toList()
                    )
                }

                // Stop looping if model finished without invoking tools
                if (normalizedTurnCalls.isEmpty()) {
                    break
                }

                // Execute each tool call through the strict 3-gate policy
                val responseParts = mutableListOf<GeminiPart>()
                for (call in normalizedTurnCalls) {
                    currentCoroutineContext().ensureActive()
                    val toolOutput = executeToolCall(
                        call = call,
                        projectId = projectId,
                        workspaceName = currentWorkspaceName,
                        workspacePath = workspacePath,
                        activeFilePath = activeFilePath,
                        permissionMode = permissionMode,
                        sessionAllowedCommands = sessionAllowedCommands,
                        inspectedPaths = inspectedPaths,
                        callbacks = callbacks,
                        onWorkspaceNameUpdated = { updated -> currentWorkspaceName = updated }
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
                if (turn == MAX_TOOL_TURNS - 1) {
                    exhaustedToolTurns = true
                }
            }
            if (exhaustedToolTurns) {
                val notice = "> [!WARNING] Reached maximum tool-calling steps ($MAX_TOOL_TURNS) for this turn."
                if (accumulatedAssistantText.isNotEmpty()) {
                    accumulatedAssistantText.append("\n\n")
                }
                accumulatedAssistantText.append(notice)
                callbacks.onTextDelta(accumulatedAssistantText.toString())
            }
        } finally {
            freezeThinkingIfActive()
        }

        return AgentRunResult(
            finalText = accumulatedAssistantText.toString().trim(),
            totalTokens = latestTotalTokens
        )
    }

    internal suspend fun executeToolCall(
        call: GeminiFunctionCall,
        projectId: String? = null,
        workspaceName: String,
        workspacePath: String?,
        activeFilePath: String? = null,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks,
        onWorkspaceNameUpdated: (String) -> Unit = {}
    ): JsonObject {
        if (call.name == TOOL_DISPATCH_BACKGROUND_JOB) {
            return handleDispatchBackgroundJob(
                args = call.args,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
                callbacks = callbacks
            )
        }
        if (call.name == TOOL_RENAME_PROJECT) {
            return handleRenameProject(
                args = call.args,
                projectId = projectId,
                workspaceName = workspaceName,
                permissionMode = permissionMode,
                callbacks = callbacks,
                onWorkspaceNameUpdated = onWorkspaceNameUpdated
            )
        }
        if (call.name == TOOL_LIST_CHECKPOINTS) {
            return handleListCheckpoints(
                projectId = projectId,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
        }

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
            TOOL_SEARCH_FILES -> handleSearchFiles(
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
            TOOL_DELETE_FILE -> handleDeleteFile(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                callbacks = callbacks
            )
            TOOL_RENAME_FILE -> handleRenameFile(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                callbacks = callbacks
            )
            TOOL_CREATE_DIRECTORY -> handleCreateDirectory(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                callbacks = callbacks
            )
            TOOL_GET_DIAGNOSTICS -> handleGetDiagnostics(
                args = call.args,
                workspacePath = workspacePath,
                activeFilePath = activeFilePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_RESTORE_CHECKPOINT -> handleRestoreCheckpoint(
                args = call.args,
                projectId = projectId,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                callbacks = callbacks
            )
            TOOL_RUN_CODE -> handleRunCode(
                args = call.args,
                workspaceName = workspaceName,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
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
        return suspendRunCatching {
            val nodes = workspaceFileManager.listRelativeEntries(workspacePath, relativePath)
            val label = if (relativePath.isEmpty() || relativePath == ".") "./" else "$relativePath/"
            inspectedPaths += label
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.ListFiles(
                    path = relativePath.ifEmpty { "." },
                    count = nodes.size
                )
            )

            val included = nodes.take(MAX_LIST_ENTRIES)
            val truncated = nodes.size > MAX_LIST_ENTRIES
            buildJsonObject {
                put("status", "ok")
                put("basePath", relativePath.ifEmpty { "." })
                put("totalEntries", nodes.size)
                put("includedEntries", included.size)
                put("truncated", truncated)
                if (truncated) {
                    put(
                        "truncationNotice",
                        "Showing ${included.size} of ${nodes.size} entries. Pass a narrower relativePath to inspect subdirectories."
                    )
                }
                put(
                    "entries",
                    JsonArray(
                        included.map { node ->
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
        val startLineArg = args["start_line"]?.jsonPrimitive?.intOrNull
        val endLineArg = args["end_line"]?.jsonPrimitive?.intOrNull
        if (relativePath.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "relativePath is required.")
            }
        }
        return when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, relativePath)) {
            is EditorFileLoadResult.Success -> {
                inspectedPaths += relativePath
                callbacks.onReadActivity(inspectedPaths.toList())

                val targetFile = runCatching {
                    workspaceFileManager.resolveConfinedFile(workspacePath, relativePath)
                }.getOrNull()
                val sha256 = targetFile?.let { UnifiedDiffEngine.sha256Hex(it) }
                    ?: UnifiedDiffEngine.sha256Hex(load.text)
                val allLines = if (load.text.isEmpty()) emptyList() else load.text.replace("\r\n", "\n").split("\n")
                val totalFileLines = allLines.size

                if (startLineArg != null && startLineArg > totalFileLines.coerceAtLeast(1)) {
                    return buildJsonObject {
                        put("status", "error")
                        put("relativePath", relativePath)
                        put("totalLines", totalFileLines)
                        put("error", "start_line ($startLineArg) exceeds totalLines ($totalFileLines).")
                    }
                }

                var clampedStart: Int? = null
                var clampedEnd: Int? = null
                val sliceText = if (startLineArg != null || endLineArg != null) {
                    if (allLines.isEmpty()) {
                        clampedStart = 0
                        clampedEnd = 0
                        ""
                    } else {
                        val s = (startLineArg ?: 1).coerceIn(1, totalFileLines)
                        val e = (endLineArg ?: totalFileLines).coerceIn(s, totalFileLines)
                        clampedStart = s
                        clampedEnd = e
                        allLines.subList(s - 1, e).joinToString("\n")
                    }
                } else {
                    load.text
                }
                val bounded = CoreContextBudget.truncate(
                    rawText = sliceText,
                    maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
                    maxChars = CoreContextBudget.MAX_TOOL_READ_CHARS,
                    unitLabel = "lines"
                )
                callbacks.onTraceStepAdded(
                    AgentTraceStep.ReadFile(
                        path = relativePath,
                        lineCount = bounded.includedLines
                    )
                )
                buildJsonObject {
                    put("status", "ok")
                    put("relativePath", relativePath)
                    put("sha256", sha256)
                    put("truncated", bounded.wasTruncated)
                    put("totalLines", totalFileLines)
                    put("includedLines", bounded.includedLines)
                    clampedStart?.let { put("startLine", it) }
                    clampedEnd?.let { put("endLine", it) }
                    bounded.notice?.let { put("truncationNotice", it) }
                    put("content", bounded.content)
                }
            }
            is EditorFileLoadResult.TooLarge -> {
                val kb = (load.sizeBytes / 1024L).coerceAtLeast(1L)
                val limitKb = (load.limitBytes / 1024L).coerceAtLeast(1L)
                buildJsonObject {
                    put("status", "error")
                    put("error", "File '$relativePath' is too large to read ($kb KB exceeds ${limitKb} KB safety cap).")
                }
            }
            is EditorFileLoadResult.BinaryOrInvalidUtf8 -> {
                buildJsonObject {
                    put("status", "error")
                    put("error", "File '$relativePath' appears to be binary or non-UTF-8 (${load.reason}).")
                }
            }
            is EditorFileLoadResult.Error -> {
                buildJsonObject {
                    put("status", "error")
                    put("error", load.message)
                }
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

        if (targetFile.exists() && !targetFile.isFile) {
            return buildJsonObject {
                put("status", "error")
                put("error", "'$relativePath' is a directory, not an editable file.")
            }
        }

        val originalFileExisted = targetFile.exists() && targetFile.isFile
        val existingContent = if (originalFileExisted) {
            when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, relativePath)) {
                is EditorFileLoadResult.Success -> load.text
                is EditorFileLoadResult.TooLarge -> {
                    val kb = (load.sizeBytes / 1024L).coerceAtLeast(1L)
                    return buildJsonObject {
                        put("status", "error")
                        put("error", "Cannot patch '$relativePath' ($kb KB exceeds 1 MB safe edit limit).")
                    }
                }
                is EditorFileLoadResult.BinaryOrInvalidUtf8 -> {
                    return buildJsonObject {
                        put("status", "error")
                        put("error", "Cannot patch binary or non-UTF-8 file '$relativePath'.")
                    }
                }
                is EditorFileLoadResult.Error -> {
                    return buildJsonObject {
                        put("status", "error")
                        put("error", load.message)
                    }
                }
            }
        } else {
            ""
        }
        val exactDiskHash = UnifiedDiffEngine.sha256Hex(targetFile)

        val diffResult = UnifiedDiffEngine.generateDiff(existingContent, proposedContent)
        if (originalFileExisted && !diffResult.hasChanges) {
            return buildJsonObject {
                put("status", "no_op")
                put("relativePath", relativePath)
                put("message", "Proposed content is identical to the file currently on disk.")
            }
        }

        val gateId = "write_${System.nanoTime()}"
        val fileName = relativePath.substringAfterLast('/')
        val defaultSummary = if (!originalFileExisted && proposedContent.isEmpty()) {
            "Create empty file"
        } else {
            diffResult.summaryLabel
        }
        val writeApproval = WriteApprovalData(
            id = gateId,
            filePath = relativePath,
            fileName = fileName,
            shortSummary = explanation.ifBlank { defaultSummary },
            hunkLabel = diffResult.hunkCountLabel,
            beforeLines = diffResult.beforeLines,
            proposedLines = diffResult.proposedLines,
            unifiedLines = diffResult.unifiedLines,
            originalContent = existingContent,
            proposedContent = proposedContent,
            originalHash = exactDiskHash,
            originalFileExisted = originalFileExisted,
            explanation = explanation,
            status = WriteGateStatus.PENDING,
            isExpandedInline = false
        )

        // Auto-edit mode applies immediately after exact hash + existence verification
        if (permissionMode == CorePermissionMode.AUTO_EDIT) {
            UnifiedDiffEngine.verifyFileStateForPatch(
                file = targetFile,
                expectedOriginalHash = exactDiskHash,
                expectedExisted = originalFileExisted
            )?.let { preCheckError ->
                val errMsg = when (preCheckError) {
                    is PatchApplyResult.Conflict -> preCheckError.message
                    is PatchApplyResult.Failure -> preCheckError.message
                    is PatchApplyResult.Applied -> ""
                }
                callbacks.onTraceStepAdded(
                    AgentTraceStep.ProposedEdit(
                        path = relativePath,
                        added = diffResult.addedCount,
                        removed = diffResult.removedCount,
                        applied = false
                    )
                )
                callbacks.onWriteAutoApplied(
                    writeApproval = writeApproval.copy(
                        status = WriteGateStatus.CONFLICT,
                        conflictMessage = errMsg,
                        isExpandedInline = true
                    ),
                    resultMessage = errMsg
                )
                return buildJsonObject {
                    put("status", if (preCheckError is PatchApplyResult.Conflict) "conflict" else "error")
                    put("error", errMsg)
                }
            }

            callbacks.onBeforeWorkspaceWrite(
                relativePaths = listOf(relativePath),
                label = "Core edit: $fileName"
            )
            return when (
                val applyResult = UnifiedDiffEngine.applyPatchSafely(
                    file = targetFile,
                    expectedOriginalHash = exactDiskHash,
                    proposedContent = proposedContent,
                    expectedExisted = originalFileExisted
                )
            ) {
                is PatchApplyResult.Applied -> {
                    callbacks.onWorkspaceFilePatched(relativePath)
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ProposedEdit(
                            path = relativePath,
                            added = diffResult.addedCount,
                            removed = diffResult.removedCount,
                            applied = true
                        )
                    )
                    callbacks.onWriteAutoApplied(
                        writeApproval = writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                        resultMessage = "Auto-applied edit to $fileName ($defaultSummary)."
                    )
                    buildJsonObject {
                        put("status", "applied")
                        put("relativePath", relativePath)
                        put("newHash", applyResult.newHash)
                        put("bytesWritten", applyResult.bytesWritten)
                    }
                }
                is PatchApplyResult.Conflict -> {
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ProposedEdit(
                            path = relativePath,
                            added = diffResult.addedCount,
                            removed = diffResult.removedCount,
                            applied = false
                        )
                    )
                    callbacks.onWriteAutoApplied(
                        writeApproval = writeApproval.copy(
                            status = WriteGateStatus.CONFLICT,
                            conflictMessage = applyResult.message,
                            isExpandedInline = true
                        ),
                        resultMessage = applyResult.message
                    )
                    buildJsonObject {
                        put("status", "conflict")
                        put("error", applyResult.message)
                    }
                }
                is PatchApplyResult.Failure -> {
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ProposedEdit(
                            path = relativePath,
                            added = diffResult.addedCount,
                            removed = diffResult.removedCount,
                            applied = false
                        )
                    )
                    callbacks.onWriteAutoApplied(
                        writeApproval = writeApproval.copy(
                            status = WriteGateStatus.CONFLICT,
                            conflictMessage = applyResult.message,
                            isExpandedInline = true
                        ),
                        resultMessage = applyResult.message
                    )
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
                // Strictly no-op on disk: never touch targetFile or emit workspace change events.
                callbacks.onTraceStepAdded(
                    AgentTraceStep.ProposedEdit(
                        path = relativePath,
                        added = diffResult.addedCount,
                        removed = diffResult.removedCount,
                        applied = false
                    )
                )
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
                val finalDiff = if (finalContent != proposedContent) {
                    UnifiedDiffEngine.generateDiff(existingContent, finalContent)
                } else {
                    diffResult
                }
                UnifiedDiffEngine.verifyFileStateForPatch(
                    file = targetFile,
                    expectedOriginalHash = exactDiskHash,
                    expectedExisted = originalFileExisted
                )?.let { preCheckError ->
                    val errMsg = when (preCheckError) {
                        is PatchApplyResult.Conflict -> preCheckError.message
                        is PatchApplyResult.Failure -> preCheckError.message
                        is PatchApplyResult.Applied -> ""
                    }
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ProposedEdit(
                            path = relativePath,
                            added = finalDiff.addedCount,
                            removed = finalDiff.removedCount,
                            applied = false
                        )
                    )
                    callbacks.onWriteResolved(
                        writeGateId = gateId,
                        status = WriteGateStatus.CONFLICT,
                        updatedProposedContent = null,
                        message = errMsg
                    )
                    return buildJsonObject {
                        put("status", if (preCheckError is PatchApplyResult.Conflict) "conflict" else "error")
                        put("error", errMsg)
                    }
                }

                callbacks.onBeforeWorkspaceWrite(
                    relativePaths = listOf(relativePath),
                    label = "Core edit: $fileName"
                )
                when (
                    val applyResult = UnifiedDiffEngine.applyPatchSafely(
                        file = targetFile,
                        expectedOriginalHash = exactDiskHash,
                        proposedContent = finalContent,
                        expectedExisted = originalFileExisted
                    )
                ) {
                    is PatchApplyResult.Applied -> {
                        callbacks.onWorkspaceFilePatched(relativePath)
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ProposedEdit(
                                path = relativePath,
                                added = finalDiff.addedCount,
                                removed = finalDiff.removedCount,
                                applied = true
                            )
                        )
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
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ProposedEdit(
                                path = relativePath,
                                added = finalDiff.addedCount,
                                removed = finalDiff.removedCount,
                                applied = false
                            )
                        )
                        callbacks.onWriteResolved(
                            writeGateId = gateId,
                            status = WriteGateStatus.CONFLICT,
                            updatedProposedContent = null,
                            message = applyResult.message
                        )
                        buildJsonObject {
                            put("status", "conflict")
                            put("error", applyResult.message)
                        }
                    }
                    is PatchApplyResult.Failure -> {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ProposedEdit(
                                path = relativePath,
                                added = finalDiff.addedCount,
                                removed = finalDiff.removedCount,
                                applied = false
                            )
                        )
                        callbacks.onWriteResolved(
                            writeGateId = gateId,
                            status = WriteGateStatus.CONFLICT,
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

    private suspend fun handleSearchFiles(
        args: JsonObject,
        workspacePath: String,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val isRegex = args["is_regex"]?.jsonPrimitive?.booleanOrNull ?: false
        val caseSensitive = args["case_sensitive"]?.jsonPrimitive?.booleanOrNull ?: false
        if (query.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "query is required.")
            }
        }
        return suspendRunCatching {
            val result = WorkspaceSearchEngine.search(
                workspaceFileManager = workspaceFileManager,
                workspacePath = workspacePath,
                query = query,
                caseSensitive = caseSensitive,
                isRegex = isRegex,
                maxMatches = 80
            )
            result.matches.map { it.relativePath }.distinct().forEach { inspectedPaths += it }
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.SearchedFiles(
                    query = query,
                    matchCount = result.matches.size
                )
            )
            buildJsonObject {
                put("status", "ok")
                put("query", query)
                put("matchCount", result.matches.size)
                put("scannedFiles", result.scannedFiles)
                put("truncated", result.truncated)
                result.errorMessage?.let { put("regexError", it) }
                put(
                    "matches",
                    JsonArray(
                        result.matches.map { m ->
                            buildJsonObject {
                                put("relativePath", m.relativePath)
                                put("lineNumber", m.lineNumber)
                                put("columnStart", m.columnStart)
                                put("linePreview", m.linePreview)
                            }
                        }
                    )
                )
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Workspace search failed.")
            }
        }
    }

    private suspend fun handleDeleteFile(
        args: JsonObject,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val relativePath = args["relativePath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reason = args["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (relativePath.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "relativePath is required.")
            }
        }
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("relativePath", relativePath)
                put("reason", "Plan / Read-Only mode prohibits deleting files.")
            }
        }
        val targetFile = runCatching {
            workspaceFileManager.resolveConfinedFile(workspacePath, relativePath)
        }.getOrElse { err ->
            return buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Invalid path.")
            }
        }
        if (!targetFile.exists() || !targetFile.isFile) {
            return buildJsonObject {
                put("status", "error")
                put("error", "File '$relativePath' does not exist.")
            }
        }
        val existingContent = when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, relativePath)) {
            is EditorFileLoadResult.Success -> load.text
            else -> ""
        }
        val diffResult = UnifiedDiffEngine.generateDiff(existingContent, "")
        val gateId = "write_del_${System.nanoTime()}"
        val fileName = relativePath.substringAfterLast('/')
        val writeApproval = WriteApprovalData(
            id = gateId,
            filePath = relativePath,
            fileName = fileName,
            shortSummary = reason.ifBlank { "Delete $fileName" },
            hunkLabel = "Delete file",
            beforeLines = diffResult.beforeLines,
            proposedLines = emptyList(),
            unifiedLines = diffResult.unifiedLines,
            originalContent = existingContent,
            proposedContent = "",
            originalHash = UnifiedDiffEngine.sha256Hex(targetFile),
            originalFileExisted = true,
            explanation = reason.ifBlank { "Delete $relativePath from workspace." },
            status = WriteGateStatus.PENDING
        )

        val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
            true
        } else {
            callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
        }

        if (!approved) {
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(actionLabel = "Deleted", path = relativePath, success = false)
            )
            callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected deleting $fileName.")
            return buildJsonObject {
                put("status", "rejected")
                put("relativePath", relativePath)
            }
        }

        if (!targetFile.exists() || !targetFile.isFile) {
            val errMsg = "File '$relativePath' no longer exists on disk."
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(actionLabel = "Deleted", path = relativePath, success = false)
            )
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(
                    writeApproval.copy(status = WriteGateStatus.CONFLICT, conflictMessage = errMsg, isExpandedInline = true),
                    errMsg
                )
            } else {
                callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, errMsg)
            }
            return buildJsonObject {
                put("status", "conflict")
                put("error", errMsg)
            }
        }

        callbacks.onBeforeWorkspaceWrite(listOf(relativePath), "Core delete: $fileName")
        val deleted = suspendRunCatching { workspaceFileManager.deleteWorkspaceEntry(workspacePath, relativePath) }.isSuccess
        callbacks.onTraceStepAdded(
            AgentTraceStep.FileOperation(actionLabel = "Deleted", path = relativePath, success = deleted)
        )
        if (deleted) {
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(writeApproval.copy(status = WriteGateStatus.ACCEPTED), "Deleted $fileName.")
            } else {
                callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, "", "Deleted $fileName.")
            }
            callbacks.onWorkspaceFilePatched(relativePath)
            return buildJsonObject {
                put("status", "deleted")
                put("relativePath", relativePath)
            }
        } else {
            val errMsg = "Failed to delete '$relativePath'."
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(
                    writeApproval.copy(status = WriteGateStatus.CONFLICT, conflictMessage = errMsg, isExpandedInline = true),
                    errMsg
                )
            } else {
                callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, errMsg)
            }
            return buildJsonObject {
                put("status", "error")
                put("error", errMsg)
            }
        }
    }

    private suspend fun handleRenameFile(
        args: JsonObject,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val oldPath = args["oldRelativePath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val newPath = args["newRelativePath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reason = args["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (oldPath.isEmpty() || newPath.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "oldRelativePath and newRelativePath are required.")
            }
        }
        if (oldPath == newPath) {
            return buildJsonObject {
                put("status", "no_op")
                put("oldRelativePath", oldPath)
                put("newRelativePath", newPath)
                put("message", "Source and destination paths are identical.")
            }
        }
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("reason", "Plan / Read-Only mode prohibits renaming files.")
            }
        }
        val sourceFile = runCatching {
            workspaceFileManager.resolveConfinedFile(workspacePath, oldPath)
        }.getOrElse { err ->
            return buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Invalid source path '$oldPath'.")
            }
        }
        val destFile = runCatching {
            workspaceFileManager.resolveConfinedFile(workspacePath, newPath)
        }.getOrElse { err ->
            return buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Invalid destination path '$newPath'.")
            }
        }
        if (!sourceFile.exists()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "Source '$oldPath' does not exist.")
            }
        }
        if (destFile.exists()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "Destination '$newPath' already exists.")
            }
        }

        val gateId = "write_ren_${System.nanoTime()}"
        val writeApproval = WriteApprovalData(
            id = gateId,
            filePath = "$oldPath -> $newPath",
            fileName = oldPath.substringAfterLast('/'),
            shortSummary = reason.ifBlank { "Rename $oldPath to $newPath" },
            hunkLabel = "Rename file",
            beforeLines = listOf(oldPath),
            proposedLines = listOf(newPath),
            unifiedLines = listOf(
                DiffLine(kind = DiffLineKind.REMOVED, text = oldPath, oldLineNumber = 1, newLineNumber = null),
                DiffLine(kind = DiffLineKind.ADDED, text = newPath, oldLineNumber = null, newLineNumber = 1)
            ),
            originalContent = oldPath,
            proposedContent = newPath,
            explanation = reason.ifBlank { "Rename $oldPath to $newPath" },
            status = WriteGateStatus.PENDING
        )

        val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
            true
        } else {
            callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
        }
        if (!approved) {
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(actionLabel = "Renamed", path = "$oldPath -> $newPath", success = false)
            )
            callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected rename.")
            return buildJsonObject {
                put("status", "rejected")
            }
        }

        return suspendRunCatching {
            require(sourceFile.exists()) { "Source '$oldPath' no longer exists." }
            require(!destFile.exists()) { "Destination '$newPath' already exists." }
            callbacks.onBeforeWorkspaceWrite(
                relativePaths = listOf(oldPath, newPath),
                label = "Core rename: ${oldPath.substringAfterLast('/')} -> ${newPath.substringAfterLast('/')}"
            )
            destFile.parentFile?.mkdirs()
            check(sourceFile.renameTo(destFile)) { "Could not rename '$oldPath' to '$newPath'." }
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(actionLabel = "Renamed", path = "$oldPath -> $newPath", success = true)
            )
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(writeApproval.copy(status = WriteGateStatus.ACCEPTED), "Renamed to $newPath.")
            } else {
                callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, newPath, "Renamed to $newPath.")
            }
            callbacks.onWorkspaceFilePatched(newPath)
            buildJsonObject {
                put("status", "renamed")
                put("oldRelativePath", oldPath)
                put("newRelativePath", newPath)
            }
        }.getOrElse { err ->
            val errMsg = err.message ?: "Rename failed."
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(actionLabel = "Renamed", path = "$oldPath -> $newPath", success = false)
            )
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(
                    writeApproval.copy(status = WriteGateStatus.CONFLICT, conflictMessage = errMsg, isExpandedInline = true),
                    errMsg
                )
            } else {
                callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, errMsg)
            }
            buildJsonObject {
                put("status", "error")
                put("error", errMsg)
            }
        }
    }

    private suspend fun handleRenameProject(
        args: JsonObject,
        projectId: String?,
        workspaceName: String,
        permissionMode: CorePermissionMode,
        callbacks: AgentGateCallbacks,
        onWorkspaceNameUpdated: (String) -> Unit
    ): JsonObject {
        val newName = args["new_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reason = args["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (newName.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "new_name is required.")
            }
        }
        if (newName.length > 60) {
            return buildJsonObject {
                put("status", "error")
                put("error", "Project name must be 60 characters or fewer.")
            }
        }
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("reason", "Plan / Read-Only mode prohibits renaming projects.")
            }
        }
        val repo = projectsRepository
        if (repo == null || projectId.isNullOrBlank()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "No active project record is available to rename.")
            }
        }
        if (newName == workspaceName) {
            return buildJsonObject {
                put("status", "no_op")
                put("projectId", projectId)
                put("name", workspaceName)
                put("message", "Project is already named '$workspaceName'.")
            }
        }

        val gateId = "write_proj_ren_${System.nanoTime()}"
        val writeApproval = WriteApprovalData(
            id = gateId,
            filePath = "project:$workspaceName -> $newName",
            fileName = newName,
            shortSummary = reason.ifBlank { "Rename project '$workspaceName' to '$newName'" },
            hunkLabel = "Rename project",
            beforeLines = listOf(workspaceName),
            proposedLines = listOf(newName),
            unifiedLines = listOf(
                DiffLine(kind = DiffLineKind.REMOVED, text = workspaceName, oldLineNumber = 1, newLineNumber = null),
                DiffLine(kind = DiffLineKind.ADDED, text = newName, oldLineNumber = null, newLineNumber = 1)
            ),
            originalContent = workspaceName,
            proposedContent = newName,
            explanation = reason.ifBlank { "Updates the project display name in Room without moving files on disk." },
            status = WriteGateStatus.PENDING
        )

        val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
            true
        } else {
            callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
        }
        if (!approved) {
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Renamed project",
                    path = "$workspaceName -> $newName",
                    success = false
                )
            )
            callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected renaming project.")
            return buildJsonObject {
                put("status", "rejected")
                put("oldName", workspaceName)
                put("newName", newName)
            }
        }

        return suspendRunCatching {
            repo.renameProject(projectId, newName)
            onWorkspaceNameUpdated(newName)
            callbacks.onProjectRenamed(newName)
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Renamed project",
                    path = "$workspaceName -> $newName",
                    success = true
                )
            )
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(
                    writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                    "Renamed project to '$newName'."
                )
            } else {
                callbacks.onWriteResolved(
                    gateId,
                    WriteGateStatus.ACCEPTED,
                    newName,
                    "Renamed project to '$newName'."
                )
            }
            buildJsonObject {
                put("status", "renamed")
                put("projectId", projectId)
                put("oldName", workspaceName)
                put("newName", newName)
            }
        }.getOrElse { err ->
            val errMsg = err.message ?: "Failed to rename project."
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Renamed project",
                    path = "$workspaceName -> $newName",
                    success = false
                )
            )
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(
                    writeApproval.copy(status = WriteGateStatus.CONFLICT, conflictMessage = errMsg, isExpandedInline = true),
                    errMsg
                )
            } else {
                callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, errMsg)
            }
            buildJsonObject {
                put("status", "error")
                put("error", errMsg)
            }
        }
    }

    private suspend fun handleCreateDirectory(
        args: JsonObject,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val rawPath = args["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reason = args["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (rawPath.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "path is required.")
            }
        }
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("path", rawPath)
                put("reason", "Plan / Read-Only mode prohibits creating directories.")
            }
        }
        val targetDir = runCatching {
            workspaceFileManager.resolveConfinedFile(workspacePath, rawPath)
        }.getOrElse { err ->
            return buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Invalid directory path '$rawPath'.")
            }
        }
        val normalizedPath = rawPath.replace('\\', '/').trim('/')
        if (targetDir.exists()) {
            return if (targetDir.isDirectory) {
                buildJsonObject {
                    put("status", "no_op")
                    put("path", normalizedPath)
                    put("message", "Directory '$normalizedPath' already exists.")
                }
            } else {
                buildJsonObject {
                    put("status", "error")
                    put("error", "A file already exists at '$normalizedPath'.")
                }
            }
        }

        val gateId = "write_mkdir_${System.nanoTime()}"
        val folderName = normalizedPath.substringAfterLast('/')
        val writeApproval = WriteApprovalData(
            id = gateId,
            filePath = normalizedPath,
            fileName = folderName,
            shortSummary = reason.ifBlank { "Create folder $normalizedPath/" },
            hunkLabel = "Create directory",
            beforeLines = emptyList(),
            proposedLines = listOf("$normalizedPath/"),
            unifiedLines = listOf(
                DiffLine(kind = DiffLineKind.ADDED, text = "$normalizedPath/", oldLineNumber = null, newLineNumber = 1)
            ),
            originalContent = "",
            proposedContent = normalizedPath,
            originalFileExisted = false,
            explanation = reason.ifBlank { "Create workspace folder '$normalizedPath'." },
            status = WriteGateStatus.PENDING
        )

        val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
            true
        } else {
            callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
        }
        if (!approved) {
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(actionLabel = "Created folder", path = normalizedPath, success = false)
            )
            callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected creating folder $normalizedPath.")
            return buildJsonObject {
                put("status", "rejected")
                put("path", normalizedPath)
            }
        }

        return suspendRunCatching {
            val created = workspaceFileManager.createWorkspaceFolder(workspacePath, normalizedPath)
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(actionLabel = "Created folder", path = created.relativePath, success = true)
            )
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(
                    writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                    "Created folder ${created.relativePath}/."
                )
            } else {
                callbacks.onWriteResolved(
                    gateId,
                    WriteGateStatus.ACCEPTED,
                    created.relativePath,
                    "Created folder ${created.relativePath}/."
                )
            }
            callbacks.onWorkspaceFilePatched(created.relativePath)
            buildJsonObject {
                put("status", "created")
                put("path", created.relativePath)
            }
        }.getOrElse { err ->
            val errMsg = err.message ?: "Failed to create directory '$normalizedPath'."
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(actionLabel = "Created folder", path = normalizedPath, success = false)
            )
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(
                    writeApproval.copy(status = WriteGateStatus.CONFLICT, conflictMessage = errMsg, isExpandedInline = true),
                    errMsg
                )
            } else {
                callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, errMsg)
            }
            buildJsonObject {
                put("status", "error")
                put("error", errMsg)
            }
        }
    }

    private suspend fun handleGetDiagnostics(
        args: JsonObject,
        workspacePath: String,
        activeFilePath: String?,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val requestedPath = args["path"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return suspendRunCatching {
            val filesToScan = linkedListOfPaths(
                requestedPath = requestedPath,
                activeFilePath = activeFilePath,
                workspacePath = workspacePath
            )
            val scanned = mutableListOf<String>()
            val diagnostics = mutableListOf<com.sidvean.codevean.feature.weave.CodeDiagnostic>()

            for (relPath in filesToScan) {
                when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, relPath)) {
                    is EditorFileLoadResult.Success -> {
                        scanned += relPath
                        diagnostics += CodeDiagnosticsEngine.analyze(relPath, load.text)
                    }
                    is EditorFileLoadResult.Error -> {
                        if (requestedPath != null) {
                            return@suspendRunCatching buildJsonObject {
                                put("status", "error")
                                put("error", load.message)
                            }
                        }
                    }
                    else -> Unit
                }
            }

            val label = requestedPath ?: activeFilePath ?: "workspace"
            inspectedPaths += "diagnostics:$label"
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Checked diagnostics",
                    path = "$label (${diagnostics.size} issue(s))",
                    success = true
                )
            )

            val cappedDiagnostics = diagnostics.take(MAX_DIAGNOSTICS_RETURNED)
            val errorCount = diagnostics.count { it.severity == DiagnosticSeverity.ERROR }
            val warningCount = diagnostics.count { it.severity == DiagnosticSeverity.WARNING }
            buildJsonObject {
                put("status", "ok")
                put("scannedFiles", JsonArray(scanned.map { JsonPrimitive(it) }))
                put("totalDiagnostics", diagnostics.size)
                put("errorCount", errorCount)
                put("warningCount", warningCount)
                put("truncated", diagnostics.size > cappedDiagnostics.size)
                put(
                    "diagnostics",
                    JsonArray(
                        cappedDiagnostics.map { diag ->
                            buildJsonObject {
                                put("filePath", diag.filePath)
                                put("line", diag.line)
                                put("column", diag.column)
                                put("severity", diag.severity.name)
                                put("message", diag.message)
                            }
                        }
                    )
                )
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to run code diagnostics.")
            }
        }
    }

    private suspend fun linkedListOfPaths(
        requestedPath: String?,
        activeFilePath: String?,
        workspacePath: String
    ): List<String> {
        if (requestedPath != null) return listOf(requestedPath)
        val ordered = linkedSetOf<String>()
        if (!activeFilePath.isNullOrBlank()) {
            ordered += activeFilePath
        }
        val nodes = workspaceFileManager.listWorkspaceTree(workspacePath)
        for (node in nodes) {
            if (ordered.size >= MAX_DIAGNOSTIC_SCAN_FILES) break
            if (!node.isDirectory && !isIgnoredWorkspacePath(node.relativePath)) {
                ordered += node.relativePath
            }
        }
        return ordered.toList()
    }

    private suspend fun handleListCheckpoints(
        projectId: String?,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val manager = workspaceCheckpointManager
        if (manager == null || projectId.isNullOrBlank()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "Workspace checkpoints are unavailable for this session.")
            }
        }
        return suspendRunCatching {
            val items = manager.listCheckpoints(projectId)
            inspectedPaths += "checkpoints (${items.size})"
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Listed checkpoints",
                    path = "${items.size} snapshot(s)",
                    success = true
                )
            )
            buildJsonObject {
                put("status", "ok")
                put("projectId", projectId)
                put("count", items.size)
                put(
                    "checkpoints",
                    JsonArray(
                        items.map { item ->
                            buildJsonObject {
                                put("id", item.id)
                                put("label", item.label)
                                put("createdAt", item.createdAt)
                                put("touchedFiles", JsonArray(item.touchedFiles.map { JsonPrimitive(it) }))
                            }
                        }
                    )
                )
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to list workspace checkpoints.")
            }
        }
    }

    private suspend fun handleRestoreCheckpoint(
        args: JsonObject,
        projectId: String?,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val checkpointId = args["checkpoint_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reason = args["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (checkpointId.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "checkpoint_id is required.")
            }
        }
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("checkpointId", checkpointId)
                put("reason", "Plan / Read-Only mode prohibits restoring checkpoints.")
            }
        }
        val manager = workspaceCheckpointManager
        if (manager == null || projectId.isNullOrBlank()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "Workspace checkpoint manager is unavailable.")
            }
        }
        val checkpoint = suspendRunCatching {
            manager.listCheckpoints(projectId).firstOrNull { it.id == checkpointId }
        }.getOrNull() ?: return buildJsonObject {
            put("status", "error")
            put("error", "Checkpoint '$checkpointId' was not found for this project.")
        }

        val gateId = "write_chk_restore_${System.nanoTime()}"
        val touchedSummary = checkpoint.touchedFiles.joinToString(", ").ifBlank { checkpoint.id }
        val writeApproval = WriteApprovalData(
            id = gateId,
            filePath = touchedSummary,
            fileName = checkpoint.label,
            shortSummary = reason.ifBlank { "Restore checkpoint '${checkpoint.label}'" },
            hunkLabel = "Restore checkpoint",
            beforeLines = checkpoint.touchedFiles.map { "Current disk state: $it" },
            proposedLines = checkpoint.touchedFiles.map { "Restore snapshot: $it" },
            unifiedLines = checkpoint.touchedFiles.mapIndexed { index, path ->
                DiffLine(
                    kind = DiffLineKind.ADDED,
                    text = "Restore $path",
                    oldLineNumber = null,
                    newLineNumber = index + 1
                )
            },
            originalContent = checkpointId,
            proposedContent = checkpoint.label,
            explanation = reason.ifBlank { "Restores ${checkpoint.touchedFiles.size} file(s) from '${checkpoint.label}'." },
            status = WriteGateStatus.PENDING
        )

        val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
            true
        } else {
            callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
        }
        if (!approved) {
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Restored checkpoint",
                    path = checkpoint.label,
                    success = false
                )
            )
            callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected restoring checkpoint.")
            return buildJsonObject {
                put("status", "rejected")
                put("checkpointId", checkpointId)
            }
        }

        return manager.restoreCheckpoint(
            checkpointId = checkpointId,
            workspacePath = workspacePath,
            projectId = projectId
        ).fold(
            onSuccess = { restoredPaths ->
                restoredPaths.forEach { relPath ->
                    callbacks.onWorkspaceFilePatched(relPath)
                }
                callbacks.onCheckpointsRestored(restoredPaths)
                callbacks.onTraceStepAdded(
                    AgentTraceStep.FileOperation(
                        actionLabel = "Restored checkpoint",
                        path = "${checkpoint.label} (${restoredPaths.size} file(s))",
                        success = true
                    )
                )
                val msg = "Restored ${restoredPaths.size} file(s) from '${checkpoint.label}'."
                if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                    callbacks.onWriteAutoApplied(writeApproval.copy(status = WriteGateStatus.ACCEPTED), msg)
                } else {
                    callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, checkpoint.label, msg)
                }
                buildJsonObject {
                    put("status", "restored")
                    put("checkpointId", checkpointId)
                    put("label", checkpoint.label)
                    put("restoredFiles", JsonArray(restoredPaths.map { JsonPrimitive(it) }))
                }
            },
            onFailure = { err ->
                val errMsg = err.message ?: "Failed to restore checkpoint '$checkpointId'."
                callbacks.onTraceStepAdded(
                    AgentTraceStep.FileOperation(
                        actionLabel = "Restored checkpoint",
                        path = checkpoint.label,
                        success = false
                    )
                )
                if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                    callbacks.onWriteAutoApplied(
                        writeApproval.copy(status = WriteGateStatus.CONFLICT, conflictMessage = errMsg, isExpandedInline = true),
                        errMsg
                    )
                } else {
                    callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, errMsg)
                }
                buildJsonObject {
                    put("status", "error")
                    put("error", errMsg)
                }
            }
        )
    }

    private suspend fun handleRunCode(
        args: JsonObject,
        workspaceName: String,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val rawPath = args["file_path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val stdin = args["stdin"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (rawPath.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "file_path is required.")
            }
        }
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("filePath", rawPath)
                put("reason", "Plan / Read-Only mode prohibits executing code.")
            }
        }

        val normalizedPath = rawPath.replace('\\', '/').trimStart('/')
        val targetFile = runCatching {
            workspaceFileManager.resolveConfinedFile(workspacePath, normalizedPath)
        }.getOrElse { err ->
            return buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Invalid file path '$rawPath'.")
            }
        }
        if (!targetFile.exists() || !targetFile.isFile) {
            return buildJsonObject {
                put("status", "error")
                put("error", "File '$normalizedPath' does not exist in the workspace.")
            }
        }

        val ext = normalizedPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val cloudRunnerUrl = suspendRunCatching {
            executionRuntimeManager.getConfiguredCustomRunnerUrl()
        }.getOrDefault("")
        val backendNote = when (ext) {
            "html", "htm" -> "Resolves local sandboxed Web Preview for $normalizedPath."
            "c", "py" -> if (cloudRunnerUrl.isNotBlank()) {
                "Runs $normalizedPath on your configured Custom Cloud Runner (POST /run)."
            } else {
                "No Cloud Runner configured; falls back to Termux for $normalizedPath."
            }
            else -> "Unsupported extension '.$ext' for run_code (supports .c, .py, .html)."
        }

        val workingDirLabel = "~/${workspaceName.replace(" ", "")}"
        val gateId = "exec_code_${System.nanoTime()}"
        val sessionKey = "$TOOL_RUN_CODE:$normalizedPath"
        val commandLabel = if (stdin.isNotEmpty()) {
            "run_code($normalizedPath, stdin=${stdin.length} chars)"
        } else {
            "run_code($normalizedPath)"
        }
        val executeCard = ExecuteApprovalData(
            id = gateId,
            command = commandLabel,
            workingDirectoryLabel = workingDirLabel,
            safetyNote = backendNote,
            status = ExecuteGateStatus.PENDING
        )

        val decision = if (sessionKey in sessionAllowedCommands) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            callbacks.awaitExecuteApproval(executeCard)
        }

        if (decision == ExecuteGateDecision.DENY) {
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = ExecuteGateStatus.DENIED,
                outputMessage = "Code execution denied by user."
            )
            return buildJsonObject {
                put("status", "denied")
                put("executed", false)
                put("filePath", normalizedPath)
                put("message", "User denied code execution.")
            }
        }

        val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
            ExecuteGateStatus.ALLOWED_FOR_SESSION
        } else {
            ExecuteGateStatus.RAN_ONCE
        }

        when (ext) {
            "html", "htm" -> {
                val handle = executionRuntimeManager.resolveWebPreviewForWorkspace(
                    workspacePath = workspacePath,
                    activeFilePath = normalizedPath
                )
                return if (handle != null) {
                    if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                        sessionAllowedCommands += sessionKey
                    }
                    val previewUrl = handle.serverUrl ?: handle.baseUrl
                    val summary = "Local Web Preview ready for ${handle.entryPath} ($previewUrl)."
                    callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = true))
                    callbacks.onExecuteResolved(
                        executeGateId = gateId,
                        status = successStatus,
                        outputMessage = summary
                    )
                    buildJsonObject {
                        put("status", "preview_ready")
                        put("executed", true)
                        put("backend", "local_web_preview")
                        put("filePath", handle.entryPath)
                        put("previewUrl", previewUrl)
                        put("message", summary)
                    }
                } else {
                    val errMsg = "Could not resolve Local Web Preview for '$normalizedPath'."
                    callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                    callbacks.onExecuteResolved(
                        executeGateId = gateId,
                        status = ExecuteGateStatus.FAILED,
                        outputMessage = errMsg
                    )
                    buildJsonObject {
                        put("status", "runtime_error")
                        put("executed", false)
                        put("backend", "local_web_preview")
                        put("filePath", normalizedPath)
                        put("message", errMsg)
                    }
                }
            }

            "c", "py" -> {
                val loaded = workspaceFileManager.readEditorFileSafe(workspacePath, normalizedPath)
                if (loaded !is EditorFileLoadResult.Success) {
                    val errMsg = when (loaded) {
                        is EditorFileLoadResult.TooLarge -> "File '$normalizedPath' exceeds safe size limit."
                        is EditorFileLoadResult.BinaryOrInvalidUtf8 -> "File '$normalizedPath' is binary or invalid UTF-8."
                        is EditorFileLoadResult.Error -> loaded.message
                        else -> "Unable to read '$normalizedPath'."
                    }
                    callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                    callbacks.onExecuteResolved(
                        executeGateId = gateId,
                        status = ExecuteGateStatus.FAILED,
                        outputMessage = errMsg
                    )
                    return buildJsonObject {
                        put("status", "error")
                        put("executed", false)
                        put("filePath", normalizedPath)
                        put("message", errMsg)
                    }
                }

                val runtime = if (ext == "c") ExecutionRuntime.C_RUNNER else ExecutionRuntime.PYTHON_RUNNER
                val language = if (ext == "c") "c" else "python"

                if (cloudRunnerUrl.isNotBlank()) {
                    val workspaceFiles = ExecutionRuntimeManager.collectCustomRunnerWorkspaceFiles(
                        workspaceDir = File(workspacePath),
                        runtime = runtime,
                        activeEntryPath = normalizedPath,
                        activeEntryContent = loaded.text
                    )
                    return when (
                        val exec = executionRuntimeManager.executeViaCustomRunner(
                            language = language,
                            code = loaded.text,
                            stdin = stdin,
                            files = workspaceFiles,
                            entry = normalizedPath
                        )
                    ) {
                        is CustomRunnerResult.Completed -> {
                            val succeeded = exec.exitCode == 0
                            if (succeeded && decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                                sessionAllowedCommands += sessionKey
                            }
                            val firstOut = exec.stdout.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                            val firstErr = exec.stderr.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                            val summary = buildString {
                                append("Cloud Runner exited with code ${exec.exitCode}.")
                                if (!firstOut.isNullOrEmpty()) {
                                    append(" Output: ${firstOut.take(120)}")
                                } else if (!firstErr.isNullOrEmpty()) {
                                    append(" Stderr: ${firstErr.take(120)}")
                                }
                            }
                            val boundedStdout = CoreContextBudget.truncate(
                                rawText = exec.stdout,
                                maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
                                maxChars = CoreContextBudget.MAX_TOOL_READ_CHARS,
                                unitLabel = "lines"
                            )
                            val boundedStderr = CoreContextBudget.truncate(
                                rawText = exec.stderr,
                                maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
                                maxChars = CoreContextBudget.MAX_TOOL_READ_CHARS,
                                unitLabel = "lines"
                            )
                            callbacks.onTraceStepAdded(
                                AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = succeeded)
                            )
                            callbacks.onExecuteResolved(
                                executeGateId = gateId,
                                status = if (succeeded) successStatus else ExecuteGateStatus.FAILED,
                                outputMessage = summary
                            )
                            buildJsonObject {
                                put("status", if (succeeded) "executed" else "command_failed")
                                put("executed", true)
                                put("backend", "custom_cloud_runner")
                                put("filePath", normalizedPath)
                                put("exitCode", exec.exitCode)
                                put("stdout", boundedStdout.content)
                                put("stderr", boundedStderr.content)
                                put("stdoutTruncated", boundedStdout.wasTruncated)
                                put("stderrTruncated", boundedStderr.wasTruncated)
                            }
                        }

                        is CustomRunnerResult.Failure -> {
                            callbacks.onTraceStepAdded(
                                AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false)
                            )
                            callbacks.onExecuteResolved(
                                executeGateId = gateId,
                                status = ExecuteGateStatus.FAILED,
                                outputMessage = exec.message
                            )
                            buildJsonObject {
                                put("status", "runtime_error")
                                put("executed", false)
                                put("backend", "custom_cloud_runner")
                                put("filePath", normalizedPath)
                                put("message", exec.message)
                            }
                        }
                    }
                }

                // Fallback to Termux only when Custom Cloud Runner is unconfigured
                val baseCmd = if (ext == "c") {
                    ExecutionRuntimeManager.buildTermuxCRunCommand(normalizedPath)
                } else {
                    ExecutionRuntimeManager.buildTermuxPythonRunCommand(normalizedPath)
                }
                val termuxCmd = if (stdin.isNotEmpty()) {
                    val b64 = Base64.getEncoder().encodeToString(stdin.toByteArray(Charsets.UTF_8))
                    "printf '%s' '$b64' | base64 -d | { $baseCmd; }"
                } else {
                    baseCmd
                }
                return when (val exec = executionRuntimeManager.executeViaTermux(termuxCmd, workspacePath)) {
                    is TermuxExecutionResult.Completed -> {
                        val succeeded = exec.exitCode == 0
                        if (succeeded && decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                            sessionAllowedCommands += sessionKey
                        }
                        val firstOut = exec.stdout.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                        val firstErr = exec.stderr.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                        val summary = buildString {
                            append("Termux exited with code ${exec.exitCode}.")
                            if (!firstOut.isNullOrEmpty()) {
                                append(" Output: ${firstOut.take(120)}")
                            } else if (!firstErr.isNullOrEmpty()) {
                                append(" Stderr: ${firstErr.take(120)}")
                            }
                        }
                        val boundedStdout = CoreContextBudget.truncate(
                            rawText = exec.stdout,
                            maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
                            maxChars = CoreContextBudget.MAX_TOOL_READ_CHARS,
                            unitLabel = "lines"
                        )
                        val boundedStderr = CoreContextBudget.truncate(
                            rawText = exec.stderr,
                            maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
                            maxChars = CoreContextBudget.MAX_TOOL_READ_CHARS,
                            unitLabel = "lines"
                        )
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = succeeded)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = if (succeeded) successStatus else ExecuteGateStatus.FAILED,
                            outputMessage = summary
                        )
                        buildJsonObject {
                            put("status", if (succeeded) "executed" else "command_failed")
                            put("executed", true)
                            put("backend", "termux")
                            put("filePath", normalizedPath)
                            put("exitCode", exec.exitCode)
                            put("stdout", boundedStdout.content)
                            put("stderr", boundedStderr.content)
                            put("stdoutTruncated", boundedStdout.wasTruncated)
                            put("stderrTruncated", boundedStderr.wasTruncated)
                        }
                    }
                    is TermuxExecutionResult.NotInstalled -> {
                        val msg = "${exec.message} Or configure a Custom Cloud Runner URL in Tools -> App settings to run .c and .py without Termux."
                        callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.FAILED,
                            outputMessage = msg
                        )
                        buildJsonObject {
                            put("status", "runtime_unavailable")
                            put("executed", false)
                            put("backend", "termux")
                            put("filePath", normalizedPath)
                            put("message", msg)
                        }
                    }
                    is TermuxExecutionResult.PermissionMissing -> {
                        callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.PERMISSION_REQUIRED,
                            outputMessage = exec.message
                        )
                        buildJsonObject {
                            put("status", "runtime_permission_missing")
                            put("executed", false)
                            put("backend", "termux")
                            put("filePath", normalizedPath)
                            put("message", exec.message)
                        }
                    }
                    is TermuxExecutionResult.Failure -> {
                        callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.FAILED,
                            outputMessage = exec.message
                        )
                        buildJsonObject {
                            put("status", "runtime_error")
                            put("executed", false)
                            put("backend", "termux")
                            put("filePath", normalizedPath)
                            put("message", exec.message)
                        }
                    }
                }
            }

            else -> {
                val msg = "run_code supports .c, .py, and .html files. Use GitHub Actions in Tools -> Run & Build for Android/Kotlin builds."
                callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                callbacks.onExecuteResolved(
                    executeGateId = gateId,
                    status = ExecuteGateStatus.FAILED,
                    outputMessage = msg
                )
                return buildJsonObject {
                    put("status", "unsupported_file_type")
                    put("executed", false)
                    put("filePath", normalizedPath)
                    put("message", msg)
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
                callbacks.onTraceStepAdded(
                    AgentTraceStep.ExecutedCommand(cmd = command, success = false)
                )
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
                val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                    ExecuteGateStatus.ALLOWED_FOR_SESSION
                } else {
                    ExecuteGateStatus.RAN_ONCE
                }

                when (val exec = executionRuntimeManager.executeViaTermux(command, workspacePath)) {
                    is TermuxExecutionResult.Completed -> {
                        val succeeded = exec.exitCode == 0
                        if (succeeded && decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                            sessionAllowedCommands += command
                        }
                        val firstStdoutLine = exec.stdout.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                        val firstStderrLine = exec.stderr.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                        val summary = buildString {
                            append("Termux exited with code ${exec.exitCode}.")
                            if (!firstStdoutLine.isNullOrEmpty()) {
                                append(" Output: ${firstStdoutLine.take(120)}")
                            } else if (!firstStderrLine.isNullOrEmpty()) {
                                append(" Stderr: ${firstStderrLine.take(120)}")
                            }
                        }
                        val boundedStdout = CoreContextBudget.truncate(
                            rawText = exec.stdout,
                            maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
                            maxChars = CoreContextBudget.MAX_TOOL_READ_CHARS,
                            unitLabel = "lines"
                        )
                        val boundedStderr = CoreContextBudget.truncate(
                            rawText = exec.stderr,
                            maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
                            maxChars = CoreContextBudget.MAX_TOOL_READ_CHARS,
                            unitLabel = "lines"
                        )
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = command, success = succeeded)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = if (succeeded) successStatus else ExecuteGateStatus.FAILED,
                            outputMessage = summary
                        )
                        buildJsonObject {
                            put("status", if (succeeded) "executed" else "command_failed")
                            put("executed", true)
                            put("command", command)
                            put("exitCode", exec.exitCode)
                            put("stdout", boundedStdout.content)
                            put("stderr", boundedStderr.content)
                            put("stdoutTruncated", boundedStdout.wasTruncated)
                            put("stderrTruncated", boundedStderr.wasTruncated)
                            put("sessionAllowed", succeeded && decision == ExecuteGateDecision.ALLOW_FOR_SESSION)
                        }
                    }

                    is TermuxExecutionResult.NotInstalled -> {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = command, success = false)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.FAILED,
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
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = command, success = false)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.PERMISSION_REQUIRED,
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
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = command, success = false)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.FAILED,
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

    private suspend fun handleDispatchBackgroundJob(
        args: JsonObject,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val type = args["type"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val title = args["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val payloadJson = args["payload_json"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifEmpty { "{}" }

        if (type.isEmpty() || title.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "type and title are required to dispatch a background job.")
            }
        }

        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("type", type)
                put("title", title)
                put("reason", "Plan / Read-Only mode prohibits dispatching background jobs.")
            }
        }

        val gateId = "exec_bg_${System.nanoTime()}"
        val sessionKey = "$TOOL_DISPATCH_BACKGROUND_JOB:$type"
        val commandLabel = "dispatch_background_job($type): $title"
        val executeCard = ExecuteApprovalData(
            id = gateId,
            command = commandLabel,
            workingDirectoryLabel = "Cloud Runner · /jobs",
            safetyNote = "Dispatches a cloud background job ($type) to your configured Custom Cloud Runner. Once queued, you can close Codevean and wait for a push notification.",
            status = ExecuteGateStatus.PENDING
        )

        val decision = if (sessionKey in sessionAllowedCommands) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            callbacks.awaitExecuteApproval(executeCard)
        }

        return when (decision) {
            ExecuteGateDecision.DENY -> {
                callbacks.onTraceStepAdded(
                    AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false)
                )
                callbacks.onExecuteResolved(
                    executeGateId = gateId,
                    status = ExecuteGateStatus.DENIED,
                    outputMessage = "Background job dispatch denied by user."
                )
                buildJsonObject {
                    put("status", "denied")
                    put("dispatched", false)
                    put("type", type)
                    put("title", title)
                    put("message", "User denied background job dispatch.")
                }
            }

            ExecuteGateDecision.RUN_ONCE, ExecuteGateDecision.ALLOW_FOR_SESSION -> {
                val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                    ExecuteGateStatus.ALLOWED_FOR_SESSION
                } else {
                    ExecuteGateStatus.RAN_ONCE
                }

                val client = backgroundJobClient
                if (client == null) {
                    val msg = "Background job client is unavailable. Configure a Cloud Code Runner in Tools -> App settings."
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false)
                    )
                    callbacks.onExecuteResolved(
                        executeGateId = gateId,
                        status = ExecuteGateStatus.FAILED,
                        outputMessage = msg
                    )
                    return buildJsonObject {
                        put("status", "runtime_unavailable")
                        put("dispatched", false)
                        put("message", msg)
                    }
                }

                val dispatchResult = client.dispatchJob(
                    type = type,
                    title = title,
                    payloadJson = payloadJson
                )
                dispatchResult.fold(
                    onSuccess = { record ->
                        if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                            sessionAllowedCommands += sessionKey
                        }
                        val resolvedTitle = record.title.ifBlank { title }
                        val resolvedType = record.type.ifBlank { type }
                        val outputSummary =
                            "Queued cloud job ${record.jobId} (${record.status}). You can close Codevean and wait for a push notification."
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = "bg:$resolvedType · $resolvedTitle", success = true)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = successStatus,
                            outputMessage = outputSummary
                        )
                        buildJsonObject {
                            put("status", "queued")
                            put("dispatched", true)
                            put("jobId", record.jobId)
                            put("jobStatus", record.status)
                            put("type", resolvedType)
                            put("title", resolvedTitle)
                            put(
                                "message",
                                "Background job '$resolvedTitle' (${record.jobId}) was dispatched to your cloud runner. Tell the user they can close Codevean and wait for the push notification when it completes or needs approval."
                            )
                        }
                    },
                    onFailure = { err ->
                        val errMsg = err.message ?: "Failed to dispatch background job."
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.FAILED,
                            outputMessage = errMsg
                        )
                        buildJsonObject {
                            put("status", "runtime_error")
                            put("dispatched", false)
                            put("type", type)
                            put("title", title)
                            put("message", errMsg)
                        }
                    }
                )
            }
        }
    }

    private suspend fun collectTopWorkspaceFiles(workspacePath: String?): List<String> {
        if (workspacePath.isNullOrBlank()) return emptyList()
        return suspendRunCatching {
            workspaceFileManager.listWorkspaceTree(workspacePath)
                .filterNot { it.isDirectory || isIgnoredWorkspacePath(it.relativePath) }
                .take(MAX_PROMPT_WORKSPACE_FILES)
                .map { it.relativePath }
        }.getOrDefault(emptyList())
    }

    private suspend fun resolveExecutionBackendLabel(
        workspacePath: String?,
        activeFilePath: String?,
        projectTemplate: String?,
        termuxReady: Boolean
    ): String {
        val cloudUrl = suspendRunCatching {
            executionRuntimeManager.getConfiguredCustomRunnerUrl()
        }.getOrDefault("")
        if (cloudUrl.isNotBlank()) return "Cloud Runner configured"
        val isWeb = activeFilePath?.lowercase(Locale.ROOT)?.let {
            it.endsWith(".html") || it.endsWith(".htm")
        } == true || projectTemplate.equals("Web", ignoreCase = true) ||
            (workspacePath != null && runCatching {
                ExecutionRuntimeManager.resolveRuntime(
                    activeFilePath = activeFilePath,
                    workspaceDir = File(workspacePath),
                    projectTemplate = projectTemplate.orEmpty()
                ) == ExecutionRuntime.WEB_PREVIEW
            }.getOrDefault(false))
        if (isWeb) return "Local Web Preview"
        if (termuxReady) return "Termux"
        return "Local Web Preview"
    }

    private fun isIgnoredWorkspacePath(relativePath: String): Boolean {
        val segments = relativePath.replace('\\', '/').trim('/').split('/')
        return segments.any { seg ->
            seg.equals(".git", ignoreCase = true) ||
                seg.equals("build", ignoreCase = true) ||
                seg.equals("node_modules", ignoreCase = true) ||
                seg.equals(".gradle", ignoreCase = true)
        }
    }

    internal fun buildSystemPrompt(
        workspaceName: String,
        permissionMode: CorePermissionMode,
        projectTemplate: String? = null,
        topWorkspaceFiles: List<String> = emptyList(),
        activeFilePath: String? = null,
        executionBackend: String? = null,
        hasRawShellTool: Boolean = false
    ): String {
        val modeGuidance = when (permissionMode) {
            CorePermissionMode.DEFAULT ->
                "Ask before edits: inspect files with list_files/read_file/get_diagnostics first, then use native write tools (propose_edit, rename_file, delete_file, create_directory, rename_project, restore_checkpoint). Running code uses run_code, and long-running cloud tasks use dispatch_background_job."
            CorePermissionMode.AUTO_EDIT ->
                "Auto-edit mode: inspect files first, then call native write tools (propose_edit, rename_file, delete_file, create_directory, rename_project, restore_checkpoint) to apply verified changes. Code execution (run_code) and background cloud jobs (dispatch_background_job) still require explicit Execute approval."
            CorePermissionMode.PLAN_READ_ONLY ->
                "Plan / Read-Only mode: inspect files with list_files/read_file/search_files/get_diagnostics/list_checkpoints and present clear plans without calling write or execute tools."
        }
        val stackLabel = projectTemplate?.takeIf { it.isNotBlank() } ?: "Unknown"
        val activeFileLabel = activeFilePath?.takeIf { it.isNotBlank() } ?: "(none open in Weave)"
        val backendLabel = executionBackend?.takeIf { it.isNotBlank() } ?: "Local Web Preview"
        val filesBlock = if (topWorkspaceFiles.isEmpty()) {
            "(workspace empty or not yet indexed)"
        } else {
            topWorkspaceFiles.take(MAX_PROMPT_WORKSPACE_FILES).joinToString("\n") { "  - $it" }
        }
        val shellAvailabilityNote = if (hasRawShellTool) {
            "Termux shell is installed and permitted, so run_command is available ONLY for specialized CLI/Gradle tasks that native tools cannot perform."
        } else {
            "Termux is unavailable; run_command is disabled. Rely exclusively on native workspace tools, run_code, and dispatch_background_job."
        }
        return """
            You are Core, the native coding assistant inside Codevean IDE for workspace "$workspaceName".
            Be concise, accurate, and grounded strictly in files read from this workspace.
            Permission policy: $modeGuidance

            <active_workspace_context>
            Project name: $workspaceName
            Template / stack: $stackLabel
            Active Weave file: $activeFileLabel
            Active execution backend: $backendLabel
            Top workspace files (up to $MAX_PROMPT_WORKSPACE_FILES):
            $filesBlock
            </active_workspace_context>

            Native workspace rules:
            - NEVER use shell commands (`mv`, `echo >`, `cat >`, `rm`, `mkdir`) for project or file management—always use native workspace tools (`rename_project`, `create_directory`, `propose_edit`, `rename_file`, `delete_file`, `list_files`, `read_file`, `search_files`, `get_diagnostics`, `list_checkpoints`, `restore_checkpoint`, `run_code`).
            - To run `.c`, `.py`, or `.html` files, always call `run_code` rather than shell commands.
            - $shellAvailabilityNote

            Formatting rules:
            - Structure explanations with clear Markdown `##` headings, concise bullets with **bold lead-ins**, and `>` callouts for key takeaways (you may prefix callouts with `[!NOTE]`, `[!WARNING]`, `[!TIP]`, `[!EXAMPLE]`, `[!INFO]`, `[!PASS]`, `[!ERROR]`, or `[!ALERT]`).
            - NEVER draw ASCII art diagrams. Whenever the user asks for a diagram, geometry figure, physics schematic, or visual proof, emit a clean dark-mode ```svg``` block (`viewBox="0 0 360 220"`, transparent background, crisp `#FFFFFF` strokes, `#7DD3FC` / `#4ADE80` / `#FF4D5E` accents, clear readable labels) or ```mermaid``` for flowcharts and architectures.
            - Put display equations and multi-step calculations inside `${'$'}${'$'} ... ${'$'}${'$'}` blocks with one step per line — never chain multiple equations onto one line.
            - Do NOT wrap single math variables like a, b, c in inline code backticks. Use inline code backticks for real code identifiers, commands, and file paths, and fenced code blocks with language tags for code snippets.
            - Use semantic color tags selectively for clarity (never color whole paragraphs): `{blue:...}` for key concepts/variables, `{green:...}` for final answers/results, `{amber:...}` for tips/rules, `{red:...}` for warnings/common mistakes, `{purple:...}` for categories/analogies, and `==...==` sparingly (1–2 per answer) for the core takeaway. Never put color tags inside code, `${'$'}${'$'}` math, `svg`, or `mermaid` blocks.
            - Emit fenced ```chart``` (JSON: {"type":"bar"|"line","title":"...","unit":"...","points":[{"label":"...","value":12,"highlight":false}]}) or ```quiz``` (JSON: {"question":"...","options":["..."],"correctIndex":0,"explanation":"..."}) blocks when they clarify metrics or interactive checks.
            - Never invent command output if a tool returns `runtime_unavailable` or `runtime_permission_missing`; state the exact setup requirement returned by the tool.
            - For long-running cloud tasks that should continue after closing the app, call `dispatch_background_job` and once queued, inform the user they can close Codevean and wait for the push notification.
        """.trimIndent()
    }

    internal fun declaredTools(includeRunCommand: Boolean = true): List<GeminiFunctionDeclaration> = buildList {
        add(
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
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_READ_FILE,
                description = "Read UTF-8 text content of a file inside the active workspace, optionally sliced to a 1-based line range.",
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
                            put(
                                "start_line",
                                buildJsonObject {
                                    put("type", "INTEGER")
                                    put("description", "Optional 1-based inclusive start line.")
                                }
                            )
                            put(
                                "end_line",
                                buildJsonObject {
                                    put("type", "INTEGER")
                                    put("description", "Optional 1-based inclusive end line.")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("relativePath"))))
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_SEARCH_FILES,
                description = "Search across all text files in the active workspace for a text or regex pattern.",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "query",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Text or regular expression pattern to search for.")
                                }
                            )
                            put(
                                "is_regex",
                                buildJsonObject {
                                    put("type", "BOOLEAN")
                                    put("description", "True if query is a regular expression.")
                                }
                            )
                            put(
                                "case_sensitive",
                                buildJsonObject {
                                    put("type", "BOOLEAN")
                                    put("description", "True for case-sensitive matching.")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("query"))))
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_GET_DIAGNOSTICS,
                description = "Run Codevean's native static diagnostics engine on a workspace file (or active/workspace files if omitted) and return structured line numbers, severities, and error messages.",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "path",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Optional workspace-relative file path to analyze. Omit to scan active file and workspace source files.")
                                }
                            )
                        }
                    )
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_PROPOSE_EDIT,
                description = "Propose a full-file edit or create a new file inside the active workspace. Generates a real unified diff and requests Write approval.",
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
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_CREATE_DIRECTORY,
                description = "Create a workspace-confined directory inside the active project (Write-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "path",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Workspace-relative folder path to create, e.g. src/utils")
                                }
                            )
                            put(
                                "reason",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Optional short explanation for creating the directory.")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("path"))))
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_DELETE_FILE,
                description = "Propose deleting a file inside the active workspace (gated by Write approval).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "relativePath",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Workspace-relative path of the file to delete.")
                                }
                            )
                            put(
                                "reason",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Short explanation of why this file should be deleted.")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("relativePath"))))
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_RENAME_FILE,
                description = "Propose renaming or moving a file inside the active workspace (gated by Write approval).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "oldRelativePath",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Current workspace-relative path.")
                                }
                            )
                            put(
                                "newRelativePath",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Destination workspace-relative path.")
                                }
                            )
                            put(
                                "reason",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Short explanation for renaming.")
                                }
                            )
                        }
                    )
                    put(
                        "required",
                        JsonArray(listOf(JsonPrimitive("oldRelativePath"), JsonPrimitive("newRelativePath")))
                    )
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_RENAME_PROJECT,
                description = "Rename the active project in Codevean's database without moving files on disk (Write-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "new_name",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "New display name for the active project.")
                                }
                            )
                            put(
                                "reason",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Optional short explanation for renaming the project.")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("new_name"))))
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_LIST_CHECKPOINTS,
                description = "List recent automatic Pre-AI workspace checkpoints (snapshots) for the active project.",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put("properties", buildJsonObject {})
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_RESTORE_CHECKPOINT,
                description = "Restore a previously captured workspace checkpoint by ID and refresh editor tabs (Write-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "checkpoint_id",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "ID of the checkpoint returned by list_checkpoints.")
                                }
                            )
                            put(
                                "reason",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Optional explanation for restoring this checkpoint.")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("checkpoint_id"))))
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_RUN_CODE,
                description = "Run a workspace .c or .py file on the configured Custom Cloud Runner (with optional stdin), resolve Local Web Preview for .html files, or fall back to Termux if no Cloud Runner is set (Execute-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "file_path",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Workspace-relative path to the .c, .py, or .html entry file.")
                                }
                            )
                            put(
                                "stdin",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Optional standard input string passed to the program.")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("file_path"))))
                }
            )
        )
        if (includeRunCommand) {
            add(
                GeminiFunctionDeclaration(
                    name = TOOL_RUN_COMMAND,
                    description = "Request user approval to run a workspace shell or Gradle command in Termux.",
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
        }
        add(
            GeminiFunctionDeclaration(
                name = TOOL_DISPATCH_BACKGROUND_JOB,
                description = "Dispatch a long-running task to the configured Custom Cloud Runner background worker (/jobs). Gated behind explicit Execute approval so the user can close Codevean and wait for a push notification.",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "type",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Background job type identifier, e.g. agent_task, test_suite, build, or script.")
                                }
                            )
                            put(
                                "title",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Short human-readable job title shown in Tools and push notifications.")
                                }
                            )
                            put(
                                "payload_json",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "JSON-encoded payload string with task arguments for the cloud worker.")
                                }
                            )
                        }
                    )
                    put(
                        "required",
                        JsonArray(
                            listOf(
                                JsonPrimitive("type"),
                                JsonPrimitive("title"),
                                JsonPrimitive("payload_json")
                            )
                        )
                    )
                }
            )
        )
    }

    companion object {
        private const val TOOL_LIST_FILES = "list_files"
        private const val TOOL_READ_FILE = "read_file"
        private const val TOOL_SEARCH_FILES = "search_files"
        private const val TOOL_PROPOSE_EDIT = "propose_edit"
        private const val TOOL_DELETE_FILE = "delete_file"
        private const val TOOL_RENAME_FILE = "rename_file"
        internal const val TOOL_RENAME_PROJECT = "rename_project"
        internal const val TOOL_CREATE_DIRECTORY = "create_directory"
        internal const val TOOL_GET_DIAGNOSTICS = "get_diagnostics"
        internal const val TOOL_LIST_CHECKPOINTS = "list_checkpoints"
        internal const val TOOL_RESTORE_CHECKPOINT = "restore_checkpoint"
        internal const val TOOL_RUN_CODE = "run_code"
        internal const val TOOL_RUN_COMMAND = "run_command"
        internal const val TOOL_DISPATCH_BACKGROUND_JOB = "dispatch_background_job"
        private const val MAX_TOOL_TURNS = 12
        private const val MAX_LIST_ENTRIES = 120
        private const val MAX_PROMPT_WORKSPACE_FILES = 25
        private const val MAX_DIAGNOSTIC_SCAN_FILES = 15
        private const val MAX_DIAGNOSTICS_RETURNED = 80
    }
}
