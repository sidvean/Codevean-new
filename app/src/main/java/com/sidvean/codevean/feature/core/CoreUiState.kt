package com.sidvean.codevean.feature.core

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import com.sidvean.codevean.core.data.preferences.CodeveanCloudQuota
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.CopilotUsageReport
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointItem

/**
 * Dynamic Gemini model descriptor populated from `GET /v1beta/models` (filtered for `generateContent`),
 * with sensible fallback defaults when offline or before a BYOK key is saved.
 */
@Immutable
data class CoreModelOption(
    val id: String,
    val displayName: String,
    val contextWindowTokens: Int = 128_000,
    val description: String = ""
) {
    companion object {
        val FALLBACK_MODELS: List<CoreModelOption> = listOf(
            CoreModelOption(
                id = "gemini-2.5-pro",
                displayName = "Gemini 2.5 Pro",
                contextWindowTokens = 1_048_576,
                description = "Deep reasoning and multi-file refactoring"
            ),
            CoreModelOption(
                id = "gemini-2.5-flash",
                displayName = "Gemini 2.5 Flash",
                contextWindowTokens = 1_048_576,
                description = "Fast streaming responses and tool calling"
            ),
            CoreModelOption(
                id = "gemini-2.0-flash",
                displayName = "Gemini 2.0 Flash",
                contextWindowTokens = 1_048_576,
                description = "Low-latency coding assistant"
            )
        )

        val DEFAULT: CoreModelOption = FALLBACK_MODELS[1]
    }
}

enum class ThreadGroup {
    TODAY,
    PAST_7_DAYS,
    OLDER
}

enum class CoreMessageRole {
    USER,
    ASSISTANT
}

enum class DiffLineKind {
    CONTEXT,
    ADDED,
    REMOVED
}

@Immutable
data class DiffLine(
    val kind: DiffLineKind,
    val text: String,
    val oldLineNumber: Int? = null,
    val newLineNumber: Int? = null
)

enum class WriteGateStatus {
    PENDING,
    ACCEPTED,
    REJECTED,
    CONFLICT
}

enum class ExecuteGateStatus {
    PENDING,
    RUNNING,
    RAN_ONCE,
    ALLOWED_FOR_SESSION,
    DENIED,
    FAILED,
    PERMISSION_REQUIRED
}

@Immutable
data class ReadStatusCardData(
    val summary: String = "No files changed",
    val inspectedPaths: List<String>
)

@Immutable
data class WriteApprovalData(
    val id: String,
    val filePath: String,
    val fileName: String,
    val shortSummary: String,
    val hunkLabel: String = "Hunk 1 of 1",
    val beforeLines: List<String>,
    val proposedLines: List<String>,
    val unifiedLines: List<DiffLine>,
    val originalContent: String = "",
    val proposedContent: String = "",
    val originalHash: String = "",
    val originalFileExisted: Boolean = true,
    val explanation: String = "",
    val status: WriteGateStatus = WriteGateStatus.PENDING,
    val conflictMessage: String? = null,
    val isExpandedInline: Boolean = false
)

@Immutable
data class ExecuteApprovalData(
    val id: String,
    val command: String,
    val workingDirectoryLabel: String,
    val safetyNote: String,
    val status: ExecuteGateStatus = ExecuteGateStatus.PENDING,
    val commandOutput: String? = null
)

enum class PlanStepStatus {
    PENDING,
    IN_PROGRESS,
    COMPLETED
}

@Immutable
data class CorePlanStep(
    val id: String,
    val label: String,
    val status: PlanStepStatus
)

@Immutable
sealed interface AgentTraceStep {
    @Immutable
    data class ReadFile(val path: String, val lineCount: Int) : AgentTraceStep
    @Immutable
    data class ListFiles(val path: String, val count: Int) : AgentTraceStep
    @Immutable
    data class ProposedEdit(
        val path: String,
        val added: Int,
        val removed: Int,
        val applied: Boolean = true,
        val isCreated: Boolean = false,
        val writeGateId: String? = null,
        val unifiedLines: List<DiffLine> = emptyList()
    ) : AgentTraceStep
    @Immutable
    data class ExecutedCommand(val cmd: String, val success: Boolean) : AgentTraceStep
    @Immutable
    data class SearchedFiles(val query: String, val matchCount: Int) : AgentTraceStep
    @Immutable
    data class FileOperation(
        val actionLabel: String,
        val path: String,
        val success: Boolean = true
    ) : AgentTraceStep
    @Immutable
    data class MemoryUpdated(
        val actionLabel: String,
        val summary: String,
        val success: Boolean = true
    ) : AgentTraceStep
}

