package com.example.core.data.workspace

import android.content.Context
import com.example.core.data.local.WorkspaceCheckpointDao
import com.example.core.data.local.WorkspaceCheckpointEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID

data class WorkspaceCheckpointItem(
    val id: String,
    val projectId: String,
    val label: String,
    val touchedFiles: List<String>,
    val createdAt: Long
)

@Serializable
private data class CheckpointSnapshotPayload(
    val entries: List<CheckpointFileEntry>
)

@Serializable
private data class CheckpointFileEntry(
    val relativePath: String,
    val existedBefore: Boolean,
    val previousContent: String? = null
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
    private val json = Json { ignoreUnknownKeys = true }

    fun observeCheckpoints(projectId: String): Flow<List<WorkspaceCheckpointItem>> =
        checkpointDao.observeByProject(projectId).map { list ->
            list.map { entity -> entity.toDomain() }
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
        runCatching {
            val sourcePaths = if (targetPaths.isNotEmpty()) targetPaths else relativePaths
            val cleanPaths = sourcePaths
                .map { it.trim().replace('\\', '/').trimStart('/') }
                .filter { it.isNotEmpty() }
                .distinct()
            require(cleanPaths.isNotEmpty()) { "At least one path is required for a checkpoint." }

            val entries = cleanPaths.map { relPath ->
                val target = workspaceFileManager.resolveConfinedFile(workspacePath, relPath)
                if (target.exists() && target.isFile) {
                    CheckpointFileEntry(
                        relativePath = relPath,
                        existedBefore = true,
                        previousContent = target.readText(StandardCharsets.UTF_8)
                    )
                } else {
                    CheckpointFileEntry(
                        relativePath = relPath,
                        existedBefore = false,
                        previousContent = null
                    )
                }
            }

            val checkpointId = "chk_${UUID.randomUUID().toString().take(10)}"
            val projectDir = File(snapshotsRoot, projectId).apply { mkdirs() }
            val snapshotFile = File(projectDir, "$checkpointId.json")
            snapshotFile.writeText(
                json.encodeToString(CheckpointSnapshotPayload(entries = entries)),
                StandardCharsets.UTF_8
            )

            val now = System.currentTimeMillis()
            val entity = WorkspaceCheckpointEntity(
                id = checkpointId,
                projectId = projectId,
                label = label.trim().ifBlank { "Before AI edit" },
                touchedFilesJson = json.encodeToString(cleanPaths),
                snapshotPath = snapshotFile.absolutePath,
                createdAt = now
            )
            checkpointDao.insert(entity)
            pruneOverflowCheckpoints(projectId)
            entity.toDomain()
        }
    }

    /**
     * Restores the saved pre-edit state of all files in [checkpointId] back onto disk and returns
     * the list of restored relative paths so Weave can reload open tabs immediately.
     */
    suspend fun restoreCheckpoint(
        checkpointId: String,
        workspacePath: String
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val entity = checkpointDao.getById(checkpointId)
                ?: error("Checkpoint no longer exists.")
            val snapshotFile = File(entity.snapshotPath)
            if (!snapshotFile.exists()) {
                error("Checkpoint snapshot file is missing on disk.")
            }

            val payload = json.decodeFromString<CheckpointSnapshotPayload>(
                snapshotFile.readText(StandardCharsets.UTF_8)
            )
            val affectedPaths = mutableListOf<String>()

            payload.entries.forEach { entry ->
                val target = workspaceFileManager.resolveConfinedFile(workspacePath, entry.relativePath)
                if (entry.existedBefore) {
                    target.parentFile?.mkdirs()
                    target.writeText(entry.previousContent.orEmpty(), StandardCharsets.UTF_8)
                } else if (target.exists()) {
                    target.delete()
                }
                affectedPaths += entry.relativePath
            }
            affectedPaths
        }
    }

    suspend fun deleteCheckpoint(checkpointId: String) = withContext(Dispatchers.IO) {
        runCatching {
            val entity = checkpointDao.getById(checkpointId)
            entity?.snapshotPath?.let { File(it).delete() }
            checkpointDao.deleteById(checkpointId)
        }
    }

    private suspend fun pruneOverflowCheckpoints(projectId: String) {
        val all = checkpointDao.getByProjectOnce(projectId)
        if (all.size <= MAX_CHECKPOINTS_PER_PROJECT) return
        all.drop(MAX_CHECKPOINTS_PER_PROJECT).forEach { stale ->
            runCatching { File(stale.snapshotPath).delete() }
            checkpointDao.deleteById(stale.id)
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
    }
}
