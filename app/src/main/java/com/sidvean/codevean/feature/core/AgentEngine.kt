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
import com.sidvean.codevean.core.data.remote.ModelCapabilities
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.remote.RunRetryBudget
import com.sidvean.codevean.core.data.remote.StreamRetryPolicy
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
import com.sidvean.codevean.feature.core.engine.ReadKey
import com.sidvean.codevean.feature.core.engine.ToolPermissionDecision
import com.sidvean.codevean.feature.core.engine.ToolPermissionGate
import com.sidvean.codevean.feature.projects.ProjectsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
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
        branch: String? = null,
        initialContinuationState: TurnContinuationState? = null,
        contextWindowTokens: Int? = null,
        activeCursorLine: Int? = null,
        attachedFilePaths: List<String> = emptyList(),
        sessionId: String? = null,
        retryBudget: RunRetryBudget = RunRetryBudget()
    ): AgentRunResult {
        val workingContents = conversationHistory.toMutableList()
        val latestUserPrompt = ToolIntentRouter.extractLatestUserPrompt(conversationHistory)
        val detectedIntent = ToolIntentRouter.classify(latestUserPrompt)
        val additiveIntents = ToolIntentRouter.classifyAdditive(latestUserPrompt)
        val isTeachingTurn = (permissionMode == CorePermissionMode.LEARN) ||
            ToolIntentRouter.isTeachingIntent(latestUserPrompt)
        val effectivePermissionMode = if (isTeachingTurn) CorePermissionMode.LEARN else permissionMode
        val includeRichUiFormatting = ToolIntentRouter.wantsRichVisualFormatting(
            prompt = latestUserPrompt,
            permissionMode = effectivePermissionMode
        )
        val userRequestedShell = ToolIntentRouter.requestsRawShellExecution(latestUserPrompt)
        val termuxReady = allowRawShellCommand ?: suspendRunCatching {
            executionRuntimeManager.isTermuxInstalled() &&
                executionRuntimeManager.hasTermuxRunCommandPermission()
        }.getOrDefault(false)
        val effectiveAllowRawShell = !effectivePermissionMode.isReadOnlyLocked &&
            termuxReady && (allowRawShellCommand == true || userRequestedShell)
        val isSmallContextProvider = (provider == AiProvider.CODEVEAN_CLOUD)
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

        // Turn-1 active-file pre-seeding for ALL providers (capped + minified skipped)
        val activeFileSnippetForBudget = if (!activeFilePath.isNullOrBlank() &&
            !workspacePath.isNullOrBlank() &&
            attachedFilePaths.none {
                AgentEngineDefaults.normalizeCachePath(it).equals(
                    AgentEngineDefaults.normalizeCachePath(activeFilePath),
                    ignoreCase = true
                )
            }
        ) {
            promptBuilder.loadCompactActiveFileSnippet(
                workspacePath = workspacePath,
                activeFilePath = activeFilePath,
                maxChars = if (isSmallContextProvider) 2_400 else AgentPromptBuilder.ACTIVE_FILE_PRESEED_MAX_CHARS,
                maxLines = AgentPromptBuilder.ACTIVE_FILE_PRESEED_MAX_LINES,
                cursorLine = activeCursorLine
            )
        } else {
            null
        }

        val userMemoryProfile = userMemoryStore?.let { store ->
            suspendRunCatching { store.getProfileOnce() }.getOrNull()
        }
        val includeMemoryTools = userMemoryStore != null &&
            (userMemoryProfile?.enabled != false) &&
            !effectivePermissionMode.isReadOnlyLocked
        // Lock declared tool list at Turn 1 for the entire run (KV prompt cache stability).
        val turnTools = declaredTools(
            includeRunCommand = effectiveAllowRawShell,
            intent = detectedIntent,
            forceIncludeRunCommand = effectiveAllowRawShell && (allowRawShellCommand == true || userRequestedShell),
            includeMemoryTools = includeMemoryTools,
            readOnlyLocked = effectivePermissionMode.isReadOnlyLocked,
            additionalIntents = additiveIntents
        )
        val hasRawShellInTurn = turnTools.any { it.name == TOOL_RUN_COMMAND }
        val tools = listOf(GeminiTool(functionDeclarations = turnTools))
        val continuationContextBlock = initialContinuationState
            ?.let(CoreContextPromptBuilder::buildContinuationContextBlock)
            .orEmpty()
        // Freeze baseSystemPromptText at Turn 1 for the duration of the run (KV prompt cache stability).
        val baseSystemPromptText = buildSystemPrompt(
            workspaceName = currentWorkspaceName,
            permissionMode = effectivePermissionMode,
            projectTemplate = projectTemplate,
            topWorkspaceFiles = topWorkspaceFiles,
            activeFilePath = activeFilePath,
            executionBackend = effectiveBackend,
            hasRawShellTool = hasRawShellInTurn,
            compactForSmallContext = isSmallContextProvider,
            userMemoryProfile = userMemoryProfile,
            includeMemoryTools = includeMemoryTools,
            includeRichUiFormatting = includeRichUiFormatting
        ) + if (continuationContextBlock.isNotBlank()) "\n\n$continuationContextBlock" else ""
        // Pin Copilot Fusion sub-model at Turn 1 for the entire run (KV cache + routing stickiness).
        val pinnedModelId = if (provider == AiProvider.GITHUB_COPILOT &&
            AiProvider.isCopilotFusionModelId(modelId)
        ) {
            AiProvider.resolveCopilotFusionWireModel(modelId, effortLevel)
        } else {
            modelId
        }
        val isReasoningTurn = ModelCapabilities.isReasoningModel(provider, pinnedModelId)
        val maxOutputTokens = if (provider == AiProvider.CODEVEAN_CLOUD) {
            MultiProviderAiClient.resolveCodeveanCloudMaxOutputTokens(pinnedModelId)
        } else {
            ModelCapabilities.maxOutputTokensCap(provider, pinnedModelId)
        }
        val maxToolTurns = if (provider == AiProvider.CODEVEAN_CLOUD) {
            CODEVEAN_CLOUD_MAX_TOOL_TURNS
        } else {
            MAX_TOOL_TURNS
        }
        val outerTurnTimeoutMs = ModelCapabilities.outerTurnTimeoutMs(provider)
        val outerSoftWrapUpMs = ModelCapabilities.outerSoftWrapUpMs(provider)
        val runStartWallMs = System.currentTimeMillis()
        var approvalWaitAccumulatedMs = 0L

        val accumulatedAssistantText = StringBuilder()
        val accumulatedThoughtText = StringBuilder()
        var latestTotalTokens = 0
        var cumulativeBilledTokens = 0
        var completedApiRequests = 0
        val inspectedPaths: MutableSet<String> = CopyOnWriteArraySet()
        suspend fun preseedInspectedPathIfExists(candidatePath: String) {
            if (candidatePath.isBlank() || candidatePath.contains(':') || workspacePath.isNullOrBlank()) return
            val normalized = AgentEngineDefaults.normalizeCachePath(candidatePath)
            val exists = suspendRunCatching {
                val f = workspaceFileManager.resolveConfinedFile(workspacePath, normalized)
                f.exists() && f.isFile
            }.getOrDefault(false)
            if (exists) {
                inspectedPaths += normalized
            }
        }
        // ADR-04: Pre-seed inspectedPaths from TurnContinuationState after verifying files still exist on disk
        initialContinuationState?.inspectedPaths?.forEach { savedPath ->
            preseedInspectedPathIfExists(savedPath)
        }
        // Pre-seed active file snippet and explicit @file attachments when verified on disk.
        if (activeFileSnippetForBudget != null && !activeFilePath.isNullOrBlank()) {
            preseedInspectedPathIfExists(activeFilePath)
        }
        attachedFilePaths.forEach { attachedPath ->
            preseedInspectedPathIfExists(attachedPath)
        }
        AT_FILE_MENTION_REGEX.findAll(latestUserPrompt).forEach { match ->
            preseedInspectedPathIfExists(match.groupValues[1])
        }

        val seenReadCalls = mutableMapOf<ReadKey, Int>()
        val readKeysByRound = mutableMapOf<Int, MutableSet<ReadKey>>()
        val toolResponseContentIndices = mutableListOf<Int>()
        val recentToolSummaries = mutableListOf<String>()
        initialContinuationState?.recentToolSummaries?.takeLast(5)?.let { recentToolSummaries.addAll(it) }
        var latestPlanSteps: List<CorePlanStep> = initialContinuationState?.activePlanSteps.orEmpty()
        var workspaceEditedThisTurn = false
        var verifiedAfterLastEdit = false
        var verifyRetriesRemaining = 2
        val editedPathsThisTurn = linkedSetOf<String>()
        val dirtyPaths = linkedSetOf<String>()
        val intentionallyEmptyPathsThisTurn = linkedSetOf<String>()

        // ADR-09: Plan update nudge & terminal reconciliation state
        var mutatingCallsSincePlanUpdate = 0
        var sentPlanProgressNudge = false
        var turnEndedWithErrorOrCancel = false

        // ADR-02: Dual-axis deterministic circuit breaker counters
        var consecutiveCachedReads = 0
        var consecutiveToolFailures = 0
        var lastFailSignature: String? = null
        var forceSynthesisNextTurn = false
        var circuitBreakerNotice: String? = null
        var trippedCircuitBreaker = false
        var softWindUpNoticeNextTurn: String? = null
        var malformedToolArgRetries = 0
        var didEmergencyCompactThisTurn = false
        var activePauseReason: TurnPauseReason? = null

        val trackingCallbacks = object : AgentGateCallbacks by callbacks {
            override fun onPlanUpdated(steps: List<CorePlanStep>) {
                latestPlanSteps = steps
                mutatingCallsSincePlanUpdate = 0
                callbacks.onPlanUpdated(steps)
            }

            override suspend fun awaitWriteApproval(writeApproval: WriteApprovalData): WriteGateDecision {
                val waitStart = System.currentTimeMillis()
                return try {
                    callbacks.awaitWriteApproval(writeApproval)
                } finally {
                    approvalWaitAccumulatedMs += (System.currentTimeMillis() - waitStart).coerceAtLeast(0L)
                }
            }

            override suspend fun awaitExecuteApproval(executeApproval: ExecuteApprovalData): ExecuteGateDecision {
                val waitStart = System.currentTimeMillis()
                return try {
                    callbacks.awaitExecuteApproval(executeApproval)
                } finally {
                    approvalWaitAccumulatedMs += (System.currentTimeMillis() - waitStart).coerceAtLeast(0L)
                }
            }
        }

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

        fun recordToolSummary(toolName: String, args: JsonObject, status: String?) {
            val target = args["relativePath"]?.jsonPrimitive?.contentOrNull
                ?: args["path"]?.jsonPrimitive?.contentOrNull
                ?: args["filePath"]?.jsonPrimitive?.contentOrNull
                ?: args["query"]?.jsonPrimitive?.contentOrNull
                ?: args["command"]?.jsonPrimitive?.contentOrNull
                ?: ""
            val entry = if (target.isNotBlank()) {
                "$toolName(${target.take(48)}): ${status ?: "ok"}"
            } else {
                "$toolName: ${status ?: "ok"}"
            }.take(120)
            recentToolSummaries += entry
            while (recentToolSummaries.size > 5) {
                recentToolSummaries.removeAt(0)
            }
        }

        var exhaustedToolTurns = false
        try {
            for (turn in 0 until maxToolTurns) {
                currentCoroutineContext().ensureActive()
                val activeElapsedMs = (System.currentTimeMillis() - runStartWallMs - approvalWaitAccumulatedMs)
                    .coerceAtLeast(0L)
                val remainingOuterMs = outerTurnTimeoutMs - activeElapsedMs
                if (remainingOuterMs <= 0L) {
                    activePauseReason = TurnPauseReason.OUTER_TIMEOUT_REACHED
                    break
                }
                val isSoftWrapUpTime = activeElapsedMs >= outerSoftWrapUpMs
                if (isSoftWrapUpTime && softWindUpNoticeNextTurn.isNullOrBlank()) {
                    softWindUpNoticeNextTurn = WIND_UP_TURN_NUDGE
                }
                val isFinalCapTurn = (maxToolTurns >= 2 && turn == maxToolTurns - 1)
                val stripToolsForTurn = forceSynthesisNextTurn || isFinalCapTurn
                val turnToolsPayload = if (stripToolsForTurn) emptyList() else tools
                val (budgetedSystemText, budgetedContents) = applyPromptCharBudget(
                    provider = provider,
                    systemPromptText = baseSystemPromptText,
                    contents = workingContents,
                    activeFileSnippet = activeFileSnippetForBudget,
                    contextWindowTokens = contextWindowTokens
                )
                val turnSystemText = buildString {
                    append(budgetedSystemText)
                    val cbNote = circuitBreakerNotice
                    when {
                        forceSynthesisNextTurn && !cbNote.isNullOrBlank() -> {
                            append("\n\n")
                            append(cbNote)
                        }
                        isFinalCapTurn -> {
                            append("\n\n")
                            append(AgentEngineDefaults.FINAL_SYNTHESIS_TURN_NUDGE)
                        }
                        !softWindUpNoticeNextTurn.isNullOrBlank() -> {
                            append("\n\n")
                            append(softWindUpNoticeNextTurn)
                        }
                    }
                }
                softWindUpNoticeNextTurn = null
                val request = GeminiGenerateRequest(
                    systemInstruction = GeminiContent(
                        parts = listOf(GeminiPart(text = turnSystemText))
                    ),
                    contents = budgetedContents,
                    tools = turnToolsPayload,
                    generationConfig = GeminiGenerationConfig(
                        temperature = if (isReasoningTurn) null else 0.25,
                        maxOutputTokens = maxOutputTokens
                    )
                )

                val turnText = StringBuilder()
                val turnThought = StringBuilder()
                val turnCalls = mutableListOf<GeminiFunctionCall>()
                val turnReasoningDetails = mutableListOf<JsonElement>()
                var turnReportedTotalTokens = 0

                var recoveredMalformedArgsThisTurn = false
                var recoveredContextOverflowThisTurn = false
                var pausedDueToTimeoutOrOverflow = false
                while (true) {
                    try {
                        val roundRemainingMs = (outerTurnTimeoutMs - (System.currentTimeMillis() - runStartWallMs - approvalWaitAccumulatedMs))
                            .coerceAtLeast(1L)
                        withTimeout(roundRemainingMs) {
                            multiProviderAiClient.streamGenerateContent(
                                provider = provider,
                                modelId = pinnedModelId,
                                requestPayload = request,
                                customBaseUrl = customBaseUrl,
                                enableThinking = enableThinking,
                                effortLevel = effortLevel,
                                sessionId = sessionId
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
                                            val needsSeparator = accumulatedThoughtText.isNotEmpty() && turnThought.isEmpty()
                                            if (needsSeparator) {
                                                accumulatedThoughtText.append("\n\n")
                                            }
                                            turnThought.append(event.text)
                                            accumulatedThoughtText.append(event.text)
                                            if (callbacks.usesIncrementalDeltas) {
                                                val delta = if (needsSeparator) "\n\n${event.text}" else event.text
                                                callbacks.onThoughtDeltaChunk(delta)
                                            } else {
                                                callbacks.onThoughtDelta(accumulatedThoughtText.toString())
                                            }
                                        }
                                    }
                                    is GeminiStreamEvent.TextChunk -> {
                                        if (event.text.isNotEmpty()) {
                                            freezeThinkingIfActive()
                                            val needsSeparator = accumulatedAssistantText.isNotEmpty() && turnText.isEmpty()
                                            if (needsSeparator) {
                                                accumulatedAssistantText.append("\n\n")
                                            }
                                            turnText.append(event.text)
                                            accumulatedAssistantText.append(event.text)
                                            if (callbacks.usesIncrementalDeltas) {
                                                val delta = if (needsSeparator) "\n\n${event.text}" else event.text
                                                callbacks.onTextDeltaChunk(delta)
                                            } else {
                                                callbacks.onTextDelta(accumulatedAssistantText.toString())
                                            }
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
                        }
                        break
                    } catch (err: Throwable) {
                        if (err is TimeoutCancellationException || err is java.util.concurrent.TimeoutException) {
                            val hasPartialProgress = turn > 0 ||
                                workspaceEditedThisTurn ||
                                latestPlanSteps.isNotEmpty() ||
                                accumulatedAssistantText.isNotEmpty() ||
                                turnText.isNotEmpty() ||
                                inspectedPaths.isNotEmpty()
                            if (hasPartialProgress) {
                                activePauseReason = TurnPauseReason.OUTER_TIMEOUT_REACHED
                                pausedDueToTimeoutOrOverflow = true
                                break
                            }
                            throw err
                        }
                        if (err is CancellationException) throw err
                        // Phase 13D: Emergency aggressive compaction on HTTP 400 context_length_exceeded + 1 automatic retry
                        if (multiProviderAiClient.isContextLengthExceededError(err)) {
                            if (!didEmergencyCompactThisTurn) {
                                didEmergencyCompactThisTurn = true
                                val emergencyCompacted = compactStaleToolResponsesInPlace(
                                    workingContents = workingContents,
                                    toolResponseContentIndices = toolResponseContentIndices,
                                    triggerRounds = 0,
                                    keepRecentRounds = 2
                                )
                                if (emergencyCompacted.isNotEmpty()) {
                                    val keysToEvict = emergencyCompacted.flatMap { r -> readKeysByRound[r].orEmpty() }.toSet()
                                    if (keysToEvict.isNotEmpty()) {
                                        seenReadCalls.entries.removeAll { (key, recordedRound) ->
                                            recordedRound in emergencyCompacted && key in keysToEvict
                                        }
                                    }
                                }
                                recoveredContextOverflowThisTurn = true
                                break
                            } else {
                                activePauseReason = TurnPauseReason.CONTEXT_COMPACTED
                                pausedDueToTimeoutOrOverflow = true
                                break
                            }
                        }
                        // ADR-06: Recover from malformed/truncated tool-call JSON without crashing the turn
                        if (multiProviderAiClient.isMalformedToolArgsError(err) &&
                            malformedToolArgRetries < AgentEngineDefaults.MAX_MALFORMED_TOOL_ARG_RETRIES
                        ) {
                            malformedToolArgRetries++
                            val failedTool = multiProviderAiClient.extractMalformedToolName(err) ?: "tool"
                            val syntheticCallId = "call_malformed_${turn}_$malformedToolArgRetries"
                            val modelPartList = buildList {
                                if (turnText.isNotEmpty()) add(GeminiPart(text = turnText.toString()))
                                add(
                                    GeminiPart(
                                        functionCall = GeminiFunctionCall(
                                            name = failedTool,
                                            args = JsonObject(emptyMap()),
                                            callId = syntheticCallId
                                        )
                                    )
                                )
                            }
                            workingContents += GeminiContent(role = "model", parts = modelPartList)
                            workingContents += GeminiContent(
                                role = "user",
                                parts = listOf(
                                    GeminiPart(
                                        functionResponse = GeminiFunctionResponse(
                                            name = failedTool,
                                            response = AgentEngineDefaults.malformedToolArgsErrorResponse(failedTool),
                                            callId = syntheticCallId
                                        )
                                    )
                                )
                            )
                            toolResponseContentIndices += workingContents.lastIndex
                            recordToolSummary(failedTool, JsonObject(emptyMap()), "malformed_tool_args")
                            recoveredMalformedArgsThisTurn = true
                            break
                        }
                        val hasTurnOutput = turnText.isNotEmpty() || turnThought.isNotEmpty() || turnCalls.isNotEmpty()
                        val retryDecision = StreamRetryPolicy.evaluateAndConsume(
                            error = err,
                            hasReceivedAnyOutput = hasTurnOutput,
                            budget = retryBudget
                        )
                        if (retryDecision.shouldRetry) {
                            currentCoroutineContext().ensureActive()
                            delay(retryDecision.delayMs)
                        } else {
                            throw err
                        }
                    }
                }

                freezeThinkingIfActive()
                if (pausedDueToTimeoutOrOverflow) {
                    break
                }
                if (recoveredContextOverflowThisTurn) {
                    continue
                }
                completedApiRequests++
                if (recoveredMalformedArgsThisTurn) {
                    continue
                }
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

                // If this turn had tools stripped (circuit breaker or final wind-up turn), stop cleanly
                if (stripToolsForTurn) {
                    if (isFinalCapTurn && !trippedCircuitBreaker) {
                        exhaustedToolTurns = true
                    }
                    break
                }

                // Stop looping if model finished without invoking tools — except run up to
                // verifyRetriesRemaining = 2 strict post-edit diagnostics verification passes when edits are unverified.
                if (normalizedTurnCalls.isEmpty()) {
                    val remainingTurns = (maxToolTurns - 1) - turn
                    val canAutoVerify = workspaceEditedThisTurn &&
                        !verifiedAfterLastEdit &&
                        verifyRetriesRemaining > 0 &&
                        remainingTurns >= 2 &&
                        !effectivePermissionMode.isReadOnlyLocked &&
                        !workspacePath.isNullOrBlank() &&
                        workingContents.lastOrNull()?.role == "model"
                    if (canAutoVerify) {
                        verifyRetriesRemaining--
                        val verifyReport = runAutoVerifyDiagnostics(
                            workspacePath = workspacePath,
                            editedPaths = dirtyPaths.ifEmpty { editedPathsThisTurn }.toList(),
                            activeFilePath = activeFilePath,
                            inspectedPaths = inspectedPaths,
                            callbacks = trackingCallbacks,
                            intentionallyEmptyPaths = intentionallyEmptyPathsThisTurn
                        )
                        if (verifyReport.errorCount == 0) {
                            verifiedAfterLastEdit = true
                        } else {
                            verifiedAfterLastEdit = false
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
                val roundReadKeys = readKeysByRound.getOrPut(currentToolRoundIndex) { mutableSetOf() }
                val responseParts = mutableListOf<GeminiPart>()
                var pendingWorkspaceRenameNote: String? = null
                val onWorkspaceNameUpdated: (String) -> Unit = { updated ->
                    // Keep baseSystemPromptText frozen for KV prompt cache stability; surface rename via tool result note.
                    currentWorkspaceName = updated
                    pendingWorkspaceRenameNote = "<system_note>Workspace display name updated to '$updated'.</system_note>"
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

                        // Pre-check canonical duplicate-read loop guard before launching parallel tasks
                        val seenInBatch = mutableSetOf<ReadKey>()
                        val plannedBatch = readBatch.map { call ->
                            val keys = AgentEngineDefaults.readCacheKeys(call.name, call.args)
                            val isDuplicate = keys.isNotEmpty() && keys.all { it in seenReadCalls || it in seenInBatch }
                            if (!isDuplicate) {
                                seenInBatch.addAll(keys)
                            }
                            Triple(call, keys, isDuplicate)
                        }

                        val batchOutputs: List<JsonObject> = if (plannedBatch.count { !it.third } > 1) {
                            coroutineScope {
                                plannedBatch.map { (call, _, isDuplicate) ->
                                    async {
                                        if (isDuplicate) {
                                            AgentEngineDefaults.duplicateReadHintResponse(1)
                                        } else {
                                            executeToolCall(
                                                call = call,
                                                projectId = projectId,
                                                workspaceName = currentWorkspaceName,
                                                workspacePath = workspacePath,
                                                activeFilePath = activeFilePath,
                                                permissionMode = effectivePermissionMode,
                                                sessionAllowedCommands = sessionAllowedCommands,
                                                inspectedPaths = inspectedPaths,
                                                callbacks = trackingCallbacks,
                                                onWorkspaceNameUpdated = onWorkspaceNameUpdated,
                                                remoteSlug = remoteSlug,
                                                branch = branch,
                                                existingPlanSteps = latestPlanSteps
                                            )
                                        }
                                    }
                                }.awaitAll()
                            }
                        } else {
                            plannedBatch.map { (call, _, isDuplicate) ->
                                currentCoroutineContext().ensureActive()
                                if (isDuplicate) {
                                    AgentEngineDefaults.duplicateReadHintResponse(1)
                                } else {
                                    executeToolCall(
                                        call = call,
                                        projectId = projectId,
                                        workspaceName = currentWorkspaceName,
                                        workspacePath = workspacePath,
                                        activeFilePath = activeFilePath,
                                        permissionMode = effectivePermissionMode,
                                        sessionAllowedCommands = sessionAllowedCommands,
                                        inspectedPaths = inspectedPaths,
                                        callbacks = trackingCallbacks,
                                        onWorkspaceNameUpdated = onWorkspaceNameUpdated,
                                        remoteSlug = remoteSlug,
                                        branch = branch,
                                        existingPlanSteps = latestPlanSteps
                                    )
                                }
                            }
                        }

                        plannedBatch.forEachIndexed { idx, (call, keys, isDuplicate) ->
                            val rawOutput = batchOutputs[idx]
                            val finalOutput: JsonObject
                            if (isDuplicate) {
                                consecutiveCachedReads++
                                finalOutput = AgentEngineDefaults.duplicateReadHintResponse(consecutiveCachedReads)
                                if (consecutiveCachedReads >= 3) {
                                    forceSynthesisNextTurn = true
                                    trippedCircuitBreaker = true
                                    circuitBreakerNotice =
                                        "[System notice: Circuit breaker tripped after $consecutiveCachedReads consecutive repeated cached reads. All tools are disabled for this turn. Provide an immediate, concise user-facing summary of your findings and remaining steps.]"
                                }
                            } else {
                                finalOutput = rawOutput
                                val resultStatus = finalOutput["status"]?.jsonPrimitive?.contentOrNull
                                if (resultStatus != "error") {
                                    consecutiveCachedReads = 0
                                    consecutiveToolFailures = 0
                                    lastFailSignature = null
                                    keys.forEach { k ->
                                        seenReadCalls[k] = currentToolRoundIndex
                                        roundReadKeys += k
                                    }
                                    // ADR-05: get_diagnostics marks verified ONLY when errorCount == 0 and ALL dirtyPaths covered
                                    if (call.name == TOOL_GET_DIAGNOSTICS &&
                                        workspaceEditedThisTurn &&
                                        resultStatus == "ok"
                                    ) {
                                        val diagErrors = finalOutput["errorCount"]?.jsonPrimitive?.intOrNull ?: -1
                                        val scannedSet = runCatching { finalOutput["scannedFiles"]?.jsonArray }
                                            .getOrNull()
                                            ?.mapNotNull { el ->
                                                el.jsonPrimitive.contentOrNull
                                                    ?.let(AgentEngineDefaults::normalizeCachePath)
                                            }
                                            ?.toSet()
                                            .orEmpty()
                                        val requiredPaths = dirtyPaths
                                            .map(AgentEngineDefaults::normalizeCachePath)
                                            .toSet()
                                        val coversAllDirty = requiredPaths.isEmpty() || scannedSet.containsAll(requiredPaths)
                                        if (diagErrors == 0 && coversAllDirty) {
                                            verifiedAfterLastEdit = true
                                        } else {
                                            verifiedAfterLastEdit = false
                                        }
                                    }
                                }
                            }
                            recordToolSummary(
                                call.name,
                                call.args,
                                finalOutput["status"]?.jsonPrimitive?.contentOrNull
                            )
                            responseParts += GeminiPart(
                                functionResponse = GeminiFunctionResponse(
                                    name = call.name,
                                    response = finalOutput,
                                    callId = call.callId
                                )
                            )
                        }
                    } else {
                        val call = firstCall
                        callIndex++
                        val rawToolOutput = executeToolCall(
                            call = call,
                            projectId = projectId,
                            workspaceName = currentWorkspaceName,
                            workspacePath = workspacePath,
                            activeFilePath = activeFilePath,
                            permissionMode = effectivePermissionMode,
                            sessionAllowedCommands = sessionAllowedCommands,
                            inspectedPaths = inspectedPaths,
                            callbacks = trackingCallbacks,
                            onWorkspaceNameUpdated = onWorkspaceNameUpdated,
                            remoteSlug = remoteSlug,
                            branch = branch,
                            existingPlanSteps = latestPlanSteps
                        )
                        val resultStatus = rawToolOutput["status"]?.jsonPrimitive?.contentOrNull
                        val isFailure = resultStatus in AgentEngineDefaults.FAILURE_LOOP_RESULT_STATUSES

                        val renameNote = pendingWorkspaceRenameNote
                        pendingWorkspaceRenameNote = null
                        val toolOutputWithRename = if (!renameNote.isNullOrBlank()) {
                            buildJsonObject {
                                rawToolOutput.forEach { (k, v) -> put(k, v) }
                                put("system_note", renameNote)
                            }
                        } else {
                            rawToolOutput
                        }

                        var toolOutput = if (isFailure) {
                            val errorCode = toolOutputWithRename["code"]?.jsonPrimitive?.contentOrNull
                                ?: resultStatus
                                ?: "error"
                            val sig = "${call.name}:${canonicalArgsHash(call.args)}:$errorCode"
                            if (sig == lastFailSignature) {
                                consecutiveToolFailures++
                            } else {
                                lastFailSignature = sig
                                consecutiveToolFailures = 1
                            }
                            if (consecutiveToolFailures >= 3) {
                                forceSynthesisNextTurn = true
                                trippedCircuitBreaker = true
                                circuitBreakerNotice =
                                    "[System notice: Circuit breaker tripped after $consecutiveToolFailures identical tool failures ($sig). All tools are disabled for this turn. Report the exact failure and attempted fix clearly to the user.]"
                            }
                            if (consecutiveToolFailures == 2) {
                                buildJsonObject {
                                    toolOutputWithRename.forEach { (k, v) -> put(k, v) }
                                    val existingHint = toolOutputWithRename["hint"]?.jsonPrimitive?.contentOrNull
                                    val combined = if (!existingHint.isNullOrBlank()) {
                                        "$existingHint ${AgentEngineDefaults.FAILURE_LOOP_WARNING}"
                                    } else {
                                        AgentEngineDefaults.FAILURE_LOOP_WARNING
                                    }
                                    put("hint", combined)
                                }
                            } else {
                                toolOutputWithRename
                            }
                        } else {
                            consecutiveToolFailures = 0
                            lastFailSignature = null
                            if (resultStatus !in AgentEngineDefaults.NON_MUTATING_RESULT_STATUSES) {
                                consecutiveCachedReads = 0
                            }
                            toolOutputWithRename
                        }

                        // ADR-01: Selective per-path read-cache invalidation + workspace tree cache invalidation
                        if (call.name in AgentEngineDefaults.WORKSPACE_MUTATING_TOOLS &&
                            resultStatus !in AgentEngineDefaults.NON_MUTATING_RESULT_STATUSES
                        ) {
                            workspaceTools.invalidateWorkspaceTreeCache(workspacePath)
                            AgentEngineDefaults.invalidateReadCacheForMutation(
                                seenReadCalls = seenReadCalls,
                                toolName = call.name,
                                args = call.args,
                                output = toolOutput
                            )
                            mutatingCallsSincePlanUpdate++
                            // ADR-09: One-time nudge when >= 2 mutating calls happen with 0 completed plan steps.
                            if (!sentPlanProgressNudge &&
                                latestPlanSteps.isNotEmpty() &&
                                mutatingCallsSincePlanUpdate >= 2 &&
                                latestPlanSteps.none { it.status == PlanStepStatus.COMPLETED }
                            ) {
                                sentPlanProgressNudge = true
                                toolOutput = buildJsonObject {
                                    toolOutput.forEach { (k, v) -> put(k, v) }
                                    val existingHint = toolOutput["hint"]?.jsonPrimitive?.contentOrNull
                                    val nudge = "Plan progress reminder: call update_plan with partial [{id, status}] patches to mark completed/active steps."
                                    put("hint", if (!existingHint.isNullOrBlank()) "$existingHint $nudge" else nudge)
                                }
                            }
                        }

                        // ADR-05: Strict post-edit dirty tracking & run_code verification gate
                        if (call.name in EDIT_VERIFICATION_TRACKED_TOOLS &&
                            (resultStatus in AgentEngineDefaults.EDIT_SUCCESS_STATUSES ||
                                (call.name == TOOL_WRITE_FILES && resultStatus == "partial"))
                        ) {
                            workspaceEditedThisTurn = true
                            verifiedAfterLastEdit = false
                            verifyRetriesRemaining = 2
                            recordEditedPathsFromToolOutput(
                                toolName = call.name,
                                toolArgs = call.args,
                                toolOutput = toolOutput,
                                editedPaths = editedPathsThisTurn,
                                intentionallyEmptyPaths = intentionallyEmptyPathsThisTurn
                            )
                            recordEditedPathsFromToolOutput(
                                toolName = call.name,
                                toolArgs = call.args,
                                toolOutput = toolOutput,
                                editedPaths = dirtyPaths,
                                intentionallyEmptyPaths = null
                            )
                        } else if (call.name == TOOL_RUN_CODE && workspaceEditedThisTurn) {
                            val exitCode = toolOutput["exitCode"]?.jsonPrimitive?.intOrNull
                            val succeededRun =
                                resultStatus !in AgentEngineDefaults.NON_MUTATING_RESULT_STATUSES &&
                                    resultStatus != "command_failed" &&
                                    (resultStatus == "preview_ready" || (resultStatus == "executed" && exitCode == 0))
                            if (succeededRun) {
                                verifiedAfterLastEdit = true
                            }
                        }

                        recordToolSummary(call.name, call.args, resultStatus)
                        responseParts += GeminiPart(
                            functionResponse = GeminiFunctionResponse(
                                name = call.name,
                                response = toolOutput,
                                callId = call.callId
                            )
                        )
                    }
                }

                // ADR-03: Keep functionResponse-only frames strictly pure! Deliver soft wind-up
                // reminder via next turn's systemInstruction instead of appending a text part here.
                if (maxToolTurns >= 2 && turn == maxToolTurns - 2) {
                    softWindUpNoticeNextTurn = WIND_UP_TURN_NUDGE
                }

                workingContents += GeminiContent(role = "user", parts = responseParts)
                toolResponseContentIndices += workingContents.lastIndex

                // ADR-01: Compact stale read/list outputs (exempting small outputs) + heavy tools,
                // and ONLY evict seenReadCalls keys whose round was actually compacted.
                val compactedRounds = compactStaleToolResponsesInPlace(
                    workingContents = workingContents,
                    toolResponseContentIndices = toolResponseContentIndices
                )
                if (compactedRounds.isNotEmpty()) {
                    val keysToEvict = compactedRounds.flatMap { r -> readKeysByRound[r].orEmpty() }.toSet()
                    if (keysToEvict.isNotEmpty()) {
                        seenReadCalls.entries.removeAll { (key, recordedRound) ->
                            recordedRound in compactedRounds && key in keysToEvict
                        }
                    }
                }

                if (turn == maxToolTurns - 1 && !trippedCircuitBreaker) {
                    exhaustedToolTurns = true
                    activePauseReason = TurnPauseReason.TURN_BUDGET_REACHED
                }
            }
            if (exhaustedToolTurns && activePauseReason == null) {
                activePauseReason = TurnPauseReason.TURN_BUDGET_REACHED
            }
        } catch (err: Throwable) {
            turnEndedWithErrorOrCancel = true
            throw err
        } finally {
            freezeThinkingIfActive()
            // ADR-09: Reconcile any lingering IN_PROGRESS steps before final UI state emission.
            if (latestPlanSteps.any { it.status == PlanStepStatus.IN_PROGRESS }) {
                val reconciled = if (!turnEndedWithErrorOrCancel && !trippedCircuitBreaker && verifiedAfterLastEdit) {
                    latestPlanSteps.map { step ->
                        if (step.status == PlanStepStatus.IN_PROGRESS) {
                            step.copy(status = PlanStepStatus.COMPLETED)
                        } else {
                            step
                        }
                    }
                } else if (turnEndedWithErrorOrCancel || trippedCircuitBreaker) {
                    latestPlanSteps.map { step ->
                        if (step.status == PlanStepStatus.IN_PROGRESS) {
                            step.copy(status = PlanStepStatus.FAILED)
                        } else {
                            step
                        }
                    }
                } else {
                    latestPlanSteps
                }
                if (reconciled != latestPlanSteps) {
                    latestPlanSteps = reconciled
                    callbacks.onPlanUpdated(reconciled)
                }
            }
        }

        val nextMilestone = latestPlanSteps.firstOrNull {
            it.status == PlanStepStatus.IN_PROGRESS || it.status == PlanStepStatus.PENDING
        }?.label
        val continuationSnapshot = TurnContinuationState(
            inspectedPaths = inspectedPaths.filter { !it.contains(':') }.toSet(),
            modifiedPaths = editedPathsThisTurn.toSet(),
            activePlanSteps = latestPlanSteps,
            recentToolSummaries = recentToolSummaries.takeLast(5),
            nextMilestoneLabel = nextMilestone
        )

        return AgentRunResult(
            finalText = accumulatedAssistantText.toString().trim(),
            totalTokens = latestTotalTokens,
            cumulativeTokens = cumulativeBilledTokens.coerceAtLeast(latestTotalTokens),
            apiRequestCount = completedApiRequests.coerceAtLeast(1),
            reachedMaxToolTurns = exhaustedToolTurns,
            isTutorResponse = isTeachingTurn,
            continuationState = continuationSnapshot,
            pauseReason = activePauseReason,
            trippedCircuitBreaker = trippedCircuitBreaker,
            verifiedAfterLastEdit = if (workspaceEditedThisTurn) verifiedAfterLastEdit else true,
            madeWorkspaceEdits = workspaceEditedThisTurn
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
        branch: String? = null,
        existingPlanSteps: List<CorePlanStep> = emptyList()
    ): JsonObject {
        // ADR-06: Detect malformed-args sentinel passed by adapters or tests
        if (call.args.containsKey(AgentEngineDefaults.MALFORMED_TOOL_ARGS_SENTINEL)) {
            return AgentEngineDefaults.malformedToolArgsErrorResponse(call.name)
        }
        // ADR-08: Centralized permission gate invoked once before dispatching to any handler
        val permissionDecision = ToolPermissionGate.evaluate(
            toolName = call.name,
            args = call.args,
            permissionMode = permissionMode
        )
        if (permissionDecision is ToolPermissionDecision.Deny) {
            return buildJsonObject {
                put("status", "blocked")
                call.args["relativePath"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    put("relativePath", it)
                }
                call.args["checkpoint_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    put("checkpointId", it)
                }
                call.args["file_path"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    put("filePath", it)
                }
                call.args["command"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    put("command", it)
                }
                call.args["query"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    put("query", it)
                }
                call.args["path"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    put("path", it)
                }
                call.args["action"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    put("action", it)
                }
                put("reason", permissionDecision.reason)
            }
        }
        if (call.name == TOOL_DELETE_USER_MEMORY && permissionDecision is ToolPermissionDecision.RequireApproval) {
            val queryOrId = call.args["queryOrId"]?.jsonPrimitive?.contentOrNull
                ?: call.args["query_or_id"]?.jsonPrimitive?.contentOrNull
                ?: call.args["query"]?.jsonPrimitive?.contentOrNull
                ?: call.args["id"]?.jsonPrimitive?.contentOrNull
                ?: "memory item"
            val gateId = "write_mem_del_${System.nanoTime()}"
            val approval = WriteApprovalData(
                id = gateId,
                filePath = "memory/$queryOrId",
                fileName = "Core Memory",
                shortSummary = "Delete memory: $queryOrId",
                hunkLabel = "Forget saved memory",
                beforeLines = listOf(queryOrId),
                proposedLines = emptyList(),
                unifiedLines = listOf(
                    DiffLine(kind = DiffLineKind.REMOVED, text = queryOrId, oldLineNumber = 1, newLineNumber = null)
                ),
                originalContent = queryOrId,
                proposedContent = "",
                explanation = "Delete saved memory matching '$queryOrId'.",
                status = WriteGateStatus.PENDING
            )
            val accepted = callbacks.awaitWriteApproval(approval) is WriteGateDecision.Accept
            if (!accepted) {
                callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected deleting memory.")
                return buildJsonObject {
                    put("status", "rejected")
                    put("queryOrId", queryOrId)
                }
            }
            callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, "", "Approved deleting memory.")
        }
        return try {
            executeToolCallUnchecked(
                call = call,
                projectId = projectId,
                workspaceName = workspaceName,
                workspacePath = workspacePath,
                activeFilePath = activeFilePath,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks,
                onWorkspaceNameUpdated = onWorkspaceNameUpdated,
                remoteSlug = remoteSlug,
                branch = branch,
                existingPlanSteps = existingPlanSteps
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            buildJsonObject {
                put("status", "error")
                put("code", "tool_exception")
                put("recoverable", true)
                put("error", "Tool '${call.name}' failed: ${err.message ?: err::class.simpleName ?: "unexpected error"}")
            }
        }
    }

    private suspend fun executeToolCallUnchecked(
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
        branch: String? = null,
        existingPlanSteps: List<CorePlanStep> = emptyList()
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
                callbacks = callbacks,
                existingSteps = existingPlanSteps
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
            TOOL_WRITE_FILES -> workspaceTools.handleWriteFiles(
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
        includeMemoryTools: Boolean = false,
        includeRichUiFormatting: Boolean = true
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
        includeMemoryTools = includeMemoryTools,
        includeRichUiFormatting = includeRichUiFormatting
    )

    internal fun maxPromptCharBudget(
        provider: AiProvider,
        contextWindowTokens: Int? = null
    ): Int? = if (contextWindowTokens != null) {
        promptBuilder.maxPromptCharBudget(provider, contextWindowTokens)
    } else {
        promptBuilder.maxPromptCharBudget(provider)
    }

    internal fun applyPromptCharBudget(
        provider: AiProvider,
        systemPromptText: String,
        contents: List<GeminiContent>,
        activeFileSnippet: String? = null,
        contextWindowTokens: Int? = null
    ): Pair<String, List<GeminiContent>> = if (contextWindowTokens != null) {
        promptBuilder.applyPromptCharBudget(
            provider = provider,
            systemPromptText = systemPromptText,
            contents = contents,
            activeFileSnippet = activeFileSnippet,
            contextWindowTokens = contextWindowTokens
        )
    } else {
        promptBuilder.applyPromptCharBudget(
            provider = provider,
            systemPromptText = systemPromptText,
            contents = contents,
            activeFileSnippet = activeFileSnippet
        )
    }

    internal fun declaredTools(
        includeRunCommand: Boolean = true,
        intent: ToolIntent = ToolIntent.GENERAL,
        forceIncludeRunCommand: Boolean = false,
        includeMemoryTools: Boolean = (userMemoryStore != null),
        readOnlyLocked: Boolean = false,
        additionalIntents: Set<ToolIntent> = emptySet()
    ): List<GeminiFunctionDeclaration> = promptBuilder.declaredTools(
        includeRunCommand = includeRunCommand,
        intent = intent,
        forceIncludeRunCommand = forceIncludeRunCommand,
        includeMemoryTools = includeMemoryTools,
        readOnlyLocked = readOnlyLocked,
        additionalIntents = additionalIntents
    )

    companion object {
        private val AT_FILE_MENTION_REGEX = Regex("(?:^|\\s)@([A-Za-z0-9_./-]+\\.[A-Za-z0-9]{1,12})")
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
        internal const val TOOL_WRITE_FILES = AgentEngineDefaults.TOOL_WRITE_FILES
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
        ): Set<Int> = AgentEngineDefaults.compactStaleToolResponsesInPlace(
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
