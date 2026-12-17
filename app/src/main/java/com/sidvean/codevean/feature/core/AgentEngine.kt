package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.local.IssueDao
import com.sidvean.codevean.core.data.memory.UserMemoryProfile
import com.sidvean.codevean.core.data.memory.UserMemoryStore
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.AiEffortLevel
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
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.BackgroundJobClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.core.engine.AgentCheckpointAndMemoryTools
import com.sidvean.codevean.feature.core.engine.AgentEngineDefaults
import com.sidvean.codevean.feature.core.engine.AgentExecutionAndGitTools
import com.sidvean.codevean.feature.core.engine.AgentPromptBuilder
import com.sidvean.codevean.feature.core.engine.AgentWorkspaceTools
import com.sidvean.codevean.feature.projects.ProjectsRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet

typealias ContextTruncationResult = com.sidvean.codevean.feature.core.engine.ContextTruncationResult
typealias CoreContextBudget = com.sidvean.codevean.feature.core.engine.CoreContextBudget
typealias ToolIntent = com.sidvean.codevean.feature.core.engine.ToolIntent
typealias ShellCommandInterception = com.sidvean.codevean.feature.core.engine.ShellCommandInterception
typealias ToolIntentRouter = com.sidvean.codevean.feature.core.engine.ToolIntentRouter

/**
 * 3-Gate Tool-Calling Agent Engine backed by [MultiProviderAiClient] (SSE) + [WorkspaceFileManager]
 * + [UnifiedDiffEngine] + [CodeDiagnosticsEngine] + [WorkspaceCheckpointManager] + [ExecutionRuntimeManager].
 *
 * Delegates prompt/budget assembly to [AgentPromptBuilder], file/search/edit/diagnostics tools to
 * [AgentWorkspaceTools], and execution/Git/CI/issue/checkpoint/memory tools to [AgentExecutionAndGitTools].
 */