@Immutable
data class CoreMessage(
    val id: String,
    val role: CoreMessageRole,
    val text: String,
    val timestampLabel: String = "now",
    val attachedContexts: List<String> = emptyList(),
    val thoughtText: String = "",
    val thinkingDurationMs: Long = 0L,
    val workedDurationMs: Long = 0L,
    val turnStartedAtMs: Long = 0L,
    val isThinking: Boolean = false,
    val traceSteps: List<AgentTraceStep> = emptyList(),
    val readStatus: ReadStatusCardData? = null,
    val writeApproval: WriteApprovalData? = null,
    val executeApproval: ExecuteApprovalData? = null,
    val isStreaming: Boolean = false,
    val reachedMaxToolTurns: Boolean = false
) {
    val hasReachedMaxToolTurns: Boolean
        get() = reachedMaxToolTurns ||
            text.contains(AgentEngine.MAX_TOOL_TURNS_WARNING_MARKER)
}

@Immutable
data class CoreThread(
    val id: String,
    val title: String,
    val subtitle: String,
    val group: ThreadGroup,
    val tokenCount: Int,
    val modelId: String = CoreModelOption.DEFAULT.id,
    val updatedAtMs: Long = 0L,
    val messages: List<CoreMessage> = emptyList()
)

@Immutable
data class LearnStep(
    val index: Int,
    val label: String,
    val title: String,
    val explanation: String,
    val diffLines: List<DiffLine> = emptyList(),
    val checkpointQuiz: QuizSpec? = null
)

@Immutable
data class LearnWalkthroughState(
    val sourceWriteGateId: String? = null,
    val isPauseEnabled: Boolean = true,
    val currentStepIndex: Int = 0,
    val steps: List<LearnStep> = emptyList()
)

enum class ComposerContextChip(val tag: String) {
    FILE("@file"),
    FOLDER("@folder"),
    TERMINAL("@terminal")
}

enum class CoreAttachmentKind {
    CAMERA,
    PHOTO,
    FILE,
    GITHUB_REPO
}

@Immutable
data class ComposerAttachment(
    val id: String,
    val kind: CoreAttachmentKind,
    val displayName: String,
    val subtitle: String? = null,
    val mimeType: String? = null,
    val textContent: String? = null,
    val inlineDataBase64: String? = null,
    val inlineDataMimeType: String? = null,
    val thumbnail: ImageBitmap? = null
) {
    val badgeTag: String
        get() = when (kind) {
            CoreAttachmentKind.CAMERA -> "camera:$displayName"
            CoreAttachmentKind.PHOTO -> "photo:$displayName"
            CoreAttachmentKind.FILE -> "file:$displayName"
            CoreAttachmentKind.GITHUB_REPO -> "repo:$displayName"
        }
}

@Immutable
data class CoreInlineError(
    val title: String,
    val message: String,
    val isKeyIssue: Boolean = false,
    val requiresGitHubReconnect: Boolean = false
)

@Immutable
sealed interface CoreScreenState {
    data object Loading : CoreScreenState
    data object Empty : CoreScreenState
    data object Content : CoreScreenState
    @Immutable
    data class Error(
        val title: String,
        val message: String,
        val isKeyIssue: Boolean = false,
        val requiresGitHubReconnect: Boolean = false
    ) : CoreScreenState
}

/**
 * Immutable UDF state for Core AI powered by live [GeminiApiClient], [AgentEngine],
 * [UnifiedDiffEngine], and Room chat persistence.
 */
