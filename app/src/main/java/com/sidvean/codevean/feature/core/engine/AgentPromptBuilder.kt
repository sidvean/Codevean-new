package com.sidvean.codevean.feature.core.engine

import com.sidvean.codevean.core.data.memory.UserMemoryProfile
import com.sidvean.codevean.core.data.memory.UserMemoryStore
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiFunctionDeclaration
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.core.UnifiedDiffEngine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
import java.io.File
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

data class AutoVerifyDiagnosticsReport(
    val scannedFiles: List<String>,
    val errorCount: Int,
    val warningCount: Int,
    val errorLines: List<String>
)

/**
 * Shared tool names, limits, compaction, and transient retry helpers for the agent engine package.
 */
object AgentEngineDefaults {
    const val TOOL_LIST_FILES = "list_files"
    const val TOOL_READ_FILE = "read_file"
    const val TOOL_READ_FILES = "read_files"
    const val TOOL_SEARCH_FILES = "search_files"
    const val TOOL_GET_FILE_SYMBOLS = "get_file_symbols"
    const val TOOL_REPLACE_IN_WORKSPACE = "replace_in_workspace"
    const val TOOL_GIT_STATUS = "git_status"
    const val TOOL_GIT_DIFF = "git_diff"
    const val TOOL_GIT_COMMIT_AND_PUSH = "git_commit_and_push"
    const val TOOL_GET_BUILD_LOGS = "get_build_logs"
    const val TOOL_MANAGE_ISSUES = "manage_issues"
    const val TOOL_START_WEB_PREVIEW = "start_web_preview"
    const val TOOL_TRIGGER_APK_BUILD = "trigger_apk_build"
    const val TOOL_SAVE_USER_MEMORY = "save_user_memory"
    const val TOOL_DELETE_USER_MEMORY = "delete_user_memory"
    const val TOOL_UPDATE_PLAN = "update_plan"
    const val TOOL_PATCH_FILE = "patch_file"
    const val TOOL_PROPOSE_EDIT = "propose_edit"
    const val TOOL_DELETE_FILE = "delete_file"
    const val TOOL_RENAME_FILE = "rename_file"
    const val TOOL_RENAME_PROJECT = "rename_project"
    const val TOOL_CREATE_DIRECTORY = "create_directory"
    const val TOOL_GET_DIAGNOSTICS = "get_diagnostics"
    const val TOOL_LIST_CHECKPOINTS = "list_checkpoints"
    const val TOOL_RESTORE_CHECKPOINT = "restore_checkpoint"
    const val TOOL_RUN_CODE = "run_code"
    const val TOOL_RUN_COMMAND = "run_command"
    const val TOOL_DISPATCH_BACKGROUND_JOB = "dispatch_background_job"

    const val MAX_TOOL_TURNS = 25
    const val CODEVEAN_CLOUD_MAX_TOOL_TURNS = 8
    const val CODEVEAN_CLOUD_MAX_PROMPT_CHARS = 24_000
    const val MAX_BATCH_READ_FILES = 8
    const val MAX_PLAN_STEPS = 12
    const val DEFAULT_BATCH_READ_CHARS_PER_FILE = 6_000
    const val MIN_BATCH_READ_CHARS_PER_FILE = 500
    const val STALE_COMPACTION_TRIGGER_ROUNDS = 6
    const val STALE_COMPACTION_KEEP_RECENT_ROUNDS = 4
    const val DUPLICATE_READ_LOOP_HINT =
        "Already inspected earlier in this turn with no file changes; proceed directly to editing or answering."
    const val WIND_UP_TURN_NUDGE =
        "[System notice: You have 1 tool turn remaining in this request. Finalize your edit now or summarize any remaining steps concisely.]"
    const val MAX_TOOL_TURNS_WARNING_MARKER = "Reached maximum tool-calling steps ("