class AgentEngine(
    private val multiProviderAiClient: MultiProviderAiClient,
    private val workspaceFileManager: WorkspaceFileManager,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val backgroundJobClient: BackgroundJobClient? = null,
    private val projectsRepository: ProjectsRepository? = null,
    private val workspaceCheckpointManager: WorkspaceCheckpointManager? = null,
    private val gitHubApiClient: GitHubApiClient? = null,
    private val baselineFilesDir: File? = null,
    private val issueDao: IssueDao? = null,
    private val userMemoryStore: UserMemoryStore? = null
) {

    internal typealias AutoVerifyDiagnosticsReport =
        com.sidvean.codevean.feature.core.engine.AutoVerifyDiagnosticsReport

    private val promptBuilder = AgentPromptBuilder(
        workspaceFileManager = workspaceFileManager,
        executionRuntimeManager = executionRuntimeManager,
        userMemoryStore = userMemoryStore
    )

    private val workspaceTools = AgentWorkspaceTools(
        workspaceFileManager = workspaceFileManager,
        projectsRepository = projectsRepository
    )

    private val executionAndGitTools = AgentExecutionAndGitTools(
        workspaceFileManager = workspaceFileManager,
        executionRuntimeManager = executionRuntimeManager,
        backgroundJobClient = backgroundJobClient,
        gitHubApiClient = gitHubApiClient,
        baselineFilesDir = baselineFilesDir,
        issueDao = issueDao,
        isIgnoredWorkspacePath = workspaceTools::isIgnoredWorkspacePath
    )

    private val checkpointAndMemoryTools = AgentCheckpointAndMemoryTools(
        workspaceCheckpointManager = workspaceCheckpointManager,
        userMemoryStore = userMemoryStore
    )

    suspend fun runAgentTurn(
        provider: AiProvider = AiProvider.GEMINI,
        modelId: String,
        customBaseUrl: String? = null,
        enableThinking: Boolean = true,
        effortLevel: AiEffortLevel = AiEffortLevel.STANDARD,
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
        allowRawShellCommand: Boolean? = null,
        remoteSlug: String? = null,
        branch: String? = null
    ): AgentRunResult {
        val workingContents = conversationHistory.toMutableList()
        val latestUserPrompt = ToolIntentRouter.extractLatestUserPrompt(conversationHistory)
        val detectedIntent = ToolIntentRouter.classify(latestUserPrompt)
        val userRequestedShell = ToolIntentRouter.requestsRawShellExecution(latestUserPrompt)
        val termuxReady = allowRawShellCommand ?: suspendRunCatching {
            executionRuntimeManager.isTermuxInstalled() &&
                executionRuntimeManager.hasTermuxRunCommandPermission()
        }.getOrDefault(false)
        val effectiveAllowRawShell = termuxReady && (allowRawShellCommand == true || userRequestedShell)
        val isSmallContextProvider = maxPromptCharBudget(provider) != null
        val maxFilesForPrompt = if (isSmallContextProvider) {
            AgentPromptBuilder.SMALL_CONTEXT_MAX_WORKSPACE_FILES
        } else {
            AgentPromptBuilder.MAX_PROMPT_WORKSPACE_FILES
        }
        val topWorkspaceFiles = (workspaceFilesPreview ?: workspaceTools.collectTopWorkspaceFiles(workspacePath))
            .take(maxFilesForPrompt)
        val effectiveBackend = executionBackend?.takeIf { it.isNotBlank() }
            ?: promptBuilder.resolveExecutionBackendLabel(
                workspacePath = workspacePath,
                activeFilePath = activeFilePath,
                projectTemplate = projectTemplate,
                termuxReady = termuxReady
            )
        var currentWorkspaceName = workspaceName

        val activeFileSnippetForBudget = if (isSmallContextProvider &&
            !activeFilePath.isNullOrBlank() &&
            !workspacePath.isNullOrBlank() &&
            !latestUserPrompt.contains(activeFilePath, ignoreCase = true)
        ) {
            promptBuilder.loadCompactActiveFileSnippet(workspacePath, activeFilePath)
        } else {
            null
        }

        val userMemoryProfile = userMemoryStore?.let { store ->
            suspendRunCatching { store.getProfileOnce() }.getOrNull()
        }
        val includeMemoryTools = userMemoryStore != null && (userMemoryProfile?.enabled != false)
        val turnTools = declaredTools(
            includeRunCommand = effectiveAllowRawShell,
            intent = detectedIntent,
            forceIncludeRunCommand = effectiveAllowRawShell && (allowRawShellCommand == true || userRequestedShell),
            includeMemoryTools = includeMemoryTools
        )
        val hasRawShellInTurn = turnTools.any { it.name == TOOL_RUN_COMMAND }
        val tools = listOf(GeminiTool(functionDeclarations = turnTools))
        var baseSystemPromptText = buildSystemPrompt(
            workspaceName = currentWorkspaceName,
            permissionMode = permissionMode,
            projectTemplate = projectTemplate,
            topWorkspaceFiles = topWorkspaceFiles,
            activeFilePath = activeFilePath,
            executionBackend = effectiveBackend,
            hasRawShellTool = hasRawShellInTurn,
            compactForSmallContext = isSmallContextProvider,
            userMemoryProfile = userMemoryProfile,
            includeMemoryTools = includeMemoryTools
        )
        val maxOutputTokens = if (provider == AiProvider.CODEVEAN_CLOUD) {
            MultiProviderAiClient.resolveCodeveanCloudMaxOutputTokens(modelId)
        } else {
            8192
        }
        val maxToolTurns = if (provider == AiProvider.CODEVEAN_CLOUD) {
            CODEVEAN_CLOUD_MAX_TOOL_TURNS
        } else {
            MAX_TOOL_TURNS
        }

        val accumulatedAssistantText = StringBuilder()
        val accumulatedThoughtText = StringBuilder()
        var latestTotalTokens = 0
        var cumulativeBilledTokens = 0
        var completedApiRequests = 0
        val inspectedPaths: MutableSet<String> = CopyOnWriteArraySet()
        val seenReadCalls = mutableMapOf<Pair<String, String>, Int>()
        val toolResponseContentIndices = mutableListOf<Int>()
        var workspaceEditedThisTurn = false
        var verifiedAfterLastEdit = false
        var autoVerifyTriggeredThisTurn = false
        val editedPathsThisTurn = linkedSetOf<String>()
        val intentionallyEmptyPathsThisTurn = linkedSetOf<String>()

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
            for (turn in 0 until maxToolTurns) {
                currentCoroutineContext().ensureActive()
                val (budgetedSystemText, budgetedContents) = applyPromptCharBudget(
                    provider = provider,
                    systemPromptText = baseSystemPromptText,
                    contents = workingContents,
                    activeFileSnippet = activeFileSnippetForBudget
                )
                val request = GeminiGenerateRequest(
                    systemInstruction = GeminiContent(
                        parts = listOf(GeminiPart(text = budgetedSystemText))
                    ),
                    contents = budgetedContents,
                    tools = tools,
                    generationConfig = GeminiGenerationConfig(
                        temperature = 0.25,
                        maxOutputTokens = maxOutputTokens
                    )
                )

                val turnText = StringBuilder()
                val turnThought = StringBuilder()
                val turnCalls = mutableListOf<GeminiFunctionCall>()
                val turnReasoningDetails = mutableListOf<JsonElement>()
                var turnReportedTotalTokens = 0

                var attempt = 0
                while (true) {
                    try {
                        multiProviderAiClient.streamGenerateContent(
                            provider = provider,
                            modelId = modelId,
                            requestPayload = request,
                            customBaseUrl = customBaseUrl,
                            enableThinking = enableThinking,
                            effortLevel = effortLevel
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
                                        turnReportedTotalTokens = maxOf(turnReportedTotalTokens, event.totalTokens)
                                    }
                                    callbacks.onUsageUpdated(
                                        promptTokens = event.promptTokens,
                                        candidatesTokens = event.candidatesTokens,
                                        totalTokens = latestTotalTokens
                                    )
                                }
                                is GeminiStreamEvent.CloudQuotaSynced -> {
                                    callbacks.onCloudQuotaSynced(event.snapshot)
                                }
                                is GeminiStreamEvent.KeepAlive -> Unit
                                is GeminiStreamEvent.Completed -> {
                                    freezeThinkingIfActive()
                                }
                            }
                        }
                        break
                    } catch (err: Throwable) {
                        val hasTurnOutput = turnText.isNotEmpty() || turnThought.isNotEmpty() || turnCalls.isNotEmpty()
                        if (attempt < MAX_TRANSIENT_STREAM_RETRIES &&
                            isRetryableTransientStreamError(err, hasTurnOutput)
                        ) {
                            currentCoroutineContext().ensureActive()
                            delay(transientRetryDelayMs(attempt))
                            attempt++
                        } else {
                            throw err
                        }
                    }
                }

                freezeThinkingIfActive()
                completedApiRequests++
                val billedThisRound = if (turnReportedTotalTokens > 0) {
                    turnReportedTotalTokens
                } else {
                    val promptChars = budgetedSystemText.length + promptBuilder.estimateContentsCharCount(budgetedContents)
                    val outputChars = turnText.length + turnThought.length +
                        turnCalls.sumOf { it.name.length + it.args.toString().length }
                    ((promptChars + outputChars) / 4).coerceAtLeast(1)
                }
                cumulativeBilledTokens += billedThisRound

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

                // Stop looping if model finished without invoking tools — except run one
                // lightweight post-edit diagnostics verification pass when edits are unverified.
                if (normalizedTurnCalls.isEmpty()) {
                    val remainingTurns = (maxToolTurns - 1) - turn
                    val canAutoVerify = workspaceEditedThisTurn &&
                        !verifiedAfterLastEdit &&
                        !autoVerifyTriggeredThisTurn &&
                        remainingTurns >= 2 &&
                        permissionMode != CorePermissionMode.PLAN_READ_ONLY &&
                        !workspacePath.isNullOrBlank() &&
                        workingContents.lastOrNull()?.role == "model"
                    if (canAutoVerify) {
                        autoVerifyTriggeredThisTurn = true
                        verifiedAfterLastEdit = true
                        val verifyReport = runAutoVerifyDiagnostics(
                            workspacePath = workspacePath!!,
                            editedPaths = editedPathsThisTurn.toList(),
                            activeFilePath = activeFilePath,
                            inspectedPaths = inspectedPaths,
                            callbacks = callbacks,
                            intentionallyEmptyPaths = intentionallyEmptyPathsThisTurn
                        )
                        if (verifyReport.errorCount > 0) {
                            workingContents += GeminiContent(
                                role = "user",
                                parts = listOf(
                                    GeminiPart(text = formatAutoVerifyFeedbackPrompt(verifyReport))
                                )
                            )
                            continue
                        }
                    }
                    break
                }

                // Execute tool calls: run contiguous pure read-only batches concurrently while
                // keeping writes, git mutations, and execute-gated tools strictly sequential.
                val currentToolRoundIndex = toolResponseContentIndices.size
                val responseParts = mutableListOf<GeminiPart>()
                val onWorkspaceNameUpdated: (String) -> Unit = { updated ->
                    currentWorkspaceName = updated
                    baseSystemPromptText = buildSystemPrompt(
                        workspaceName = currentWorkspaceName,
                        permissionMode = permissionMode,
                        projectTemplate = projectTemplate,
                        topWorkspaceFiles = topWorkspaceFiles,
                        activeFilePath = activeFilePath,
                        executionBackend = effectiveBackend,
                        hasRawShellTool = hasRawShellInTurn,
                        compactForSmallContext = isSmallContextProvider,
                        userMemoryProfile = userMemoryProfile,
                        includeMemoryTools = includeMemoryTools
                    )
                }

                var callIndex = 0
                while (callIndex < normalizedTurnCalls.size) {
                    currentCoroutineContext().ensureActive()
                    val firstCall = normalizedTurnCalls[callIndex]
                    if (isReadOnlyTool(firstCall.name)) {
                        val readBatch = mutableListOf<GeminiFunctionCall>()
                        while (callIndex < normalizedTurnCalls.size &&
                            isReadOnlyTool(normalizedTurnCalls[callIndex].name)
                        ) {
                            readBatch += normalizedTurnCalls[callIndex]
                            callIndex++
                        }

                        // Pre-check duplicate-read loop guard before launching parallel tasks
                        val seenInBatch = mutableSetOf<Pair<String, String>>()
                        val plannedBatch = readBatch.map { call ->
                            val key = call.name to canonicalArgsHash(call.args)
                            val isDuplicate = key in seenReadCalls || !seenInBatch.add(key)
                            Triple(call, key, isDuplicate)
                        }

                        val batchOutputs: List<JsonObject> = if (plannedBatch.count { !it.third } > 1) {
                            coroutineScope {
                                plannedBatch.map { (call, _, isDuplicate) ->
                                    async {
                                        if (isDuplicate) {
                                            AgentEngineDefaults.duplicateReadHintResponse()
                                        } else {
                                            executeToolCall(
                                                call = call,
                                                projectId = projectId,
                                                workspaceName = currentWorkspaceName,
                                                workspacePath = workspacePath,
                                                activeFilePath = activeFilePath,
                                                permissionMode = permissionMode,
                                                sessionAllowedCommands = sessionAllowedCommands,
                                                inspectedPaths = inspectedPaths,
                                                callbacks = callbacks,
                                                onWorkspaceNameUpdated = onWorkspaceNameUpdated,
                                                remoteSlug = remoteSlug,
                                                branch = branch
                                            )
                                        }
                                    }
                                }.awaitAll()
                            }
                        } else {
                            plannedBatch.map { (call, _, isDuplicate) ->
                                currentCoroutineContext().ensureActive()
                                if (isDuplicate) {
                                    AgentEngineDefaults.duplicateReadHintResponse()
                                } else {
                                    executeToolCall(
                                        call = call,
                                        projectId = projectId,
                                        workspaceName = currentWorkspaceName,
                                        workspacePath = workspacePath,
                                        activeFilePath = activeFilePath,
                                        permissionMode = permissionMode,
                                        sessionAllowedCommands = sessionAllowedCommands,
                                        inspectedPaths = inspectedPaths,
                                        callbacks = callbacks,
                                        onWorkspaceNameUpdated = onWorkspaceNameUpdated,
                                        remoteSlug = remoteSlug,
                                        branch = branch
                                    )
                                }
                            }
                        }

                        plannedBatch.forEachIndexed { idx, (call, key, isDuplicate) ->
                            val toolOutput = batchOutputs[idx]
                            val resultStatus = toolOutput["status"]?.jsonPrimitive?.contentOrNull
                            if (!isDuplicate && resultStatus != "error") {
                                seenReadCalls[key] = currentToolRoundIndex
                                if (call.name == TOOL_GET_DIAGNOSTICS && workspaceEditedThisTurn) {
                                    verifiedAfterLastEdit = true
                                }
                            }
                            responseParts += GeminiPart(
                                functionResponse = GeminiFunctionResponse(
                                    name = call.name,
                                    response = toolOutput,
                                    callId = call.callId
                                )
                            )
                        }
                    } else {
                        val call = firstCall
                        callIndex++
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
                            onWorkspaceNameUpdated = onWorkspaceNameUpdated,
                            remoteSlug = remoteSlug,
                            branch = branch
                        )
                        val resultStatus = toolOutput["status"]?.jsonPrimitive?.contentOrNull
                        if (call.name in AgentEngineDefaults.WORKSPACE_MUTATING_TOOLS &&
                            resultStatus !in AgentEngineDefaults.NON_MUTATING_RESULT_STATUSES
                        ) {
                            seenReadCalls.clear()
                        }
                        if (call.name in EDIT_VERIFICATION_TRACKED_TOOLS &&
                            resultStatus in AgentEngineDefaults.EDIT_SUCCESS_STATUSES
                        ) {
                            workspaceEditedThisTurn = true
                            verifiedAfterLastEdit = false
                            recordEditedPathsFromToolOutput(
                                toolName = call.name,
                                toolArgs = call.args,
                                toolOutput = toolOutput,
                                editedPaths = editedPathsThisTurn,
                                intentionallyEmptyPaths = intentionallyEmptyPathsThisTurn
                            )
                        } else if (call.name == TOOL_RUN_CODE &&
                            resultStatus !in AgentEngineDefaults.NON_MUTATING_RESULT_STATUSES &&
                            workspaceEditedThisTurn
                        ) {
                            verifiedAfterLastEdit = true
                        }
                        responseParts += GeminiPart(
                            functionResponse = GeminiFunctionResponse(
                                name = call.name,
                                response = toolOutput,
                                callId = call.callId
                            )
                        )
                    }
                }

                // Graceful wind-up nudge when only 1 tool turn remains
                if (maxToolTurns >= 2 && turn == maxToolTurns - 2) {
                    responseParts += GeminiPart(text = WIND_UP_TURN_NUDGE)
                }

                workingContents += GeminiContent(role = "user", parts = responseParts)
                toolResponseContentIndices += workingContents.lastIndex

                // Compact stale read-only outputs once the turn exceeds 6 tool rounds
                compactStaleToolResponsesInPlace(
                    workingContents = workingContents,
                    toolResponseContentIndices = toolResponseContentIndices
                )
                if (toolResponseContentIndices.size > STALE_COMPACTION_TRIGGER_ROUNDS) {
                    val compactedUpToRound = (toolResponseContentIndices.size - STALE_COMPACTION_KEEP_RECENT_ROUNDS)
                        .coerceAtLeast(0)
                    seenReadCalls.entries.removeAll { (key, recordedRound) ->
                        key.first in AgentEngineDefaults.COMPACTABLE_READ_TOOLS && recordedRound < compactedUpToRound
                    }
                }

                if (turn == maxToolTurns - 1) {
                    exhaustedToolTurns = true
                }
            }
            if (exhaustedToolTurns) {
                val notice = "> [!WARNING] $MAX_TOOL_TURNS_WARNING_MARKER$maxToolTurns) for this turn."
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
            totalTokens = latestTotalTokens,
            cumulativeTokens = cumulativeBilledTokens.coerceAtLeast(latestTotalTokens),
            apiRequestCount = completedApiRequests.coerceAtLeast(1),
            reachedMaxToolTurns = exhaustedToolTurns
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
        onWorkspaceNameUpdated: (String) -> Unit = {},
        remoteSlug: String? = null,
        branch: String? = null
    ): JsonObject {
        when (call.name) {
            TOOL_DISPATCH_BACKGROUND_JOB -> return executionAndGitTools.handleDispatchBackgroundJob(
                args = call.args,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
                callbacks = callbacks
            )
            TOOL_RENAME_PROJECT -> return workspaceTools.handleRenameProject(
                args = call.args,
                projectId = projectId,
                workspaceName = workspaceName,
                permissionMode = permissionMode,
                callbacks = callbacks,
                onWorkspaceNameUpdated = onWorkspaceNameUpdated
            )
            TOOL_LIST_CHECKPOINTS -> return checkpointAndMemoryTools.handleListCheckpoints(
                projectId = projectId,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_GET_BUILD_LOGS -> return executionAndGitTools.handleGetBuildLogs(
                args = call.args,
                remoteSlug = remoteSlug,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_MANAGE_ISSUES -> return executionAndGitTools.handleManageIssues(
                args = call.args,
                projectId = projectId,
                permissionMode = permissionMode,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_TRIGGER_APK_BUILD -> return executionAndGitTools.handleTriggerApkBuild(
                args = call.args,
                workspaceName = workspaceName,
                remoteSlug = remoteSlug,
                defaultBranch = branch,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
                callbacks = callbacks
            )
            TOOL_SAVE_USER_MEMORY -> return checkpointAndMemoryTools.handleSaveUserMemory(
                args = call.args,
                callbacks = callbacks
            )
            TOOL_DELETE_USER_MEMORY -> return checkpointAndMemoryTools.handleDeleteUserMemory(
                args = call.args,
                callbacks = callbacks
            )
            TOOL_UPDATE_PLAN -> return workspaceTools.handleUpdatePlan(
                args = call.args,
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
            TOOL_LIST_FILES -> workspaceTools.handleListFiles(
                args = call.args,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_READ_FILE -> workspaceTools.handleReadFile(
                args = call.args,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_READ_FILES -> workspaceTools.handleReadFiles(
                args = call.args,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_GET_FILE_SYMBOLS -> workspaceTools.handleGetFileSymbols(
                args = call.args,
                workspacePath = workspacePath,
                activeFilePath = activeFilePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_SEARCH_FILES -> workspaceTools.handleSearchFiles(
                args = call.args,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_REPLACE_IN_WORKSPACE -> workspaceTools.handleReplaceInWorkspace(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                callbacks = callbacks
            )
            TOOL_GIT_STATUS -> executionAndGitTools.handleGitStatus(
                projectId = projectId,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_GIT_DIFF -> executionAndGitTools.handleGitDiff(
                args = call.args,
                projectId = projectId,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_GIT_COMMIT_AND_PUSH -> executionAndGitTools.handleGitCommitAndPush(
                args = call.args,
                projectId = projectId,
                workspaceName = workspaceName,
                workspacePath = workspacePath,
                remoteSlug = remoteSlug,
                defaultBranch = branch,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
                callbacks = callbacks
            )
            TOOL_START_WEB_PREVIEW -> executionAndGitTools.handleStartWebPreview(
                args = call.args,
                workspaceName = workspaceName,
                workspacePath = workspacePath,
                activeFilePath = activeFilePath,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
                callbacks = callbacks
            )
            TOOL_PATCH_FILE -> workspaceTools.handlePatchFile(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_PROPOSE_EDIT -> workspaceTools.handleProposeEdit(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_DELETE_FILE -> workspaceTools.handleDeleteFile(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                callbacks = callbacks
            )
            TOOL_RENAME_FILE -> workspaceTools.handleRenameFile(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_CREATE_DIRECTORY -> workspaceTools.handleCreateDirectory(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                callbacks = callbacks
            )
            TOOL_GET_DIAGNOSTICS -> workspaceTools.handleGetDiagnostics(
                args = call.args,
                workspacePath = workspacePath,
                activeFilePath = activeFilePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_RESTORE_CHECKPOINT -> checkpointAndMemoryTools.handleRestoreCheckpoint(
                args = call.args,
                projectId = projectId,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                callbacks = callbacks
            )
            TOOL_RUN_CODE -> executionAndGitTools.handleRunCode(
                args = call.args,
                workspaceName = workspaceName,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
                callbacks = callbacks
            )
            TOOL_RUN_COMMAND -> executionAndGitTools.handleRunCommand(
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

    internal suspend fun runAutoVerifyDiagnostics(
        workspacePath: String,
        editedPaths: List<String>,
        activeFilePath: String?,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks,
        intentionallyEmptyPaths: Set<String> = emptySet()
    ): AutoVerifyDiagnosticsReport = workspaceTools.runAutoVerifyDiagnostics(
        workspacePath = workspacePath,
        editedPaths = editedPaths,
        activeFilePath = activeFilePath,
        inspectedPaths = inspectedPaths,
        callbacks = callbacks,
        intentionallyEmptyPaths = intentionallyEmptyPaths
    )

    internal fun buildSystemPrompt(
        workspaceName: String,
        permissionMode: CorePermissionMode,
        projectTemplate: String? = null,
        topWorkspaceFiles: List<String> = emptyList(),
        activeFilePath: String? = null,
        executionBackend: String? = null,
        hasRawShellTool: Boolean = false,
        compactForSmallContext: Boolean = false,
        userMemoryProfile: UserMemoryProfile? = null,
        includeMemoryTools: Boolean = false
    ): String = promptBuilder.buildSystemPrompt(
        workspaceName = workspaceName,
        permissionMode = permissionMode,
        projectTemplate = projectTemplate,
        topWorkspaceFiles = topWorkspaceFiles,
        activeFilePath = activeFilePath,
        executionBackend = executionBackend,
        hasRawShellTool = hasRawShellTool,
        compactForSmallContext = compactForSmallContext,
        userMemoryProfile = userMemoryProfile,
        includeMemoryTools = includeMemoryTools
    )

    internal fun maxPromptCharBudget(provider: AiProvider): Int? =
        promptBuilder.maxPromptCharBudget(provider)

    internal fun applyPromptCharBudget(
        provider: AiProvider,
        systemPromptText: String,
        contents: List<GeminiContent>,
        activeFileSnippet: String? = null
    ): Pair<String, List<GeminiContent>> = promptBuilder.applyPromptCharBudget(
        provider = provider,
        systemPromptText = systemPromptText,
        contents = contents,
        activeFileSnippet = activeFileSnippet
    )

    internal fun declaredTools(
        includeRunCommand: Boolean = true,
        intent: ToolIntent = ToolIntent.GENERAL,
        forceIncludeRunCommand: Boolean = false,
        includeMemoryTools: Boolean = (userMemoryStore != null)
    ): List<GeminiFunctionDeclaration> = promptBuilder.declaredTools(
        includeRunCommand = includeRunCommand,
        intent = intent,
        forceIncludeRunCommand = forceIncludeRunCommand,
        includeMemoryTools = includeMemoryTools
    )

    companion object {
        private const val TOOL_LIST_FILES = AgentEngineDefaults.TOOL_LIST_FILES
        private const val TOOL_READ_FILE = AgentEngineDefaults.TOOL_READ_FILE
        internal const val TOOL_READ_FILES = AgentEngineDefaults.TOOL_READ_FILES
        private const val TOOL_SEARCH_FILES = AgentEngineDefaults.TOOL_SEARCH_FILES
        internal const val TOOL_GET_FILE_SYMBOLS = AgentEngineDefaults.TOOL_GET_FILE_SYMBOLS
        internal const val TOOL_REPLACE_IN_WORKSPACE = AgentEngineDefaults.TOOL_REPLACE_IN_WORKSPACE
        internal const val TOOL_GIT_STATUS = AgentEngineDefaults.TOOL_GIT_STATUS
        internal const val TOOL_GIT_DIFF = AgentEngineDefaults.TOOL_GIT_DIFF
        internal const val TOOL_GIT_COMMIT_AND_PUSH = AgentEngineDefaults.TOOL_GIT_COMMIT_AND_PUSH
        internal const val TOOL_GET_BUILD_LOGS = AgentEngineDefaults.TOOL_GET_BUILD_LOGS
        internal const val TOOL_MANAGE_ISSUES = AgentEngineDefaults.TOOL_MANAGE_ISSUES
        internal const val TOOL_START_WEB_PREVIEW = AgentEngineDefaults.TOOL_START_WEB_PREVIEW
        internal const val TOOL_TRIGGER_APK_BUILD = AgentEngineDefaults.TOOL_TRIGGER_APK_BUILD
        internal const val TOOL_SAVE_USER_MEMORY = AgentEngineDefaults.TOOL_SAVE_USER_MEMORY
        internal const val TOOL_DELETE_USER_MEMORY = AgentEngineDefaults.TOOL_DELETE_USER_MEMORY
        internal const val TOOL_UPDATE_PLAN = AgentEngineDefaults.TOOL_UPDATE_PLAN
        internal const val TOOL_PATCH_FILE = AgentEngineDefaults.TOOL_PATCH_FILE
        internal const val TOOL_PROPOSE_EDIT = AgentEngineDefaults.TOOL_PROPOSE_EDIT
        internal const val TOOL_DELETE_FILE = AgentEngineDefaults.TOOL_DELETE_FILE
        internal const val TOOL_RENAME_FILE = AgentEngineDefaults.TOOL_RENAME_FILE
        internal const val TOOL_RENAME_PROJECT = AgentEngineDefaults.TOOL_RENAME_PROJECT
        internal const val TOOL_CREATE_DIRECTORY = AgentEngineDefaults.TOOL_CREATE_DIRECTORY
        internal const val TOOL_GET_DIAGNOSTICS = AgentEngineDefaults.TOOL_GET_DIAGNOSTICS
        internal const val TOOL_LIST_CHECKPOINTS = AgentEngineDefaults.TOOL_LIST_CHECKPOINTS
        internal const val TOOL_RESTORE_CHECKPOINT = AgentEngineDefaults.TOOL_RESTORE_CHECKPOINT
        internal const val TOOL_RUN_CODE = AgentEngineDefaults.TOOL_RUN_CODE
        internal const val TOOL_RUN_COMMAND = AgentEngineDefaults.TOOL_RUN_COMMAND
        internal const val TOOL_DISPATCH_BACKGROUND_JOB = AgentEngineDefaults.TOOL_DISPATCH_BACKGROUND_JOB

        internal const val MAX_TOOL_TURNS = AgentEngineDefaults.MAX_TOOL_TURNS
        internal const val CODEVEAN_CLOUD_MAX_TOOL_TURNS = AgentEngineDefaults.CODEVEAN_CLOUD_MAX_TOOL_TURNS
        internal const val CODEVEAN_CLOUD_MAX_PROMPT_CHARS = AgentEngineDefaults.CODEVEAN_CLOUD_MAX_PROMPT_CHARS
        internal const val MAX_BATCH_READ_FILES = AgentEngineDefaults.MAX_BATCH_READ_FILES
        internal const val MAX_PLAN_STEPS = AgentEngineDefaults.MAX_PLAN_STEPS
        internal const val DEFAULT_BATCH_READ_CHARS_PER_FILE = AgentEngineDefaults.DEFAULT_BATCH_READ_CHARS_PER_FILE
        internal const val STALE_COMPACTION_TRIGGER_ROUNDS = AgentEngineDefaults.STALE_COMPACTION_TRIGGER_ROUNDS
        internal const val STALE_COMPACTION_KEEP_RECENT_ROUNDS = AgentEngineDefaults.STALE_COMPACTION_KEEP_RECENT_ROUNDS
        internal const val DUPLICATE_READ_LOOP_HINT = AgentEngineDefaults.DUPLICATE_READ_LOOP_HINT
        internal const val WIND_UP_TURN_NUDGE = AgentEngineDefaults.WIND_UP_TURN_NUDGE
        internal const val MAX_TOOL_TURNS_WARNING_MARKER = AgentEngineDefaults.MAX_TOOL_TURNS_WARNING_MARKER
        internal val EDIT_VERIFICATION_TRACKED_TOOLS = AgentEngineDefaults.EDIT_VERIFICATION_TRACKED_TOOLS
        internal val TRANSIENT_RETRYABLE_HTTP_CODES = AgentEngineDefaults.TRANSIENT_RETRYABLE_HTTP_CODES
        internal const val MAX_TRANSIENT_STREAM_RETRIES = AgentEngineDefaults.MAX_TRANSIENT_STREAM_RETRIES

        internal fun parsePlanStepStatus(raw: String): PlanStepStatus =
            AgentWorkspaceTools.parsePlanStepStatus(raw)

        internal fun recordEditedPathsFromToolOutput(
            toolName: String,
            toolArgs: JsonObject,
            toolOutput: JsonObject,
            editedPaths: MutableSet<String>,
            intentionallyEmptyPaths: MutableSet<String>? = null
        ) = AgentWorkspaceTools.recordEditedPathsFromToolOutput(
            toolName = toolName,
            toolArgs = toolArgs,
            toolOutput = toolOutput,
            editedPaths = editedPaths,
            intentionallyEmptyPaths = intentionallyEmptyPaths
        )

        internal fun formatAutoVerifyFeedbackPrompt(report: AutoVerifyDiagnosticsReport): String =
            AgentWorkspaceTools.formatAutoVerifyFeedbackPrompt(report)

        internal fun isReadOnlyTool(toolName: String): Boolean =
            AgentEngineDefaults.isReadOnlyTool(toolName)

        internal fun canonicalArgsHash(args: JsonObject): String =
            AgentEngineDefaults.canonicalArgsHash(args)

        internal fun findVerbatimMatchOffsets(text: String, needle: String): List<Int> =
            AgentWorkspaceTools.findVerbatimMatchOffsets(text, needle)

        internal fun findNearbyLineHints(fileContent: String, oldString: String, maxHints: Int = 5): List<String> =
            AgentWorkspaceTools.findNearbyLineHints(fileContent, oldString, maxHints)

        internal fun compactStaleToolResponsesInPlace(
            workingContents: MutableList<GeminiContent>,
            toolResponseContentIndices: List<Int>,
            triggerRounds: Int = STALE_COMPACTION_TRIGGER_ROUNDS,
            keepRecentRounds: Int = STALE_COMPACTION_KEEP_RECENT_ROUNDS
        ) = AgentEngineDefaults.compactStaleToolResponsesInPlace(
            workingContents = workingContents,
            toolResponseContentIndices = toolResponseContentIndices,
            triggerRounds = triggerRounds,
            keepRecentRounds = keepRecentRounds
        )

        internal fun compactStaleToolResponseContent(content: GeminiContent): GeminiContent =
            AgentEngineDefaults.compactStaleToolResponseContent(content)

        internal fun isRetryableTransientStreamError(
            error: Throwable,
            hasEmittedTurnOutput: Boolean
        ): Boolean = AgentEngineDefaults.isRetryableTransientStreamError(error, hasEmittedTurnOutput)

        internal fun transientRetryDelayMs(attemptIndex: Int): Long =
            AgentEngineDefaults.transientRetryDelayMs(attemptIndex)
    }
}