@Immutable
data class CoreUiState(
    val screenState: CoreScreenState = CoreScreenState.Loading,
    val inlineError: CoreInlineError? = null,
    val isReconnectingGitHub: Boolean = false,
    val activeWorkspaceId: String? = null,
    val activeWorkspacePath: String? = null,
    val activeWorkspaceTemplate: String = "Kotlin",
    val activeWorkspaceRemoteSlug: String? = null,
    val activeWorkspaceBranch: String = "main",
    val workspaceName: String = "Codevean Workspace",
    val workspacePathLabel: String = "~/Workspace",
    val activeFileName: String = "MainScreen.kt",
    val activeFilePath: String? = null,
    val activeDiagnosticMessage: String? = null,
    val selectedProvider: AiProvider = AiProvider.GITHUB_COPILOT,
    val enabledExtraProviders: Set<AiProvider> = emptySet(),
    val customBaseUrl: String = AiProvider.CUSTOM_OPENAI.defaultBaseUrl,
    val configuredProviders: Set<AiProvider> = emptySet(),
    val availableModels: List<CoreModelOption> = AiProvider.GITHUB_COPILOT.fallbackModels(),
    val isFetchingModels: Boolean = false,
    val modelsLoadError: String? = null,
    val selectedModel: CoreModelOption = AiProvider.GITHUB_COPILOT.fallbackModels().first(),
    val aiEffortLevel: AiEffortLevel = AiEffortLevel.STANDARD,
    val showThinking: Boolean = true,
    val permissionMode: CorePermissionMode = CorePermissionMode.DEFAULT,
    val hasLocalApiKey: Boolean = false,
    val hasDedicatedCopilotToken: Boolean = false,
    val maskedApiKeySuffix: String? = null,
    val threads: List<CoreThread> = emptyList(),
    val activeThreadId: String? = null,
    val activeMessages: List<CoreMessage> = emptyList(),
    val activeThreadTokenCount: Int = 0,
    val cloudQuota: CodeveanCloudQuota = CodeveanCloudQuota(),
    val drawerSearchQuery: String = "",
    val editingUserMessageId: String? = null,
    val selectedContextChips: Set<ComposerContextChip> = emptySet(),
    val showAttachmentChips: Boolean = false,
    val pendingAttachments: List<ComposerAttachment> = emptyList(),
    val isAttachmentSheetVisible: Boolean = false,
    val isAttachingItem: Boolean = false,
    val isGitHubConnected: Boolean = false,
    val isLoadingGitHubRepos: Boolean = false,
    val gitHubRepos: List<GitHubRepoDto> = emptyList(),
    val gitHubReposError: String? = null,
    val isStreaming: Boolean = false,
    val isModelSheetVisible: Boolean = false,
    val activeReviewWriteId: String? = null,
    val customReviewWriteApproval: WriteApprovalData? = null,
    val isReviewSideBySideOverride: Boolean? = null,
    val learnState: LearnWalkthroughState = LearnWalkthroughState(),
    val splitRatio: Float = 0.55f,
    val statusMessage: String? = null,
    val checkpoints: List<WorkspaceCheckpointItem> = emptyList(),
    val isCheckpointsSheetVisible: Boolean = false,
    val activePlanSteps: List<CorePlanStep> = emptyList(),
    val copilotUsage: CopilotUsageReport? = null,
    val isRefreshingCopilotUsage: Boolean = false
) {
    val activeThread: CoreThread?
        get() = threads.firstOrNull { it.id == activeThreadId }

    val isCodeveanCloudActive: Boolean
        get() = selectedProvider == AiProvider.CODEVEAN_CLOUD

    /**
     * Providers visible in Core Chat's anchored model dropdown:
     * Defaults strictly to GitHub Copilot unless the user explicitly opts in extra
     * providers in Settings (or currently has another provider active).
     */
    val quickSwitcherProviders: List<AiProvider>
        get() = buildList {
            add(AiProvider.GITHUB_COPILOT)
            AiProvider.entries.forEach { provider ->
                if (provider != AiProvider.GITHUB_COPILOT &&
                    (provider in enabledExtraProviders || provider == selectedProvider)
                ) {
                    add(provider)
                }
            }
        }

    val usedTokens: Int
        get() = if (isCodeveanCloudActive) cloudQuota.usedTokens else activeThreadTokenCount

    val maxTokens: Int
        get() = if (isCodeveanCloudActive) cloudQuota.tokenLimit else selectedModel.contextWindowTokens

    val contextUsageFraction: Float
        get() = if (isCodeveanCloudActive) {
            cloudQuota.effectiveUsageFraction
        } else {
            if (maxTokens <= 0) 0f else (usedTokens.toFloat() / maxTokens.toFloat()).coerceIn(0f, 1f)
        }

    val contextUsagePercent: Int
        get() = if (isCodeveanCloudActive) {
            cloudQuota.effectiveUsagePercent
        } else {
            (contextUsageFraction * 100f).toInt().coerceIn(0, 100)
        }

    val latestWriteApproval: WriteApprovalData?
        get() = activeMessages.asReversed().firstNotNullOfOrNull { it.writeApproval }

    val activeReviewWriteApproval: WriteApprovalData?
        get() {
            val targetId = activeReviewWriteId
            if (targetId != null) {
                customReviewWriteApproval?.takeIf { it.id == targetId }?.let { return it }
                return activeMessages.firstNotNullOfOrNull { msg ->
                    msg.writeApproval?.takeIf { it.id == targetId }
                }
            }
            customReviewWriteApproval?.let { return it }
            return latestWriteApproval
        }

    val modelPillLabel: String
        get() = when (permissionMode) {
            CorePermissionMode.DEFAULT -> selectedModel.displayName
            CorePermissionMode.AUTO_EDIT -> "${selectedModel.displayName} · Auto-Edit"
            CorePermissionMode.PLAN_READ_ONLY -> "${selectedModel.displayName} · Read-Only"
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
    val totalTokens: Int,
    val cumulativeTokens: Int = totalTokens,
    val apiRequestCount: Int = 1,
    val reachedMaxToolTurns: Boolean = false
)

/**
 * Callbacks bridging `AgentEngine`'s multi-step tool loop to `CoreViewModel`'s UI state
 * and human-in-the-loop permission gates.
 */
interface AgentGateCallbacks {
    fun onThoughtDelta(accumulatedThought: String) {}
    fun onThinkingStateChanged(isThinking: Boolean, durationMs: Long) {}
    fun onTraceStepAdded(step: AgentTraceStep) {}
    fun onTextDelta(accumulatedText: String)
    fun onUsageUpdated(promptTokens: Int, candidatesTokens: Int, totalTokens: Int)
    fun onCloudQuotaSynced(snapshot: com.sidvean.codevean.core.data.preferences.CloudQuotaServerSnapshot) {}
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
    fun onPlanUpdated(steps: List<CorePlanStep>) {}
}

