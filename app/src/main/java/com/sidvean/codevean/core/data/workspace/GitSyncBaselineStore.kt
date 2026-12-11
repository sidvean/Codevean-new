package com.sidvean.codevean.core.data.workspace

import android.content.Context
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class WorkingTreeChangeKind(val badge: String) {
    ADDED("A"),
    MODIFIED("M"),
    DELETED("D")
}

data class WorkingTreeFileChange(
    val relativePath: String,
    val kind: WorkingTreeChangeKind,
    val beforeText: String,
    val afterText: String
)

enum class LineGitDiffKind {
    ADDED,
    MODIFIED
}

data class GitLineDiffSummary(
    val addedLines: Set<Int> = emptySet(),
    val modifiedLines: Set<Int> = emptySet()
) {
    val totalChangedLines: Int
        get() = addedLines.size + modifiedLines.size

    val hasChanges: Boolean
        get() = totalChangedLines > 0
}

@Serializable
internal data class BaselineSnapshotDto(
    val headSha: String? = null,
    val files: Map<String, String> = emptyMap(),
    val binaryFileHashes: Map<String, String> = emptyMap()
)

/**
 * Local Git sync baseline store for Codevean workspaces.
 * Stores the last-synced (clone / pull / push) text snapshot and remote HEAD SHA per project under
 * `filesDir/codevean_git_baselines/` so Weave can compute line-level added/modified gutter markers
 * offline and Tools can preview Pull diffs or push cleanly after repo initialization.
 */
object GitSyncBaselineStore {

    private const val BASELINES_DIR_NAME = "codevean_git_baselines"
    private const val UNSET_SENTINEL = "\u0000__UNSET_BASELINE_CURRENT__\u0000"
    private const val MAX_LCS_CELLS = 250_000L
    const val MAX_BASELINE_TEXT_CHARS = 250_000
    const val MAX_BASELINE_BINARY_BYTES = 5 * 1024 * 1024L

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val projectLocks = ConcurrentHashMap<String, Mutex>()

    private fun mutexForProject(safeProjectId: String): Mutex =
        projectLocks.computeIfAbsent(safeProjectId) { Mutex() }

    internal fun sanitizeProjectId(rawProjectId: String): String {
        val cleaned = rawProjectId.trim().replace(Regex("[^A-Za-z0-9_-]"), "_")
        require(cleaned.isNotEmpty() && cleaned != "." && cleaned != "..") {
            "Invalid projectId for GitSyncBaselineStore"
        }
        return cleaned.take(120)
    }

    private fun resolveConfinedBaselineFile(filesDir: File, projectId: String): Pair<String, File> {
        val safeId = sanitizeProjectId(projectId)
        val baseDir = File(filesDir, BASELINES_DIR_NAME).canonicalFile
        if (!baseDir.exists() && !baseDir.mkdirs() && !baseDir.isDirectory) {
            error("Unable to create baseline directory: ${baseDir.path}")
        }
        val target = File(baseDir, "$safeId.json").canonicalFile
        val basePrefix = baseDir.path.trimEnd(File.separatorChar) + File.separator
        require(target.path.startsWith(basePrefix)) {
            "Baseline file path escapes confinement directory"
        }
        return safeId to target
    }

    private fun writeAtomically(targetFile: File, content: String) {
        val parent = targetFile.parentFile ?: error("Missing baseline parent directory")
        if (!parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            error("Unable to create baseline parent directory")
        }
        val tempFile = File(parent, "${targetFile.name}.tmp_${System.nanoTime()}")
        try {
            tempFile.writeText(content, StandardCharsets.UTF_8)
            if (!tempFile.renameTo(targetFile)) {
                targetFile.writeText(content, StandardCharsets.UTF_8)
                tempFile.delete()
            }
        } catch (t: Throwable) {
            tempFile.delete()
            if (t is CancellationException) throw t
            throw t
        }
    }

    suspend fun recordWorkspaceBaseline(
        context: Context,
        projectId: String,
        workspaceFileManager: WorkspaceFileManager,
        workspacePath: String,
        headSha: String? = null
    ) = recordWorkspaceBaseline(
        filesDir = context.applicationContext.filesDir,
        projectId = projectId,
        workspacePath = workspacePath,
        workspaceFileManager = workspaceFileManager,
        headSha = headSha
    )