    val READ_ONLY_TOOLS = setOf(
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
    val WORKSPACE_MUTATING_TOOLS = setOf(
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
    val EDIT_VERIFICATION_TRACKED_TOOLS = setOf(
        TOOL_PATCH_FILE,
        TOOL_PROPOSE_EDIT,
        TOOL_REPLACE_IN_WORKSPACE,
        TOOL_DELETE_FILE,
        TOOL_RENAME_FILE
    )
    val EDIT_SUCCESS_STATUSES = setOf("applied", "deleted", "renamed")
    val NON_MUTATING_RESULT_STATUSES = setOf("blocked", "rejected", "no_op", "error", "denied")
    val COMPACTABLE_READ_TOOLS = setOf(TOOL_READ_FILE, TOOL_READ_FILES, TOOL_LIST_FILES)
    val TRANSIENT_RETRYABLE_HTTP_CODES = setOf(502, 503, 504)
    const val MAX_TRANSIENT_STREAM_RETRIES = 2

    fun isReadOnlyTool(toolName: String): Boolean = toolName in READ_ONLY_TOOLS

    fun canonicalArgsHash(args: JsonObject): String =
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

    fun duplicateReadHintResponse(): JsonObject = buildJsonObject {
        put("status", "cached")
        put("hint", DUPLICATE_READ_LOOP_HINT)
    }

    fun compactStaleToolResponsesInPlace(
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

    fun compactStaleToolResponseContent(content: GeminiContent): GeminiContent {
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

    fun isRetryableTransientStreamError(
        error: Throwable,
        hasEmittedTurnOutput: Boolean
    ): Boolean =
        !hasEmittedTurnOutput &&
            error is GeminiApiException.ServerError &&
            error.httpCode in TRANSIENT_RETRYABLE_HTTP_CODES

    fun transientRetryDelayMs(attemptIndex: Int): Long =
        1_200L * (attemptIndex + 1)
}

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
                    recommendedTool = AgentEngineDefaults.TOOL_RENAME_PROJECT,
                    errorMessage = "Blocked shell command '$trimmed': never use `mv` to rename a project or workspace folder. Call the native `${AgentEngineDefaults.TOOL_RENAME_PROJECT}(new_name=...)` tool instead to update the project name cleanly in Room without moving files on disk."
                )
            } else {
                ShellCommandInterception(
                    recommendedTool = AgentEngineDefaults.TOOL_RENAME_FILE,
                    errorMessage = "Blocked shell command '$trimmed': never use `mv` via shell to move or rename files. Call the native `${AgentEngineDefaults.TOOL_RENAME_FILE}(oldPath=..., newPath=...)` tool instead."
                )
            }
        }

        // 2. Directory creation via `mkdir`
        if (SHELL_MKDIR_PATTERN.containsMatchIn(trimmed)) {
            return ShellCommandInterception(
                recommendedTool = AgentEngineDefaults.TOOL_CREATE_DIRECTORY,
                errorMessage = "Blocked shell command '$trimmed': never use `mkdir` via shell. Call the native `${AgentEngineDefaults.TOOL_CREATE_DIRECTORY}(path=...)` tool instead."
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
                recommendedTool = AgentEngineDefaults.TOOL_PROPOSE_EDIT,
                errorMessage = "Blocked shell command '$trimmed': never write or create files with shell redirection (`echo >`, `cat >`, `tee`, `touch`). Call the native `${AgentEngineDefaults.TOOL_PROPOSE_EDIT}(relativePath=..., proposedContent=..., explanation=...)` tool instead."
            )
        }

        // 4. Deleting files via `rm`
        if (SHELL_RM_PATTERN.containsMatchIn(trimmed)) {
            return ShellCommandInterception(
                recommendedTool = AgentEngineDefaults.TOOL_DELETE_FILE,
                errorMessage = "Blocked shell command '$trimmed': never use `rm` via shell. Call the native `${AgentEngineDefaults.TOOL_DELETE_FILE}(relativePath=..., reason=...)` tool instead."
            )
        }

        return null
    }
}

/**
 * Builds system prompts, manages context character budgeting, and declares function tools for [AgentEngine].
 */
