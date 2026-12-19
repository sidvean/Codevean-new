package com.sidvean.codevean.core.data.workspace

import android.content.Context
import com.sidvean.codevean.core.data.local.WorkspaceCheckpointDao
import com.sidvean.codevean.core.data.local.WorkspaceCheckpointEntity
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class WorkspaceCheckpointItem(
    val id: String,
    val projectId: String,
    val label: String,
    val touchedFiles: List<String>,
    val createdAt: Long,
    val skippedFilesWarning: String? = null
)

@Serializable
internal data class CheckpointSnapshotPayload(
    val entries: List<CheckpointFileEntry>
)

@Serializable
internal data class CheckpointFileEntry(
    val relativePath: String,
    val existedBefore: Boolean,
    val previousContent: String? = null,
    val previousBytesBase64: String? = null
)

/**
 * Automatic pre-AI edit workspace checkpoint manager ("Time Machine").
 * Captures compact file-delta snapshots right before Core mutates workspace files on disk,
 * automatically retains the last 10 checkpoints per project, and supports 1-tap rollback.
 */
class WorkspaceCheckpointManager(
    context: Context,
    private val checkpointDao: WorkspaceCheckpointDao,
    private val workspaceFileManager: WorkspaceFileManager
) {
    private val snapshotsRoot = File(context.applicationContext.filesDir, "codevean_checkpoints")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val projectLocks = ConcurrentHashMap<String, Mutex>()
    private val activeTurnCheckpointIds = ConcurrentHashMap<String, String>()
    private val pinnedCheckpointIds = ConcurrentHashMap<String, MutableSet<String>>()

    private fun mutexForProject(projectId: String): Mutex {
        val safeId = sanitizeProjectId(projectId)
        return projectLocks.computeIfAbsent(safeId) { Mutex() }
    }

    fun observeCheckpoints(projectId: String): Flow<List<WorkspaceCheckpointItem>> =
        checkpointDao.observeByProject(projectId).map { list ->
            list.map { entity -> entity.toDomain() }
        }

    suspend fun listCheckpoints(projectId: String): List<WorkspaceCheckpointItem> =
        withContext(Dispatchers.IO) {
            checkpointDao.getByProjectOnce(projectId).map { entity -> entity.toDomain() }
        }

    internal fun sanitizeProjectId(rawProjectId: String): String {
        val cleaned = rawProjectId.trim().replace(Regex("[^A-Za-z0-9_-]"), "_")
        require(cleaned.isNotEmpty() && cleaned != "." && cleaned != "..") {
            "Invalid projectId for checkpoint."
        }
        return cleaned.take(120)
    }

    private fun resolveConfinedProjectSnapshotDir(projectId: String): File {
        val safeProjectId = sanitizeProjectId(projectId)
        val canonicalRoot = snapshotsRoot.canonicalFile
        if (!canonicalRoot.exists() && !canonicalRoot.mkdirs() && !canonicalRoot.isDirectory) {
            error("Unable to create checkpoints root directory.")
        }
        val projectDir = File(canonicalRoot, safeProjectId).canonicalFile
        val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separator
        require(projectDir.path.startsWith(rootPrefix)) {
            "Checkpoint directory escapes confinement root."
        }
        if (!projectDir.exists() && !projectDir.mkdirs() && !projectDir.isDirectory) {
            error("Unable to create project checkpoint directory.")
        }
        return projectDir
    }

    /**
     * Captures prior state for [relativePaths] right before Core writes, renames, or deletes files,
     * then prunes checkpoints beyond [MAX_CHECKPOINTS_PER_PROJECT] (10).
     */
    suspend fun captureBeforeMutation(
        projectId: String,
        workspacePath: String,
        label: String,
        relativePaths: List<String> = emptyList(),
        targetPaths: List<String> = relativePaths
    ): Result<WorkspaceCheckpointItem> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(projectId.isNotBlank()) { "Project ID is required for a checkpoint." }
            val sourcePaths = if (targetPaths.isNotEmpty()) targetPaths else relativePaths
            val cleanPaths = sourcePaths
                .map { it.trim().replace('\\', '/').trimStart('/') }
                .filter { it.isNotEmpty() }
                .distinct()
            require(cleanPaths.isNotEmpty()) { "At least one path is required for a checkpoint." }

            mutexForProject(projectId).withLock {
                var totalCapturedBytes = 0L
                val entries = mutableListOf<CheckpointFileEntry>()
                val skippedMessages = mutableListOf<String>()
                for (relPath in cleanPaths) {
                    val target = workspaceFileManager.resolveConfinedFile(workspacePath, relPath)
                    if (target.exists() && target.isFile) {
                        val fileLen = target.length()
                        if (fileLen > MAX_CHECKPOINT_FILE_BYTES) {
                            skippedMessages += "$relPath (${(fileLen / (1024 * 1024)).coerceAtLeast(1)} MB > 2 MB limit)"
                            continue
                        }
                        if (totalCapturedBytes + fileLen > MAX_CHECKPOINT_TOTAL_BYTES) {
                            skippedMessages += "$relPath (checkpoint exceeded 8 MB total cap)"
                            continue
                        }
                        val bytes = readBoundedBytes(target, MAX_CHECKPOINT_FILE_BYTES)
                        totalCapturedBytes += bytes.size
                        entries += CheckpointFileEntry(
                            relativePath = relPath,
                            existedBefore = true,
                            previousContent = null,
                            previousBytesBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        )
                    } else {
                        entries += CheckpointFileEntry(
                            relativePath = relPath,
                            existedBefore = false,
                            previousContent = null,
                            previousBytesBase64 = null
                        )
                    }
                }
                val skipWarning = if (skippedMessages.isNotEmpty()) {
                    "Checkpoint skipped oversized file(s): ${skippedMessages.joinToString(", ")}"
                } else {
                    null
                }

                val checkpointId = "chk_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                val projectDir = resolveConfinedProjectSnapshotDir(projectId)
                val snapshotFile = File(projectDir, "$checkpointId.json").canonicalFile
                val projectPrefix = projectDir.path.trimEnd(File.separatorChar) + File.separator
                require(snapshotFile.path.startsWith(projectPrefix)) {
                    "Snapshot file escapes project checkpoint directory."
                }

                snapshotFile.writeText(
                    json.encodeToString(CheckpointSnapshotPayload(entries = entries)),
                    StandardCharsets.UTF_8
                )

                val capturedPaths = entries.map { it.relativePath }
                val now = System.currentTimeMillis()
                val entity = WorkspaceCheckpointEntity(
                    id = checkpointId,
                    projectId = projectId,
                    label = label.trim().ifBlank { "Before AI edit" },
                    touchedFilesJson = json.encodeToString(capturedPaths),
                    snapshotPath = snapshotFile.absolutePath,
                    createdAt = now
                )
                try {
                    checkpointDao.insert(entity)
                } catch (t: Throwable) {
                    snapshotFile.delete()
                    if (t is CancellationException) throw t
                    throw t
                }
                pruneOverflowCheckpoints(projectId)
                entity.toDomain().copy(skippedFilesWarning = skipWarning)
            }
        }
    }

    /**
     * Coalesces all file mutations within a single agent turn into one immutable pre-turn
     * baseline checkpoint. Newly-touched files are appended once with their pre-mutation bytes;
     * already-captured files keep their original pre-turn snapshot. The baseline checkpoint is
     * pinned and exempt from [MAX_CHECKPOINTS_PER_PROJECT] FIFO eviction until [releaseTurnPin].
     */
    suspend fun captureOrExtendTurnBaseline(
        projectId: String,
        workspacePath: String,
        turnId: String,
        label: String,
        relativePaths: List<String>
    ): Result<WorkspaceCheckpointItem> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            require(projectId.isNotBlank()) { "Project ID is required for a checkpoint." }
            require(turnId.isNotBlank()) { "Turn ID is required for turn-scoped checkpoints." }
            val cleanPaths = relativePaths
                .map { it.trim().replace('\\', '/').trimStart('/') }
                .filter { it.isNotEmpty() }
                .distinct()
            require(cleanPaths.isNotEmpty()) { "At least one path is required for a checkpoint." }

            val turnKey = "${sanitizeProjectId(projectId)}::$turnId"
            mutexForProject(projectId).withLock {
                val existingId = activeTurnCheckpointIds[turnKey]
                val existingEntity = existingId?.let { checkpointDao.getById(it) }
                if (existingEntity == null) {
                    var totalCapturedBytes = 0L
                    val entries = mutableListOf<CheckpointFileEntry>()
                    val skippedMessages = mutableListOf<String>()
                    for (relPath in cleanPaths) {
                        val target = workspaceFileManager.resolveConfinedFile(workspacePath, relPath)
                        if (target.exists() && target.isFile) {
                            val fileLen = target.length()
                            if (fileLen > MAX_CHECKPOINT_FILE_BYTES) {
                                skippedMessages += "$relPath (${(fileLen / (1024 * 1024)).coerceAtLeast(1)} MB > 2 MB limit)"
                                continue
                            }
                            if (totalCapturedBytes + fileLen > MAX_CHECKPOINT_TOTAL_BYTES) {
                                skippedMessages += "$relPath (checkpoint exceeded 8 MB total cap)"
                                continue
                            }
                            val bytes = readBoundedBytes(target, MAX_CHECKPOINT_FILE_BYTES)
                            totalCapturedBytes += bytes.size
                            entries += CheckpointFileEntry(
                                relativePath = relPath,
                                existedBefore = true,
                                previousContent = null,
                                previousBytesBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                            )
                        } else {
                            entries += CheckpointFileEntry(
                                relativePath = relPath,
                                existedBefore = false,
                                previousContent = null,
                                previousBytesBase64 = null
                            )
                        }
                    }
                    val skipWarning = if (skippedMessages.isNotEmpty()) {
                        "Checkpoint skipped oversized file(s): ${skippedMessages.joinToString(", ")}"
                    } else {
                        null
                    }
                    val checkpointId = "chk_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                    val projectDir = resolveConfinedProjectSnapshotDir(projectId)
                    val snapshotFile = File(projectDir, "$checkpointId.json").canonicalFile
                    snapshotFile.writeText(
                        json.encodeToString(CheckpointSnapshotPayload(entries = entries)),
                        StandardCharsets.UTF_8
                    )
                    val capturedPaths = entries.map { it.relativePath }
                    val entity = WorkspaceCheckpointEntity(
                        id = checkpointId,
                        projectId = projectId,
                        label = label.trim().ifBlank { "Before AI turn" },
                        touchedFilesJson = json.encodeToString(capturedPaths),
                        snapshotPath = snapshotFile.absolutePath,
                        createdAt = System.currentTimeMillis()
                    )
                    checkpointDao.insert(entity)
                    activeTurnCheckpointIds[turnKey] = checkpointId
                    pinnedCheckpointIds.computeIfAbsent(sanitizeProjectId(projectId)) {
                        ConcurrentHashMap.newKeySet()
                    }.add(checkpointId)
                    pruneOverflowCheckpoints(projectId)
                    return@withLock entity.toDomain().copy(skippedFilesWarning = skipWarning)
                }

                // Extend existing turn baseline ONLY for newly touched paths.
                val snapshotFile = File(existingEntity.snapshotPath).canonicalFile
                val existingPayload = runCatching {
                    json.decodeFromString<CheckpointSnapshotPayload>(snapshotFile.readText(StandardCharsets.UTF_8))
                }.getOrDefault(CheckpointSnapshotPayload(emptyList()))
                val alreadyCaptured = existingPayload.entries.map { it.relativePath }.toSet()
                val newPaths = cleanPaths.filterNot { it in alreadyCaptured }
                if (newPaths.isEmpty()) {
                    return@withLock existingEntity.toDomain()
                }
                var totalCapturedBytes = existingPayload.entries.sumOf { entry ->
                    entry.previousBytesBase64?.let { (it.length * 3L) / 4L } ?: 0L
                }
                val updatedEntries = existingPayload.entries.toMutableList()
                val skippedMessages = mutableListOf<String>()
                for (relPath in newPaths) {
                    val target = workspaceFileManager.resolveConfinedFile(workspacePath, relPath)
                    if (target.exists() && target.isFile) {
                        val fileLen = target.length()
                        if (fileLen > MAX_CHECKPOINT_FILE_BYTES) {
                            skippedMessages += "$relPath (${(fileLen / (1024 * 1024)).coerceAtLeast(1)} MB > 2 MB limit)"
                            continue
                        }
                        if (totalCapturedBytes + fileLen > MAX_CHECKPOINT_TOTAL_BYTES) {
                            skippedMessages += "$relPath (checkpoint exceeded 8 MB total cap)"
                            continue
                        }
                        val bytes = readBoundedBytes(target, MAX_CHECKPOINT_FILE_BYTES)
                        totalCapturedBytes += bytes.size
                        updatedEntries += CheckpointFileEntry(
                            relativePath = relPath,
                            existedBefore = true,
                            previousContent = null,
                            previousBytesBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        )
                    } else {
                        updatedEntries += CheckpointFileEntry(
                            relativePath = relPath,
                            existedBefore = false,
                            previousContent = null,
                            previousBytesBase64 = null
                        )
                    }
                }
                val skipWarning = if (skippedMessages.isNotEmpty()) {
                    "Checkpoint skipped oversized file(s): ${skippedMessages.joinToString(", ")}"
                } else {
                    null
                }
                snapshotFile.writeText(
                    json.encodeToString(CheckpointSnapshotPayload(entries = updatedEntries)),
                    StandardCharsets.UTF_8
                )
                val updatedPaths = updatedEntries.map { it.relativePath }
                val updatedEntity = existingEntity.copy(
                    touchedFilesJson = json.encodeToString(updatedPaths)
                )
                checkpointDao.insert(updatedEntity)
                updatedEntity.toDomain().copy(skippedFilesWarning = skipWarning)
            }
        }
    }

    suspend fun releaseTurnPin(projectId: String, turnId: String) = withContext(Dispatchers.IO) {
        if (projectId.isBlank() || turnId.isBlank()) return@withContext
        val safeProjectId = sanitizeProjectId(projectId)
        val turnKey = "$safeProjectId::$turnId"
        mutexForProject(projectId).withLock {
            val checkpointId = activeTurnCheckpointIds.remove(turnKey) ?: return@withLock
            pinnedCheckpointIds[safeProjectId]?.remove(checkpointId)
            pruneOverflowCheckpoints(projectId)
        }
    }

    /**
     * Restores the saved pre-edit state of all files in [checkpointId] back onto disk and returns
     * the list of restored relative paths so Weave can reload open tabs immediately.
     */
    suspend fun restoreCheckpoint(
        checkpointId: String,
        workspacePath: String,
        projectId: String? = null
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val initialEntity = checkpointDao.getById(checkpointId)
                ?: error("Checkpoint no longer exists.")
            if (!projectId.isNullOrBlank()) {
                require(initialEntity.projectId == projectId) {
                    "Checkpoint belongs to a different project."
                }
            }

            mutexForProject(initialEntity.projectId).withLock {
                val entity = checkpointDao.getById(checkpointId)
                    ?: error("Checkpoint no longer exists.")
                val canonicalRoot = snapshotsRoot.canonicalFile
                val snapshotFile = File(entity.snapshotPath).canonicalFile
                val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separator
                require(snapshotFile.path.startsWith(rootPrefix)) {
                    "Checkpoint snapshot path escapes confinement root."
                }
                if (!snapshotFile.exists() || !snapshotFile.isFile) {
                    error("Checkpoint snapshot file is missing on disk.")
                }

                val payload = json.decodeFromString<CheckpointSnapshotPayload>(
                    snapshotFile.readText(StandardCharsets.UTF_8)
                )
                val affectedPaths = mutableListOf<String>()

                payload.entries.forEach { entry ->
                    val target = workspaceFileManager.resolveConfinedFile(workspacePath, entry.relativePath)
                    if (entry.existedBefore) {
                        if (target.exists() && target.isDirectory && !target.deleteRecursively()) {
                            error("Unable to replace directory '${entry.relativePath}' during rollback.")
                        }
                        val parent = target.parentFile
                        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                            error("Unable to create parent folder for '${entry.relativePath}'.")
                        }
                        val restoredBytes = when {
                            entry.previousBytesBase64 != null ->
                                Base64.decode(entry.previousBytesBase64, Base64.DEFAULT)
                            entry.previousContent != null ->
                                entry.previousContent.toByteArray(StandardCharsets.UTF_8)
                            else -> ByteArray(0)
                        }
                        FileOutputStream(target).use { fos ->
                            fos.write(restoredBytes)
                        }
                    } else if (target.exists()) {
                        if (!target.deleteRecursively() && target.exists()) {
                            error("Unable to remove newly created path '${entry.relativePath}' during rollback.")
                        }
                    }
                    affectedPaths += entry.relativePath
                }
                affectedPaths
            }
        }
    }

    suspend fun deleteCheckpoint(checkpointId: String) = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val entity = checkpointDao.getById(checkpointId) ?: return@suspendRunCatching
            mutexForProject(entity.projectId).withLock {
                val current = checkpointDao.getById(checkpointId)
                current?.snapshotPath?.let { path ->
                    val file = File(path)
                    if (file.exists()) {
                        file.delete()
                    }
                }
                checkpointDao.deleteById(checkpointId)
            }
        }
    }

    suspend fun deleteProjectCheckpoints(projectId: String) = withContext(Dispatchers.IO) {
        suspendRunCatching {
            mutexForProject(projectId).withLock {
                val safeProjectId = sanitizeProjectId(projectId)
                val canonicalRoot = snapshotsRoot.canonicalFile
                val projectDir = File(canonicalRoot, safeProjectId).canonicalFile
                val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separator
                if (projectDir.path.startsWith(rootPrefix) && projectDir.exists()) {
                    projectDir.deleteRecursively()
                }
            }
        }
    }

    private suspend fun pruneOverflowCheckpoints(projectId: String) {
        val all = checkpointDao.getByProjectOnce(projectId)
        if (all.size <= MAX_CHECKPOINTS_PER_PROJECT) return
        val pinned = pinnedCheckpointIds[sanitizeProjectId(projectId)].orEmpty()
        val candidates = all.filterNot { it.id in pinned }
        val excessCount = all.size - MAX_CHECKPOINTS_PER_PROJECT
        if (excessCount <= 0) return
        // Prune oldest unpinned checkpoints so an active turn's baseline is never evicted.
        candidates.takeLast(excessCount).forEach { stale ->
            runCatching {
                val file = File(stale.snapshotPath)
                if (file.exists()) {
                    file.delete()
                }
            }
            checkpointDao.deleteById(stale.id)
        }
    }

    private fun readBoundedBytes(file: File, maxBytes: Long): ByteArray {
        BufferedInputStream(FileInputStream(file)).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                require(total <= maxBytes) {
                    "File '${file.name}' exceeds ${maxBytes / (1024 * 1024)} MB checkpoint limit."
                }
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }

    private fun WorkspaceCheckpointEntity.toDomain(): WorkspaceCheckpointItem {
        val files = runCatching {
            json.decodeFromString<List<String>>(touchedFilesJson)
        }.getOrDefault(emptyList())
        return WorkspaceCheckpointItem(
            id = id,
            projectId = projectId,
            label = label,
            touchedFiles = files,
            createdAt = createdAt
        )
    }

    companion object {
        const val MAX_CHECKPOINTS_PER_PROJECT = 10
        const val MAX_CHECKPOINT_FILE_BYTES = 2L * 1024L * 1024L // 2 MB per file
        const val MAX_CHECKPOINT_TOTAL_BYTES = 8L * 1024L * 1024L // 8 MB per checkpoint
    }
}
