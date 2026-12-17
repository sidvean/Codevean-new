package com.sidvean.codevean.feature.core.engine

import com.sidvean.codevean.core.data.memory.MemoryMutationResult
import com.sidvean.codevean.core.data.memory.UserMemoryStore
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.core.AgentGateCallbacks
import com.sidvean.codevean.feature.core.AgentTraceStep
import com.sidvean.codevean.feature.core.DiffLine
import com.sidvean.codevean.feature.core.DiffLineKind
import com.sidvean.codevean.feature.core.WriteApprovalData
import com.sidvean.codevean.feature.core.WriteGateDecision
import com.sidvean.codevean.feature.core.WriteGateStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Handles workspace checkpoints and Core user memory mutations for [AgentEngine].
 */
internal class AgentCheckpointAndMemoryTools(
    private val workspaceCheckpointManager: WorkspaceCheckpointManager? = null,
    private val userMemoryStore: UserMemoryStore? = null
) {

    suspend fun handleListCheckpoints(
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

    suspend fun handleRestoreCheckpoint(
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

    suspend fun handleSaveUserMemory(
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

    suspend fun handleDeleteUserMemory(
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
}