internal class AgentPromptBuilder(
    private val workspaceFileManager: WorkspaceFileManager,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val userMemoryStore: UserMemoryStore? = null
) {

    fun buildSystemPrompt(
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

    suspend fun resolveExecutionBackendLabel(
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

    suspend fun loadCompactActiveFileSnippet(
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

    fun maxPromptCharBudget(provider: AiProvider): Int? =
        if (provider == AiProvider.CODEVEAN_CLOUD) AgentEngineDefaults.CODEVEAN_CLOUD_MAX_PROMPT_CHARS else null

    /**
     * Enforces [maxPromptCharBudget] for small-context providers.
     * Priority order:
     * 1. Current user prompt (+ active file snippet) & active tool-turn messages
     * 2. Last 4–6 conversation turns (most recent kept first)
     * 3. Compact system prompt + truncated path-only workspace tree
     */
    fun applyPromptCharBudget(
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
        for (i in 1 until result.size) {
            if (estimateContentsCharCount(result) <= maxChars) break
            result[i] = truncateContentMessage(result[i], 2_000)
        }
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

    fun estimateContentsCharCount(contents: List<GeminiContent>): Int =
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

    fun declaredTools(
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
            ToolIntent.RENAME_PROJECT -> setOf(AgentEngineDefaults.TOOL_RENAME_PROJECT)
            ToolIntent.CREATE_DIRECTORY -> setOf(AgentEngineDefaults.TOOL_CREATE_DIRECTORY, AgentEngineDefaults.TOOL_LIST_FILES)
            ToolIntent.SEARCH_CODE -> setOf(AgentEngineDefaults.TOOL_SEARCH_FILES, AgentEngineDefaults.TOOL_LIST_FILES, AgentEngineDefaults.TOOL_READ_FILE)
            ToolIntent.CHECKPOINT_OP -> setOf(AgentEngineDefaults.TOOL_LIST_CHECKPOINTS, AgentEngineDefaults.TOOL_RESTORE_CHECKPOINT)
            ToolIntent.GIT_OPS -> setOf(
                AgentEngineDefaults.TOOL_UPDATE_PLAN,
                AgentEngineDefaults.TOOL_GIT_STATUS,
                AgentEngineDefaults.TOOL_GIT_DIFF,
                AgentEngineDefaults.TOOL_GIT_COMMIT_AND_PUSH,
                AgentEngineDefaults.TOOL_READ_FILE,
                AgentEngineDefaults.TOOL_READ_FILES,
                AgentEngineDefaults.TOOL_LIST_FILES,
                AgentEngineDefaults.TOOL_GET_FILE_SYMBOLS
            )
            ToolIntent.BUILD_LOGS -> setOf(
                AgentEngineDefaults.TOOL_UPDATE_PLAN,
                AgentEngineDefaults.TOOL_GET_BUILD_LOGS,
                AgentEngineDefaults.TOOL_TRIGGER_APK_BUILD,
                AgentEngineDefaults.TOOL_GET_DIAGNOSTICS,
                AgentEngineDefaults.TOOL_GET_FILE_SYMBOLS,
                AgentEngineDefaults.TOOL_READ_FILE,
                AgentEngineDefaults.TOOL_READ_FILES,
                AgentEngineDefaults.TOOL_LIST_FILES,
                AgentEngineDefaults.TOOL_SEARCH_FILES,
                AgentEngineDefaults.TOOL_PATCH_FILE,
                AgentEngineDefaults.TOOL_PROPOSE_EDIT,
                AgentEngineDefaults.TOOL_REPLACE_IN_WORKSPACE
            )
            ToolIntent.DIAGNOSTICS_FIX -> setOf(
                AgentEngineDefaults.TOOL_UPDATE_PLAN,
                AgentEngineDefaults.TOOL_GET_DIAGNOSTICS,
                AgentEngineDefaults.TOOL_GET_FILE_SYMBOLS,
                AgentEngineDefaults.TOOL_READ_FILE,
                AgentEngineDefaults.TOOL_READ_FILES,
                AgentEngineDefaults.TOOL_LIST_FILES,
                AgentEngineDefaults.TOOL_SEARCH_FILES,
                AgentEngineDefaults.TOOL_PATCH_FILE,
                AgentEngineDefaults.TOOL_PROPOSE_EDIT,
                AgentEngineDefaults.TOOL_REPLACE_IN_WORKSPACE,
                AgentEngineDefaults.TOOL_RUN_CODE,
                AgentEngineDefaults.TOOL_LIST_CHECKPOINTS,
                AgentEngineDefaults.TOOL_RESTORE_CHECKPOINT
            )
            ToolIntent.RUN_CODE -> setOf(
                AgentEngineDefaults.TOOL_UPDATE_PLAN,
                AgentEngineDefaults.TOOL_RUN_CODE,
                AgentEngineDefaults.TOOL_START_WEB_PREVIEW,
                AgentEngineDefaults.TOOL_READ_FILE,
                AgentEngineDefaults.TOOL_READ_FILES,
                AgentEngineDefaults.TOOL_LIST_FILES,
                AgentEngineDefaults.TOOL_GET_DIAGNOSTICS,
                AgentEngineDefaults.TOOL_GET_FILE_SYMBOLS,
                AgentEngineDefaults.TOOL_PATCH_FILE,
                AgentEngineDefaults.TOOL_PROPOSE_EDIT,
                AgentEngineDefaults.TOOL_REPLACE_IN_WORKSPACE,
                AgentEngineDefaults.TOOL_DISPATCH_BACKGROUND_JOB
            )
            ToolIntent.GENERAL -> return all
        }
        val memoryNames = if (includeMemoryTools) {
            setOf(AgentEngineDefaults.TOOL_SAVE_USER_MEMORY, AgentEngineDefaults.TOOL_DELETE_USER_MEMORY)
        } else {
            emptySet()
        }
        val effectiveAllowed = (if (forceIncludeRunCommand && includeRunCommand) {
            allowedNames + AgentEngineDefaults.TOOL_RUN_COMMAND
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
                name = AgentEngineDefaults.TOOL_UPDATE_PLAN,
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
                name = AgentEngineDefaults.TOOL_LIST_FILES,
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
                name = AgentEngineDefaults.TOOL_READ_FILE,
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
                name = AgentEngineDefaults.TOOL_READ_FILES,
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
                name = AgentEngineDefaults.TOOL_SEARCH_FILES,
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
                name = AgentEngineDefaults.TOOL_GET_DIAGNOSTICS,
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
                name = AgentEngineDefaults.TOOL_PATCH_FILE,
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
                name = AgentEngineDefaults.TOOL_PROPOSE_EDIT,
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
                name = AgentEngineDefaults.TOOL_CREATE_DIRECTORY,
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
                name = AgentEngineDefaults.TOOL_DELETE_FILE,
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
                name = AgentEngineDefaults.TOOL_RENAME_FILE,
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
                name = AgentEngineDefaults.TOOL_RENAME_PROJECT,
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
                name = AgentEngineDefaults.TOOL_LIST_CHECKPOINTS,
                description = "List recent automatic Pre-AI workspace checkpoints (snapshots) for the active project.",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put("properties", buildJsonObject {})
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = AgentEngineDefaults.TOOL_RESTORE_CHECKPOINT,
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
                name = AgentEngineDefaults.TOOL_RUN_CODE,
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
                    name = AgentEngineDefaults.TOOL_RUN_COMMAND,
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
                name = AgentEngineDefaults.TOOL_DISPATCH_BACKGROUND_JOB,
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
                name = AgentEngineDefaults.TOOL_GET_FILE_SYMBOLS,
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
                name = AgentEngineDefaults.TOOL_REPLACE_IN_WORKSPACE,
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
                name = AgentEngineDefaults.TOOL_GIT_STATUS,
                description = "Compare current workspace files against the local Git sync baseline and return Added, Modified, and Deleted relative paths (Read-gated).",
                parameters = buildJsonObject {
                    put("type", "OBJECT")
                    put("properties", buildJsonObject {})
                }
            )
        )
        add(
            GeminiFunctionDeclaration(
                name = AgentEngineDefaults.TOOL_GIT_DIFF,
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
                name = AgentEngineDefaults.TOOL_GET_BUILD_LOGS,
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
                name = AgentEngineDefaults.TOOL_GIT_COMMIT_AND_PUSH,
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
                name = AgentEngineDefaults.TOOL_MANAGE_ISSUES,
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
                name = AgentEngineDefaults.TOOL_START_WEB_PREVIEW,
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
                name = AgentEngineDefaults.TOOL_TRIGGER_APK_BUILD,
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
                    name = AgentEngineDefaults.TOOL_SAVE_USER_MEMORY,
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
                    name = AgentEngineDefaults.TOOL_DELETE_USER_MEMORY,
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
        const val MAX_PROMPT_WORKSPACE_FILES = 25
        const val SMALL_CONTEXT_MAX_WORKSPACE_FILES = 15
        private const val SMALL_CONTEXT_MAX_SYSTEM_CHARS = 4_000
        private const val SMALL_CONTEXT_MAX_HISTORY_TURNS = 6
        private const val SMALL_CONTEXT_MAX_SINGLE_HISTORY_MSG_CHARS = 2_400
        private const val SMALL_CONTEXT_ACTIVE_FILE_SNIPPET_CHARS = 2_400
    }
}
