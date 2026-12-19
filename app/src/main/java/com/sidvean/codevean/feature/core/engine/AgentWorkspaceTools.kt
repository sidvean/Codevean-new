package com.sidvean.codevean.feature.core.engine

import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.WorkspaceSearchEngine
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.core.AgentGateCallbacks
import com.sidvean.codevean.feature.core.AgentTraceStep
import com.sidvean.codevean.feature.core.CorePlanStep
import com.sidvean.codevean.feature.core.DiffLine
import com.sidvean.codevean.feature.core.DiffLineKind
import com.sidvean.codevean.feature.core.PatchApplyResult
import com.sidvean.codevean.feature.core.PlanStepStatus
import com.sidvean.codevean.feature.core.UnifiedDiffEngine
import com.sidvean.codevean.feature.core.UnifiedDiffResult
import com.sidvean.codevean.feature.core.WriteApprovalData
import com.sidvean.codevean.feature.core.WriteGateDecision
import com.sidvean.codevean.feature.core.WriteGateStatus
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.weave.CodeDiagnosticsEngine
import com.sidvean.codevean.feature.weave.DiagnosticSeverity
import com.sidvean.codevean.feature.weave.EditorLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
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
import kotlinx.serialization.json.put
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Handles file reading, search, symbols, diagnostics, edits, directory/project mutations,
 * and execution-plan updates for [AgentEngine].
 */