    suspend fun recordWorkspaceBaseline(
        filesDir: File,
        projectId: String,
        workspacePath: String,
        workspaceFileManager: WorkspaceFileManager,
        headSha: String? = null
    ) = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val (safeId, file) = resolveConfinedBaselineFile(filesDir, projectId)
            mutexForProject(safeId).withLock {
                val tree = workspaceFileManager.listWorkspaceTree(workspacePath)
                val map = mutableMapOf<String, String>()
                val binaryHashes = mutableMapOf<String, String>()
                tree.filterNot { it.isDirectory }
                    .filterNot {
                        val norm = it.relativePath.replace('\\', '/').trimStart('/')
                        norm.startsWith(".git/") || norm == ".git"
                    }
                    .forEach { node ->
                        val normalizedKey = node.relativePath.replace('\\', '/').trimStart('/')
                        val load = workspaceFileManager.readEditorFileSafe(workspacePath, normalizedKey)
                        when {
                            load is EditorFileLoadResult.Success && load.text.length <= MAX_BASELINE_TEXT_CHARS -> {
                                map[normalizedKey] = load.text
                            }
                            load is EditorFileLoadResult.BinaryOrInvalidUtf8 -> {
                                runCatching {
                                    val target = workspaceFileManager.resolveConfinedFile(workspacePath, normalizedKey)
                                    if (target.exists() && target.isFile && target.length() <= MAX_BASELINE_BINARY_BYTES) {
                                        binaryHashes[normalizedKey] = computeBinarySha256(target.readBytes())
                                    }
                                }
                            }
                        }
                    }
                val existingSha = if (headSha != null) {
                    null
                } else if (file.exists()) {
                    runCatching {
                        json.decodeFromString<BaselineSnapshotDto>(file.readText(StandardCharsets.UTF_8)).headSha
                    }.getOrNull()
                } else {
                    null
                }
                val effectiveSha = headSha ?: existingSha
                writeAtomically(
                    targetFile = file,
                    content = json.encodeToString(
                        BaselineSnapshotDto(
                            headSha = effectiveSha,
                            files = map,
                            binaryFileHashes = binaryHashes
                        )
                    )
                )
            }
        }
    }

    suspend fun applyCommittedDelta(
        context: Context,
        projectId: String,
        committedTextFiles: Map<String, String>,
        deletedPaths: Set<String>,
        headSha: String? = null,
        committedBinaryHashes: Map<String, String> = emptyMap()
    ) = applyCommittedDelta(
        filesDir = context.applicationContext.filesDir,
        projectId = projectId,
        committedTextFiles = committedTextFiles,
        deletedPaths = deletedPaths,
        headSha = headSha,
        committedBinaryHashes = committedBinaryHashes
    )

    suspend fun applyCommittedDelta(
        filesDir: File,
        projectId: String,
        committedTextFiles: Map<String, String>,
        deletedPaths: Set<String>,
        headSha: String? = null,
        committedBinaryHashes: Map<String, String> = emptyMap()
    ) = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val (safeId, file) = resolveConfinedBaselineFile(filesDir, projectId)
            val normalizedDeleted = deletedPaths
                .map { it.replace('\\', '/').trimStart('/') }
                .filter { it.isNotEmpty() }
                .toSet()
            val normalizedCommitted = linkedMapOf<String, String>()
            committedTextFiles.forEach { (rawPath, content) ->
                val normalizedKey = rawPath.replace('\\', '/').trimStart('/')
                if (normalizedKey.isNotEmpty() &&
                    !normalizedKey.startsWith(".git/") &&
                    normalizedKey != ".git" &&
                    content.length <= MAX_BASELINE_TEXT_CHARS
                ) {
                    normalizedCommitted[normalizedKey] = content
                }
            }
            val normalizedBinary = linkedMapOf<String, String>()
            committedBinaryHashes.forEach { (rawPath, hash) ->
                val normalizedKey = rawPath.replace('\\', '/').trimStart('/')
                if (normalizedKey.isNotEmpty() &&
                    !normalizedKey.startsWith(".git/") &&
                    normalizedKey != ".git" &&
                    hash.isNotBlank()
                ) {
                    normalizedBinary[normalizedKey] = hash
                }
            }
            mutexForProject(safeId).withLock {
                val existing = if (file.exists()) {
                    try {
                        json.decodeFromString<BaselineSnapshotDto>(file.readText(StandardCharsets.UTF_8))
                    } catch (e: Throwable) {
                        if (e is CancellationException) throw e
                        throw IllegalStateException(
                            "Git baseline for '$safeId' is corrupted; refusing to overwrite with a partial delta.",
                            e
                        )
                    }
                } else {
                    BaselineSnapshotDto()
                }
                val mergedText = existing.files.toMutableMap()
                val mergedBinary = existing.binaryFileHashes.toMutableMap()
                normalizedDeleted.forEach {
                    mergedText.remove(it)
                    mergedBinary.remove(it)
                }
                normalizedCommitted.forEach { (k, v) ->
                    mergedText[k] = v
                    mergedBinary.remove(k)
                }
                normalizedBinary.forEach { (k, hash) ->
                    mergedBinary[k] = hash
                    mergedText.remove(k)
                }
                val effectiveSha = headSha ?: existing.headSha
                writeAtomically(
                    targetFile = file,
                    content = json.encodeToString(
                        BaselineSnapshotDto(
                            headSha = effectiveSha,
                            files = mergedText,
                            binaryFileHashes = mergedBinary
                        )
                    )
                )
            }
        }
    }

    suspend fun saveHeadSha(
        context: Context,
        projectId: String,
        headSha: String
    ) = saveHeadSha(
        filesDir = context.applicationContext.filesDir,
        projectId = projectId,
        headSha = headSha
    )

    suspend fun saveHeadSha(
        filesDir: File,
        projectId: String,
        headSha: String
    ) = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val (safeId, file) = resolveConfinedBaselineFile(filesDir, projectId)
            mutexForProject(safeId).withLock {
                val existing = if (file.exists()) {
                    try {
                        json.decodeFromString<BaselineSnapshotDto>(file.readText(StandardCharsets.UTF_8))
                    } catch (e: Throwable) {
                        if (e is CancellationException) throw e
                        throw IllegalStateException(
                            "Git baseline for '$safeId' is corrupted; refusing to overwrite with headSha only.",
                            e
                        )
                    }
                } else {
                    BaselineSnapshotDto()
                }
                writeAtomically(
                    targetFile = file,
                    content = json.encodeToString(existing.copy(headSha = headSha))
                )
            }
        }
    }

    suspend fun loadHeadSha(
        context: Context,
        projectId: String
    ): String? = loadHeadSha(
        filesDir = context.applicationContext.filesDir,
        projectId = projectId
    )

    suspend fun loadHeadSha(
        filesDir: File,
        projectId: String
    ): String? = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val (safeId, file) = resolveConfinedBaselineFile(filesDir, projectId)
            mutexForProject(safeId).withLock {
                if (!file.exists()) return@withLock null
                val dto = json.decodeFromString<BaselineSnapshotDto>(file.readText(StandardCharsets.UTF_8))
                dto.headSha
            }
        }.getOrNull()
    }

    suspend fun saveBaselineMap(
        filesDir: File,
        projectId: String,
        files: Map<String, String>,
        headSha: String? = null,
        binaryFileHashes: Map<String, String>? = null
    ) = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val (safeId, file) = resolveConfinedBaselineFile(filesDir, projectId)
            val normalizedFiles = files.entries.associate { (k, v) ->
                k.replace('\\', '/').trimStart('/') to v
            }
            val normalizedBinary = binaryFileHashes?.entries?.associate { (k, v) ->
                k.replace('\\', '/').trimStart('/') to v
            }
            mutexForProject(safeId).withLock {
                val existing = if (file.exists()) {
                    runCatching {
                        json.decodeFromString<BaselineSnapshotDto>(file.readText(StandardCharsets.UTF_8))
                    }.getOrNull()
                } else {
                    null
                }
                val preservedSha = headSha ?: existing?.headSha
                val resolvedBinary = normalizedBinary ?: existing?.binaryFileHashes.orEmpty()
                writeAtomically(
                    targetFile = file,
                    content = json.encodeToString(
                        BaselineSnapshotDto(
                            headSha = preservedSha,
                            files = normalizedFiles,
                            binaryFileHashes = resolvedBinary
                        )
                    )
                )
            }
        }
    }

    suspend fun loadBaselineFileContent(
        context: Context,
        projectId: String,
        relativePath: String
    ): String? = loadBaselineFileContent(
        filesDir = context.applicationContext.filesDir,
        projectId = projectId,
        relativePath = relativePath
    )

    suspend fun loadBaselineFileContent(
        filesDir: File,
        projectId: String,
        relativePath: String
    ): String? = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val (safeId, file) = resolveConfinedBaselineFile(filesDir, projectId)
            mutexForProject(safeId).withLock {
                if (!file.exists()) return@withLock null
                val dto = json.decodeFromString<BaselineSnapshotDto>(file.readText(StandardCharsets.UTF_8))
                dto.files[relativePath.replace('\\', '/').trimStart('/')]
            }
        }.getOrNull()
    }

    suspend fun loadBaselineMap(
        context: Context,
        projectId: String
    ): Map<String, String>? = loadBaselineMap(
        filesDir = context.applicationContext.filesDir,
        projectId = projectId
    )

    suspend fun loadBaselineMap(
        filesDir: File,
        projectId: String
    ): Map<String, String>? = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val (safeId, file) = resolveConfinedBaselineFile(filesDir, projectId)
            mutexForProject(safeId).withLock {
                if (!file.exists()) return@withLock null
                val dto = json.decodeFromString<BaselineSnapshotDto>(file.readText(StandardCharsets.UTF_8))
                dto.files
            }
        }.getOrNull()
    }

    suspend fun loadBinaryBaselineHashes(
        filesDir: File,
        projectId: String
    ): Map<String, String> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val (safeId, file) = resolveConfinedBaselineFile(filesDir, projectId)
            mutexForProject(safeId).withLock {
                if (!file.exists()) return@withLock emptyMap()
                val dto = json.decodeFromString<BaselineSnapshotDto>(file.readText(StandardCharsets.UTF_8))
                dto.binaryFileHashes
            }
        }.getOrDefault(emptyMap())
    }

    suspend fun deleteBaseline(
        context: Context,
        projectId: String
    ) = deleteBaseline(
        filesDir = context.applicationContext.filesDir,
        projectId = projectId
    )

    suspend fun deleteBaseline(
        filesDir: File,
        projectId: String
    ) = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val safeId = sanitizeProjectId(projectId)
            val baseDir = File(filesDir, BASELINES_DIR_NAME).canonicalFile
            if (!baseDir.exists()) return@suspendRunCatching
            val file = File(baseDir, "$safeId.json").canonicalFile
            val basePrefix = baseDir.path.trimEnd(File.separatorChar) + File.separator
            require(file.path.startsWith(basePrefix)) {
                "Baseline file path escapes confinement directory"
            }
            mutexForProject(safeId).withLock {
                if (file.exists()) {
                    file.delete()
                }
            }
        }
    }

    /**
     * Pure line-level diff comparator computing 1-based [addedLines] and [modifiedLines]
     * between [baselineContent] and [currentContent].
     * - When [baselineContent] / [baselineText] is `null` (newly created file), marks non-empty lines as added.
     * - Uses 64-bit `Long` cell multiplication (`oldLines.size.toLong() * newLines.size.toLong()`)
     *   to prevent 32-bit `Int` overflow OOM on large files.
     */
    fun computeLineDiff(
        baselineContent: String? = null,
        currentContent: String = UNSET_SENTINEL,
        baselineText: String? = baselineContent,
        currentText: String = UNSET_SENTINEL
    ): GitLineDiffSummary {
        val effectiveBaseline = baselineText ?: baselineContent
        val effectiveCurrent = when {
            currentText != UNSET_SENTINEL -> currentText
            currentContent != UNSET_SENTINEL -> currentContent
            else -> ""
        }

        if (effectiveBaseline == null) {
            if (effectiveCurrent.isEmpty()) return GitLineDiffSummary()
            val newLines = effectiveCurrent.replace("\r\n", "\n").split('\n')
            return GitLineDiffSummary(
                addedLines = (1..newLines.size).toSet(),
                modifiedLines = emptySet()
            )
        }

        if (effectiveBaseline == effectiveCurrent) {
            return GitLineDiffSummary()
        }

        val oldLines = effectiveBaseline.replace("\r\n", "\n").split('\n')
        val newLines = effectiveCurrent.replace("\r\n", "\n").split('\n')

        // Fast LCS table on bounded line counts using 64-bit Long product to prevent Int overflow;
        // fallback to positional line comparison on huge files.
        if (oldLines.size.toLong() * newLines.size.toLong() > MAX_LCS_CELLS) {
            val added = mutableSetOf<Int>()
            val modified = mutableSetOf<Int>()
            for (i in newLines.indices) {
                if (i >= oldLines.size) {
                    added += (i + 1)
                } else if (newLines[i] != oldLines[i]) {
                    modified += (i + 1)
                }
            }
            return GitLineDiffSummary(addedLines = added, modifiedLines = modified)
        }

        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    1 + dp[i + 1][j + 1]
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val added = mutableSetOf<Int>()
        val modified = mutableSetOf<Int>()
        var i = 0
        var j = 0
        var pendingRemoved = 0

        while (i < m && j < n) {
            if (oldLines[i] == newLines[j]) {
                pendingRemoved = 0
                i++
                j++
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                pendingRemoved++
                i++
            } else {
                if (pendingRemoved > 0) {
                    modified += (j + 1)
                    pendingRemoved--
                } else {
                    added += (j + 1)
                }
                j++
            }
        }
        while (i < m) {
            pendingRemoved++
            i++
        }
        while (j < n) {
            if (pendingRemoved > 0) {
                modified += (j + 1)
                pendingRemoved--
            } else {
                added += (j + 1)
            }
            j++
        }

        return GitLineDiffSummary(addedLines = added, modifiedLines = modified)
    }

    /**
     * Pure working-tree comparator between the last-synced [baselineFiles] snapshot and current
     * workspace [currentFiles]. Produces real Added (`A`), Modified (`M`), and Deleted (`D`)
     * entries sorted deterministically by path.
     */
    fun computeWorkingTreeChanges(
        baselineFiles: Map<String, String>?,
        currentFiles: Map<String, String>
    ): List<WorkingTreeFileChange> {
        val normalizedCurrent = currentFiles.entries.associate { (k, v) ->
            k.replace('\\', '/').trimStart('/') to v
        }.filterKeys { it.isNotEmpty() && !it.startsWith(".git/") && it != ".git" }

        if (baselineFiles == null) {
            return normalizedCurrent.entries
                .sortedBy { it.key.lowercase(Locale.US) }
                .map { (path, content) ->
                    WorkingTreeFileChange(
                        relativePath = path,
                        kind = WorkingTreeChangeKind.ADDED,
                        beforeText = "",
                        afterText = content
                    )
                }
        }

        val normalizedBaseline = baselineFiles.entries.associate { (k, v) ->
            k.replace('\\', '/').trimStart('/') to v
        }.filterKeys { it.isNotEmpty() && !it.startsWith(".git/") && it != ".git" }

        val changes = mutableListOf<WorkingTreeFileChange>()
        val allPaths = (normalizedBaseline.keys + normalizedCurrent.keys)
            .sortedBy { it.lowercase(Locale.US) }

        for (path in allPaths) {
            val baseText = normalizedBaseline[path]
            val curText = normalizedCurrent[path]
            when {
                baseText == null && curText != null -> {
                    changes += WorkingTreeFileChange(
                        relativePath = path,
                        kind = WorkingTreeChangeKind.ADDED,
                        beforeText = "",
                        afterText = curText
                    )
                }
                baseText != null && curText == null -> {
                    changes += WorkingTreeFileChange(
                        relativePath = path,
                        kind = WorkingTreeChangeKind.DELETED,
                        beforeText = baseText,
                        afterText = ""
                    )
                }
                baseText != null && curText != null && baseText != curText -> {
                    changes += WorkingTreeFileChange(
                        relativePath = path,
                        kind = WorkingTreeChangeKind.MODIFIED,
                        beforeText = baseText,
                        afterText = curText
                    )
                }
            }
        }
        return changes
    }

    /**
     * Computes the canonical Git blob SHA-1 (`sha1("blob <len>\0<bytes>")`) so local workspace
     * files can be compared directly against remote GitHub Git Tree blob SHAs.
     */
    fun computeGitBlobSha1(bytes: ByteArray): String {
        val header = "blob ${bytes.size}\u0000".toByteArray(StandardCharsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update(header)
        digest.update(bytes)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun computeBinarySha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
