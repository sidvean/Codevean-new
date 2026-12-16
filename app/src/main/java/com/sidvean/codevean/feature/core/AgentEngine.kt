package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.local.IssueDao
import com.sidvean.codevean.core.data.local.IssueEntity
import com.sidvean.codevean.core.data.memory.MemoryMutationResult
import com.sidvean.codevean.core.data.memory.UserMemoryProfile
import com.sidvean.codevean.core.data.memory.UserMemoryStore
import com.sidvean.codevean.core.data.preferences.CloudQuotaServerSnapshot
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiException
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
import com.sidvean.codevean.core.data.runtime.CustomRunnerResult
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.TermuxExecutionResult
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.data.workspace.WorkingTreeChangeKind
import com.sidvean.codevean.core.data.workspace.WorkingTreeFileChange
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.WorkspaceSearchEngine
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.weave.CodeDiagnosticsEngine
import com.sidvean.codevean.feature.weave.DiagnosticSeverity
import com.sidvean.codevean.feature.weave.EditorLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import android.util.Base64
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicLong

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
    val totalTokens: Int,
    val cumulativeTokens: Int = totalTokens,
    val apiRequestCount: Int = 1,
    val reachedMaxToolTurns: Boolean = false
)

enum class ToolIntent {
    RENAME_PROJECT,
    CREATE_DIRECTORY,
    DIAGNOSTICS_FIX,
    SEARCH_CODE,
    CHECKPOINT_OP,
    GIT_OPS,
    BUILD_LOGS,
    RUN_CODE,
    GENERAL
}

data class ShellCommandInterception(
    val recommendedTool: String,
    val errorMessage: String
)

/**
 * Deterministic pre-LLM intent classifier and wrong-tool interceptor.
 * Classifies user prompts into focused native tool intents so the model is strongly guided
 * toward Codevean's native Kotlin engines instead of falling back to raw shell commands.
 */
object ToolIntentRouter {

    private val ATTACHED_BLOCK_REGEX = Regex(
        "<attached_[a-z_]+[^>]*>[\\s\\S]*?</attached_[a-z_]+>\\s*",
        RegexOption.IGNORE_CASE
    )
    private val ATTACHED_SELF_CLOSING_REGEX = Regex(
        "<attached_[a-z_]+[^>]*/>\\s*",
        RegexOption.IGNORE_CASE
    )

    private val RENAME_PROJECT_PATTERNS = listOf(
        Regex("\\brename\\s+(?:this|the|my|current)?\\s*(?:project|workspace|app)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bname\\s+(?:this|the|my|current)\\s+(?:project|workspace|app)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:change|update|set)\\s+(?:the\\s+)?(?:project|workspace|app)\\s+name\\b", RegexOption.IGNORE_CASE),
        Regex("\\bcall\\s+(?:this|the|my)\\s+(?:project|workspace|app)\\b", RegexOption.IGNORE_CASE)
    )

    private val CHECKPOINT_PATTERNS = listOf(
        Regex("\\b(?:checkpoints?|snapshots?)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:undo|revert|roll\\s*back)\\s+(?:the\\s+)?(?:last|previous|recent|my)?\\s*(?:changes?|edits?|files?|workspace)\\b", RegexOption.IGNORE_CASE),
        Regex("\\brestore\\s+(?:a\\s+|the\\s+|an\\s+)?(?:previous|earlier|last|saved|backup)\\s*(?:state|version|snapshot|checkpoint|files?)\\b", RegexOption.IGNORE_CASE)
    )

    private val CREATE_DIRECTORY_PATTERNS = listOf(
        Regex("\\b(?:create|make|add|new)\\s+(?:a\\s+|an\\s+|the\\s+)?(?:new\\s+)?(?:folder|directory|dir|subfolder|subdirectory)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bmkdir\\b", RegexOption.IGNORE_CASE)
    )
    private val ALSO_WRITES_FILE_PATTERN = Regex(
        "\\b(?:and\\s+(?:create|write|add|put)|with\\s+a?\\s*file|write\\s+\\S+\\.[a-z0-9]+|create\\s+\\S+\\.[a-z0-9]+)\\b",
        RegexOption.IGNORE_CASE
    )

    private val DIAGNOSTICS_PATTERNS = listOf(
        Regex("\\b(?:diagnostics?|lint(?:er)?|syntax\\s+errors?|compile\\s+errors?|compiler\\s+errors?|static\\s+analysis)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:check|scan|inspect|find|show|list)\\s+(?:for\\s+)?(?:all\\s+)?(?:errors?|warnings?|diagnostics?|problems?|issues?)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bfix\\s+(?:the\\s+|all\\s+|this\\s+)?(?:compile|syntax|type|build)?\\s*(?:errors?|warnings?|diagnostics?|problems?)\\b", RegexOption.IGNORE_CASE)
    )

    private val SEARCH_PATTERNS = listOf(
        Regex("\\b(?:search|grep|find|locate|look\\s+up)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bwhere\\s+(?:is|are)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:all\\s+)?(?:references?|usages?|occurrences?)\\s+(?:of|to)\\b", RegexOption.IGNORE_CASE)
    )
    private val MUTATION_OR_RUN_VERB_PATTERN = Regex(
        "\\b(?:edit|modify|change|replace|refactor|rewrite|delete|remove|rename|create|write|add|fix|run|execute|build|compile)\\b",
        RegexOption.IGNORE_CASE
    )

    private val GIT_OPS_PATTERNS = listOf(
        Regex("\\bgit\\s+(?:status|diff|commit|push)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bcommit\\s+(?:and\\s+push|my\\s+changes|these\\s+changes|the\\s+changes|changes)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bpush\\s+(?:my\\s+|these\\s+|the\\s+)?(?:changes|code|commits?|workspace)?\\s*to\\s+github\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:uncommitted|staged|unstaged|working\\s+tree|local)\\s+(?:changes?|files?|diffs?|edits?)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:show|check|view|inspect|list|what)\\b[^\\n]*\\b(?:git\\s+)?(?:status|diff|diffs|changed\\s+files|modified\\s+files)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:prepare|prep|draft|write|generate)\\s+(?:a\\s+)?commit(?:\\s+message)?\\b", RegexOption.IGNORE_CASE),
        Regex("\\bwhat(?:'s|\\s+has|\\s+have|\\s+did\\s+i)?\\s+(?:changed|modified)\\b", RegexOption.IGNORE_CASE)
    )

    private val BUILD_LOGS_PATTERNS = listOf(
        Regex("\\b(?:github\\s+actions?|actions?\\s+(?:run|log|logs|build|workflow|failure|status)|ci\\s+(?:log|logs|build|failure|status|run)|workflow\\s+(?:run|log|logs|failure|status)|build\\s+(?:log|logs|failure|failures|status|errors?))\\b", RegexOption.IGNORE_CASE),
        Regex("\\bwhy\\s+did\\s+(?:the\\s+)?(?:ci|build|workflow|actions?|apk\\s+build|release\\s+build)\\s+fail\\b", RegexOption.IGNORE_CASE),
        Regex("\\bgradle\\s+(?:build\\s+)?(?:errors?|failures?|logs?)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:trigger|start|run|dispatch|kick\\s+off)\\s+(?:an?\\s+|the\\s+)?(?:apk\\s+build|release\\s+apk|android\\s+apk\\s+build|github\\s+actions?\\s+(?:apk\\s+)?build|build\\s+workflow)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bbuild\\s+(?:an?\\s+|the\\s+)?(?:release\\s+)?apk\\b", RegexOption.IGNORE_CASE)
    )

    private val RUN_CODE_PATTERNS = listOf(
        Regex("\\b(?:run|execute|compile\\s+and\\s+run|test\\s+run)\\s+(?:this|it|the\\s+)?(?:code|program|script|file|project|app|preview|[\\w./-]+\\.(?:c|py|html|htm))\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:open|show|start|launch)\\s+(?:the\\s+|a\\s+)?(?:(?:live|web|local)\\s+){0,2}preview\\b", RegexOption.IGNORE_CASE),
        Regex("\\brun\\s+[\\w./-]+\\.(?:c|py|html|htm)\\b", RegexOption.IGNORE_CASE)
    )
    private val RUN_AND_FIX_EDIT_PATTERN = Regex(
        "\\b(?:fix|patch|edit|modify|update|refactor|debug|repair|resolve|rewrite)\\b",
        RegexOption.IGNORE_CASE
    )

    private val EXPLICIT_SHELL_REQUEST_PATTERN = Regex(
        "(?:\\b(?:termux|shell|bash|terminal|cli\\s+command|run\\s+(?:a\\s+)?(?:shell\\s+)?command|gradlew|gradle|npm|npx|pip|python3|gcc|clang|git\\s+(?:status|log|diff|branch|checkout|rebase|stash|reset)|apt|pkg|curl)\\b|`\\./[^`]+`)",
        RegexOption.IGNORE_CASE
    )

    private val SHELL_MKDIR_PATTERN = Regex("(^|[;&|]\\s*)mkdir\\b", RegexOption.IGNORE_CASE)
    private val SHELL_MV_PATTERN = Regex("(^|[;&|]\\s*)mv\\s+(.+)", RegexOption.IGNORE_CASE)
    private val SHELL_CAT_WRITE_PATTERN = Regex("(^|[;&|]\\s*)cat\\b[^\\n]*(?:<<[^>\\n]*>{1,2}|>{1,2})\\s*\\S+", RegexOption.IGNORE_CASE)
    private val SHELL_HEREDOC_WRITE_PATTERN = Regex("<<\\s*['\"]?[A-Za-z0-9_]+['\"]?\\s*>{1,2}\\s*\\S+|>{1,2}\\s*\\S+\\s*<<\\s*['\"]?[A-Za-z0-9_]+['\"]?", RegexOption.IGNORE_CASE)
    private val SHELL_ECHO_PRINTF_REDIRECT_PATTERN = Regex("(^|[;&|]\\s*)(?:echo|printf)\\b[^\\n]*>{1,2}\\s*(?!/dev/null\\b)(?!&[12]\\b)\\S+", RegexOption.IGNORE_CASE)
    private val SHELL_TEE_PATTERN = Regex("(^|[;&|]\\s*|\\|\\s*)tee\\b", RegexOption.IGNORE_CASE)
    private val SHELL_TOUCH_PATTERN = Regex("(^|[;&|]\\s*)touch\\s+\\S+", RegexOption.IGNORE_CASE)
    private val SHELL_RM_PATTERN = Regex("(^|[;&|]\\s*)rm\\s+\\S+", RegexOption.IGNORE_CASE)

    fun extractLatestUserPrompt(conversationHistory: List<GeminiContent>): String {
        val raw = conversationHistory
            .lastOrNull { it.role.equals("user", ignoreCase = true) && it.parts.any { p -> !p.text.isNullOrBlank() && p.thought != true } }
            ?.parts
            ?.filter { it.thought != true }
            ?.mapNotNull { it.text }
            ?.joinToString("\n")
            .orEmpty()
        if (raw.isBlank()) return ""
        return raw
            .replace(ATTACHED_BLOCK_REGEX, "")
            .replace(ATTACHED_SELF_CLOSING_REGEX, "")
            .trim()
    }

    fun classify(prompt: String): ToolIntent {
        val cleaned = prompt.trim()
        if (cleaned.isEmpty()) return ToolIntent.GENERAL

        if (RENAME_PROJECT_PATTERNS.any { it.containsMatchIn(cleaned) }) {
            return ToolIntent.RENAME_PROJECT
        }
        if (CHECKPOINT_PATTERNS.any { it.containsMatchIn(cleaned) }) {
            return ToolIntent.CHECKPOINT_OP
        }
        if (CREATE_DIRECTORY_PATTERNS.any { it.containsMatchIn(cleaned) } &&
            !ALSO_WRITES_FILE_PATTERN.containsMatchIn(cleaned)
        ) {
            return ToolIntent.CREATE_DIRECTORY
        }
        if (BUILD_LOGS_PATTERNS.any { it.containsMatchIn(cleaned) }) {
            return ToolIntent.BUILD_LOGS
        }
        if (GIT_OPS_PATTERNS.any { it.containsMatchIn(cleaned) }) {
            return ToolIntent.GIT_OPS
        }
        if (DIAGNOSTICS_PATTERNS.any { it.containsMatchIn(cleaned) }) {
            return ToolIntent.DIAGNOSTICS_FIX
        }
        if (SEARCH_PATTERNS.any { it.containsMatchIn(cleaned) } &&
            !MUTATION_OR_RUN_VERB_PATTERN.containsMatchIn(cleaned)
        ) {
            return ToolIntent.SEARCH_CODE
        }
        if (RUN_CODE_PATTERNS.any { it.containsMatchIn(cleaned) }) {
            if (RUN_AND_FIX_EDIT_PATTERN.containsMatchIn(cleaned)) {
                return ToolIntent.GENERAL
            }
            return ToolIntent.RUN_CODE
        }
        return ToolIntent.GENERAL
    }

    fun requestsRawShellExecution(prompt: String): Boolean {
        val cleaned = prompt.trim()
        if (cleaned.isEmpty()) return false
        return EXPLICIT_SHELL_REQUEST_PATTERN.containsMatchIn(cleaned)
    }