internal class AgentWorkspaceTools(
    private val workspaceFileManager: WorkspaceFileManager,
    private val projectsRepository: ProjectsRepository? = null
) {
    private data class CachedWorkspaceTree(
        val files: List<String>,
        val expiresAtMs: Long
    )

    private val workspaceTreeCache = ConcurrentHashMap<String, CachedWorkspaceTree>()

    fun invalidateWorkspaceTreeCache(workspacePath: String?) {
        if (workspacePath.isNullOrBlank()) {
            workspaceTreeCache.clear()
        } else {
            workspaceTreeCache.remove(workspacePath)
        }
    }

    suspend fun handleListFiles(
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

    suspend fun handleReadFile(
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

    suspend fun handleReadFiles(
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
        val cappedPaths = uniquePaths.take(AgentEngineDefaults.MAX_BATCH_READ_FILES)
        val omittedCount = (uniquePaths.size - cappedPaths.size).coerceAtLeast(0)
        val maxCharsPerFile = (args["maxCharsPerFile"]?.jsonPrimitive?.intOrNull
            ?: AgentEngineDefaults.DEFAULT_BATCH_READ_CHARS_PER_FILE)
            .coerceIn(AgentEngineDefaults.MIN_BATCH_READ_CHARS_PER_FILE, CoreContextBudget.MAX_TOOL_READ_CHARS)

        val semaphore = Semaphore(MAX_CONCURRENT_BATCH_READS)
        val perFileResults = coroutineScope {
            cappedPaths.map { relativePath ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        val targetFile = suspendRunCatching {
                            workspaceFileManager.resolveConfinedFile(workspacePath, relativePath)
                        }.getOrElse { err ->
                            return@withPermit false to buildJsonObject {
                                put("relativePath", relativePath)
                                put("status", "error")
                                put("error", err.message ?: "Invalid path outside workspace boundary.")
                            }
                        }

                        when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, relativePath)) {
                            is EditorFileLoadResult.Success -> {
                                val sha256 = UnifiedDiffEngine.sha256Hex(targetFile)
                                val allLines = if (load.text.isEmpty()) {
                                    emptyList()
                                } else {
                                    UnifiedDiffEngine.normalizeToLf(load.text).split("\n")
                                }
                                val totalFileLines = allLines.size
                                val bounded = CoreContextBudget.truncate(
                                    rawText = load.text,
                                    maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
                                    maxChars = maxCharsPerFile,
                                    unitLabel = "lines"
                                )
                                true to buildJsonObject {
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
                                val kb = (load.sizeBytes / 1024L).coerceAtLeast(1L)
                                val limitKb = (load.limitBytes / 1024L).coerceAtLeast(1L)
                                false to buildJsonObject {
                                    put("relativePath", relativePath)
                                    put("status", "error")
                                    put("error", "File '$relativePath' is too large to read ($kb KB exceeds ${limitKb} KB safety cap).")
                                }
                            }
                            is EditorFileLoadResult.BinaryOrInvalidUtf8 -> {
                                false to buildJsonObject {
                                    put("relativePath", relativePath)
                                    put("status", "error")
                                    put("error", "File '$relativePath' appears to be binary or non-UTF-8 (${load.reason}).")
                                }
                            }
                            is EditorFileLoadResult.Error -> {
                                false to buildJsonObject {
                                    put("relativePath", relativePath)
                                    put("status", "error")
                                    put("error", load.message)
                                }
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        val results = mutableListOf<JsonObject>()
        var succeededCount = 0
        var failedCount = 0
        perFileResults.forEach { (ok, jsonObj) ->
            results += jsonObj
            if (ok) {
                succeededCount++
                val relPath = jsonObj["relativePath"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val includedLines = jsonObj["includedLines"]?.jsonPrimitive?.intOrNull ?: 0
                if (relPath.isNotEmpty()) {
                    inspectedPaths += relPath
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ReadFile(
                            path = relPath,
                            lineCount = includedLines
                        )
                    )
                }
            } else {
                failedCount++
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
                    "Read first ${AgentEngineDefaults.MAX_BATCH_READ_FILES} files; $omittedCount additional path(s) omitted due to per-call cap."
                )
            }
            put("files", JsonArray(results))
        }
    }

    suspend fun handlePatchFile(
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

        val usesCrlf = existingContent.contains("\r\n")
        val normalizedExisting = UnifiedDiffEngine.normalizeToLf(existingContent)
        val normalizedOld = UnifiedDiffEngine.normalizeToLf(oldString)
        val normalizedNew = UnifiedDiffEngine.normalizeToLf(newString)
        val matchOffsets = findVerbatimMatchOffsets(normalizedExisting, normalizedOld)
        if (matchOffsets.isEmpty()) {
            val hints = findNearbyLineHints(normalizedExisting, normalizedOld)
            val totalLines = if (normalizedExisting.isEmpty()) 0 else normalizedExisting.split("\n").size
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
                1 + normalizedExisting.substring(0, offset).count { it == '\n' }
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

        if (normalizedOld == normalizedNew) {
            return buildJsonObject {
                put("status", "no_op")
                put("relativePath", relativePath)
                put("message", "oldString and newString are identical; no changes needed.")
            }
        }

        val updatedLf = if (replaceAll) {
            normalizedExisting.replace(normalizedOld, normalizedNew)
        } else {
            val matchStart = matchOffsets.first()
            buildString(normalizedExisting.length - normalizedOld.length + normalizedNew.length) {
                append(normalizedExisting, 0, matchStart)
                append(normalizedNew)
                append(normalizedExisting, matchStart + normalizedOld.length, normalizedExisting.length)
            }
        }
        val updatedContent = UnifiedDiffEngine.applyLineEnding(updatedLf, useCrlf = usesCrlf)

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

    suspend fun handleProposeEdit(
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
        if (originalFileExisted && !hasInspectedPath(inspectedPaths, relativePath)) {
            return buildJsonObject {
                put("status", "error")
                put("code", "read_before_edit_required")
                put("relativePath", relativePath)
                put(
                    "error",
                    "Read '$relativePath' with read_file or read_files in this session before calling propose_edit."
                )
            }
        }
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

    private data class PreparedBatchWrite(
        val relativePath: String,
        val targetFile: File,
        val originalFileExisted: Boolean,
        val existingContent: String,
        val proposedContent: String,
        val exactDiskHash: String,
        val diffResult: UnifiedDiffResult
    )

    suspend fun handleWriteFiles(
        args: JsonObject,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val summary = args["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val filesArray = runCatching { args["files"]?.jsonArray }.getOrNull()
        if (filesArray == null || filesArray.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "files array is required and must contain 1 to ${AgentEngineDefaults.MAX_BATCH_WRITE_FILES} entries.")
            }
        }
        if (filesArray.size > AgentEngineDefaults.MAX_BATCH_WRITE_FILES) {
            return buildJsonObject {
                put("status", "error")
                put("code", "batch_limit_exceeded")
                put(
                    "error",
                    "write_files supports at most ${AgentEngineDefaults.MAX_BATCH_WRITE_FILES} files per call (received ${filesArray.size}). Split into smaller batches."
                )
            }
        }

        // Phase 1: Validate every entry, confinement, total byte cap, duplicates, and read-before-edit BEFORE any write.
        val prepared = mutableListOf<PreparedBatchWrite>()
        val seenNormalizedPaths = mutableSetOf<String>()
        val uninspectedExisting = mutableListOf<String>()
        var totalPayloadBytes = 0L

        for ((index, element) in filesArray.withIndex()) {
            val entryObj = runCatching { element.jsonObject }.getOrNull()
                ?: return buildJsonObject {
                    put("status", "error")
                    put("error", "files[$index] must be an object with relativePath and content.")
                }
            val rawPath = entryObj["relativePath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val content = entryObj["content"]?.jsonPrimitive?.contentOrNull
            if (rawPath.isEmpty() || content == null) {
                return buildJsonObject {
                    put("status", "error")
                    put("error", "files[$index] requires non-empty relativePath and content.")
                }
            }
            val normalizedPath = normalizeInspectedPath(rawPath)
            if (normalizedPath.isEmpty()) {
                return buildJsonObject {
                    put("status", "error")
                    put("error", "Invalid relativePath at files[$index]: '$rawPath'.")
                }
            }
            if (!seenNormalizedPaths.add(normalizedPath)) {
                return buildJsonObject {
                    put("status", "error")
                    put("error", "Duplicate path '$normalizedPath' in write_files batch.")
                }
            }
            val entryBytes = content.toByteArray(Charsets.UTF_8).size.toLong()
            totalPayloadBytes += entryBytes
            if (totalPayloadBytes > AgentEngineDefaults.MAX_BATCH_WRITE_TOTAL_BYTES) {
                return buildJsonObject {
                    put("status", "error")
                    put("code", "payload_limit_exceeded")
                    put(
                        "error",
                        "write_files combined payload exceeds ${AgentEngineDefaults.MAX_BATCH_WRITE_TOTAL_BYTES / 1024} KB limit. Split into smaller batches."
                    )
                }
            }

            val targetFile = suspendRunCatching {
                workspaceFileManager.resolveConfinedFile(workspacePath, normalizedPath)
            }.getOrElse { err ->
                return buildJsonObject {
                    put("status", "error")
                    put("code", "invalid_path")
                    put("relativePath", normalizedPath)
                    put("error", err.message ?: "Invalid path outside workspace boundary: '$normalizedPath'.")
                }
            }
            if (targetFile.exists() && !targetFile.isFile) {
                return buildJsonObject {
                    put("status", "error")
                    put("relativePath", normalizedPath)
                    put("error", "'$normalizedPath' is a directory, not an editable file.")
                }
            }

            val existed = targetFile.exists() && targetFile.isFile
            if (existed && !hasInspectedPath(inspectedPaths, normalizedPath)) {
                uninspectedExisting += normalizedPath
                continue
            }

            val existingContent = if (existed) {
                when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, normalizedPath)) {
                    is EditorFileLoadResult.Success -> load.text
                    is EditorFileLoadResult.TooLarge -> {
                        val kb = (load.sizeBytes / 1024L).coerceAtLeast(1L)
                        return buildJsonObject {
                            put("status", "error")
                            put("relativePath", normalizedPath)
                            put("error", "Cannot patch '$normalizedPath' ($kb KB exceeds 1 MB safe edit limit).")
                        }
                    }
                    is EditorFileLoadResult.BinaryOrInvalidUtf8 -> {
                        return buildJsonObject {
                            put("status", "error")
                            put("relativePath", normalizedPath)
                            put("error", "Cannot patch binary or non-UTF-8 file '$normalizedPath'.")
                        }
                    }
                    is EditorFileLoadResult.Error -> {
                        return buildJsonObject {
                            put("status", "error")
                            put("relativePath", normalizedPath)
                            put("error", load.message)
                        }
                    }
                }
            } else {
                ""
            }
            val exactDiskHash = UnifiedDiffEngine.sha256Hex(targetFile)
            val diffResult = UnifiedDiffEngine.generateDiff(existingContent, content)
            prepared += PreparedBatchWrite(
                relativePath = normalizedPath,
                targetFile = targetFile,
                originalFileExisted = existed,
                existingContent = existingContent,
                proposedContent = content,
                exactDiskHash = exactDiskHash,
                diffResult = diffResult
            )
        }

        if (uninspectedExisting.isNotEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("code", "read_before_edit_required")
                put(
                    "uninspectedFiles",
                    buildJsonArray {
                        uninspectedExisting.forEach { add(JsonPrimitive(it)) }
                    }
                )
                put(
                    "error",
                    "Read existing file(s) with read_file or read_files before overwriting via write_files: ${uninspectedExisting.joinToString(", ")}"
                )
            }
        }

        val skippedPaths = mutableListOf<String>()
        val actionable = prepared.filter { item ->
            if (item.originalFileExisted && !item.diffResult.hasChanges) {
                skippedPaths += item.relativePath
                false
            } else {
                true
            }
        }
        if (actionable.isEmpty()) {
            return buildJsonObject {
                put("status", "applied")
                put("created", buildJsonArray {})
                put("updated", buildJsonArray {})
                put(
                    "skipped",
                    buildJsonArray { skippedPaths.forEach { add(JsonPrimitive(it)) } }
                )
            }
        }

        // Build 1 unified multi-file approval card for ASK_BEFORE_EDIT and durable history.
        val gateId = "write_batch_${System.nanoTime()}"
        val totalAdded = actionable.sumOf { it.diffResult.addedCount }
        val totalRemoved = actionable.sumOf { it.diffResult.removedCount }
        val combinedUnifiedLines = buildList<DiffLine> {
            actionable.forEach { item ->
                val tag = if (item.originalFileExisted) "modify" else "create"
                add(DiffLine(DiffLineKind.CONTEXT, "=== ${item.relativePath} ($tag) ==="))
                val capLines = item.diffResult.unifiedLines.take(80)
                addAll(capLines)
                if (item.diffResult.unifiedLines.size > capLines.size) {
                    add(
                        DiffLine(
                            DiffLineKind.CONTEXT,
                            "... (${item.diffResult.unifiedLines.size - capLines.size} more lines)"
                        )
                    )
                }
            }
        }
        val primaryItem = actionable.first()
        val displayLabel = if (actionable.size == 1) {
            primaryItem.relativePath.substringAfterLast('/')
        } else {
            "${actionable.size} files"
        }
        val batchSummary = summary.ifBlank {
            "Batch write ($displayLabel): +$totalAdded -$totalRemoved"
        }
        val batchApproval = WriteApprovalData(
            id = gateId,
            filePath = primaryItem.relativePath,
            fileName = displayLabel,
            shortSummary = batchSummary,
            hunkLabel = "${actionable.size} file(s) · +$totalAdded -$totalRemoved",
            beforeLines = primaryItem.existingContent.lines(),
            proposedLines = primaryItem.proposedContent.lines(),
            unifiedLines = combinedUnifiedLines,
            originalContent = actionable.joinToString("\n\n") { "=== ${it.relativePath} ===\n${it.existingContent}" },
            proposedContent = actionable.joinToString("\n\n") { "=== ${it.relativePath} ===\n${it.proposedContent}" },
            originalHash = primaryItem.exactDiskHash,
            originalFileExisted = actionable.all { it.originalFileExisted },
            explanation = batchSummary,
            status = WriteGateStatus.PENDING,
            isExpandedInline = false
        )

        if (permissionMode != CorePermissionMode.AUTO_EDIT) {
            val decision = callbacks.awaitWriteApproval(batchApproval)
            if (decision is WriteGateDecision.Reject) {
                actionable.forEach { item ->
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ProposedEdit(
                            path = item.relativePath,
                            added = item.diffResult.addedCount,
                            removed = item.diffResult.removedCount,
                            applied = false
                        )
                    )
                }
                callbacks.onWriteResolved(
                    writeGateId = gateId,
                    status = WriteGateStatus.REJECTED,
                    updatedProposedContent = null,
                    message = "Rejected batch write ($displayLabel). No files modified."
                )
                return buildJsonObject {
                    put("status", "rejected")
                    put("created", buildJsonArray {})
                    put("updated", buildJsonArray {})
                    put(
                        "skipped",
                        buildJsonArray {
                            (skippedPaths + actionable.map { it.relativePath }).forEach { add(JsonPrimitive(it)) }
                        }
                    )
                }
            }
        }

        // Verify SHA-256 & existence for EVERY file atomically right before applying any write.
        for (item in actionable) {
            UnifiedDiffEngine.verifyFileStateForPatch(
                file = item.targetFile,
                expectedOriginalHash = item.exactDiskHash,
                expectedExisted = item.originalFileExisted
            )?.let { preCheckError ->
                val errMsg = when (preCheckError) {
                    is PatchApplyResult.Conflict -> preCheckError.message
                    is PatchApplyResult.Failure -> preCheckError.message
                    is PatchApplyResult.Applied -> ""
                }
                if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                    callbacks.onWriteAutoApplied(
                        writeApproval = batchApproval.copy(
                            status = WriteGateStatus.CONFLICT,
                            conflictMessage = errMsg,
                            isExpandedInline = true
                        ),
                        resultMessage = errMsg
                    )
                } else {
                    callbacks.onWriteResolved(
                        writeGateId = gateId,
                        status = WriteGateStatus.CONFLICT,
                        updatedProposedContent = null,
                        message = errMsg
                    )
                }
                return buildJsonObject {
                    put("status", if (preCheckError is PatchApplyResult.Conflict) "conflict" else "error")
                    put("relativePath", item.relativePath)
                    put("error", errMsg)
                }
            }
        }

        callbacks.onBeforeWorkspaceWrite(
            relativePaths = actionable.map { it.relativePath },
            label = "Core batch write: $displayLabel"
        )

        val createdPaths = mutableListOf<String>()
        val updatedPaths = mutableListOf<String>()
        val failedMessages = mutableListOf<String>()

        for (item in actionable) {
            when (
                val applyResult = UnifiedDiffEngine.applyPatchSafely(
                    file = item.targetFile,
                    expectedOriginalHash = item.exactDiskHash,
                    proposedContent = item.proposedContent,
                    expectedExisted = item.originalFileExisted
                )
            ) {
                is PatchApplyResult.Applied -> {
                    val diskCheck = verifyEditedFileOnDisk(
                        relativePath = item.relativePath,
                        targetFile = item.targetFile,
                        expectedContent = item.proposedContent
                    )
                    if (!diskCheck.diskVerified) {
                        val errMsg = diskCheck.failureMessage
                            ?: "Post-write verification failed for '${item.relativePath}'."
                        failedMessages += errMsg
                        skippedPaths += item.relativePath
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ProposedEdit(
                                path = item.relativePath,
                                added = item.diffResult.addedCount,
                                removed = item.diffResult.removedCount,
                                applied = false
                            )
                        )
                    } else {
                        callbacks.onWorkspaceFilePatched(item.relativePath)
                        inspectedPaths += item.relativePath
                        if (item.originalFileExisted) {
                            updatedPaths += item.relativePath
                        } else {
                            createdPaths += item.relativePath
                        }
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ProposedEdit(
                                path = item.relativePath,
                                added = item.diffResult.addedCount,
                                removed = item.diffResult.removedCount,
                                applied = true
                            )
                        )
                    }
                }
                is PatchApplyResult.Conflict -> {
                    failedMessages += applyResult.message
                    skippedPaths += item.relativePath
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ProposedEdit(
                            path = item.relativePath,
                            added = item.diffResult.addedCount,
                            removed = item.diffResult.removedCount,
                            applied = false
                        )
                    )
                }
                is PatchApplyResult.Failure -> {
                    failedMessages += applyResult.message
                    skippedPaths += item.relativePath
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ProposedEdit(
                            path = item.relativePath,
                            added = item.diffResult.addedCount,
                            removed = item.diffResult.removedCount,
                            applied = false
                        )
                    )
                }
            }
        }

        val finalStatus = if (failedMessages.isEmpty() || createdPaths.isNotEmpty() || updatedPaths.isNotEmpty()) {
            WriteGateStatus.ACCEPTED
        } else {
            WriteGateStatus.CONFLICT
        }
        val resultMsg = if (failedMessages.isEmpty()) {
            "Wrote ${createdPaths.size + updatedPaths.size} file(s) (${createdPaths.size} created, ${updatedPaths.size} updated)."
        } else {
            "Wrote ${createdPaths.size + updatedPaths.size} file(s) with ${failedMessages.size} issue(s): ${failedMessages.first()}"
        }
        if (permissionMode == CorePermissionMode.AUTO_EDIT) {
            callbacks.onWriteAutoApplied(
                writeApproval = batchApproval.copy(
                    status = finalStatus,
                    conflictMessage = failedMessages.firstOrNull(),
                    isExpandedInline = failedMessages.isNotEmpty()
                ),
                resultMessage = resultMsg
            )
        } else {
            callbacks.onWriteResolved(
                writeGateId = gateId,
                status = finalStatus,
                updatedProposedContent = null,
                message = resultMsg
            )
        }

        return buildJsonObject {
            put("status", if (failedMessages.isEmpty()) "applied" else "partial")
            put("created", buildJsonArray { createdPaths.forEach { add(JsonPrimitive(it)) } })
            put("updated", buildJsonArray { updatedPaths.forEach { add(JsonPrimitive(it)) } })
            put("skipped", buildJsonArray { skippedPaths.forEach { add(JsonPrimitive(it)) } })
            if (failedMessages.isNotEmpty()) {
                put("error", failedMessages.joinToString("; "))
            }
        }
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
                        if (!originalFileExisted && proposedContent.isEmpty()) {
                            put("intentionallyEmpty", true)
                        }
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
                            if (!originalFileExisted && finalContent.isEmpty()) {
                                put("intentionallyEmpty", true)
                            }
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

    suspend fun handleSearchFiles(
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
                maxMatches = 60
            )
            val uniqueMatchedPaths = result.matches.map { it.relativePath }.distinct()
            uniqueMatchedPaths.forEach { inspectedPaths += "search:$it" }
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.SearchedFiles(
                    query = query,
                    matchCount = result.matches.size,
                    matchedPaths = uniqueMatchedPaths
                )
            )
            val boundedMatches = mutableListOf<JsonObject>()
            var runningChars = 220
            var truncatedByChars = false
            for (m in result.matches) {
                val entry = buildJsonObject {
                    put("relativePath", m.relativePath)
                    put("lineNumber", m.lineNumber)
                    put("columnStart", m.columnStart)
                    put("linePreview", m.linePreview.take(200))
                }
                val entryLen = entry.toString().length + 2
                if (runningChars + entryLen > 6_000 && boundedMatches.isNotEmpty()) {
                    truncatedByChars = true
                    break
                }
                boundedMatches += entry
                runningChars += entryLen
            }
            buildJsonObject {
                put("status", "ok")
                put("query", query)
                put("matchCount", result.matches.size)
                put("includedMatches", boundedMatches.size)
                put("scannedFiles", result.scannedFiles)
                put("truncated", result.truncated || truncatedByChars)
                result.errorMessage?.let { put("regexError", it) }
                put("matches", JsonArray(boundedMatches))
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Workspace search failed.")
            }
        }
    }

    suspend fun handleDeleteFile(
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

        val approved = callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept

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
            callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, errMsg)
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
            invalidateWorkspaceTreeCache(workspacePath)
            callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, "", "Deleted $fileName.")
            callbacks.onWorkspaceFilePatched(relativePath)
            return buildJsonObject {
                put("status", "deleted")
                put("relativePath", relativePath)
            }
        } else {
            val errMsg = "Failed to delete '$relativePath'."
            callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, errMsg)
            return buildJsonObject {
                put("status", "error")
                put("error", errMsg)
            }
        }
    }

    suspend fun handleRenameFile(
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
            invalidateWorkspaceTreeCache(workspacePath)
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

    suspend fun handleRenameProject(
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

    suspend fun handleCreateDirectory(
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
            callbacks.onBeforeWorkspaceWrite(
                relativePaths = listOf(normalizedPath),
                label = "Core mkdir: $normalizedPath"
            )
            val created = workspaceFileManager.createWorkspaceFolder(workspacePath, normalizedPath)
            invalidateWorkspaceTreeCache(workspacePath)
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

    suspend fun handleGetDiagnostics(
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
            val diagJsonEntries = mutableListOf<JsonObject>()
            var runningChars = 240 + scanned.sumOf { it.length + 4 }
            var truncatedByChars = false
            for (diag in cappedDiagnostics) {
                val entry = buildJsonObject {
                    put("filePath", diag.filePath)
                    put("line", diag.line)
                    put("column", diag.column)
                    put("severity", diag.severity.name)
                    put("message", diag.message.take(220))
                }
                val entryLen = entry.toString().length + 2
                if (runningChars + entryLen > MAX_DIAGNOSTICS_CHARS && diagJsonEntries.isNotEmpty()) {
                    truncatedByChars = true
                    break
                }
                diagJsonEntries += entry
                runningChars += entryLen
            }
            buildJsonObject {
                put("status", "ok")
                put("scannedFiles", JsonArray(scanned.map { JsonPrimitive(it) }))
                put("totalDiagnostics", diagnostics.size)
                put("errorCount", errorCount)
                put("warningCount", warningCount)
                put("truncated", diagnostics.size > diagJsonEntries.size || truncatedByChars)
                put("diagnostics", JsonArray(diagJsonEntries))
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to run code diagnostics.")
            }
        }
    }

    fun handleUpdatePlan(
        args: JsonObject,
        callbacks: AgentGateCallbacks,
        existingSteps: List<CorePlanStep> = emptyList()
    ): JsonObject {
        val rawSteps = runCatching { args["steps"]?.jsonArray }.getOrNull()
            ?: return buildJsonObject {
                put("status", "error")
                put("error", "steps must be an array of {id, label?, status} objects.")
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

        // Reducer: preserve existing labels when an update passes partial [{id, status}] patches.
        val existingById = existingSteps.associateBy { it.id }
        val isPartialPatch = rawSteps.all { el ->
            val obj = runCatching { el.jsonObject }.getOrNull() ?: return@all false
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            id.isNotEmpty() && id in existingById
        }

        val parsedSteps = if (isPartialPatch && existingSteps.isNotEmpty()) {
            val patchById = linkedMapOf<String, PlanStepStatus>()
            val labelOverrideById = linkedMapOf<String, String>()
            rawSteps.forEach { el ->
                val obj = runCatching { el.jsonObject }.getOrNull() ?: return@forEach
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (id.isEmpty()) return@forEach
                val statusRaw = obj["status"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (statusRaw.isNotEmpty()) {
                    patchById[id] = parsePlanStepStatus(statusRaw)
                }
                val labelOverride = obj["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (labelOverride.isNotEmpty()) {
                    labelOverrideById[id] = labelOverride
                }
            }
            existingSteps.map { step ->
                step.copy(
                    label = labelOverrideById[step.id] ?: step.label,
                    status = patchById[step.id] ?: step.status
                )
            }
        } else {
            val merged = LinkedHashMap<String, CorePlanStep>()
            rawSteps.take(AgentEngineDefaults.MAX_PLAN_STEPS).forEachIndexed { index, el ->
                val obj = runCatching { el.jsonObject }.getOrNull() ?: return@forEachIndexed
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: "step_${index + 1}"
                val suppliedLabel = obj["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val resolvedLabel = suppliedLabel.ifEmpty { existingById[id]?.label.orEmpty() }
                if (resolvedLabel.isEmpty()) return@forEachIndexed
                val statusRaw = obj["status"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val resolvedStatus = if (statusRaw.isEmpty()) {
                    existingById[id]?.status ?: PlanStepStatus.PENDING
                } else {
                    parsePlanStepStatus(statusRaw)
                }
                merged[id] = CorePlanStep(
                    id = id,
                    label = resolvedLabel,
                    status = resolvedStatus
                )
            }
            merged.values.toList()
        }

        if (parsedSteps.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "steps must contain at least one entry with a non-empty label (or an existing step id).")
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

    suspend fun runAutoVerifyDiagnostics(
        workspacePath: String,
        editedPaths: List<String>,
        activeFilePath: String?,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks,
        intentionallyEmptyPaths: Set<String> = emptySet()
    ): AutoVerifyDiagnosticsReport = suspendRunCatching {
        val normalizedIntentionallyEmpty = intentionallyEmptyPaths
            .map { normalizeInspectedPath(it) }
            .filter { it.isNotEmpty() }
            .toSet()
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
                val isAllowedEmptyMarker = resolvedFile.name in INTENTIONALLY_EMPTY_MARKER_NAMES ||
                    normalizeInspectedPath(relPath) in normalizedIntentionallyEmpty
                if (isAllowedEmptyMarker) {
                    scanned += relPath
                    continue
                }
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
    }.getOrElse { err ->
        AutoVerifyDiagnosticsReport(
            scannedFiles = emptyList(),
            errorCount = -1,
            warningCount = 0,
            errorLines = listOf(
                "Auto-verify diagnostics failed: ${err.message ?: err::class.simpleName ?: "unknown error"}"
            )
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

    suspend fun handleGetFileSymbols(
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

    suspend fun handleReplaceInWorkspace(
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

        // Snapshot SHA-256 hashes before asking for confirmation so external edits are caught.
        val expectedHashesByPath = linkedMapOf<String, String>()
        for (relPath in affectedFiles) {
            val file = suspendRunCatching {
                workspaceFileManager.resolveConfinedFile(workspacePath, relPath)
            }.getOrNull() ?: continue
            if (file.exists() && file.isFile) {
                expectedHashesByPath[relPath] = UnifiedDiffEngine.sha256Hex(file)
            }
        }

        val approved = callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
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
            // Verify SHA-256 hashes of previewed files before mutating disk.
            for ((relPath, expectedHash) in expectedHashesByPath) {
                val targetFile = workspaceFileManager.resolveConfinedFile(workspacePath, relPath)
                val conflict = UnifiedDiffEngine.verifyFileStateForPatch(
                    file = targetFile,
                    expectedOriginalHash = expectedHash,
                    expectedExisted = true
                )
                if (conflict != null) {
                    val errMsg = when (conflict) {
                        is PatchApplyResult.Conflict -> conflict.message
                        is PatchApplyResult.Failure -> conflict.message
                        is PatchApplyResult.Applied -> ""
                    }
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.FileOperation(
                            actionLabel = "Workspace replace",
                            path = "$scopeLabel (conflict)",
                            success = false
                        )
                    )
                    callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, errMsg)
                    return@suspendRunCatching buildJsonObject {
                        put("status", "conflict")
                        put("relativePath", relPath)
                        put("error", errMsg)
                    }
                }
            }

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
                callbacks.onWriteResolved(gateId, WriteGateStatus.CONFLICT, null, result.error)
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
            callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, null, doneMsg)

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

    suspend fun collectTopWorkspaceFiles(
        workspacePath: String?,
        maxDepth: Int = MAX_WORKSPACE_TREE_DEPTH,
        maxEntries: Int = MAX_WORKSPACE_TREE_ENTRIES,
        nowMs: Long = System.currentTimeMillis()
    ): List<String> = withContext(Dispatchers.IO) {
        if (workspacePath.isNullOrBlank()) return@withContext emptyList()
        val cached = workspaceTreeCache[workspacePath]
        if (cached != null && nowMs < cached.expiresAtMs) {
            return@withContext cached.files
        }
        val collected = suspendRunCatching {
            val root = File(workspacePath).canonicalFile
            if (!root.exists() || !root.isDirectory) return@suspendRunCatching emptyList()
            val results = ArrayList<String>(minOf(maxEntries, 32))
            val queue = ArrayDeque<Pair<File, Int>>()
            queue.addLast(root to 0)
            while (queue.isNotEmpty() && results.size < maxEntries) {
                currentCoroutineContext().ensureActive()
                val (dir, depth) = queue.removeFirst()
                val children = dir.listFiles()?.sortedBy { it.name.lowercase(Locale.ROOT) } ?: continue
                for (child in children) {
                    if (results.size >= maxEntries) break
                    val rel = child.relativeTo(root).path.replace('\\', '/')
                    if (isIgnoredWorkspacePath(rel)) continue
                    if (child.isDirectory) {
                        if (depth + 1 < maxDepth) {
                            queue.addLast(child to (depth + 1))
                        }
                    } else if (child.isFile) {
                        results.add(rel)
                    }
                }
            }
            results
        }.getOrDefault(emptyList())
        workspaceTreeCache[workspacePath] = CachedWorkspaceTree(
            files = collected,
            expiresAtMs = nowMs + WORKSPACE_TREE_CACHE_TTL_MS
        )
        collected
    }

    fun isIgnoredWorkspacePath(relativePath: String): Boolean {
        val segments = relativePath.replace('\\', '/').trim('/').split('/')
        return segments.any { seg ->
            seg.equals(".git", ignoreCase = true) ||
                seg.equals("build", ignoreCase = true) ||
                seg.equals("node_modules", ignoreCase = true) ||
                seg.equals(".gradle", ignoreCase = true)
        }
    }

    companion object {
        private const val MAX_CONCURRENT_BATCH_READS = 4
        private const val MAX_WORKSPACE_TREE_DEPTH = 4
        private const val MAX_WORKSPACE_TREE_ENTRIES = 80
        private const val WORKSPACE_TREE_CACHE_TTL_MS = 30_000L
        private const val MAX_LIST_ENTRIES = 120
        private const val MAX_DIAGNOSTIC_SCAN_FILES = 15
        private const val MAX_DIAGNOSTICS_RETURNED = 30
        private const val MAX_DIAGNOSTICS_CHARS = 4_000
        private const val MAX_SYMBOLS_RETURNED = 200
        private const val MAX_REPLACE_PREVIEW_MATCHES = 200
        private val INTENTIONALLY_EMPTY_MARKER_NAMES = setOf("__init__.py", ".gitkeep", ".nomedia")

        fun parsePlanStepStatus(raw: String): PlanStepStatus = when (raw.trim().lowercase(Locale.US)) {
            "completed", "done" -> PlanStepStatus.COMPLETED
            "in_progress", "in-progress", "active", "running" -> PlanStepStatus.IN_PROGRESS
            "failed", "error", "aborted", "cancelled" -> PlanStepStatus.FAILED
            else -> PlanStepStatus.PENDING
        }

        fun recordEditedPathsFromToolOutput(
            toolName: String,
            toolArgs: JsonObject,
            toolOutput: JsonObject,
            editedPaths: MutableSet<String>,
            intentionallyEmptyPaths: MutableSet<String>? = null
        ) {
            when (toolName) {
                AgentEngineDefaults.TOOL_PATCH_FILE, AgentEngineDefaults.TOOL_PROPOSE_EDIT -> {
                    toolOutput["relativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { path ->
                            editedPaths += path
                            val isIntentionallyEmpty =
                                toolOutput["intentionallyEmpty"]?.jsonPrimitive?.booleanOrNull == true
                            if (isIntentionallyEmpty) {
                                intentionallyEmptyPaths?.add(path)
                            } else {
                                intentionallyEmptyPaths?.remove(path)
                            }
                        }
                }
                AgentEngineDefaults.TOOL_WRITE_FILES -> {
                    listOf("created", "updated").forEach { key ->
                        runCatching { toolOutput[key]?.jsonArray }.getOrNull()
                            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { p -> p.isNotEmpty() } }
                            ?.forEach { path ->
                                editedPaths += path
                                intentionallyEmptyPaths?.remove(path)
                            }
                    }
                }
                AgentEngineDefaults.TOOL_REPLACE_IN_WORKSPACE -> {
                    runCatching { toolOutput["filesModified"]?.jsonArray }.getOrNull()
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { p -> p.isNotEmpty() } }
                        ?.forEach { path ->
                            editedPaths += path
                            intentionallyEmptyPaths?.remove(path)
                        }
                }
                AgentEngineDefaults.TOOL_DELETE_FILE -> {
                    toolOutput["relativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { path ->
                            editedPaths.remove(path)
                            intentionallyEmptyPaths?.remove(path)
                        }
                }
                AgentEngineDefaults.TOOL_RENAME_FILE -> {
                    toolArgs["oldRelativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { oldPath ->
                            editedPaths.remove(oldPath)
                            intentionallyEmptyPaths?.remove(oldPath)
                        }
                    toolOutput["newRelativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { newPath -> editedPaths += newPath }
                }
            }
        }

        fun formatAutoVerifyFeedbackPrompt(report: AutoVerifyDiagnosticsReport): String = buildString {
            appendLine("[Automatic post-edit verification found ${report.errorCount} diagnostic error(s) in your edited file(s):]")
            report.errorLines.forEach { line ->
                appendLine("- $line")
            }
            append("Fix these diagnostic errors now with `patch_file` and then summarize your final changes cleanly.")
        }

        fun findVerbatimMatchOffsets(text: String, needle: String): List<Int> {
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

        fun findNearbyLineHints(fileContent: String, oldString: String, maxHints: Int = 5): List<String> {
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
    }
}