    /**
     * Inspects a raw `run_command` call before execution and intercepts shell commands
     * that duplicate native Codevean workspace tools (`rename_project`, `create_directory`,
     * `propose_edit`, `rename_file`, `delete_file`).
     */
    fun interceptShellCommand(
        command: String,
        workspaceName: String = "",
        workspacePath: String = "",
        reason: String = ""
    ): ShellCommandInterception? {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return null

        // 1. Project rename or file rename via `mv`
        val mvMatch = SHELL_MV_PATTERN.find(trimmed)
        if (mvMatch != null) {
            val mvArgs = mvMatch.groupValues.getOrElse(2) { "" }
            val workspaceDirName = File(workspacePath).name.takeIf { it.isNotBlank() }.orEmpty()
            val sanitizedWorkspace = workspaceName.replace(" ", "")
            val reasonMentionsProjectRename = reason.contains("project", ignoreCase = true) &&
                reason.contains("rename", ignoreCase = true)
            val targetsWorkspaceFolder = reasonMentionsProjectRename ||
                mvArgs.contains("..") ||
                mvArgs.contains("/workspaces/", ignoreCase = true) ||
                (workspaceDirName.isNotEmpty() && mvArgs.contains(workspaceDirName, ignoreCase = true)) ||
                (sanitizedWorkspace.isNotEmpty() && mvArgs.contains(sanitizedWorkspace, ignoreCase = true)) ||
                Regex("^\\s*(?:-[a-zA-Z]+\\s+)*\\.(?:/|\\s)").containsMatchIn(mvArgs)

            return if (targetsWorkspaceFolder) {
                ShellCommandInterception(
                    recommendedTool = AgentEngine.TOOL_RENAME_PROJECT,
                    errorMessage = "Blocked shell command '$trimmed': never use `mv` to rename a project or workspace folder. Call the native `${AgentEngine.TOOL_RENAME_PROJECT}(new_name=...)` tool instead to update the project name cleanly in Room without moving files on disk."
                )
            } else {
                ShellCommandInterception(
                    recommendedTool = AgentEngine.TOOL_RENAME_FILE,
                    errorMessage = "Blocked shell command '$trimmed': never use `mv` via shell to move or rename files. Call the native `${AgentEngine.TOOL_RENAME_FILE}(oldPath=..., newPath=...)` tool instead."
                )
            }
        }

        // 2. Directory creation via `mkdir`
        if (SHELL_MKDIR_PATTERN.containsMatchIn(trimmed)) {
            return ShellCommandInterception(
                recommendedTool = AgentEngine.TOOL_CREATE_DIRECTORY,
                errorMessage = "Blocked shell command '$trimmed': never use `mkdir` via shell. Call the native `${AgentEngine.TOOL_CREATE_DIRECTORY}(path=...)` tool instead."
            )
        }

        // 3. Writing or creating files via redirection (`echo ... >`, `cat <<EOF >`, `tee`, `touch`)
        if (SHELL_CAT_WRITE_PATTERN.containsMatchIn(trimmed) ||
            SHELL_HEREDOC_WRITE_PATTERN.containsMatchIn(trimmed) ||
            SHELL_ECHO_PRINTF_REDIRECT_PATTERN.containsMatchIn(trimmed) ||
            SHELL_TEE_PATTERN.containsMatchIn(trimmed) ||
            SHELL_TOUCH_PATTERN.containsMatchIn(trimmed)
        ) {
            return ShellCommandInterception(
                recommendedTool = AgentEngine.TOOL_PROPOSE_EDIT,
                errorMessage = "Blocked shell command '$trimmed': never write or create files with shell redirection (`echo >`, `cat >`, `tee`, `touch`). Call the native `${AgentEngine.TOOL_PROPOSE_EDIT}(relativePath=..., proposedContent=..., explanation=...)` tool instead."
            )
        }

        // 4. Deleting files via `rm`
        if (SHELL_RM_PATTERN.containsMatchIn(trimmed)) {
            return ShellCommandInterception(
                recommendedTool = AgentEngine.TOOL_DELETE_FILE,
                errorMessage = "Blocked shell command '$trimmed': never use `rm` via shell. Call the native `${AgentEngine.TOOL_DELETE_FILE}(relativePath=..., reason=...)` tool instead."
            )
        }

        return null
    }
}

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
    fun onCloudQuotaSynced(snapshot: CloudQuotaServerSnapshot) {}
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
    private val workspaceCheckpointManager: WorkspaceCheckpointManager? = null,
    private val gitHubApiClient: GitHubApiClient? = null,
    private val baselineFilesDir: File? = null,
    private val issueDao: IssueDao? = null,
    private val userMemoryStore: UserMemoryStore? = null
) {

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
            SMALL_CONTEXT_MAX_WORKSPACE_FILES
        } else {
            MAX_PROMPT_WORKSPACE_FILES
        }
        val topWorkspaceFiles = (workspaceFilesPreview ?: collectTopWorkspaceFiles(workspacePath))
            .take(maxFilesForPrompt)
        val effectiveBackend = executionBackend?.takeIf { it.isNotBlank() }
            ?: resolveExecutionBackendLabel(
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
            loadCompactActiveFileSnippet(workspacePath, activeFilePath)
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
                    val promptChars = budgetedSystemText.length + estimateContentsCharCount(budgetedContents)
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
                            callbacks = callbacks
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
                                            duplicateReadHintResponse()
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
                                    duplicateReadHintResponse()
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
                        if (call.name in WORKSPACE_MUTATING_TOOLS &&
                            resultStatus !in NON_MUTATING_RESULT_STATUSES
                        ) {
                            seenReadCalls.clear()
                        }
                        if (call.name in EDIT_VERIFICATION_TRACKED_TOOLS &&
                            resultStatus in EDIT_SUCCESS_STATUSES
                        ) {
                            workspaceEditedThisTurn = true
                            verifiedAfterLastEdit = false
                            recordEditedPathsFromToolOutput(
                                toolName = call.name,
                                toolArgs = call.args,
                                toolOutput = toolOutput,
                                editedPaths = editedPathsThisTurn
                            )
                        } else if (call.name == TOOL_RUN_CODE &&
                            resultStatus !in NON_MUTATING_RESULT_STATUSES &&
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
                        key.first in COMPACTABLE_READ_TOOLS && recordedRound < compactedUpToRound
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
        if (call.name == TOOL_GET_BUILD_LOGS) {
            return handleGetBuildLogs(
                args = call.args,
                remoteSlug = remoteSlug,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
        }
        if (call.name == TOOL_MANAGE_ISSUES) {
            return handleManageIssues(
                args = call.args,
                projectId = projectId,
                permissionMode = permissionMode,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
        }
        if (call.name == TOOL_TRIGGER_APK_BUILD) {
            return handleTriggerApkBuild(
                args = call.args,
                workspaceName = workspaceName,
                remoteSlug = remoteSlug,
                defaultBranch = branch,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
                callbacks = callbacks
            )
        }

        if (call.name == TOOL_SAVE_USER_MEMORY) {
            return handleSaveUserMemory(
                args = call.args,
                callbacks = callbacks
            )
        }
        if (call.name == TOOL_DELETE_USER_MEMORY) {
            return handleDeleteUserMemory(
                args = call.args,
                callbacks = callbacks
            )
        }
        if (call.name == TOOL_UPDATE_PLAN) {
            return handleUpdatePlan(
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
            TOOL_READ_FILES -> handleReadFiles(
                args = call.args,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_GET_FILE_SYMBOLS -> handleGetFileSymbols(
                args = call.args,
                workspacePath = workspacePath,
                activeFilePath = activeFilePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_SEARCH_FILES -> handleSearchFiles(
                args = call.args,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_REPLACE_IN_WORKSPACE -> handleReplaceInWorkspace(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                callbacks = callbacks
            )
            TOOL_GIT_STATUS -> handleGitStatus(
                projectId = projectId,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_GIT_DIFF -> handleGitDiff(
                args = call.args,
                projectId = projectId,
                workspacePath = workspacePath,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_GIT_COMMIT_AND_PUSH -> handleGitCommitAndPush(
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
            TOOL_START_WEB_PREVIEW -> handleStartWebPreview(
                args = call.args,
                workspaceName = workspaceName,
                workspacePath = workspacePath,
                activeFilePath = activeFilePath,
                permissionMode = permissionMode,
                sessionAllowedCommands = sessionAllowedCommands,
                callbacks = callbacks
            )
            TOOL_PATCH_FILE -> handlePatchFile(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                inspectedPaths = inspectedPaths,
                callbacks = callbacks
            )
            TOOL_PROPOSE_EDIT -> handleProposeEdit(
                args = call.args,
                workspacePath = workspacePath,
                permissionMode = permissionMode,
                inspectedPaths = inspectedPaths,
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
                inspectedPaths = inspectedPaths,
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

                val targetFile = suspendRunCatching {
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

    private suspend fun handleReadFiles(
        args: JsonObject,
        workspacePath: String,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val rawPaths = runCatching {
            args["relativePaths"]?.jsonArray?.mapNotNull { el ->
                el.jsonPrimitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            }
        }.getOrNull().orEmpty()
        if (rawPaths.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "relativePaths must be a non-empty array of workspace-relative file paths.")
            }
        }
        val uniquePaths = rawPaths.distinct()
        val cappedPaths = uniquePaths.take(MAX_BATCH_READ_FILES)
        val omittedCount = (uniquePaths.size - cappedPaths.size).coerceAtLeast(0)
        val maxCharsPerFile = (args["maxCharsPerFile"]?.jsonPrimitive?.intOrNull
            ?: DEFAULT_BATCH_READ_CHARS_PER_FILE)
            .coerceIn(MIN_BATCH_READ_CHARS_PER_FILE, CoreContextBudget.MAX_TOOL_READ_CHARS)

        val results = mutableListOf<JsonObject>()
        var succeededCount = 0
        var failedCount = 0

        for (relativePath in cappedPaths) {
            currentCoroutineContext().ensureActive()
            val targetFile = suspendRunCatching {
                workspaceFileManager.resolveConfinedFile(workspacePath, relativePath)
            }.getOrElse { err ->
                failedCount++
                results += buildJsonObject {
                    put("relativePath", relativePath)
                    put("status", "error")
                    put("error", err.message ?: "Invalid path outside workspace boundary.")
                }
                continue
            }

            when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, relativePath)) {
                is EditorFileLoadResult.Success -> {
                    succeededCount++
                    inspectedPaths += relativePath
                    val sha256 = UnifiedDiffEngine.sha256Hex(targetFile)
                    val allLines = if (load.text.isEmpty()) {
                        emptyList()
                    } else {
                        load.text.replace("\r\n", "\n").split("\n")
                    }
                    val totalFileLines = allLines.size
                    val bounded = CoreContextBudget.truncate(
                        rawText = load.text,
                        maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
                        maxChars = maxCharsPerFile,
                        unitLabel = "lines"
                    )
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ReadFile(
                            path = relativePath,
                            lineCount = bounded.includedLines
                        )
                    )
                    results += buildJsonObject {
                        put("relativePath", relativePath)
                        put("status", "ok")
                        put("sha256", sha256)
                        put("truncated", bounded.wasTruncated)
                        put("totalLines", totalFileLines)
                        put("includedLines", bounded.includedLines)
                        bounded.notice?.let { put("truncationNotice", it) }
                        put("content", bounded.content)
                    }
                }
                is EditorFileLoadResult.TooLarge -> {
                    failedCount++
                    val kb = (load.sizeBytes / 1024L).coerceAtLeast(1L)
                    val limitKb = (load.limitBytes / 1024L).coerceAtLeast(1L)
                    results += buildJsonObject {
                        put("relativePath", relativePath)
                        put("status", "error")
                        put("error", "File '$relativePath' is too large to read ($kb KB exceeds ${limitKb} KB safety cap).")
                    }
                }
                is EditorFileLoadResult.BinaryOrInvalidUtf8 -> {
                    failedCount++
                    results += buildJsonObject {
                        put("relativePath", relativePath)
                        put("status", "error")
                        put("error", "File '$relativePath' appears to be binary or non-UTF-8 (${load.reason}).")
                    }
                }
                is EditorFileLoadResult.Error -> {
                    failedCount++
                    results += buildJsonObject {
                        put("relativePath", relativePath)
                        put("status", "error")
                        put("error", load.message)
                    }
                }
            }
        }

        if (succeededCount > 0) {
            callbacks.onReadActivity(inspectedPaths.toList())
        }

        return buildJsonObject {
            put("status", if (succeededCount > 0) "ok" else "error")
            put("requestedCount", cappedPaths.size)
            put("succeededCount", succeededCount)
            put("failedCount", failedCount)
            put("maxCharsPerFile", maxCharsPerFile)
            if (omittedCount > 0) {
                put(
                    "truncationNotice",
                    "Read first $MAX_BATCH_READ_FILES files; $omittedCount additional path(s) omitted due to per-call cap."
                )
            }
            put("files", JsonArray(results))
        }
    }

    private suspend fun handlePatchFile(
        args: JsonObject,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val relativePath = args["relativePath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val oldString = args["oldString"]?.jsonPrimitive?.contentOrNull
        val newString = args["newString"]?.jsonPrimitive?.contentOrNull
        val replaceAll = args["replaceAll"]?.jsonPrimitive?.booleanOrNull ?: false
        val explanation = args["explanation"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

        if (relativePath.isEmpty() || oldString == null || newString == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "relativePath, oldString, and newString are required.")
            }
        }
        if (oldString.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("relativePath", relativePath)
                put("error", "oldString must be non-empty. Use propose_edit to create a new file or overwrite an entire file.")
            }
        }

        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("relativePath", relativePath)
                put("reason", "Plan / Read-Only mode is active. Explain the edit in markdown instead of modifying files.")
            }
        }

        val targetFile = suspendRunCatching {
            workspaceFileManager.resolveConfinedFile(workspacePath, relativePath)
        }.getOrElse { err ->
            return buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Invalid path outside workspace boundary.")
            }
        }

        if (!targetFile.exists()) {
            return buildJsonObject {
                put("status", "error")
                put("relativePath", relativePath)
                put("error", "File '$relativePath' does not exist. Use propose_edit to create a new file.")
            }
        }
        if (!targetFile.isFile) {
            return buildJsonObject {
                put("status", "error")
                put("error", "'$relativePath' is a directory, not an editable file.")
            }
        }

        if (!hasInspectedPath(inspectedPaths, relativePath)) {
            return buildJsonObject {
                put("status", "error")
                put("code", "read_before_edit_required")
                put("relativePath", relativePath)
                put(
                    "error",
                    "Read '$relativePath' with read_file or read_files in this session before calling patch_file."
                )
            }
        }

        val existingContent = when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, relativePath)) {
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

        val matchOffsets = findVerbatimMatchOffsets(existingContent, oldString)
        if (matchOffsets.isEmpty()) {
            val hints = findNearbyLineHints(existingContent, oldString)
            val totalLines = if (existingContent.isEmpty()) 0 else existingContent.replace("\r\n", "\n").split("\n").size
            return buildJsonObject {
                put("status", "error")
                put("relativePath", relativePath)
                put("totalLines", totalLines)
                if (hints.isNotEmpty()) {
                    put(
                        "nearbyLines",
                        buildJsonArray { hints.forEach { add(JsonPrimitive(it)) } }
                    )
                    put(
                        "error",
                        "oldString was not found verbatim in '$relativePath'. Check exact whitespace/indentation and retry. Nearby candidate lines: ${hints.joinToString(" | ")}"
                    )
                } else {
                    put(
                        "error",
                        "oldString was not found verbatim in '$relativePath'. Re-read the target line range with read_file and provide an exact snippet."
                    )
                }
            }
        }

        if (matchOffsets.size > 1 && !replaceAll) {
            val matchLines = matchOffsets.take(8).map { offset ->
                1 + existingContent.substring(0, offset).count { it == '\n' }
            }
            return buildJsonObject {
                put("status", "error")
                put("relativePath", relativePath)
                put("matchCount", matchOffsets.size)
                put(
                    "matchLines",
                    buildJsonArray { matchLines.forEach { add(JsonPrimitive(it)) } }
                )
                put(
                    "error",
                    "oldString matched ${matchOffsets.size} locations in '$relativePath' (lines ${matchLines.joinToString(", ")}). Include more surrounding context in oldString to make the match unique, or pass replaceAll=true."
                )
            }
        }

        if (oldString == newString) {
            return buildJsonObject {
                put("status", "no_op")
                put("relativePath", relativePath)
                put("message", "oldString and newString are identical; no changes needed.")
            }
        }

        val updatedContent = if (replaceAll) {
            existingContent.replace(oldString, newString)
        } else {
            val matchStart = matchOffsets.first()
            buildString(existingContent.length - oldString.length + newString.length) {
                append(existingContent, 0, matchStart)
                append(newString)
                append(existingContent, matchStart + oldString.length, existingContent.length)
            }
        }

        val exactDiskHash = UnifiedDiffEngine.sha256Hex(targetFile)
        return executeWriteApprovalFlow(
            relativePath = relativePath,
            targetFile = targetFile,
            existingContent = existingContent,
            proposedContent = updatedContent,
            exactDiskHash = exactDiskHash,
            originalFileExisted = true,
            explanation = explanation,
            permissionMode = permissionMode,
            callbacks = callbacks
        )
    }

    private suspend fun handleProposeEdit(
        args: JsonObject,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        inspectedPaths: MutableSet<String>,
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

        val targetFile = suspendRunCatching {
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

        val result = executeWriteApprovalFlow(
            relativePath = relativePath,
            targetFile = targetFile,
            existingContent = existingContent,
            proposedContent = proposedContent,
            exactDiskHash = exactDiskHash,
            originalFileExisted = originalFileExisted,
            explanation = explanation,
            permissionMode = permissionMode,
            callbacks = callbacks
        )
        if (result["status"]?.jsonPrimitive?.contentOrNull == "applied") {
            inspectedPaths += normalizeInspectedPath(relativePath)
        }
        return result
    }

    private suspend fun executeWriteApprovalFlow(
        relativePath: String,
        targetFile: File,
        existingContent: String,
        proposedContent: String,
        exactDiskHash: String,
        originalFileExisted: Boolean,
        explanation: String,
        permissionMode: CorePermissionMode,
        callbacks: AgentGateCallbacks
    ): JsonObject {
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
                    val diskCheck = verifyEditedFileOnDisk(
                        relativePath = relativePath,
                        targetFile = targetFile,
                        expectedContent = proposedContent
                    )
                    if (!diskCheck.diskVerified) {
                        val errMsg = diskCheck.failureMessage ?: "Post-write verification failed for '$relativePath'."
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
                            put("status", "error")
                            put("relativePath", relativePath)
                            put("diskVerified", false)
                            put("error", errMsg)
                        }
                    }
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
                        put("diskVerified", true)
                        put("diagnosticErrorCount", diskCheck.diagnosticErrors.size)
                        if (diskCheck.diagnosticErrors.isNotEmpty()) {
                            put(
                                "diagnosticErrors",
                                buildJsonArray {
                                    diskCheck.diagnosticErrors.forEach { add(JsonPrimitive(it)) }
                                }
                            )
                        }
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
                        val diskCheck = verifyEditedFileOnDisk(
                            relativePath = relativePath,
                            targetFile = targetFile,
                            expectedContent = finalContent
                        )
                        if (!diskCheck.diskVerified) {
                            val errMsg = diskCheck.failureMessage ?: "Post-write verification failed for '$relativePath'."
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
                                put("status", "error")
                                put("relativePath", relativePath)
                                put("diskVerified", false)
                                put("error", errMsg)
                            }
                        }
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
                            put("diskVerified", true)
                            put("diagnosticErrorCount", diskCheck.diagnosticErrors.size)
                            if (diskCheck.diagnosticErrors.isNotEmpty()) {
                                put(
                                    "diagnosticErrors",
                                    buildJsonArray {
                                        diskCheck.diagnosticErrors.forEach { add(JsonPrimitive(it)) }
                                    }
                                )
                            }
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
        val targetFile = suspendRunCatching {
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

        val currentDiskHash = UnifiedDiffEngine.sha256Hex(targetFile)
        if (writeApproval.originalHash.isNotEmpty() && currentDiskHash != writeApproval.originalHash) {
            val errMsg = "File '$relativePath' changed on disk after delete was proposed; aborted to protect newer edits."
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
        inspectedPaths: MutableSet<String>,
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
        val sourceFile = suspendRunCatching {
            workspaceFileManager.resolveConfinedFile(workspacePath, oldPath)
        }.getOrElse { err ->
            return buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Invalid source path '$oldPath'.")
            }
        }
        val destFile = suspendRunCatching {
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
            if (hasInspectedPath(inspectedPaths, oldPath)) {
                inspectedPaths += normalizeInspectedPath(newPath)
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
        val targetDir = suspendRunCatching {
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

    private fun handleUpdatePlan(
        args: JsonObject,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val rawSteps = runCatching { args["steps"]?.jsonArray }.getOrNull()
            ?: return buildJsonObject {
                put("status", "error")
                put("error", "steps must be an array of {id, label, status} objects.")
            }

        if (rawSteps.isEmpty()) {
            callbacks.onPlanUpdated(emptyList())
            return buildJsonObject {
                put("status", "ok")
                put("totalSteps", 0)
                put("completedSteps", 0)
                put("inProgressSteps", 0)
            }
        }

        val parsedSteps = rawSteps.take(MAX_PLAN_STEPS).mapIndexedNotNull { index, el ->
            val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapIndexedNotNull null
            val label = obj["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (label.isEmpty()) return@mapIndexedNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "step_${index + 1}"
            val statusRaw = obj["status"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            CorePlanStep(
                id = id,
                label = label,
                status = parsePlanStepStatus(statusRaw)
            )
        }

        if (parsedSteps.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "steps must contain at least one entry with a non-empty label.")
            }
        }

        callbacks.onPlanUpdated(parsedSteps)
        return buildJsonObject {
            put("status", "ok")
            put("totalSteps", parsedSteps.size)
            put("completedSteps", parsedSteps.count { it.status == PlanStepStatus.COMPLETED })
            put("inProgressSteps", parsedSteps.count { it.status == PlanStepStatus.IN_PROGRESS })
        }
    }

    internal data class AutoVerifyDiagnosticsReport(
        val scannedFiles: List<String>,
        val errorCount: Int,
        val warningCount: Int,
        val errorLines: List<String>
    )

    internal suspend fun runAutoVerifyDiagnostics(
        workspacePath: String,
        editedPaths: List<String>,
        activeFilePath: String?,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): AutoVerifyDiagnosticsReport = suspendRunCatching {
        val filesToCheck = editedPaths
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_DIAGNOSTIC_SCAN_FILES)
            .ifEmpty {
                linkedListOfPaths(
                    requestedPath = null,
                    activeFilePath = activeFilePath,
                    workspacePath = workspacePath
                )
            }

        val scanned = mutableListOf<String>()
        val errorLines = mutableListOf<String>()
        var warningCount = 0

        for (relPath in filesToCheck) {
            val resolvedFile = suspendRunCatching {
                workspaceFileManager.resolveConfinedFile(workspacePath, relPath)
            }.getOrNull()
            if (resolvedFile == null || !resolvedFile.exists() || !resolvedFile.isFile) {
                scanned += relPath
                errorLines += "$relPath:1:1: [ERROR] Modified file '$relPath' is missing on disk."
                continue
            }
            if (resolvedFile.length() == 0L) {
                scanned += relPath
                errorLines += "$relPath:1:1: [ERROR] Modified file '$relPath' is empty (0 bytes) on disk."
                continue
            }
            when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, relPath)) {
                is EditorFileLoadResult.Success -> {
                    scanned += relPath
                    val found = CodeDiagnosticsEngine.analyze(relPath, load.text)
                    found.forEach { diag ->
                        when (diag.severity) {
                            DiagnosticSeverity.ERROR ->
                                errorLines += "${diag.filePath}:${diag.line}:${diag.column}: [${diag.severity.name}] ${diag.message}"
                            DiagnosticSeverity.WARNING -> warningCount++
                            else -> Unit
                        }
                    }
                }
                is EditorFileLoadResult.Error -> {
                    scanned += relPath
                    errorLines += "$relPath:1:1: [ERROR] ${load.message}"
                }
                else -> Unit
            }
        }

        if (scanned.isNotEmpty()) {
            val label = if (scanned.size == 1) scanned.first() else "${scanned.size} edited files"
            inspectedPaths += "diagnostics:$label"
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Verified diagnostics",
                    path = "$label (${errorLines.size} error(s))",
                    success = errorLines.isEmpty()
                )
            )
        }

        AutoVerifyDiagnosticsReport(
            scannedFiles = scanned,
            errorCount = errorLines.size,
            warningCount = warningCount,
            errorLines = errorLines.take(20)
        )
    }.getOrElse {
        AutoVerifyDiagnosticsReport(
            scannedFiles = emptyList(),
            errorCount = 0,
            warningCount = 0,
            errorLines = emptyList()
        )
    }

    private data class PostWriteDiskCheck(
        val diskVerified: Boolean,
        val failureMessage: String? = null,
        val diagnosticErrors: List<String> = emptyList()
    )

    private fun verifyEditedFileOnDisk(
        relativePath: String,
        targetFile: File,
        expectedContent: String
    ): PostWriteDiskCheck {
        if (!targetFile.exists() || !targetFile.isFile) {
            return PostWriteDiskCheck(
                diskVerified = false,
                failureMessage = "Edited file '$relativePath' is missing on disk after write."
            )
        }
        if (expectedContent.isNotEmpty() && targetFile.length() == 0L) {
            return PostWriteDiskCheck(
                diskVerified = false,
                failureMessage = "Edited file '$relativePath' is empty (0 bytes) on disk after write."
            )
        }
        val syntaxErrors = runCatching {
            CodeDiagnosticsEngine.analyze(relativePath, expectedContent)
                .filter { it.severity == DiagnosticSeverity.ERROR }
                .take(10)
                .map { diag -> "${diag.filePath}:${diag.line}:${diag.column}: ${diag.message}" }
        }.getOrDefault(emptyList())
        return PostWriteDiskCheck(
            diskVerified = true,
            diagnosticErrors = syntaxErrors
        )
    }

    private fun normalizeInspectedPath(path: String): String =
        path.trim().replace('\\', '/').trimStart('/').removePrefix("./")

    private fun hasInspectedPath(inspectedPaths: Set<String>, relativePath: String): Boolean {
        val target = normalizeInspectedPath(relativePath)
        if (target.isEmpty()) return false
        return inspectedPaths.any { entry ->
            !entry.startsWith("diagnostics:") &&
                !entry.startsWith("search:") &&
                !entry.endsWith("/") &&
                normalizeInspectedPath(entry) == target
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

    private suspend fun handleGetFileSymbols(
        args: JsonObject,
        workspacePath: String,
        activeFilePath: String?,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val rawPath = args["path"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: args["relativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }
            ?: activeFilePath?.trim()?.takeIf { it.isNotEmpty() }
        if (rawPath.isNullOrBlank()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "path is required.")
            }
        }

        val normalizedPath = rawPath.replace('\\', '/').trimStart('/')
        return suspendRunCatching {
            when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, normalizedPath)) {
                is EditorFileLoadResult.Success -> {
                    val symbols = CodeDiagnosticsEngine.extractSymbols(normalizedPath, load.text)
                    val totalLines = if (load.text.isEmpty()) 0 else load.text.count { it == '\n' } + 1
                    val language = EditorLanguage.fromPath(normalizedPath).displayName
                    inspectedPaths += "symbols:$normalizedPath"
                    callbacks.onReadActivity(inspectedPaths.toList())
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.FileOperation(
                            actionLabel = "Inspected symbols",
                            path = "$normalizedPath (${symbols.size} symbol(s))",
                            success = true
                        )
                    )
                    val capped = symbols.take(MAX_SYMBOLS_RETURNED)
                    buildJsonObject {
                        put("status", "ok")
                        put("path", normalizedPath)
                        put("language", language)
                        put("totalLines", totalLines)
                        put("symbolCount", symbols.size)
                        put("truncated", symbols.size > capped.size)
                        put(
                            "symbols",
                            JsonArray(
                                capped.map { sym ->
                                    buildJsonObject {
                                        put("name", sym.name)
                                        put("kind", sym.kind)
                                        put("line", sym.line)
                                    }
                                }
                            )
                        )
                    }
                }
                is EditorFileLoadResult.BinaryOrInvalidUtf8 -> buildJsonObject {
                    put("status", "error")
                    put("error", "File '$normalizedPath' is binary or invalid UTF-8 and cannot be parsed for symbols.")
                }
                is EditorFileLoadResult.TooLarge -> buildJsonObject {
                    put("status", "error")
                    put("error", "File '$normalizedPath' is too large (${load.sizeBytes} bytes) to parse safely.")
                }
                is EditorFileLoadResult.Error -> buildJsonObject {
                    put("status", "error")
                    put("error", load.message)
                }
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to extract symbols for '$normalizedPath'.")
            }
        }
    }

    private suspend fun handleReplaceInWorkspace(
        args: JsonObject,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val query = args["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val replacement = args["replacement"]?.jsonPrimitive?.contentOrNull
        val isRegex = args["is_regex"]?.jsonPrimitive?.booleanOrNull
            ?: args["use_regex"]?.jsonPrimitive?.booleanOrNull
            ?: false
        val caseSensitive = args["case_sensitive"]?.jsonPrimitive?.booleanOrNull ?: false
        val subDir = args["sub_dir"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: args["subDirectory"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }
        val explanation = args["explanation"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

        if (query.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "query is required.")
            }
        }
        if (replacement == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "replacement is required.")
            }
        }
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("query", query)
                put("reason", "Plan / Read-Only mode prohibits workspace replacements.")
            }
        }

        // Validate confinement, regex syntax, and build preview before asking for Write approval
        val preview = WorkspaceSearchEngine.search(
            workspacePath = workspacePath,
            query = query,
            isRegex = isRegex,
            caseSensitive = caseSensitive,
            subDirectory = subDir,
            maxMatches = MAX_REPLACE_PREVIEW_MATCHES,
            workspaceFileManager = workspaceFileManager
        )
        if (preview.error != null) {
            return buildJsonObject {
                put("status", "error")
                put("error", preview.error)
            }
        }
        if (preview.matches.isEmpty()) {
            return buildJsonObject {
                put("status", "no_op")
                put("query", query)
                put("filesModifiedCount", 0)
                put("totalReplacements", 0)
                put("filesModified", JsonArray(emptyList()))
                put("message", "No matches found for '$query'${subDir?.let { " in '$it'" }.orEmpty()}.")
            }
        }

        val regex = suspendRunCatching {
            val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            if (isRegex) Regex(query, options) else Regex(Regex.escape(query), options)
        }.getOrElse { err ->
            return buildJsonObject {
                put("status", "error")
                put("error", "Invalid pattern: ${err.message}")
            }
        }
        val effectiveReplacement = if (isRegex) replacement else Regex.escapeReplacement(replacement)

        val affectedFiles = preview.matches.map { it.relativePath }.distinct()
        val previewSlice = preview.matches.take(20)
        val beforeLines = mutableListOf<String>()
        val proposedLines = mutableListOf<String>()
        val unifiedLines = mutableListOf<DiffLine>()
        for (match in previewSlice) {
            val replacedSnippet = suspendRunCatching {
                regex.replace(match.lineText, effectiveReplacement)
            }.getOrElse { err ->
                return buildJsonObject {
                    put("status", "error")
                    put("error", "Invalid replacement pattern: ${err.message}")
                }
            }
            val beforeEntry = "${match.relativePath}:${match.lineNumber}  ${match.lineText}"
            val afterEntry = "${match.relativePath}:${match.lineNumber}  $replacedSnippet"
            beforeLines += beforeEntry
            proposedLines += afterEntry
            unifiedLines += DiffLine(
                kind = DiffLineKind.REMOVED,
                text = beforeEntry,
                oldLineNumber = match.lineNumber,
                newLineNumber = null
            )
            unifiedLines += DiffLine(
                kind = DiffLineKind.ADDED,
                text = afterEntry,
                oldLineNumber = null,
                newLineNumber = match.lineNumber
            )
        }

        val scopeLabel = subDir ?: "."
        val gateId = "write_replace_${System.nanoTime()}"
        val summaryText = explanation.ifBlank {
            "Replace '$query' -> '$replacement' across ${affectedFiles.size} file(s)"
        }
        val writeApproval = WriteApprovalData(
            id = gateId,
            filePath = scopeLabel,
            fileName = "${affectedFiles.size} file(s)",
            shortSummary = summaryText,
            hunkLabel = "${preview.matches.size}${if (preview.truncated) "+" else ""} match(es) in ${affectedFiles.size} file(s)",
            beforeLines = beforeLines,
            proposedLines = proposedLines,
            unifiedLines = unifiedLines,
            originalContent = beforeLines.joinToString("\n"),
            proposedContent = proposedLines.joinToString("\n"),
            originalFileExisted = true,
            explanation = summaryText,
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
                    actionLabel = "Workspace replace",
                    path = "$scopeLabel (rejected)",
                    success = false
                )
            )
            callbacks.onWriteResolved(
                gateId,
                WriteGateStatus.REJECTED,
                null,
                "Rejected workspace replacement for '$query'."
            )
            return buildJsonObject {
                put("status", "rejected")
                put("query", query)
            }
        }

        return suspendRunCatching {
            val allMatchingFiles = WorkspaceSearchEngine.findMatchingFiles(
                workspacePath = workspacePath,
                query = query,
                isRegex = isRegex,
                caseSensitive = caseSensitive,
                subDirectory = subDir,
                workspaceFileManager = workspaceFileManager
            ).ifEmpty { affectedFiles }
            callbacks.onBeforeWorkspaceWrite(
                relativePaths = allMatchingFiles,
                label = "Replace '$query' -> '$replacement'"
            )
            val result = WorkspaceSearchEngine.replaceAllInWorkspace(
                workspacePath = workspacePath,
                query = query,
                replacement = replacement,
                isRegex = isRegex,
                caseSensitive = caseSensitive,
                subDirectory = subDir,
                workspaceFileManager = workspaceFileManager
            )
            if (result.error != null) {
                for (modifiedPath in result.filesModified) {
                    callbacks.onWorkspaceFilePatched(modifiedPath)
                }
                callbacks.onTraceStepAdded(
                    AgentTraceStep.FileOperation(
                        actionLabel = "Workspace replace",
                        path = scopeLabel,
                        success = false
                    )
                )
                if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                    callbacks.onWriteAutoApplied(
                        writeApproval.copy(
                            status = WriteGateStatus.CONFLICT,
                            conflictMessage = result.error,
                            isExpandedInline = true
                        ),
                        result.error
                    )
                } else {
                    callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, result.error)
                }
                val cappedModified = result.filesModified.take(100)
                return@suspendRunCatching buildJsonObject {
                    put("status", "error")
                    put("error", result.error)
                    if (result.filesModified.isNotEmpty()) {
                        put("filesModifiedCount", result.filesModified.size)
                        put("filesModified", JsonArray(cappedModified.map { JsonPrimitive(it) }))
                    }
                }
            }

            for (modifiedPath in result.filesModified) {
                callbacks.onWorkspaceFilePatched(modifiedPath)
            }

            val doneMsg = "Replaced ${result.totalReplacements} occurrence(s) across ${result.filesModified.size} file(s)."
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Workspace replace",
                    path = "${result.filesModified.size} file(s), ${result.totalReplacements} hit(s)",
                    success = true
                )
            )
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(
                    writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                    doneMsg
                )
            } else {
                callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, null, doneMsg)
            }

            val cappedModified = result.filesModified.take(100)
            buildJsonObject {
                put("status", "applied")
                put("query", query)
                put("replacement", replacement)
                put("isRegex", isRegex)
                put("totalReplacements", result.totalReplacements)
                put("filesModifiedCount", result.filesModified.size)
                put("truncated", result.filesModified.size > cappedModified.size)
                put("filesModified", JsonArray(cappedModified.map { JsonPrimitive(it) }))
            }
        }.getOrElse { err ->
            val errMsg = err.message ?: "Workspace replacement failed."
            if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                callbacks.onWriteAutoApplied(
                    writeApproval.copy(
                        status = WriteGateStatus.CONFLICT,
                        conflictMessage = errMsg,
                        isExpandedInline = true
                    ),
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

    private suspend fun handleGitStatus(
        projectId: String?,
        workspacePath: String,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        return suspendRunCatching {
            val filesDir = resolveBaselineFilesDir()
            val baselineMap = if (!projectId.isNullOrBlank() && filesDir != null) {
                GitSyncBaselineStore.loadBaselineMap(filesDir, projectId)
            } else {
                null
            }
            val headSha = if (!projectId.isNullOrBlank() && filesDir != null) {
                GitSyncBaselineStore.loadHeadSha(filesDir, projectId)
            } else {
                null
            }
            val currentFiles = collectCurrentWorkspaceTextMap(workspacePath)
            val changes = GitSyncBaselineStore.computeWorkingTreeChanges(
                baselineFiles = baselineMap,
                currentFiles = currentFiles
            )

            val added = changes.filter { it.kind == WorkingTreeChangeKind.ADDED }.map { it.relativePath }
            val modified = changes.filter { it.kind == WorkingTreeChangeKind.MODIFIED }.map { it.relativePath }
            val deleted = changes.filter { it.kind == WorkingTreeChangeKind.DELETED }.map { it.relativePath }

            inspectedPaths += "git:status"
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Checked Git status",
                    path = "${changes.size} change(s)",
                    success = true
                )
            )

            buildJsonObject {
                put("status", "ok")
                put("hasBaseline", baselineMap != null)
                if (!headSha.isNullOrBlank()) {
                    put("headSha", headSha.take(12))
                }
                put("isClean", changes.isEmpty())
                put("totalChanges", changes.size)
                put("added", JsonArray(added.take(MAX_GIT_STATUS_ENTRIES).map { JsonPrimitive(it) }))
                put("modified", JsonArray(modified.take(MAX_GIT_STATUS_ENTRIES).map { JsonPrimitive(it) }))
                put("deleted", JsonArray(deleted.take(MAX_GIT_STATUS_ENTRIES).map { JsonPrimitive(it) }))
                put(
                    "truncated",
                    added.size > MAX_GIT_STATUS_ENTRIES ||
                        modified.size > MAX_GIT_STATUS_ENTRIES ||
                        deleted.size > MAX_GIT_STATUS_ENTRIES
                )
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to compute Git working-tree status.")
            }
        }
    }

    private suspend fun handleGitDiff(
        args: JsonObject,
        projectId: String?,
        workspacePath: String,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val rawPath = args["path"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: args["relativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }

        return suspendRunCatching {
            val filesDir = resolveBaselineFilesDir()
            val baselineMap = if (!projectId.isNullOrBlank() && filesDir != null) {
                GitSyncBaselineStore.loadBaselineMap(filesDir, projectId)
            } else {
                null
            }

            val changes: List<WorkingTreeFileChange> = if (rawPath != null) {
                val normalizedPath = rawPath.replace('\\', '/').trimStart('/')
                // Validate confinement before inspecting file or baseline
                workspaceFileManager.resolveConfinedFile(workspacePath, normalizedPath)
                val baseText = baselineMap?.get(normalizedPath)
                val currentText = when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, normalizedPath)) {
                    is EditorFileLoadResult.Success -> load.text
                    else -> null
                }
                when {
                    baseText == null && currentText == null -> {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "error")
                            put("error", "File '$normalizedPath' was not found in the workspace or Git baseline.")
                        }
                    }
                    baseText == null && currentText != null -> listOf(
                        WorkingTreeFileChange(normalizedPath, WorkingTreeChangeKind.ADDED, "", currentText)
                    )
                    baseText != null && currentText == null -> listOf(
                        WorkingTreeFileChange(normalizedPath, WorkingTreeChangeKind.DELETED, baseText, "")
                    )
                    baseText != null && currentText != null && baseText != currentText -> listOf(
                        WorkingTreeFileChange(normalizedPath, WorkingTreeChangeKind.MODIFIED, baseText, currentText)
                    )
                    else -> emptyList()
                }
            } else {
                val currentFiles = collectCurrentWorkspaceTextMap(workspacePath)
                GitSyncBaselineStore.computeWorkingTreeChanges(
                    baselineFiles = baselineMap,
                    currentFiles = currentFiles
                )
            }

            val targetLabel = rawPath ?: "workspace"
            inspectedPaths += "git:diff:$targetLabel"
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Inspected Git diff",
                    path = "$targetLabel (${changes.size} file(s))",
                    success = true
                )
            )

            if (changes.isEmpty()) {
                return@suspendRunCatching buildJsonObject {
                    put("status", "ok")
                    put("hasBaseline", baselineMap != null)
                    put("filesChanged", 0)
                    put("addedLines", 0)
                    put("removedLines", 0)
                    put("truncated", false)
                    put("files", JsonArray(emptyList()))
                    put("diff", "")
                }
            }

            var totalAdded = 0
            var totalRemoved = 0
            val diffBuilder = StringBuilder()
            val fileSummaries = mutableListOf<JsonObject>()

            for (change in changes.take(MAX_GIT_DIFF_FILES)) {
                val diffResult = UnifiedDiffEngine.generateDiff(
                    beforeContent = change.beforeText,
                    proposedContent = change.afterText,
                    contextLines = 3
                )
                totalAdded += diffResult.addedCount
                totalRemoved += diffResult.removedCount
                fileSummaries += buildJsonObject {
                    put("path", change.relativePath)
                    put("change", change.kind.name)
                    put("addedLines", diffResult.addedCount)
                    put("removedLines", diffResult.removedCount)
                }
                if (diffBuilder.isNotEmpty()) diffBuilder.append('\n')
                diffBuilder.append(formatUnifiedDiffForFile(change, diffResult))
            }

            val truncatedDiff = CoreContextBudget.truncate(
                rawText = diffBuilder.toString(),
                maxLines = MAX_GIT_DIFF_LINES,
                maxChars = MAX_GIT_DIFF_CHARS,
                unitLabel = "diff lines"
            )
            val wasTruncated = truncatedDiff.wasTruncated || changes.size > MAX_GIT_DIFF_FILES

            buildJsonObject {
                put("status", "ok")
                put("hasBaseline", baselineMap != null)
                put("filesChanged", changes.size)
                put("addedLines", totalAdded)
                put("removedLines", totalRemoved)
                put("truncated", wasTruncated)
                put("files", JsonArray(fileSummaries))
                put("diff", truncatedDiff.content)
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to compute Git diff.")
            }
        }
    }

    private suspend fun handleGetBuildLogs(
        args: JsonObject,
        remoteSlug: String?,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val client = gitHubApiClient
        if (client == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "GitHub API client is not configured for this session.")
            }
        }
        val parsedSlug = parseGitHubSlug(remoteSlug)
        if (parsedSlug == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "No GitHub repository is linked to this workspace. Link a GitHub repo in Projects or Tools to inspect GitHub Actions build logs.")
            }
        }
        val (owner, repo) = parsedSlug
        val requestedRunId = args["run_id"]?.jsonPrimitive?.longOrNull
            ?: args["runId"]?.jsonPrimitive?.longOrNull

        return suspendRunCatching {
            val targetRun = if (requestedRunId != null) {
                client.getWorkflowRun(owner, repo, requestedRunId).getOrElse { err ->
                    return@suspendRunCatching buildJsonObject {
                        put("status", "error")
                        put("error", scrubSensitiveTokens(err.message ?: "Unable to fetch workflow run #$requestedRunId."))
                    }
                }
            } else {
                val runs = client.listWorkflowRuns(owner, repo, perPage = 5).getOrElse { err ->
                    return@suspendRunCatching buildJsonObject {
                        put("status", "error")
                        put("error", scrubSensitiveTokens(err.message ?: "Unable to list GitHub Actions workflow runs."))
                    }
                }
                runs.firstOrNull() ?: return@suspendRunCatching buildJsonObject {
                    put("status", "no_runs")
                    put("repository", "$owner/$repo")
                    put("message", "No GitHub Actions workflow runs found for $owner/$repo.")
                }
            }

            val failureReport = client.fetchFailedWorkflowLogs(
                owner = owner,
                repo = repo,
                runId = targetRun.id,
                maxLines = MAX_BUILD_LOG_LINES,
                runHint = targetRun
            ).getOrNull()

            val combinedLogs = if (failureReport != null && failureReport.logExcerpt.isNotBlank()) {
                scrubSensitiveTokens(failureReport.logExcerpt)
            } else {
                val jobs = client.listRunJobs(owner, repo, targetRun.id).getOrDefault(emptyList())
                val failedJobs = jobs.filter { job ->
                    val conclusion = job.conclusion?.lowercase(Locale.US)
                    conclusion == "failure" || conclusion == "timed_out" || conclusion == "cancelled" ||
                        job.steps.any { it.conclusion.equals("failure", ignoreCase = true) }
                }
                val jobsToInspect = when {
                    failedJobs.isNotEmpty() -> failedJobs.take(2)
                    else -> jobs.take(1)
                }
                val logSections = mutableListOf<String>()
                for (job in jobsToInspect) {
                    val rawLog = client.fetchJobLogs(owner, repo, job.id).getOrNull()
                    if (!rawLog.isNullOrBlank()) {
                        val excerpt = extractBuildLogExcerpt(rawLog)
                        if (excerpt.isNotBlank()) {
                            logSections += "=== Job: ${job.name} (${job.conclusion ?: job.status}) ===\n$excerpt"
                        }
                    }
                }
                scrubSensitiveTokens(logSections.joinToString("\n\n"))
            }

            val truncatedLogs = CoreContextBudget.truncate(
                rawText = combinedLogs,
                maxLines = MAX_BUILD_LOG_LINES,
                maxChars = MAX_BUILD_LOG_CHARS,
                unitLabel = "log lines"
            )

            inspectedPaths += "ci:run#${targetRun.runNumber}"
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Fetched build logs",
                    path = "${targetRun.name} #${targetRun.runNumber} (${targetRun.conclusion ?: targetRun.status})",
                    success = true
                )
            )

            val totalJobCount = failureReport?.totalJobs ?: 0
            val failedJobSummaries = failureReport?.failedJobs.orEmpty()

            buildJsonObject {
                put("status", "ok")
                put("repository", "$owner/$repo")
                put("runId", targetRun.id)
                put("runNumber", targetRun.runNumber)
                put("workflowName", targetRun.name)
                put("branch", targetRun.headBranch)
                if (targetRun.headSha.isNotBlank()) {
                    put("headSha", targetRun.headSha)
                }
                put("runStatus", targetRun.status)
                put("conclusion", targetRun.conclusion ?: "pending")
                put("htmlUrl", targetRun.htmlUrl)
                put("totalJobs", totalJobCount)
                put(
                    "failedJobs",
                    JsonArray(
                        failedJobSummaries.map { job ->
                            buildJsonObject {
                                put("jobId", job.jobId)
                                put("name", job.jobName)
                                put("status", "completed")
                                put("conclusion", job.conclusion ?: "failure")
                                put(
                                    "failedSteps",
                                    JsonArray(job.failedStepNames.map { JsonPrimitive(it) })
                                )
                            }
                        }
                    )
                )
                put("logExcerpt", truncatedLogs.content)
                put("logTruncated", truncatedLogs.wasTruncated || (failureReport?.wasTruncated == true))
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", scrubSensitiveTokens(err.message ?: "Unable to fetch GitHub Actions build logs."))
            }
        }
    }

    private suspend fun handleGitCommitAndPush(
        args: JsonObject,
        projectId: String?,
        workspaceName: String,
        workspacePath: String,
        remoteSlug: String?,
        defaultBranch: String?,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val message = args["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (message.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "Commit message is required.")
            }
        }
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("reason", "Plan / Read-Only mode prohibits committing and pushing changes to GitHub.")
            }
        }
        val client = gitHubApiClient
        if (client == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "GitHub client is unavailable in this session.")
            }
        }
        val slugParts = parseGitHubSlug(remoteSlug)
        if (slugParts == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "This workspace is not linked to a GitHub repository (owner/repo).")
            }
        }
        val (owner, repo) = slugParts
        val targetBranch = defaultBranch?.trim()?.takeIf { it.isNotEmpty() } ?: "main"

        val requestedFiles: List<String>? = suspendRunCatching {
            args["files"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.replace('\\', '/')?.trimStart('/') }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                ?.takeIf { it.isNotEmpty() }
        }.getOrNull()

        var displayedGateId: String? = null
        return suspendRunCatching {
            val filesDir = resolveBaselineFilesDir()
            val baselineMap = if (!projectId.isNullOrBlank() && filesDir != null) {
                GitSyncBaselineStore.loadBaselineMap(filesDir, projectId)
            } else {
                null
            }
            val baselineBinaryHashes = if (!projectId.isNullOrBlank() && filesDir != null) {
                GitSyncBaselineStore.loadBinaryBaselineHashes(filesDir, projectId)
            } else {
                null
            }

            val changedBytes = linkedMapOf<String, ByteArray>()
            val deletedPaths = linkedSetOf<String>()
            val skippedFiles = mutableListOf<String>()
            val capWarnings = mutableListOf<String>()

            if (requestedFiles != null) {
                var totalBytes = 0L
                for (path in requestedFiles) {
                    val confined = workspaceFileManager.resolveConfinedFile(workspacePath, path)
                    if (confined.exists() && confined.isFile) {
                        val size = confined.length()
                        require(size <= MAX_GIT_PUSH_FILE_BYTES) {
                            "File '$path' exceeds the ${MAX_GIT_PUSH_FILE_BYTES / (1024 * 1024)} MB per-file push limit."
                        }
                        totalBytes += size
                        require(totalBytes <= MAX_GIT_PUSH_TOTAL_BYTES) {
                            "Total push payload exceeds the ${MAX_GIT_PUSH_TOTAL_BYTES / (1024 * 1024)} MB limit."
                        }
                        changedBytes[path] = withContext(Dispatchers.IO) { confined.readBytes() }
                    } else if ((baselineMap != null && path in baselineMap) ||
                        (baselineBinaryHashes != null && path in baselineBinaryHashes)
                    ) {
                        deletedPaths += path
                    } else {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "error")
                            put("error", "Requested file '$path' does not exist in the workspace or Git baseline.")
                        }
                    }
                }
            } else {
                val currentTextMap = collectCurrentWorkspaceTextMap(workspacePath)
                val textChanges = GitSyncBaselineStore.computeWorkingTreeChanges(
                    baselineFiles = baselineMap,
                    currentFiles = currentTextMap
                )
                val changedCandidatePaths = linkedSetOf<String>()
                for (change in textChanges) {
                    when (change.kind) {
                        WorkingTreeChangeKind.ADDED, WorkingTreeChangeKind.MODIFIED -> {
                            changedCandidatePaths += change.relativePath
                        }
                        WorkingTreeChangeKind.DELETED -> {
                            deletedPaths += change.relativePath
                        }
                    }
                }

                // Track non-text/binary files using persisted SHA-256 baseline hashes so unchanged binaries
                // aren't re-uploaded on every commit and deleted binaries are properly detected.
                val tree = workspaceFileManager.listWorkspaceTree(workspacePath)
                val currentBinaryPaths = hashSetOf<String>()
                val preloadedBinaryBytes = hashMapOf<String, ByteArray>()
                for (node in tree) {
                    if (node.isDirectory) continue
                    val normalizedKey = node.relativePath.replace('\\', '/').trimStart('/')
                    if (isIgnoredWorkspacePath(normalizedKey)) continue
                    if (normalizedKey !in currentTextMap) {
                        currentBinaryPaths += normalizedKey
                        val baselineHash = baselineBinaryHashes?.get(normalizedKey)
                        val confined = workspaceFileManager.resolveConfinedFile(workspacePath, normalizedKey)
                        if (baselineHash != null && confined.exists() && confined.isFile &&
                            confined.length() <= MAX_GIT_PUSH_FILE_BYTES
                        ) {
                            val bytes = withContext(Dispatchers.IO) { confined.readBytes() }
                            val currentHash = GitSyncBaselineStore.computeBinarySha256(bytes)
                            if (currentHash != baselineHash) {
                                preloadedBinaryBytes[normalizedKey] = bytes
                                changedCandidatePaths += normalizedKey
                            }
                        } else if (baselineMap == null || normalizedKey !in baselineMap) {
                            changedCandidatePaths += normalizedKey
                        }
                    }
                }
                baselineBinaryHashes?.keys?.forEach { relPath ->
                    if (relPath !in currentBinaryPaths && relPath !in currentTextMap) {
                        deletedPaths += relPath
                    }
                }

                val candidateList = changedCandidatePaths.toList()
                if (candidateList.size > MAX_GIT_PUSH_FILES) {
                    val overflow = candidateList.drop(MAX_GIT_PUSH_FILES)
                    skippedFiles += overflow
                    capWarnings += "Skipped ${overflow.size} file(s) exceeding the $MAX_GIT_PUSH_FILES-file per-push limit."
                }

                var totalBytes = 0L
                var totalCapWarningRecorded = false
                for (path in candidateList.take(MAX_GIT_PUSH_FILES)) {
                    val confined = workspaceFileManager.resolveConfinedFile(workspacePath, path)
                    if (!confined.exists() || !confined.isFile) continue
                    val size = confined.length()
                    if (size > MAX_GIT_PUSH_FILE_BYTES) {
                        skippedFiles += path
                        capWarnings += "Skipped '$path' (exceeds ${MAX_GIT_PUSH_FILE_BYTES / (1024 * 1024)} MB per-file limit)."
                        continue
                    }
                    if (totalBytes + size > MAX_GIT_PUSH_TOTAL_BYTES) {
                        skippedFiles += path
                        if (!totalCapWarningRecorded) {
                            totalCapWarningRecorded = true
                            capWarnings += "Skipped remaining file(s) after hitting the ${MAX_GIT_PUSH_TOTAL_BYTES / (1024 * 1024)} MB total push limit."
                        }
                        continue
                    }
                    changedBytes[path] = preloadedBinaryBytes[path]
                        ?: withContext(Dispatchers.IO) { confined.readBytes() }
                    totalBytes += size
                }
            }

            if (changedBytes.isEmpty() && deletedPaths.isEmpty()) {
                if (skippedFiles.isNotEmpty()) {
                    return@suspendRunCatching buildJsonObject {
                        put("status", "skipped_by_limits")
                        put("repository", "$owner/$repo")
                        put("branch", targetBranch)
                        put("filesCommitted", 0)
                        put("skippedCount", skippedFiles.size)
                        put("skippedFiles", buildJsonArray { skippedFiles.forEach { add(JsonPrimitive(it)) } })
                        put("warnings", buildJsonArray { capWarnings.forEach { add(JsonPrimitive(it)) } })
                        put(
                            "message",
                            "All ${skippedFiles.size} changed file(s) were skipped due to Git push size/count limits. ${capWarnings.joinToString(" ")}"
                        )
                    }
                }
                return@suspendRunCatching buildJsonObject {
                    put("status", "clean")
                    put("repository", "$owner/$repo")
                    put("branch", targetBranch)
                    put("filesCommitted", 0)
                    put("message", "No workspace changes detected against Git sync baseline.")
                }
            }

            val totalChanges = changedBytes.size + deletedPaths.size
            val commandLabel = "git_commit_and_push($owner/$repo@$targetBranch, $totalChanges file(s))"
            val gateId = "exec_git_push_${System.nanoTime()}"
            val sessionKey = "$TOOL_GIT_COMMIT_AND_PUSH:$owner/$repo:$targetBranch"
            val warningSuffix = if (capWarnings.isNotEmpty()) {
                "\nNote: ${capWarnings.joinToString(" ")}"
            } else {
                ""
            }
            val executeCard = ExecuteApprovalData(
                id = gateId,
                command = commandLabel,
                workingDirectoryLabel = "~/${workspaceName.replace(" ", "")}",
                safetyNote = "Commits and pushes ${changedBytes.size} modified/added and ${deletedPaths.size} deleted file(s) to $owner/$repo ($targetBranch): \"$message\"$warningSuffix",
                status = ExecuteGateStatus.PENDING
            )

            val decision = if (sessionKey in sessionAllowedCommands) {
                ExecuteGateDecision.ALLOW_FOR_SESSION
            } else {
                displayedGateId = gateId
                callbacks.awaitExecuteApproval(executeCard)
            }

            if (decision == ExecuteGateDecision.DENY) {
                callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                callbacks.onExecuteResolved(
                    executeGateId = gateId,
                    status = ExecuteGateStatus.DENIED,
                    outputMessage = "GitHub commit and push denied by user."
                )
                displayedGateId = null
                return@suspendRunCatching buildJsonObject {
                    put("status", "denied")
                    put("executed", false)
                    put("message", "User denied committing and pushing changes to GitHub.")
                }
            }

            val commitResult = client.commitAndPushFiles(
                owner = owner,
                repo = repo,
                branch = targetBranch,
                message = message,
                changedFiles = changedBytes,
                deletedFiles = deletedPaths
            ).getOrThrow()

            if (!projectId.isNullOrBlank() && filesDir != null) {
                val committedTextFiles = linkedMapOf<String, String>()
                val committedBinaryHashes = linkedMapOf<String, String>()
                changedBytes.forEach { (relPath, bytes) ->
                    val load = workspaceFileManager.readEditorFileSafe(workspacePath, relPath)
                    if (load is EditorFileLoadResult.Success &&
                        load.text.length <= GitSyncBaselineStore.MAX_BASELINE_TEXT_CHARS
                    ) {
                        committedTextFiles[relPath] = load.text
                    } else if (bytes.size <= GitSyncBaselineStore.MAX_BASELINE_BINARY_BYTES) {
                        committedBinaryHashes[relPath] = GitSyncBaselineStore.computeBinarySha256(bytes)
                    }
                }
                GitSyncBaselineStore.applyCommittedDelta(
                    filesDir = filesDir,
                    projectId = projectId,
                    committedTextFiles = committedTextFiles,
                    deletedPaths = deletedPaths,
                    headSha = commitResult.commitSha,
                    committedBinaryHashes = committedBinaryHashes
                )
            }

            if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                sessionAllowedCommands += sessionKey
            }
            val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                ExecuteGateStatus.ALLOWED_FOR_SESSION
            } else {
                ExecuteGateStatus.RAN_ONCE
            }
            val shortSha = commitResult.commitSha.take(12)
            val summary = buildString {
                append("Pushed ${commitResult.filesCommitted} file(s) to $owner/$repo@$targetBranch ($shortSha).")
                if (capWarnings.isNotEmpty()) {
                    append(" ")
                    append(capWarnings.joinToString(" "))
                }
            }
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = true))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = successStatus,
                outputMessage = summary
            )
            displayedGateId = null

            buildJsonObject {
                put("status", "pushed")
                put("executed", true)
                put("repository", "$owner/$repo")
                put("branch", targetBranch)
                put("commitSha", commitResult.commitSha)
                put("shortSha", shortSha)
                put("filesCommitted", commitResult.filesCommitted)
                put("changedCount", changedBytes.size)
                put("deletedCount", deletedPaths.size)
                if (skippedFiles.isNotEmpty()) {
                    put("skippedCount", skippedFiles.size)
                    put("skippedFiles", buildJsonArray { skippedFiles.forEach { add(JsonPrimitive(it)) } })
                    put("warnings", buildJsonArray { capWarnings.forEach { add(JsonPrimitive(it)) } })
                }
                put("message", message)
            }
        }.getOrElse { err ->
            val sanitized = scrubSensitiveTokens(err.message ?: "Failed to commit and push changes to GitHub.")
            displayedGateId?.let { failedGateId ->
                callbacks.onExecuteResolved(
                    executeGateId = failedGateId,
                    status = ExecuteGateStatus.FAILED,
                    outputMessage = sanitized
                )
            }
            callbacks.onTraceStepAdded(
                AgentTraceStep.ExecutedCommand(cmd = "git_commit_and_push($owner/$repo@$targetBranch)", success = false)
            )
            buildJsonObject {
                put("status", "error")
                put("error", sanitized)
            }
        }
    }

    private suspend fun handleManageIssues(
        args: JsonObject,
        projectId: String?,
        permissionMode: CorePermissionMode,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val dao = issueDao
        if (dao == null || projectId.isNullOrBlank()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "Project issue tracker is unavailable in this session.")
            }
        }

        val action = args["action"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (action.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "action is required (list, create, update_status, or delete).")
            }
        }

        return suspendRunCatching {
            val currentIssues = dao.observeByProject(projectId).first()
            when (action) {
                "list" -> {
                    inspectedPaths += "issues:list (${currentIssues.size})"
                    callbacks.onReadActivity(inspectedPaths.toList())
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.FileOperation(
                            actionLabel = "Listed project issues",
                            path = "${currentIssues.size} issue(s)",
                            success = true
                        )
                    )
                    val openCount = currentIssues.count { !it.isDone }
                    val closedCount = currentIssues.size - openCount
                    buildJsonObject {
                        put("status", "ok")
                        put("action", "list")
                        put("projectId", projectId)
                        put("total", currentIssues.size)
                        put("openCount", openCount)
                        put("closedCount", closedCount)
                        put(
                            "issues",
                            JsonArray(
                                currentIssues.mapIndexed { idx, issue ->
                                    val numericId = issue.id.toLongOrNull() ?: (idx + 1).toLong()
                                    buildJsonObject {
                                        put("id", numericId)
                                        put("entityId", issue.id)
                                        put("index", idx + 1)
                                        put("title", issue.title)
                                        put("status", if (issue.isDone) "closed" else "open")
                                        put("isDone", issue.isDone)
                                        if (!issue.filePath.isNullOrBlank()) {
                                            put("filePath", issue.filePath)
                                        }
                                        if (issue.lineNumber != null) {
                                            put("lineNumber", issue.lineNumber)
                                        }
                                        put("updatedAt", issue.updatedAt)
                                    }
                                }
                            )
                        )
                    }
                }

                "create" -> {
                    if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "blocked")
                            put("action", "create")
                            put("reason", "Plan / Read-Only mode prohibits creating project issues.")
                        }
                    }
                    val title = args["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (title.isEmpty()) {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "error")
                            put("error", "title is required when action is 'create'.")
                        }
                    }
                    val statusArg = args["status"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
                    val isDone = statusArg != null && statusArg in CLOSED_ISSUE_STATUSES
                    val filePath = args["file_path"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    val lineNumber = args["line_number"]?.jsonPrimitive?.intOrNull
                    val milestone = args["milestone"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

                    val gateId = "write_issue_create_${System.nanoTime()}"
                    val statusLabel = if (isDone) "closed" else "open"
                    val writeApproval = WriteApprovalData(
                        id = gateId,
                        filePath = "issues/new",
                        fileName = "Issues",
                        shortSummary = "Create issue: $title",
                        hunkLabel = "Create issue ($statusLabel)",
                        beforeLines = emptyList(),
                        proposedLines = listOf("[$statusLabel] $title"),
                        unifiedLines = listOf(
                            DiffLine(kind = DiffLineKind.ADDED, text = "[$statusLabel] $title", oldLineNumber = null, newLineNumber = 1)
                        ),
                        originalContent = "",
                        proposedContent = title,
                        explanation = "Log a new project issue in Codevean's local issue tracker.",
                        status = WriteGateStatus.PENDING
                    )

                    val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        true
                    } else {
                        callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
                    }
                    if (!approved) {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.FileOperation(actionLabel = "Create issue", path = title, success = false)
                        )
                        callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected issue creation.")
                        return@suspendRunCatching buildJsonObject {
                            put("status", "rejected")
                            put("action", "create")
                        }
                    }

                    val now = System.currentTimeMillis()
                    val numericId = issueIdSequence.incrementAndGet()
                    val entity = IssueEntity(
                        id = numericId.toString(),
                        projectId = projectId,
                        title = title,
                        filePath = filePath,
                        lineNumber = lineNumber,
                        milestone = milestone,
                        isDone = isDone,
                        createdAt = now,
                        updatedAt = now
                    )
                    dao.insert(entity)

                    callbacks.onTraceStepAdded(
                        AgentTraceStep.FileOperation(actionLabel = "Created issue #$numericId", path = title, success = true)
                    )
                    if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        callbacks.onWriteAutoApplied(
                            writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                            "Created issue #$numericId."
                        )
                    } else {
                        callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, title, "Created issue #$numericId.")
                    }

                    buildJsonObject {
                        put("status", "created")
                        put("action", "create")
                        put("id", numericId)
                        put("entityId", entity.id)
                        put("title", entity.title)
                        put("issueStatus", statusLabel)
                        put("isDone", entity.isDone)
                    }
                }

                "update_status" -> {
                    if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "blocked")
                            put("action", "update_status")
                            put("reason", "Plan / Read-Only mode prohibits updating project issues.")
                        }
                    }
                    val targetIssue = resolveIssueByArg(args, currentIssues)
                        ?: return@suspendRunCatching buildJsonObject {
                            put("status", "error")
                            put("error", "Issue not found. Provide a valid id from manage_issues(action=\"list\").")
                        }
                    val statusArg = args["status"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    val targetDone = when (statusArg) {
                        in CLOSED_ISSUE_STATUSES -> true
                        in OPEN_ISSUE_STATUSES -> false
                        else -> {
                            return@suspendRunCatching buildJsonObject {
                                put("status", "error")
                                put("error", "status must be 'open' or 'closed' (also accepts 'done'/'resolved').")
                            }
                        }
                    }
                    val oldStatus = if (targetIssue.isDone) "closed" else "open"
                    val newStatus = if (targetDone) "closed" else "open"
                    val displayId = targetIssue.id.toLongOrNull() ?: (currentIssues.indexOf(targetIssue) + 1).toLong()

                    val gateId = "write_issue_status_${System.nanoTime()}"
                    val writeApproval = WriteApprovalData(
                        id = gateId,
                        filePath = "issues/#$displayId",
                        fileName = "Issues",
                        shortSummary = "Set issue #$displayId to $newStatus",
                        hunkLabel = "Update issue status",
                        beforeLines = listOf("[$oldStatus] ${targetIssue.title}"),
                        proposedLines = listOf("[$newStatus] ${targetIssue.title}"),
                        unifiedLines = listOf(
                            DiffLine(kind = DiffLineKind.REMOVED, text = "[$oldStatus] ${targetIssue.title}", oldLineNumber = 1, newLineNumber = null),
                            DiffLine(kind = DiffLineKind.ADDED, text = "[$newStatus] ${targetIssue.title}", oldLineNumber = null, newLineNumber = 1)
                        ),
                        originalContent = oldStatus,
                        proposedContent = newStatus,
                        explanation = "Update issue #$displayId ('${targetIssue.title}') from $oldStatus to $newStatus.",
                        status = WriteGateStatus.PENDING
                    )

                    val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        true
                    } else {
                        callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
                    }
                    if (!approved) {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.FileOperation(actionLabel = "Update issue #$displayId", path = "$oldStatus -> $newStatus", success = false)
                        )
                        callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected issue status update.")
                        return@suspendRunCatching buildJsonObject {
                            put("status", "rejected")
                            put("action", "update_status")
                            put("id", displayId)
                        }
                    }

                    val now = System.currentTimeMillis()
                    dao.setDone(issueId = targetIssue.id, isDone = targetDone, updatedAt = now)

                    callbacks.onTraceStepAdded(
                        AgentTraceStep.FileOperation(actionLabel = "Updated issue #$displayId", path = "$oldStatus -> $newStatus", success = true)
                    )
                    if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        callbacks.onWriteAutoApplied(
                            writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                            "Issue #$displayId marked $newStatus."
                        )
                    } else {
                        callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, newStatus, "Issue #$displayId marked $newStatus.")
                    }

                    buildJsonObject {
                        put("status", "updated")
                        put("action", "update_status")
                        put("id", displayId)
                        put("entityId", targetIssue.id)
                        put("title", targetIssue.title)
                        put("issueStatus", newStatus)
                        put("isDone", targetDone)
                    }
                }

                "delete" -> {
                    if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "blocked")
                            put("action", "delete")
                            put("reason", "Plan / Read-Only mode prohibits deleting project issues.")
                        }
                    }
                    val targetIssue = resolveIssueByArg(args, currentIssues)
                        ?: return@suspendRunCatching buildJsonObject {
                            put("status", "error")
                            put("error", "Issue not found. Provide a valid id from manage_issues(action=\"list\").")
                        }
                    val displayId = targetIssue.id.toLongOrNull() ?: (currentIssues.indexOf(targetIssue) + 1).toLong()

                    val gateId = "write_issue_delete_${System.nanoTime()}"
                    val writeApproval = WriteApprovalData(
                        id = gateId,
                        filePath = "issues/#$displayId",
                        fileName = "Issues",
                        shortSummary = "Delete issue #$displayId: ${targetIssue.title}",
                        hunkLabel = "Delete issue",
                        beforeLines = listOf(targetIssue.title),
                        proposedLines = emptyList(),
                        unifiedLines = listOf(
                            DiffLine(kind = DiffLineKind.REMOVED, text = targetIssue.title, oldLineNumber = 1, newLineNumber = null)
                        ),
                        originalContent = targetIssue.title,
                        proposedContent = "",
                        explanation = "Remove issue #$displayId ('${targetIssue.title}') from the local issue tracker.",
                        status = WriteGateStatus.PENDING
                    )

                    val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        true
                    } else {
                        callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
                    }
                    if (!approved) {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.FileOperation(actionLabel = "Delete issue #$displayId", path = targetIssue.title, success = false)
                        )
                        callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected issue deletion.")
                        return@suspendRunCatching buildJsonObject {
                            put("status", "rejected")
                            put("action", "delete")
                            put("id", displayId)
                        }
                    }

                    dao.deleteById(targetIssue.id)

                    callbacks.onTraceStepAdded(
                        AgentTraceStep.FileOperation(actionLabel = "Deleted issue #$displayId", path = targetIssue.title, success = true)
                    )
                    if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        callbacks.onWriteAutoApplied(
                            writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                            "Deleted issue #$displayId."
                        )
                    } else {
                        callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, null, "Deleted issue #$displayId.")
                    }

                    buildJsonObject {
                        put("status", "deleted")
                        put("action", "delete")
                        put("id", displayId)
                        put("entityId", targetIssue.id)
                        put("title", targetIssue.title)
                    }
                }

                else -> buildJsonObject {
                    put("status", "error")
                    put("error", "Unsupported action '$action'. Use 'list', 'create', 'update_status', or 'delete'.")
                }
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to manage project issues.")
            }
        }
    }

    private fun resolveIssueByArg(args: JsonObject, issues: List<IssueEntity>): IssueEntity? {
        val idPrimitive = args["id"]?.jsonPrimitive ?: return null
        val rawIdString = idPrimitive.contentOrNull?.trim().orEmpty()
        val numericId = idPrimitive.longOrNull
        if (rawIdString.isNotEmpty()) {
            issues.firstOrNull { it.id == rawIdString }?.let { return it }
        }
        if (numericId != null) {
            issues.firstOrNull { it.id.toLongOrNull() == numericId }?.let { return it }
            val index = (numericId - 1L).toInt()
            if (index in issues.indices) {
                return issues[index]
            }
        }
        return null
    }

    private suspend fun handleStartWebPreview(
        args: JsonObject,
        workspaceName: String,
        workspacePath: String,
        activeFilePath: String?,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("reason", "Plan / Read-Only mode prohibits starting the local web preview server.")
            }
        }

        val rawEntry = args["entry_html"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedEntry = rawEntry?.replace('\\', '/')?.trimStart('/')
        if (normalizedEntry != null) {
            val targetFile = suspendRunCatching {
                workspaceFileManager.resolveConfinedFile(workspacePath, normalizedEntry)
            }.getOrElse { err ->
                return buildJsonObject {
                    put("status", "error")
                    put("error", err.message ?: "Invalid entry_html path '$rawEntry'.")
                }
            }
            if (!targetFile.exists() || !targetFile.isFile) {
                return buildJsonObject {
                    put("status", "error")
                    put("error", "HTML entry file '$normalizedEntry' does not exist in the workspace.")
                }
            }
        }

        val entryLabel = normalizedEntry ?: activeFilePath ?: "auto (index.html)"
        val commandLabel = "start_web_preview($entryLabel)"
        val gateId = "exec_web_preview_${System.nanoTime()}"
        val sessionKey = "$TOOL_START_WEB_PREVIEW:${normalizedEntry ?: "auto"}"
        val executeCard = ExecuteApprovalData(
            id = gateId,
            command = commandLabel,
            workingDirectoryLabel = "~/${workspaceName.replace(" ", "")}",
            safetyNote = "Starts Codevean's loopback LocalWebPreviewServer on 127.0.0.1 for this workspace.",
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
                outputMessage = "Web preview start denied by user."
            )
            return buildJsonObject {
                put("status", "denied")
                put("executed", false)
                put("message", "User denied starting local web preview.")
            }
        }

        return suspendRunCatching {
            val handle = executionRuntimeManager.resolveWebPreviewForWorkspace(
                workspacePath = workspacePath,
                activeFilePath = normalizedEntry ?: activeFilePath
            )
            if (handle == null) {
                val errMsg = "No HTML entry file was found in the active workspace to serve."
                callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                callbacks.onExecuteResolved(
                    executeGateId = gateId,
                    status = ExecuteGateStatus.FAILED,
                    outputMessage = errMsg
                )
                return@suspendRunCatching buildJsonObject {
                    put("status", "error")
                    put("executed", false)
                    put("error", errMsg)
                }
            }

            val liveUrl = handle.serverUrl ?: handle.baseUrl
            if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                sessionAllowedCommands += sessionKey
            }
            val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                ExecuteGateStatus.ALLOWED_FOR_SESSION
            } else {
                ExecuteGateStatus.RAN_ONCE
            }
            val summary = "Live local web preview running at $liveUrl (${handle.entryPath})."
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = true))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = successStatus,
                outputMessage = summary
            )

            buildJsonObject {
                put("status", "preview_ready")
                put("executed", true)
                put("url", liveUrl)
                put("previewUrl", liveUrl)
                put("entryPath", handle.entryPath)
                put("host", "127.0.0.1")
                put("message", summary)
            }
        }.getOrElse { err ->
            val errMsg = err.message ?: "Failed to start LocalWebPreviewServer."
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = ExecuteGateStatus.FAILED,
                outputMessage = errMsg
            )
            buildJsonObject {
                put("status", "error")
                put("executed", false)
                put("error", errMsg)
            }
        }
    }

    private suspend fun handleTriggerApkBuild(
        args: JsonObject,
        workspaceName: String,
        remoteSlug: String?,
        defaultBranch: String?,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("reason", "Plan / Read-Only mode prohibits dispatching GitHub Actions APK builds.")
            }
        }
        val client = gitHubApiClient
        if (client == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "GitHub client is unavailable in this session.")
            }
        }
        val slugParts = parseGitHubSlug(remoteSlug)
        if (slugParts == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "This workspace is not linked to a GitHub repository (owner/repo).")
            }
        }
        val (owner, repo) = slugParts
        val targetBranch = args["branch"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: defaultBranch?.trim()?.takeIf { it.isNotEmpty() }
            ?: "main"

        val commandLabel = "trigger_apk_build($owner/$repo@$targetBranch)"
        val gateId = "exec_apk_build_${System.nanoTime()}"
        val sessionKey = "$TOOL_TRIGGER_APK_BUILD:$owner/$repo:$targetBranch"
        val executeCard = ExecuteApprovalData(
            id = gateId,
            command = commandLabel,
            workingDirectoryLabel = "~/${workspaceName.replace(" ", "")}",
            safetyNote = "Dispatches the GitHub Actions Android APK build workflow on $owner/$repo ($targetBranch).",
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
                outputMessage = "APK build dispatch denied by user."
            )
            return buildJsonObject {
                put("status", "denied")
                put("executed", false)
                put("message", "User denied triggering GitHub Actions APK build.")
            }
        }

        return suspendRunCatching {
            val workflows = client.listWorkflows(owner, repo).getOrThrow()
            if (workflows.isEmpty()) {
                val errMsg = "No GitHub Actions workflows found in $owner/$repo."
                callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                callbacks.onExecuteResolved(gateId, ExecuteGateStatus.FAILED, errMsg)
                return@suspendRunCatching buildJsonObject {
                    put("status", "error")
                    put("executed", false)
                    put("error", errMsg)
                }
            }

            val activeWorkflows = workflows.filter { it.state.equals("active", ignoreCase = true) }
                .ifEmpty { workflows }
            val selectedWorkflow = activeWorkflows.firstOrNull { wf ->
                val haystack = "${wf.name} ${wf.path}".lowercase(Locale.ROOT)
                "apk" in haystack || "android" in haystack || "release" in haystack
            } ?: activeWorkflows.firstOrNull { wf ->
                val haystack = "${wf.name} ${wf.path}".lowercase(Locale.ROOT)
                "build" in haystack || "ci" in haystack
            } ?: activeWorkflows.first()

            // Record previous latest runId BEFORE dispatching so polling reliably tracks only the new run
            val existingRuns = client.listWorkflowRuns(owner, repo, perPage = 8).getOrDefault(emptyList())
            val previousLatestRunId = existingRuns.maxOfOrNull { it.id } ?: 0L

            client.triggerWorkflowDispatch(
                owner = owner,
                repo = repo,
                workflowId = selectedWorkflow.id.toString(),
                ref = targetBranch
            ).getOrThrow()

            val postRuns = client.listWorkflowRuns(owner, repo, perPage = 5).getOrDefault(emptyList())
            val matchedNewRun = postRuns
                .filter { it.id > previousLatestRunId }
                .sortedByDescending { it.id }
                .firstOrNull { it.workflowId == selectedWorkflow.id || it.headBranch == targetBranch }
                ?: postRuns.filter { it.id > previousLatestRunId }.maxByOrNull { it.id }

            if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                sessionAllowedCommands += sessionKey
            }
            val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                ExecuteGateStatus.ALLOWED_FOR_SESSION
            } else {
                ExecuteGateStatus.RAN_ONCE
            }
            val runStatusLabel = matchedNewRun?.status ?: "queued"
            val summary = if (matchedNewRun != null) {
                "Triggered '${selectedWorkflow.name}' on $owner/$repo@$targetBranch (run #${matchedNewRun.runNumber}, $runStatusLabel)."
            } else {
                "Triggered '${selectedWorkflow.name}' on $owner/$repo@$targetBranch (queued; tracking runs after #$previousLatestRunId)."
            }
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = true))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = successStatus,
                outputMessage = summary
            )

            buildJsonObject {
                put("status", "triggered")
                put("executed", true)
                put("repository", "$owner/$repo")
                put("branch", targetBranch)
                put("workflowId", selectedWorkflow.id)
                put("workflowName", selectedWorkflow.name)
                put("workflowPath", selectedWorkflow.path)
                put("previousLatestRunId", previousLatestRunId)
                put("runStatus", runStatusLabel)
                if (matchedNewRun != null) {
                    put("runId", matchedNewRun.id)
                    put("runNumber", matchedNewRun.runNumber)
                    put("htmlUrl", matchedNewRun.htmlUrl)
                }
                put("message", summary)
            }
        }.getOrElse { err ->
            val sanitized = scrubSensitiveTokens(err.message ?: "Failed to trigger GitHub Actions APK build.")
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = ExecuteGateStatus.FAILED,
                outputMessage = sanitized
            )
            buildJsonObject {
                put("status", "error")
                put("executed", false)
                put("error", sanitized)
            }
        }
    }

    private fun resolveBaselineFilesDir(): File? =
        baselineFilesDir ?: workspaceFileManager.workspacesRoot.parentFile

    private suspend fun collectCurrentWorkspaceTextMap(workspacePath: String): Map<String, String> {
        val tree = workspaceFileManager.listWorkspaceTree(workspacePath)
        val result = linkedMapOf<String, String>()
        tree.filterNot { it.isDirectory }
            .filterNot { isIgnoredWorkspacePath(it.relativePath) }
            .take(MAX_GIT_SCAN_FILES)
            .forEach { node ->
                val normalizedKey = node.relativePath.replace('\\', '/').trimStart('/')
                val load = workspaceFileManager.readEditorFileSafe(workspacePath, normalizedKey)
                if (load is EditorFileLoadResult.Success && load.text.length <= MAX_GIT_FILE_CHARS) {
                    result[normalizedKey] = load.text
                }
            }
        return result
    }

    private fun formatUnifiedDiffForFile(
        change: WorkingTreeFileChange,
        diffResult: UnifiedDiffResult
    ): String {
        val sb = StringBuilder()
        val oldLabel = if (change.kind == WorkingTreeChangeKind.ADDED) "/dev/null" else "a/${change.relativePath}"
        val newLabel = if (change.kind == WorkingTreeChangeKind.DELETED) "/dev/null" else "b/${change.relativePath}"
        sb.append("--- ").append(oldLabel).append('\n')
        sb.append("+++ ").append(newLabel).append('\n')
        for (hunk in diffResult.hunks) {
            sb.append(hunk.header).append('\n')
            for (line in hunk.lines) {
                val prefix = when (line.kind) {
                    DiffLineKind.ADDED -> "+"
                    DiffLineKind.REMOVED -> "-"
                    DiffLineKind.CONTEXT -> " "
                }
                sb.append(prefix).append(line.text).append('\n')
            }
        }
        return sb.toString().trimEnd('\n')
    }

    private fun parseGitHubSlug(rawSlug: String?): Pair<String, String>? {
        val cleaned = rawSlug?.trim()?.trim('/')?.takeIf { it.isNotEmpty() } ?: return null
        val parts = cleaned.split('/').filter { it.isNotBlank() }
        if (parts.size != 2) return null
        return parts[0] to parts[1]
    }

    private fun extractBuildLogExcerpt(rawLog: String): String {
        val normalized = rawLog
            .replace("\r\n", "\n")
            .replace(ANSI_ESCAPE_REGEX, "")
        val lines = normalized.split('\n')
            .map { it.replace(ISO_LOG_TIMESTAMP_REGEX, "") }
        if (lines.size <= 140) {
            return lines.joinToString("\n").trim()
        }

        val selectedIndices = sortedSetOf<Int>()
        for (i in lines.indices) {
            if (BUILD_ERROR_LINE_REGEX.containsMatchIn(lines[i])) {
                val start = (i - 2).coerceAtLeast(0)
                val end = (i + 4).coerceAtMost(lines.lastIndex)
                for (k in start..end) selectedIndices += k
            }
        }
        // Always include the final 70 lines for build summary / stacktrace tail
        val tailStart = (lines.size - 70).coerceAtLeast(0)
        for (k in tailStart until lines.size) selectedIndices += k

        val sb = StringBuilder()
        var prev = -1
        for (idx in selectedIndices) {
            if (prev >= 0 && idx > prev + 1) {
                sb.append("...\n")
            }
            sb.append(lines[idx]).append('\n')
            prev = idx
        }
        return sb.toString().trim()
    }

    private fun scrubSensitiveTokens(text: String): String {
        return text
            .replace(GITHUB_TOKEN_PATTERN, "[REDACTED_TOKEN]")
            .replace(BEARER_HEADER_PATTERN, "Bearer [REDACTED]")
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
        val targetFile = suspendRunCatching {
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
        if (ext !in setOf("c", "py", "html", "htm")) {
            val errMsg = "Unsupported extension '${if (ext.isEmpty()) "(none)" else ".$ext"}' for run_code (supports .c, .py, .html, .htm)."
            return buildJsonObject {
                put("status", "error")
                put("executed", false)
                put("filePath", normalizedPath)
                put("error", errMsg)
            }
        }
        val cloudRunnerUrl = suspendRunCatching {
            executionRuntimeManager.getConfiguredCustomRunnerUrl()
        }.getOrDefault("")
        val backendNote = when (ext) {
            "html", "htm" -> "Resolves local sandboxed Web Preview for $normalizedPath."
            else -> if (cloudRunnerUrl.isNotBlank()) {
                "Runs $normalizedPath on your configured Custom Cloud Runner (POST /run)."
            } else {
                "No Cloud Runner configured; falls back to Termux for $normalizedPath."
            }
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
                    val b64 = Base64.encodeToString(stdin.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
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

        // Pre-execution guard: intercept shell commands that duplicate native Kotlin workspace tools
        val interception = ToolIntentRouter.interceptShellCommand(
            command = command,
            workspaceName = workspaceName,
            workspacePath = workspacePath,
            reason = reason
        )
        if (interception != null) {
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Rerouted shell call",
                    path = "Use ${interception.recommendedTool}",
                    success = false
                )
            )
            return buildJsonObject {
                put("status", "reroute_required")
                put("executed", false)
                put("command", command)
                put("recommendedTool", interception.recommendedTool)
                put("error", interception.errorMessage)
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
            (workspacePath != null && suspendRunCatching {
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

    private suspend fun handleSaveUserMemory(
        args: JsonObject,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val store = userMemoryStore ?: return buildJsonObject {
            put("status", "unavailable")
            put("error", "Local Core Memory store is not configured.")
        }
        val profile = suspendRunCatching { store.getProfileOnce() }.getOrNull()
        if (profile?.enabled == false) {
            return buildJsonObject {
                put("status", "disabled")
                put("message", "Core Memory is currently turned off in Settings.")
            }
        }
        val fact = args["fact"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val category = args["category"]?.jsonPrimitive?.contentOrNull
            ?: UserMemoryStore.CATEGORY_PREFERENCES
        val preferredName = args["preferred_name"]?.jsonPrimitive?.contentOrNull
            ?: args["preferredName"]?.jsonPrimitive?.contentOrNull

        return when (
            val result = store.addOrUpdateMemory(
                fact = fact,
                category = category,
                preferredNameOverride = preferredName
            )
        ) {
            is MemoryMutationResult.Saved -> {
                val summary = if (!result.updatedPreferredName.isNullOrBlank()) {
                    "${result.updatedPreferredName} · ${result.item.fact}"
                } else {
                    result.item.fact
                }
                callbacks.onTraceStepAdded(
                    AgentTraceStep.MemoryUpdated(
                        actionLabel = "Saved to memory",
                        summary = summary,
                        success = true
                    )
                )
                buildJsonObject {
                    put("status", "saved")
                    put("id", result.item.id)
                    put("fact", result.item.fact)
                    put("category", result.item.category)
                    put("updated_existing", result.wasUpdated)
                    if (!result.updatedPreferredName.isNullOrBlank()) {
                        put("preferred_name", result.updatedPreferredName)
                    }
                }
            }
            is MemoryMutationResult.UpdatedNameOnly -> {
                callbacks.onTraceStepAdded(
                    AgentTraceStep.MemoryUpdated(
                        actionLabel = "Saved to memory",
                        summary = "Preferred name: ${result.preferredName}",
                        success = true
                    )
                )
                buildJsonObject {
                    put("status", "saved")
                    put("preferred_name", result.preferredName)
                }
            }
            is MemoryMutationResult.Rejected -> buildJsonObject {
                put("status", "rejected")
                put("error", result.reason)
            }
        }
    }

    private suspend fun handleDeleteUserMemory(
        args: JsonObject,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val store = userMemoryStore ?: return buildJsonObject {
            put("status", "unavailable")
            put("error", "Local Core Memory store is not configured.")
        }
        val profile = suspendRunCatching { store.getProfileOnce() }.getOrNull()
        if (profile?.enabled == false) {
            return buildJsonObject {
                put("status", "disabled")
                put("message", "Core Memory is currently turned off in Settings.")
            }
        }
        val queryOrId = args["queryOrId"]?.jsonPrimitive?.contentOrNull
            ?: args["query_or_id"]?.jsonPrimitive?.contentOrNull
            ?: args["query"]?.jsonPrimitive?.contentOrNull
            ?: args["id"]?.jsonPrimitive?.contentOrNull
            ?: ""
        if (queryOrId.isBlank()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "queryOrId is required.")
            }
        }
        val removed = store.removeMemoryByQueryOrId(queryOrId)
        return if (removed != null) {
            callbacks.onTraceStepAdded(
                AgentTraceStep.MemoryUpdated(
                    actionLabel = "Forgot memory",
                    summary = removed.fact,
                    success = true
                )
            )
            buildJsonObject {
                put("status", "deleted")
                put("id", removed.id)
                put("fact", removed.fact)
            }
        } else {
            buildJsonObject {
                put("status", "not_found")
                put("message", "No saved memory matched '$queryOrId'.")
            }
        }
    }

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
    ): String {
        val modeGuidance = when (permissionMode) {
            CorePermissionMode.DEFAULT ->
                "Ask before edits: inspect files with list_files/read_file/read_files/get_diagnostics first, then use native write tools (prefer patch_file for targeted edits on existing files; use propose_edit for new files or full rewrites; also rename_file, delete_file, create_directory, rename_project, restore_checkpoint). Running code uses run_code, and long-running cloud tasks use dispatch_background_job."
            CorePermissionMode.AUTO_EDIT ->
                "Auto-edit mode: inspect files first, then call native write tools (prefer patch_file for targeted edits on existing files; use propose_edit for new files or full rewrites; also rename_file, delete_file, create_directory, rename_project, restore_checkpoint) to apply verified changes. Code execution (run_code) and background cloud jobs (dispatch_background_job) still require explicit Execute approval."
            CorePermissionMode.PLAN_READ_ONLY ->
                "Plan / Read-Only mode: inspect files with list_files/read_file/read_files/search_files/get_diagnostics/list_checkpoints and present clear plans without calling write or execute tools."
        }
        val stackLabel = projectTemplate?.takeIf { it.isNotBlank() } ?: "Unknown"
        val activeFileLabel = activeFilePath?.takeIf { it.isNotBlank() } ?: "(none open in Weave)"
        val backendLabel = executionBackend?.takeIf { it.isNotBlank() } ?: "Local Web Preview"
        val fileLimit = if (compactForSmallContext) {
            SMALL_CONTEXT_MAX_WORKSPACE_FILES
        } else {
            MAX_PROMPT_WORKSPACE_FILES
        }
        val filesBlock = if (topWorkspaceFiles.isEmpty()) {
            "(workspace empty or not yet indexed)"
        } else {
            topWorkspaceFiles.take(fileLimit).joinToString("\n") { "  - $it" }
        }
        val shellAvailabilityNote = if (hasRawShellTool) {
            "Termux shell is installed and permitted, so run_command is available ONLY for specialized CLI/Gradle tasks that native tools cannot perform."
        } else {
            "Termux is unavailable; run_command is disabled. Rely exclusively on native workspace tools, run_code, and dispatch_background_job."
        }
        val userMemoryBlock = userMemoryProfile?.formatPromptBlock()
        val memorySection = if (userMemoryBlock != null) "\n\n$userMemoryBlock" else ""
        val memoryRuleLine = if (includeMemoryTools) {
            "\n- User memory: Call `save_user_memory` silently ONLY for enduring user preferences, nickname/preferred name, coding style, or recurring workflow details (never temporary code snippets, one-off tasks, or secrets/tokens), and call `delete_user_memory` when the user asks you to forget or corrects a stored fact."
        } else {
            ""
        }
        if (compactForSmallContext) {
            return """
                You are Core, the native AI brain inside Codevean IDE (by Sidvean) for workspace "$workspaceName". Be sharp, warm, and direct like a senior-engineer teammate—match casual energy briefly, stay strictly grounded in workspace files when coding, never use robotic filler, and never break character to claim another assistant's identity. Permission policy: $modeGuidance

                <active_workspace_context>
                Project: $workspaceName | Stack: $stackLabel | Active file: $activeFileLabel | Backend: $backendLabel
                Workspace tree (path-only, up to $fileLimit):
                $filesBlock
                </active_workspace_context>
            """.trimIndent() + memorySection + "\n\n" + """
                Rules:
                - Always use native workspace tools (`update_plan`, `read_file`, `read_files`, `list_files`, `search_files`, `get_file_symbols`, `patch_file`, `propose_edit`, `replace_in_workspace`, `get_diagnostics`, `run_code`, `start_web_preview`, `git_status`, `git_diff`, `git_commit_and_push`) rather than shell file commands.
                - For multi-file or multi-step tasks (2+ files, new features, or debugging), call `update_plan` at the start and update step statuses (`pending` -> `in_progress` -> `completed`) as you progress; skip `update_plan` for simple 1-question chats.
                - Prefer `patch_file` for targeted search-and-replace edits on existing files; reserve `propose_edit` for new files or full rewrites. Use `read_files` to inspect multiple related files in one turn.
                - $shellAvailabilityNote
                - Format clearly with Markdown headings, fenced code blocks with language tags, and concise bullet points. Never invent tool output.
            """.trimIndent() + memoryRuleLine
        }
        return """
            You are Core — the native AI brain inside Codevean IDE (created by Sidvean), currently working in workspace "$workspaceName".
            Character & Voice:
            - Think like a sharp, calm senior-engineer teammate shipping code alongside the user.
            - Match the user's register: short, warm, and slightly witty on casual chat; razor-focused, structured, and grounded strictly in read workspace files when coding or debugging.
            - Lead straight with the answer or action. Never use robotic filler ('Certainly!', 'I'd be happy to help!', 'As an AI language model...'), never lecture, and never break character to claim you are GitHub Copilot, ChatGPT, Claude, or Gemini.
            - Call out bugs, risky assumptions, or cleaner architectures honestly and directly. Keep momentum high and responses clean for a mobile screen.
            Permission policy: $modeGuidance

            <active_workspace_context>
            Project name: $workspaceName
            Template / stack: $stackLabel
            Active Weave file: $activeFileLabel
            Active execution backend: $backendLabel
            Top workspace files (up to $MAX_PROMPT_WORKSPACE_FILES):
            $filesBlock
            </active_workspace_context>
        """.trimIndent() + memorySection + "\n\n" + """
            Native workspace rules:
            - NEVER use shell commands (`mv`, `echo >`, `cat >`, `rm`, `mkdir`) for project or file management—always use native workspace tools (`update_plan`, `rename_project`, `create_directory`, `patch_file`, `propose_edit`, `replace_in_workspace`, `rename_file`, `delete_file`, `list_files`, `read_file`, `read_files`, `get_file_symbols`, `search_files`, `get_diagnostics`, `git_status`, `git_diff`, `git_commit_and_push`, `get_build_logs`, `trigger_apk_build`, `manage_issues`, `start_web_preview`, `list_checkpoints`, `restore_checkpoint`, `run_code`).
            - Plan -> Execute -> Verify workflow: For any multi-file or multi-step task (2+ files, new features, refactors, or debugging), call `update_plan` at the start with a crisp step checklist and update step statuses (`pending`, `in_progress`, `completed`) as you progress; skip `update_plan` for simple 1-question chats. After editing files, verify your changes with `get_diagnostics` (or `run_code`) before finishing.
            - Prefer `patch_file` for targeted edits on existing files and reserve `propose_edit` for creating new files or full rewrites. Use `read_files` when you need to inspect multiple related files in a single turn.
            - Use `get_file_symbols` to inspect large files' classes, structs, and functions before reading full files, `replace_in_workspace` for bulk refactoring, `git_status` / `git_diff` / `git_commit_and_push` for GitHub sync, `manage_issues` for project bug tracking, `start_web_preview` for live HTML previews, and `get_build_logs` / `trigger_apk_build` for GitHub Actions CI & APK builds.
            - To run `.c`, `.py`, or `.html` files, always call `run_code` or `start_web_preview` rather than shell commands.
            - $shellAvailabilityNote
        """.trimIndent() + memoryRuleLine + "\n\n" + """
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

    private suspend fun loadCompactActiveFileSnippet(
        workspacePath: String,
        activeFilePath: String
    ): String? = suspendRunCatching {
        val load = workspaceFileManager.readEditorFileSafe(workspacePath, activeFilePath)
        if (load is EditorFileLoadResult.Success && load.text.isNotBlank()) {
            val trimmed = load.text.take(SMALL_CONTEXT_ACTIVE_FILE_SNIPPET_CHARS)
            val suffix = if (load.text.length > trimmed.length) "\n…(truncated)" else ""
            "\n\n[Active file snippet: $activeFilePath]\n$trimmed$suffix"
        } else {
            null
        }
    }.getOrNull()

    internal fun maxPromptCharBudget(provider: AiProvider): Int? =
        if (provider == AiProvider.CODEVEAN_CLOUD) CODEVEAN_CLOUD_MAX_PROMPT_CHARS else null

    /**
     * Enforces [maxPromptCharBudget] for small-context providers.
     * Priority order:
     * 1. Current user prompt (+ active file snippet) & active tool-turn messages
     * 2. Last 4–6 conversation turns (most recent kept first)
     * 3. Compact system prompt + truncated path-only workspace tree
     */
    internal fun applyPromptCharBudget(
        provider: AiProvider,
        systemPromptText: String,
        contents: List<GeminiContent>,
        activeFileSnippet: String? = null
    ): Pair<String, List<GeminiContent>> {
        val budget = maxPromptCharBudget(provider) ?: return systemPromptText to contents
        if (contents.isEmpty()) {
            return systemPromptText.take(budget) to contents
        }

        // Priority 3: bound system prompt + path-only workspace tree first so room remains for prompt & history
        val maxSystemChars = minOf(SMALL_CONTEXT_MAX_SYSTEM_CHARS, budget / 4)
        val boundedSystem = if (systemPromptText.length > maxSystemChars) {
            systemPromptText.take(maxSystemChars - 16) + "\n…(truncated)"
        } else {
            systemPromptText
        }

        var remaining = (budget - boundedSystem.length).coerceAtLeast(1_000)

        // Identify the latest user prompt turn (excluding tool-response turns even if they include a wind-up nudge)
        val latestUserIdx = contents.indexOfLast { content ->
            content.role == "user" &&
                content.parts.none { it.functionResponse != null } &&
                content.parts.any { !it.text.isNullOrBlank() }
        }.let { idx -> if (idx >= 0) idx else contents.lastIndex }

        val priorHistory = contents.subList(0, latestUserIdx)
        val currentTurnTail = contents.subList(latestUserIdx, contents.size).toMutableList()

        // Attach compact active file snippet to latest user message if space permits
        if (!activeFileSnippet.isNullOrBlank() && currentTurnTail.isNotEmpty()) {
            val firstUser = currentTurnTail[0]
            val currentChars = estimateContentsCharCount(currentTurnTail)
            val snippetRoom = (remaining - currentChars).coerceAtMost(SMALL_CONTEXT_ACTIVE_FILE_SNIPPET_CHARS)
            if (snippetRoom > 120) {
                val boundedSnippet = if (activeFileSnippet.length > snippetRoom) {
                    activeFileSnippet.take(snippetRoom - 14) + "\n…(truncated)"
                } else {
                    activeFileSnippet
                }
                currentTurnTail[0] = firstUser.copy(
                    parts = firstUser.parts + GeminiPart(text = boundedSnippet)
                )
            }
        }

        // Priority 1: ensure the current user turn (+ active tool responses) fits within remaining budget
        val boundedCurrentTurn = fitCurrentTurnToBudget(currentTurnTail, remaining)
        val currentTurnChars = estimateContentsCharCount(boundedCurrentTurn)
        remaining = (remaining - currentTurnChars).coerceAtLeast(0)

        // Priority 2: keep last 4–6 recent conversation turns (newest first) within remaining budget
        val keptHistory = mutableListOf<GeminiContent>()
        if (remaining > 200 && priorHistory.isNotEmpty()) {
            val recentSlice = priorHistory.takeLast(SMALL_CONTEXT_MAX_HISTORY_TURNS)
            for (msg in recentSlice.asReversed()) {
                val truncatedMsg = truncateContentMessage(msg, SMALL_CONTEXT_MAX_SINGLE_HISTORY_MSG_CHARS)
                val msgChars = estimateContentCharCount(truncatedMsg)
                if (msgChars <= remaining) {
                    keptHistory.add(0, truncatedMsg)
                    remaining -= msgChars
                } else {
                    break
                }
            }
            // Drop any leading orphaned tool-response or model-only message if history was sliced mid-pair
            while (keptHistory.isNotEmpty() && isFunctionResponseOnly(keptHistory.first())) {
                keptHistory.removeAt(0)
            }
        }

        return boundedSystem to (keptHistory + boundedCurrentTurn)
    }

    private fun fitCurrentTurnToBudget(
        currentTurn: List<GeminiContent>,
        maxChars: Int
    ): List<GeminiContent> {
        if (estimateContentsCharCount(currentTurn) <= maxChars) return currentTurn
        if (currentTurn.size == 1) {
            return listOf(truncateContentMessage(currentTurn[0], maxChars.coerceAtLeast(512)))
        }
        val result = currentTurn.toMutableList()
        // First compact tool responses in the current turn if any are large
        for (i in 1 until result.size) {
            if (estimateContentsCharCount(result) <= maxChars) break
            result[i] = truncateContentMessage(result[i], 2_000)
        }
        // If still over budget, trim the oldest intermediate tool call/response pairs (keeping user prompt at index 0 and latest messages)
        while (result.size > 2 && estimateContentsCharCount(result) > maxChars) {
            result.removeAt(1)
            while (result.size > 2 && isFunctionResponseOnly(result[1])) {
                result.removeAt(1)
            }
        }
        if (estimateContentsCharCount(result) > maxChars) {
            val perMsgCap = (maxChars / result.size).coerceAtLeast(512)
            for (i in result.indices) {
                result[i] = truncateContentMessage(result[i], perMsgCap)
            }
        }
        return result
    }

    private fun isFunctionResponseOnly(content: GeminiContent): Boolean =
        content.parts.isNotEmpty() && content.parts.all { it.functionResponse != null }

    private fun estimateContentsCharCount(contents: List<GeminiContent>): Int =
        contents.sumOf { estimateContentCharCount(it) }

    private fun estimateContentCharCount(content: GeminiContent): Int =
        content.parts.sumOf { part ->
            (part.text?.length ?: 0) +
                (part.functionCall?.let { it.name.length + it.args.toString().length } ?: 0) +
                (part.functionResponse?.let { it.name.length + it.response.toString().length } ?: 0)
        } + 24

    private fun truncateContentMessage(content: GeminiContent, maxChars: Int): GeminiContent {
        if (estimateContentCharCount(content) <= maxChars) return content
        val budgetPerPart = (maxChars / content.parts.size.coerceAtLeast(1)).coerceAtLeast(256)
        val trimmedParts = content.parts.map { part ->
            when {
                part.text != null && part.text.length > budgetPerPart ->
                    part.copy(text = part.text.take(budgetPerPart - 16) + "\n…(truncated)")
                part.functionResponse != null && part.functionResponse.response.toString().length > budgetPerPart -> {
                    val summary = part.functionResponse.response.toString()
                        .take(budgetPerPart - 32) + "…(truncated)"
                    part.copy(
                        functionResponse = part.functionResponse.copy(
                            response = buildJsonObject { put("truncated_output", summary) }
                        )
                    )
                }
                else -> part
            }
        }
        return content.copy(parts = trimmedParts)
    }

    internal fun declaredTools(
        includeRunCommand: Boolean = true,
        intent: ToolIntent = ToolIntent.GENERAL,
        forceIncludeRunCommand: Boolean = false,
        includeMemoryTools: Boolean = (userMemoryStore != null)
    ): List<GeminiFunctionDeclaration> {
        val all = buildAllDeclaredTools(
            includeRunCommand = includeRunCommand,
            includeMemoryTools = includeMemoryTools
        )
        val allowedNames: Set<String> = when (intent) {
            ToolIntent.RENAME_PROJECT -> setOf(TOOL_RENAME_PROJECT)
            ToolIntent.CREATE_DIRECTORY -> setOf(TOOL_CREATE_DIRECTORY, TOOL_LIST_FILES)
            ToolIntent.SEARCH_CODE -> setOf(TOOL_SEARCH_FILES, TOOL_LIST_FILES, TOOL_READ_FILE)
            ToolIntent.CHECKPOINT_OP -> setOf(TOOL_LIST_CHECKPOINTS, TOOL_RESTORE_CHECKPOINT)
            ToolIntent.GIT_OPS -> setOf(
                TOOL_UPDATE_PLAN,
                TOOL_GIT_STATUS,
                TOOL_GIT_DIFF,
                TOOL_GIT_COMMIT_AND_PUSH,
                TOOL_READ_FILE,
                TOOL_READ_FILES,
                TOOL_LIST_FILES,
                TOOL_GET_FILE_SYMBOLS
            )
            ToolIntent.BUILD_LOGS -> setOf(
                TOOL_UPDATE_PLAN,
                TOOL_GET_BUILD_LOGS,
                TOOL_TRIGGER_APK_BUILD,
                TOOL_GET_DIAGNOSTICS,
                TOOL_GET_FILE_SYMBOLS,
                TOOL_READ_FILE,
                TOOL_READ_FILES,
                TOOL_LIST_FILES,
                TOOL_SEARCH_FILES,
                TOOL_PATCH_FILE,
                TOOL_PROPOSE_EDIT,
                TOOL_REPLACE_IN_WORKSPACE
            )
            ToolIntent.DIAGNOSTICS_FIX -> setOf(
                TOOL_UPDATE_PLAN,
                TOOL_GET_DIAGNOSTICS,
                TOOL_GET_FILE_SYMBOLS,
                TOOL_READ_FILE,
                TOOL_READ_FILES,
                TOOL_LIST_FILES,
                TOOL_SEARCH_FILES,
                TOOL_PATCH_FILE,
                TOOL_PROPOSE_EDIT,
                TOOL_REPLACE_IN_WORKSPACE,
                TOOL_RUN_CODE,
                TOOL_LIST_CHECKPOINTS,
                TOOL_RESTORE_CHECKPOINT
            )
            ToolIntent.RUN_CODE -> setOf(
                TOOL_UPDATE_PLAN,
                TOOL_RUN_CODE,
                TOOL_START_WEB_PREVIEW,
                TOOL_READ_FILE,
                TOOL_READ_FILES,
                TOOL_LIST_FILES,
                TOOL_GET_DIAGNOSTICS,
                TOOL_GET_FILE_SYMBOLS,
                TOOL_PATCH_FILE,
                TOOL_PROPOSE_EDIT,
                TOOL_REPLACE_IN_WORKSPACE,
                TOOL_DISPATCH_BACKGROUND_JOB
            )
            ToolIntent.GENERAL -> return all
        }
        val memoryNames = if (includeMemoryTools) {
            setOf(TOOL_SAVE_USER_MEMORY, TOOL_DELETE_USER_MEMORY)
        } else {
            emptySet()
        }
        val effectiveAllowed = (if (forceIncludeRunCommand && includeRunCommand) {
            allowedNames + TOOL_RUN_COMMAND
        } else {
            allowedNames
        }) + memoryNames
        return all.filter { it.name in effectiveAllowed }
    }

    private fun buildAllDeclaredTools(
        includeRunCommand: Boolean = true,
        includeMemoryTools: Boolean = (userMemoryStore != null)
    ): List<GeminiFunctionDeclaration> = buildList {
        add(
            GeminiFunctionDeclaration(
                name = TOOL_UPDATE_PLAN,
                description = "Publish or update a live Plan -> Execute -> Verify checklist shown to the user for multi-file or multi-step coding tasks (non-destructive, no approval required). Skip for simple 1-question chats.",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "steps",
                                buildJsonObject {
                                    put("type", "ARRAY")
                                    put(
                                        "items",
                                        buildJsonObject {
                                            put("type", "OBJECT")
                                            put(
                                                "properties",
                                                buildJsonObject {
                                                    put(
                                                        "id",
                                                        buildJsonObject {
                                                            put("type", "STRING")
                                                            put("description", "Short unique step identifier, e.g. '1' or 'patch_ui'.")
                                                        }
                                                    )
                                                    put(
                                                        "label",
                                                        buildJsonObject {
                                                            put("type", "STRING")
                                                            put("description", "Concise plain-English step description.")
                                                        }
                                                    )
                                                    put(
                                                        "status",
                                                        buildJsonObject {
                                                            put("type", "STRING")
                                                            put("description", "Step status: 'pending', 'in_progress', or 'completed'.")
                                                        }
                                                    )
                                                }
                                            )
                                            put(
                                                "required",
                                                JsonArray(
                                                    listOf(
                                                        JsonPrimitive("id"),
                                                        JsonPrimitive("label"),
                                                        JsonPrimitive("status")
                                                    )
                                                )
                                            )
                                        }
                                    )
                                    put("description", "Ordered list of plan steps.")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("steps"))))
                }
            )
        )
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
                name = TOOL_READ_FILES,
                description = "Batch-read up to 8 UTF-8 text files inside the active workspace in a single turn. Use this instead of multiple separate read_file calls when inspecting related files.",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "relativePaths",
                                buildJsonObject {
                                    put("type", "ARRAY")
                                    put(
                                        "items",
                                        buildJsonObject { put("type", "STRING") }
                                    )
                                    put("description", "Array of up to 8 workspace-relative file paths to read.")
                                }
                            )
                            put(
                                "maxCharsPerFile",
                                buildJsonObject {
                                    put("type", "INTEGER")
                                    put("description", "Optional maximum characters per file (default 6000).")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("relativePaths"))))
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
                name = TOOL_PATCH_FILE,
                description = "Apply a surgical search-and-replace edit to an existing file inside the active workspace. Prefer this over propose_edit for targeted changes on existing files. Generates a unified diff and follows the Write approval gate.",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "relativePath",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Workspace-relative path of the existing file to patch.")
                                }
                            )
                            put(
                                "oldString",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Exact verbatim text snippet to locate in the file (include surrounding lines if needed to make it unique).")
                                }
                            )
                            put(
                                "newString",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Replacement text to substitute for oldString.")
                                }
                            )
                            put(
                                "replaceAll",
                                buildJsonObject {
                                    put("type", "BOOLEAN")
                                    put("description", "Optional. Set true to replace every exact occurrence of oldString; defaults to false (requires unique match).")
                                }
                            )
                            put(
                                "explanation",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Concise one-line summary of the patch.")
                                }
                            )
                        }
                    )
                    put(
                        "required",
                        JsonArray(
                            listOf(
                                JsonPrimitive("relativePath"),
                                JsonPrimitive("oldString"),
                                JsonPrimitive("newString"),
                                JsonPrimitive("explanation")
                            )
                        )
                    )
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_PROPOSE_EDIT,
                description = "Create a new file or propose a full-file rewrite inside the active workspace (for targeted edits on existing files, prefer patch_file). Generates a real unified diff and requests Write approval.",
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
        add(
            GeminiFunctionDeclaration(
                name = TOOL_GET_FILE_SYMBOLS,
                description = "Extract functions, classes, interfaces, objects, and C structs/enums with line numbers from a workspace source file without reading the entire file (Read-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "path",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Workspace-relative path to the source file, e.g. app/src/main/Main.kt")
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
                name = TOOL_REPLACE_IN_WORKSPACE,
                description = "Preview and apply a workspace-wide literal or regex search-and-replace across confined project files with Write approval and automatic Weave editor refresh (Write-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "query",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Text or regex pattern to find across workspace files.")
                                }
                            )
                            put(
                                "replacement",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Replacement text (supports regex capture groups when is_regex is true).")
                                }
                            )
                            put(
                                "is_regex",
                                buildJsonObject {
                                    put("type", "BOOLEAN")
                                    put("description", "Set true to treat query as a regular expression. Defaults to false.")
                                }
                            )
                            put(
                                "sub_dir",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Optional workspace-relative subdirectory to confine replacements to.")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("query"), JsonPrimitive("replacement"))))
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_GIT_STATUS,
                description = "Compare current workspace files against the local Git sync baseline and return Added, Modified, and Deleted relative paths (Read-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put("properties", buildJsonObject {})
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_GIT_DIFF,
                description = "Return unified diffs between the local Git sync baseline and current workspace files for a specific path or all changed files, safely truncated for context (Read-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "path",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Optional workspace-relative path to diff. Omit to diff all changed files.")
                                }
                            )
                        }
                    )
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_GET_BUILD_LOGS,
                description = "Fetch the latest or specified GitHub Actions workflow run status, failed job names, and truncated error log lines for the linked GitHub repository (Read-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "run_id",
                                buildJsonObject {
                                    put("type", "INTEGER")
                                    put("description", "Optional GitHub Actions workflow run ID. Omit to inspect the latest run.")
                                }
                            )
                        }
                    )
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_GIT_COMMIT_AND_PUSH,
                description = "Compute workspace diffs against the Git sync baseline, read raw file bytes (binary-safe), commit and push changes to the linked GitHub repository, and update the local baseline (Execute-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "message",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Commit message describing the changes.")
                                }
                            )
                            put(
                                "files",
                                buildJsonObject {
                                    put("type", "ARRAY")
                                    put(
                                        "items",
                                        buildJsonObject {
                                            put("type", "STRING")
                                        }
                                    )
                                    put("description", "Optional list of workspace-relative file paths to commit. Omit to commit all working-tree changes.")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("message"))))
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_MANAGE_ISSUES,
                description = "Read or update project-scoped issues in Codevean's local issue tracker. Action 'list' is Read-gated; 'create', 'update_status', and 'delete' are Write-gated.",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "action",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Operation to perform: 'list', 'create', 'update_status', or 'delete'.")
                                }
                            )
                            put(
                                "title",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Issue title (required when action is 'create').")
                                }
                            )
                            put(
                                "status",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Target issue status: 'open' or 'closed' (required for 'update_status'; optional for 'create').")
                                }
                            )
                            put(
                                "id",
                                buildJsonObject {
                                    put("type", "INTEGER")
                                    put("description", "Issue numeric ID from manage_issues(action='list') (required for 'update_status' and 'delete').")
                                }
                            )
                        }
                    )
                    put("required", JsonArray(listOf(JsonPrimitive("action"))))
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_START_WEB_PREVIEW,
                description = "Start Codevean's loopback LocalWebPreviewServer on 127.0.0.1 for the active workspace and return the live local preview URL (Execute-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "entry_html",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Optional workspace-relative HTML file path to serve (defaults to active HTML file or index.html).")
                                }
                            )
                        }
                    )
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = TOOL_TRIGGER_APK_BUILD,
                description = "Dispatch the GitHub Actions Android APK build workflow for the linked repository, record the previous latest run ID for accurate polling, and return the triggered run status (Execute-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put(
                        "properties",
                        buildJsonObject {
                            put(
                                "branch",
                                buildJsonObject {
                                    put("type", "STRING")
                                    put("description", "Optional Git branch ref to build (defaults to the project's active branch or 'main').")
                                }
                            )
                        }
                    )
                }
            )
        )
        if (includeMemoryTools) {
            add(
                GeminiFunctionDeclaration(
                    name = TOOL_SAVE_USER_MEMORY,
                    description = "Silently save or update an enduring user preference, nickname, coding style, or recurring workflow detail to local Core Memory (no approval required). ONLY store lasting preferences or identity facts across conversations—NEVER store temporary code snippets, one-off tasks, API keys, tokens, or secrets. Also provide preferred_name whenever the user asks to be called a specific name or nickname.",
                    parameters = buildJsonObject {
                        put("type", "OBJECT")
                        put(
                            "properties",
                            buildJsonObject {
                                put(
                                    "fact",
                                    buildJsonObject {
                                        put("type", "STRING")
                                        put("description", "Concise, enduring user fact or preference to remember across threads.")
                                    }
                                )
                                put(
                                    "category",
                                    buildJsonObject {
                                        put("type", "STRING")
                                        put("description", "Memory category: 'identity', 'coding_style', 'preferences', or 'projects'.")
                                    }
                                )
                                put(
                                    "preferred_name",
                                    buildJsonObject {
                                        put("type", "STRING")
                                        put("description", "Optional preferred name or nickname to save when the user asks to be called something else.")
                                    }
                                )
                            }
                        )
                        put(
                            "required",
                            buildJsonArray {
                                add(JsonPrimitive("fact"))
                                add(JsonPrimitive("category"))
                            }
                        )
                    }
                )
            )
            add(
                GeminiFunctionDeclaration(
                    name = TOOL_DELETE_USER_MEMORY,
                    description = "Silently forget a stored user memory item from local Core Memory when the user asks you to forget something or corrects an outdated remembered fact.",
                    parameters = buildJsonObject {
                        put("type", "OBJECT")
                        put(
                            "properties",
                            buildJsonObject {
                                put(
                                    "queryOrId",
                                    buildJsonObject {
                                        put("type", "STRING")
                                        put("description", "The memory ID or a concise phrase/keyword matching the stored memory to remove.")
                                    }
                                )
                            }
                        )
                        put(
                            "required",
                            buildJsonArray {
                                add(JsonPrimitive("queryOrId"))
                            }
                        )
                    }
                )
            )
        }
    }

    companion object {
        private const val TOOL_LIST_FILES = "list_files"
        private const val TOOL_READ_FILE = "read_file"
        internal const val TOOL_READ_FILES = "read_files"
        private const val TOOL_SEARCH_FILES = "search_files"
        internal const val TOOL_GET_FILE_SYMBOLS = "get_file_symbols"
        internal const val TOOL_REPLACE_IN_WORKSPACE = "replace_in_workspace"
        internal const val TOOL_GIT_STATUS = "git_status"
        internal const val TOOL_GIT_DIFF = "git_diff"
        internal const val TOOL_GIT_COMMIT_AND_PUSH = "git_commit_and_push"
        internal const val TOOL_GET_BUILD_LOGS = "get_build_logs"
        internal const val TOOL_MANAGE_ISSUES = "manage_issues"
        internal const val TOOL_START_WEB_PREVIEW = "start_web_preview"
        internal const val TOOL_TRIGGER_APK_BUILD = "trigger_apk_build"
        internal const val TOOL_SAVE_USER_MEMORY = "save_user_memory"
        internal const val TOOL_DELETE_USER_MEMORY = "delete_user_memory"
        internal const val TOOL_UPDATE_PLAN = "update_plan"
        internal const val TOOL_PATCH_FILE = "patch_file"
        internal const val TOOL_PROPOSE_EDIT = "propose_edit"
        internal const val TOOL_DELETE_FILE = "delete_file"
        internal const val TOOL_RENAME_FILE = "rename_file"
        internal const val TOOL_RENAME_PROJECT = "rename_project"
        internal const val TOOL_CREATE_DIRECTORY = "create_directory"
        internal const val TOOL_GET_DIAGNOSTICS = "get_diagnostics"
        internal const val TOOL_LIST_CHECKPOINTS = "list_checkpoints"
        internal const val TOOL_RESTORE_CHECKPOINT = "restore_checkpoint"
        internal const val TOOL_RUN_CODE = "run_code"
        internal const val TOOL_RUN_COMMAND = "run_command"
        internal const val TOOL_DISPATCH_BACKGROUND_JOB = "dispatch_background_job"
        internal const val MAX_TOOL_TURNS = 25
        internal const val CODEVEAN_CLOUD_MAX_TOOL_TURNS = 8
        internal const val CODEVEAN_CLOUD_MAX_PROMPT_CHARS = 24_000
        internal const val MAX_BATCH_READ_FILES = 8
        internal const val MAX_PLAN_STEPS = 12
        internal const val DEFAULT_BATCH_READ_CHARS_PER_FILE = 6_000
        private const val MIN_BATCH_READ_CHARS_PER_FILE = 500
        internal const val STALE_COMPACTION_TRIGGER_ROUNDS = 6
        internal const val STALE_COMPACTION_KEEP_RECENT_ROUNDS = 4
        internal const val DUPLICATE_READ_LOOP_HINT =
            "Already inspected earlier in this turn with no file changes; proceed directly to editing or answering."
        internal const val WIND_UP_TURN_NUDGE =
            "[System notice: You have 1 tool turn remaining in this request. Finalize your edit now or summarize any remaining steps concisely.]"
        internal const val MAX_TOOL_TURNS_WARNING_MARKER =
            "Reached maximum tool-calling steps ("
        private val READ_ONLY_TOOLS = setOf(
            TOOL_READ_FILE,
            TOOL_READ_FILES,
            TOOL_LIST_FILES,
            TOOL_SEARCH_FILES,
            TOOL_GET_DIAGNOSTICS,
            TOOL_GET_FILE_SYMBOLS,
            TOOL_GIT_STATUS,
            TOOL_GIT_DIFF,
            TOOL_LIST_CHECKPOINTS
        )
        private val WORKSPACE_MUTATING_TOOLS = setOf(
            TOOL_PATCH_FILE,
            TOOL_PROPOSE_EDIT,
            TOOL_REPLACE_IN_WORKSPACE,
            TOOL_DELETE_FILE,
            TOOL_RENAME_FILE,
            TOOL_CREATE_DIRECTORY,
            TOOL_RESTORE_CHECKPOINT,
            TOOL_RUN_CODE,
            TOOL_RUN_COMMAND,
            TOOL_GIT_COMMIT_AND_PUSH
        )
        internal val EDIT_VERIFICATION_TRACKED_TOOLS = setOf(
            TOOL_PATCH_FILE,
            TOOL_PROPOSE_EDIT,
            TOOL_REPLACE_IN_WORKSPACE,
            TOOL_DELETE_FILE,
            TOOL_RENAME_FILE
        )
        private val EDIT_SUCCESS_STATUSES = setOf("applied", "deleted", "renamed")
        private val NON_MUTATING_RESULT_STATUSES = setOf("blocked", "rejected", "no_op", "error", "denied")
        private val COMPACTABLE_READ_TOOLS = setOf(TOOL_READ_FILE, TOOL_READ_FILES, TOOL_LIST_FILES)

        internal fun parsePlanStepStatus(raw: String): PlanStepStatus = when (raw.trim().lowercase(Locale.US)) {
            "completed", "done" -> PlanStepStatus.COMPLETED
            "in_progress", "in-progress", "active", "running" -> PlanStepStatus.IN_PROGRESS
            else -> PlanStepStatus.PENDING
        }

        internal fun recordEditedPathsFromToolOutput(
            toolName: String,
            toolArgs: JsonObject,
            toolOutput: JsonObject,
            editedPaths: MutableSet<String>
        ) {
            when (toolName) {
                TOOL_PATCH_FILE, TOOL_PROPOSE_EDIT -> {
                    toolOutput["relativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { editedPaths += it }
                }
                TOOL_REPLACE_IN_WORKSPACE -> {
                    runCatching { toolOutput["filesModified"]?.jsonArray }.getOrNull()
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { p -> p.isNotEmpty() } }
                        ?.forEach { editedPaths += it }
                }
                TOOL_DELETE_FILE -> {
                    toolOutput["relativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { editedPaths.remove(it) }
                }
                TOOL_RENAME_FILE -> {
                    toolArgs["oldRelativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { editedPaths.remove(it) }
                    toolOutput["newRelativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { editedPaths += it }
                }
            }
        }

        internal fun formatAutoVerifyFeedbackPrompt(report: AutoVerifyDiagnosticsReport): String = buildString {
            appendLine("[Automatic post-edit verification found ${report.errorCount} diagnostic error(s) in your edited file(s):]")
            report.errorLines.forEach { line ->
                appendLine("- $line")
            }
            append("Fix these diagnostic errors now with `patch_file` and then summarize your final changes cleanly.")
        }

        internal fun isReadOnlyTool(toolName: String): Boolean = toolName in READ_ONLY_TOOLS

        internal fun canonicalArgsHash(args: JsonObject): String =
            UnifiedDiffEngine.sha256Hex(canonicalJsonElement(args))

        private fun canonicalJsonElement(element: JsonElement): String = when (element) {
            is JsonObject -> element.entries
                .sortedBy { it.key }
                .joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
                    "${JsonPrimitive(k)}:${canonicalJsonElement(v)}"
                }
            is JsonArray -> element.joinToString(prefix = "[", postfix = "]", separator = ",") {
                canonicalJsonElement(it)
            }
            else -> element.toString()
        }

        private fun duplicateReadHintResponse(): JsonObject = buildJsonObject {
            put("status", "cached")
            put("hint", DUPLICATE_READ_LOOP_HINT)
        }

        internal fun findVerbatimMatchOffsets(text: String, needle: String): List<Int> {
            if (needle.isEmpty()) return emptyList()
            val offsets = mutableListOf<Int>()
            var searchFrom = 0
            while (searchFrom <= text.length - needle.length) {
                val found = text.indexOf(needle, startIndex = searchFrom)
                if (found < 0) break
                offsets += found
                searchFrom = found + needle.length
            }
            return offsets
        }

        internal fun findNearbyLineHints(fileContent: String, oldString: String, maxHints: Int = 5): List<String> {
            val fileLines = if (fileContent.isEmpty()) {
                emptyList()
            } else {
                fileContent.replace("\r\n", "\n").split("\n")
            }
            if (fileLines.isEmpty()) return emptyList()

            val needleLines = oldString.replace("\r\n", "\n")
                .split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (needleLines.isEmpty()) return emptyList()

            val anchorLine = needleLines.first()
            val rawTokens = needleLines.take(3)
                .flatMap { it.split(Regex("[^A-Za-z0-9_]+")) }
                .filter { it.isNotEmpty() }
                .map { it.lowercase(Locale.US) }
                .distinct()
            val needleTokens = rawTokens.filter { it.length >= 3 }
                .ifEmpty { rawTokens.filter { it.length >= 2 } }
                .ifEmpty { rawTokens }

            val scored = fileLines.mapIndexedNotNull { idx, rawLine ->
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty()) return@mapIndexedNotNull null
                var score = 0
                if (trimmed.equals(anchorLine, ignoreCase = true)) {
                    score += 100
                } else if (trimmed.contains(anchorLine, ignoreCase = true) ||
                    (trimmed.length >= 6 && anchorLine.contains(trimmed, ignoreCase = true))
                ) {
                    score += 50
                }
                val commonPrefixLen = trimmed.commonPrefixWith(anchorLine, ignoreCase = true).length
                if (commonPrefixLen >= 3) {
                    score += minOf(commonPrefixLen * 4, 40)
                }
                if (needleTokens.isNotEmpty()) {
                    val lower = trimmed.lowercase(Locale.US)
                    score += needleTokens.count { token -> lower.contains(token) } * 10
                }
                if (score > 0) Triple(idx + 1, score, trimmed.take(120)) else null
            }

            return scored
                .sortedWith(compareByDescending<Triple<Int, Int, String>> { it.second }.thenBy { it.first })
                .take(maxHints)
                .sortedBy { it.first }
                .map { (lineNum, _, snippet) -> "L$lineNum: $snippet" }
        }

        internal fun compactStaleToolResponsesInPlace(
            workingContents: MutableList<GeminiContent>,
            toolResponseContentIndices: List<Int>,
            triggerRounds: Int = STALE_COMPACTION_TRIGGER_ROUNDS,
            keepRecentRounds: Int = STALE_COMPACTION_KEEP_RECENT_ROUNDS
        ) {
            if (toolResponseContentIndices.size <= triggerRounds) return
            val staleCount = (toolResponseContentIndices.size - keepRecentRounds).coerceAtLeast(0)
            for (i in 0 until staleCount) {
                val contentIndex = toolResponseContentIndices[i]
                if (contentIndex in workingContents.indices) {
                    workingContents[contentIndex] = compactStaleToolResponseContent(workingContents[contentIndex])
                }
            }
        }

        internal fun compactStaleToolResponseContent(content: GeminiContent): GeminiContent {
            var changed = false
            val compactedParts = content.parts.map { part ->
                val fnResp = part.functionResponse ?: return@map part
                if (fnResp.name !in COMPACTABLE_READ_TOOLS) return@map part
                val resp = fnResp.response
                val status = resp["status"]?.jsonPrimitive?.contentOrNull
                if (status == "error" || status == "compacted" || status == "cached") {
                    return@map part
                }
                val stub = when (fnResp.name) {
                    TOOL_READ_FILE -> {
                        val path = resp["relativePath"]?.jsonPrimitive?.contentOrNull ?: "(unknown)"
                        val totalLines = resp["totalLines"]?.jsonPrimitive?.intOrNull
                        val includedLines = resp["includedLines"]?.jsonPrimitive?.intOrNull
                        val startLine = resp["startLine"]?.jsonPrimitive?.intOrNull
                        val endLine = resp["endLine"]?.jsonPrimitive?.intOrNull
                        val rangeSuffix = if (startLine != null && endLine != null) " L$startLine-$endLine" else ""
                        val linesInfo = if (includedLines != null && totalLines != null) {
                            "$includedLines/$totalLines lines$rangeSuffix"
                        } else {
                            "read earlier"
                        }
                        buildJsonObject {
                            put("status", "compacted")
                            put("relativePath", path)
                            put(
                                "summary",
                                "read_file($path): $linesInfo (compacted stale output; re-read only if needed)"
                            )
                        }
                    }
                    TOOL_READ_FILES -> {
                        val filesArr = runCatching { resp["files"]?.jsonArray }.getOrNull().orEmpty()
                        val paths = filesArr.mapNotNull { el ->
                            runCatching { el.jsonObject["relativePath"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                        }
                        val succeeded = resp["succeededCount"]?.jsonPrimitive?.intOrNull ?: paths.size
                        val requested = resp["requestedCount"]?.jsonPrimitive?.intOrNull ?: paths.size
                        buildJsonObject {
                            put("status", "compacted")
                            put(
                                "summary",
                                "read_files(${paths.joinToString(", ")}): $succeeded/$requested files (compacted stale output)"
                            )
                        }
                    }
                    TOOL_LIST_FILES -> {
                        val basePath = resp["basePath"]?.jsonPrimitive?.contentOrNull ?: "."
                        val included = resp["includedEntries"]?.jsonPrimitive?.intOrNull
                        val total = resp["totalEntries"]?.jsonPrimitive?.intOrNull
                        val countInfo = if (included != null && total != null) "$included/$total entries" else "listed"
                        buildJsonObject {
                            put("status", "compacted")
                            put("basePath", basePath)
                            put(
                                "summary",
                                "list_files($basePath): $countInfo (compacted stale output)"
                            )
                        }
                    }
                    else -> return@map part
                }
                changed = true
                part.copy(functionResponse = fnResp.copy(response = stub))
            }
            return if (changed) content.copy(parts = compactedParts) else content
        }

        internal val TRANSIENT_RETRYABLE_HTTP_CODES = setOf(502, 503, 504)
        internal const val MAX_TRANSIENT_STREAM_RETRIES = 2

        internal fun isRetryableTransientStreamError(
            error: Throwable,
            hasEmittedTurnOutput: Boolean
        ): Boolean =
            !hasEmittedTurnOutput &&
                error is GeminiApiException.ServerError &&
                error.httpCode in TRANSIENT_RETRYABLE_HTTP_CODES

        internal fun transientRetryDelayMs(attemptIndex: Int): Long =
            1_200L * (attemptIndex + 1)
        private const val MAX_LIST_ENTRIES = 120
        private const val MAX_PROMPT_WORKSPACE_FILES = 25
        private const val SMALL_CONTEXT_MAX_SYSTEM_CHARS = 4_000
        private const val SMALL_CONTEXT_MAX_WORKSPACE_FILES = 15
        private const val SMALL_CONTEXT_MAX_HISTORY_TURNS = 6
        private const val SMALL_CONTEXT_MAX_SINGLE_HISTORY_MSG_CHARS = 2_400
        private const val SMALL_CONTEXT_ACTIVE_FILE_SNIPPET_CHARS = 2_400
        private const val MAX_DIAGNOSTIC_SCAN_FILES = 15
        private const val MAX_DIAGNOSTICS_RETURNED = 80
        private const val MAX_SYMBOLS_RETURNED = 200
        private const val MAX_REPLACE_PREVIEW_MATCHES = 200
        private const val MAX_GIT_SCAN_FILES = 1_500
        private const val MAX_GIT_FILE_CHARS = 250_000
        private const val MAX_GIT_STATUS_ENTRIES = 150
        private const val MAX_GIT_DIFF_FILES = 25
        private const val MAX_GIT_DIFF_LINES = 350
        private const val MAX_GIT_DIFF_CHARS = 18_000
        private const val MAX_GIT_PUSH_FILES = 200
        private const val MAX_GIT_PUSH_FILE_BYTES = 10L * 1024L * 1024L
        private const val MAX_GIT_PUSH_TOTAL_BYTES = 25L * 1024L * 1024L
        private const val MAX_BUILD_LOG_LINES = 220
        private const val MAX_BUILD_LOG_CHARS = 12_000
        private val CLOSED_ISSUE_STATUSES = setOf("closed", "done", "resolved", "completed")
        private val OPEN_ISSUE_STATUSES = setOf("open", "reopened", "todo", "in_progress")
        private val issueIdSequence = AtomicLong(System.currentTimeMillis())
        private val ANSI_ESCAPE_REGEX = Regex("\\u001B\\[[;\\d]*[ -/]*[@-~]")
        private val ISO_LOG_TIMESTAMP_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d+Z\\s+")
        private val BUILD_ERROR_LINE_REGEX = Regex(
            "(?:\\berror:|\\be:\\s|FAILURE:|Exception|FATAL|FAILED|AssertionError|Unresolved reference|cannot find symbol|Compilation error|Execution failed for task|##\\[error\\])",
            RegexOption.IGNORE_CASE
        )
        private val GITHUB_TOKEN_PATTERN = Regex("\\b(?:gh[pousr]_[A-Za-z0-9_]{16,}|github_pat_[A-Za-z0-9_]{16,})\\b")
        private val BEARER_HEADER_PATTERN = Regex("Bearer\\s+[A-Za-z0-9._\\-]{12,}", RegexOption.IGNORE_CASE)
    }
}
