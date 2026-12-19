package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.di.WorkspaceFileChangeEvent
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.projects.ProjectsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates interactive Write & Execute approval gates, suspending deferreds for
 * active `AgentEngine` turns as well as post-pause/Review-mode fallback resolution.
 */
internal class CoreGateCoordinator(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<CoreUiState>,
    private val projectsRepository: ProjectsRepository,
    private val workspaceFileManager: WorkspaceFileManager,
    private val workspaceCheckpointManager: WorkspaceCheckpointManager,
    private val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent>,
    private val onDiffStatusUpdated: ((diffId: String, status: WriteGateStatus) -> Unit)? = null
) {
    val sessionAllowedCommands: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val pendingWriteDeferreds = ConcurrentHashMap<String, CompletableDeferred<WriteGateDecision>>()
    private val pendingExecuteDeferreds = ConcurrentHashMap<String, CompletableDeferred<ExecuteGateDecision>>()
    private val resolvingWriteGateIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val resolvingExecuteGateIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun toggleInlineDiffExpanded(writeGateId: String) {
        updateWriteApprovalById(writeGateId) { current ->
            current.copy(isExpandedInline = !current.isExpandedInline)
        }
    }

    fun acceptWriteApproval(writeGateId: String, editedProposedLines: List<String>? = null) {
        if (!resolvingWriteGateIds.add(writeGateId)) return
        val overrideContent = editedProposedLines?.joinToString("\n")
        val deferred = pendingWriteDeferreds.remove(writeGateId)
        if (deferred != null) {
            if (!deferred.complete(WriteGateDecision.Accept(overrideContent))) {
                resolvingWriteGateIds.remove(writeGateId)
            }
            return
        }

        // Direct fallback if user accepts a pending write gate after stream paused or from Review/Learn
        val gate = findWriteApproval(writeGateId)
        if (gate == null || gate.status != WriteGateStatus.PENDING) {
            resolvingWriteGateIds.remove(writeGateId)
            return
        }
        val workspacePath = uiState.value.activeWorkspacePath
        if (workspacePath == null) {
            resolvingWriteGateIds.remove(writeGateId)
            return
        }
        scope.launch {
            try {
                val projectId = uiState.value.activeWorkspaceId
                if (writeGateId.startsWith("write_replace_") || writeGateId.startsWith("write_issue_")) {
                    val errMsg = if (writeGateId.startsWith("write_replace_")) {
                        "This workspace replace action can only be applied while its Core session is active. Re-run your prompt to apply it."
                    } else {
                        "This issue tracker update can only be applied while its Core session is active. Re-run your prompt to apply it."
                    }
                    markWriteConflict(writeGateId, errMsg)
                    return@launch
                }

                if (writeGateId.startsWith("write_del_")) {
                    handleFallbackDelete(writeGateId, gate, workspacePath, projectId)
                    return@launch
                }

                if (writeGateId.startsWith("write_ren_")) {
                    handleFallbackRename(writeGateId, gate, overrideContent, workspacePath, projectId)
                    return@launch
                }

                if (writeGateId.startsWith("write_proj_ren_")) {
                    handleFallbackProjectRename(writeGateId, gate, overrideContent, projectId)
                    return@launch
                }

                if (writeGateId.startsWith("write_mkdir_")) {
                    handleFallbackMkdir(writeGateId, gate, overrideContent, workspacePath)
                    return@launch
                }

                if (writeGateId.startsWith("write_chk_restore_")) {
                    handleFallbackCheckpointRestore(writeGateId, gate, workspacePath, projectId)
                    return@launch
                }

                val targetFile = withContext(Dispatchers.IO) {
                    suspendRunCatching {
                        workspaceFileManager.resolveConfinedFile(workspacePath, gate.filePath)
                    }.getOrNull()
                }
                if (targetFile == null) {
                    markWriteConflict(
                        writeGateId,
                        "Could not resolve target path '${gate.filePath}' inside the active workspace."
                    )
                    return@launch
                }

                val finalContent = overrideContent ?: gate.proposedContent
                if (!projectId.isNullOrBlank()) {
                    suspendRunCatching {
                        workspaceCheckpointManager.captureBeforeMutation(
                            projectId = projectId,
                            workspacePath = workspacePath,
                            relativePaths = listOf(gate.filePath),
                            label = "Core edit: ${gate.fileName}"
                        )
                    }
                }
                when (
                    val result = UnifiedDiffEngine.applyPatchSafely(
                        file = targetFile,
                        expectedOriginalHash = gate.originalHash,
                        proposedContent = finalContent,
                        expectedExisted = gate.originalFileExisted
                    )
                ) {
                    is PatchApplyResult.Applied -> {
                        val recomputed = UnifiedDiffEngine.generateDiff(gate.originalContent, finalContent)
                        updateWriteApprovalById(writeGateId) { current ->
                            current.copy(
                                proposedContent = finalContent,
                                beforeLines = recomputed.beforeLines,
                                proposedLines = recomputed.proposedLines,
                                unifiedLines = recomputed.unifiedLines,
                                status = WriteGateStatus.ACCEPTED,
                                conflictMessage = null
                            )
                        }
                        workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, gate.filePath))
                        uiState.update { it.copy(statusMessage = "Patched ${gate.fileName} (${result.bytesWritten} bytes).") }
                    }
                    is PatchApplyResult.Conflict -> {
                        markWriteConflict(writeGateId, result.message)
                    }
                    is PatchApplyResult.Failure -> {
                        markWriteConflict(writeGateId, result.message)
                    }
                }
            } finally {
                resolvingWriteGateIds.remove(writeGateId)
            }
        }
    }

    private suspend fun handleFallbackDelete(
        writeGateId: String,
        gate: WriteApprovalData,
        workspacePath: String,
        projectId: String?
    ) {
        val targetFile = withContext(Dispatchers.IO) {
            suspendRunCatching { workspaceFileManager.resolveConfinedFile(workspacePath, gate.filePath) }.getOrNull()
        }
        if (targetFile == null) {
            markWriteConflict(
                writeGateId,
                "Could not resolve target path '${gate.filePath}' inside the active workspace."
            )
            return
        }
        if (gate.originalHash.isNotEmpty() && targetFile.exists() && targetFile.isFile) {
            val diskHash = withContext(Dispatchers.IO) { UnifiedDiffEngine.sha256Hex(targetFile) }
            if (diskHash != gate.originalHash) {
                markWriteConflict(
                    writeGateId,
                    "File '${gate.filePath}' changed on disk since deletion was proposed."
                )
                return
            }
        }
        if (!projectId.isNullOrBlank()) {
            suspendRunCatching {
                workspaceCheckpointManager.captureBeforeMutation(
                    projectId = projectId,
                    workspacePath = workspacePath,
                    relativePaths = listOf(gate.filePath),
                    label = "Core delete: ${gate.fileName}"
                )
            }
        }
        val deleted = withContext(Dispatchers.IO) {
            suspendRunCatching { workspaceFileManager.deleteWorkspaceEntry(workspacePath, gate.filePath) }.isSuccess
        }
        if (deleted) {
            updateWriteApprovalById(writeGateId) { current ->
                current.copy(status = WriteGateStatus.ACCEPTED, conflictMessage = null)
            }
            workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, gate.filePath))
            uiState.update { it.copy(statusMessage = "Deleted ${gate.fileName}.") }
        } else {
            markWriteConflict(writeGateId, "Failed to delete '${gate.filePath}'.")
        }
    }

    private suspend fun handleFallbackRename(
        writeGateId: String,
        gate: WriteApprovalData,
        overrideContent: String?,
        workspacePath: String,
        projectId: String?
    ) {
        val oldPath = gate.originalContent
        val newPath = overrideContent ?: gate.proposedContent
        val renameResult = withContext(Dispatchers.IO) {
            suspendRunCatching {
                val sourceFile = workspaceFileManager.resolveConfinedFile(workspacePath, oldPath)
                val destFile = workspaceFileManager.resolveConfinedFile(workspacePath, newPath)
                require(sourceFile.exists()) { "Source '$oldPath' does not exist." }
                require(!destFile.exists()) { "Destination '$newPath' already exists." }
                if (!projectId.isNullOrBlank()) {
                    workspaceCheckpointManager.captureBeforeMutation(
                        projectId = projectId,
                        workspacePath = workspacePath,
                        relativePaths = listOf(oldPath, newPath),
                        label = "Core rename: ${oldPath.substringAfterLast('/')} -> ${newPath.substringAfterLast('/')}"
                    )
                }
                destFile.parentFile?.mkdirs()
                check(sourceFile.renameTo(destFile)) { "Could not rename '$oldPath' to '$newPath'." }
            }
        }
        renameResult.onSuccess {
            updateWriteApprovalById(writeGateId) { current ->
                current.copy(
                    proposedContent = newPath,
                    status = WriteGateStatus.ACCEPTED,
                    conflictMessage = null
                )
            }
            workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, newPath))
            uiState.update { it.copy(statusMessage = "Renamed to $newPath.") }
        }.onFailure { err ->
            markWriteConflict(writeGateId, err.message ?: "Rename failed.")
        }
    }

    private suspend fun handleFallbackProjectRename(
        writeGateId: String,
        gate: WriteApprovalData,
        overrideContent: String?,
        projectId: String?
    ) {
        val newName = (overrideContent ?: gate.proposedContent).trim()
        if (projectId.isNullOrBlank() || newName.isEmpty()) {
            markWriteConflict(writeGateId, "Cannot rename project: missing active project or name.")
            return
        }
        val renameResult = suspendRunCatching {
            projectsRepository.renameProject(projectId, newName)
        }
        renameResult.onSuccess {
            updateWriteApprovalById(writeGateId) { current ->
                current.copy(
                    proposedContent = newName,
                    status = WriteGateStatus.ACCEPTED,
                    conflictMessage = null
                )
            }
            uiState.update {
                it.copy(
                    workspaceName = newName,
                    workspacePathLabel = "~/${newName.replace(" ", "")}",
                    statusMessage = "Renamed project to '$newName'."
                )
            }
        }.onFailure { err ->
            markWriteConflict(writeGateId, err.message ?: "Project rename failed.")
        }
    }

    private suspend fun handleFallbackMkdir(
        writeGateId: String,
        gate: WriteApprovalData,
        overrideContent: String?,
        workspacePath: String
    ) {
        val folderPath = (overrideContent ?: gate.proposedContent).trim().replace('\\', '/').trim('/')
        val mkdirResult = suspendRunCatching {
            workspaceFileManager.createWorkspaceFolder(workspacePath, folderPath)
        }
        mkdirResult.onSuccess { created ->
            updateWriteApprovalById(writeGateId) { current ->
                current.copy(
                    proposedContent = created.relativePath,
                    status = WriteGateStatus.ACCEPTED,
                    conflictMessage = null
                )
            }
            workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, created.relativePath))
            uiState.update { it.copy(statusMessage = "Created folder ${created.relativePath}/.") }
        }.onFailure { err ->
            markWriteConflict(writeGateId, err.message ?: "Failed to create folder '$folderPath'.")
        }
    }

    private suspend fun handleFallbackCheckpointRestore(
        writeGateId: String,
        gate: WriteApprovalData,
        workspacePath: String,
        projectId: String?
    ) {
        val checkpointId = gate.originalContent.trim()
        if (projectId.isNullOrBlank() || checkpointId.isEmpty()) {
            markWriteConflict(writeGateId, "Cannot restore checkpoint: missing active project or checkpoint ID.")
            return
        }
        val restoreResult = workspaceCheckpointManager.restoreCheckpoint(
            checkpointId = checkpointId,
            workspacePath = workspacePath,
            projectId = projectId
        )
        restoreResult.onSuccess { restoredPaths ->
            restoredPaths.forEach { relPath ->
                workspaceFileChanges.tryEmit(WorkspaceFileChangeEvent(workspacePath, relPath))
            }
            updateWriteApprovalById(writeGateId) { current ->
                current.copy(status = WriteGateStatus.ACCEPTED, conflictMessage = null)
            }
            uiState.update {
                it.copy(statusMessage = "Restored ${restoredPaths.size} file(s) from checkpoint.")
            }
        }.onFailure { err ->
            markWriteConflict(writeGateId, err.message ?: "Failed to restore checkpoint.")
        }
    }

    private fun markWriteConflict(writeGateId: String, errMsg: String) {
        updateWriteApprovalById(writeGateId) { current ->
            current.copy(
                status = WriteGateStatus.CONFLICT,
                conflictMessage = errMsg,
                isExpandedInline = true
            )
        }
        uiState.update { it.copy(statusMessage = errMsg) }
    }

    fun rejectWriteApproval(writeGateId: String) {
        if (!resolvingWriteGateIds.add(writeGateId)) return
        val deferred = pendingWriteDeferreds.remove(writeGateId)
        if (deferred != null) {
            if (!deferred.complete(WriteGateDecision.Reject)) {
                resolvingWriteGateIds.remove(writeGateId)
            }
            return
        }
        try {
            val gate = findWriteApproval(writeGateId) ?: return
            if (gate.status != WriteGateStatus.PENDING) return
            // Strictly no-op on disk: update gate UI status only without writing or broadcasting file changes.
            updateWriteApprovalById(writeGateId) { current ->
                current.copy(status = WriteGateStatus.REJECTED, conflictMessage = null)
            }
            uiState.update { it.copy(statusMessage = "Rejected proposed edit. File left unchanged on disk.") }
        } finally {
            resolvingWriteGateIds.remove(writeGateId)
        }
    }

    fun approveExecuteCommand(executeGateId: String, allowForSession: Boolean) {
        val currentGate = findExecuteApproval(executeGateId)
        if (currentGate != null && currentGate.status != ExecuteGateStatus.PENDING) return
        if (!resolvingExecuteGateIds.add(executeGateId)) return
        val decision = if (allowForSession) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            ExecuteGateDecision.RUN_ONCE
        }
        val deferred = pendingExecuteDeferreds.remove(executeGateId)
        if (deferred != null) {
            updateExecuteApprovalById(executeGateId) { gate ->
                if (gate.status == ExecuteGateStatus.PENDING) {
                    gate.copy(status = ExecuteGateStatus.RUNNING)
                } else {
                    gate
                }
            }
            if (!deferred.complete(decision)) {
                resolvingExecuteGateIds.remove(executeGateId)
            }
            return
        }
        try {
            val status = if (allowForSession) {
                ExecuteGateStatus.ALLOWED_FOR_SESSION
            } else {
                ExecuteGateStatus.RAN_ONCE
            }
            updateExecuteApprovalById(executeGateId) { gate ->
                if (gate.status != ExecuteGateStatus.PENDING) return@updateExecuteApprovalById gate
                if (allowForSession && gate.command.isNotBlank()) {
                    sessionAllowedCommands += gate.command
                }
                gate.copy(
                    status = status,
                    commandOutput = "Command approved (${gate.command}). Run it via Termux or GitHub Codespaces in Tools."
                )
            }
        } finally {
            resolvingExecuteGateIds.remove(executeGateId)
        }
    }

    fun denyExecuteCommand(executeGateId: String) {
        val currentGate = findExecuteApproval(executeGateId)
        if (currentGate != null && currentGate.status != ExecuteGateStatus.PENDING) return
        if (!resolvingExecuteGateIds.add(executeGateId)) return
        val deferred = pendingExecuteDeferreds.remove(executeGateId)
        if (deferred != null) {
            if (!deferred.complete(ExecuteGateDecision.DENY)) {
                resolvingExecuteGateIds.remove(executeGateId)
            }
            return
        }
        try {
            updateExecuteApprovalById(executeGateId) { gate ->
                if (gate.status != ExecuteGateStatus.PENDING) return@updateExecuteApprovalById gate
                gate.copy(
                    status = ExecuteGateStatus.DENIED,
                    commandOutput = "Execution denied by user."
                )
            }
            uiState.update { it.copy(statusMessage = "Blocked shell command execution.") }
        } finally {
            resolvingExecuteGateIds.remove(executeGateId)
        }
    }

    suspend fun awaitWriteApproval(
        assistantMsgId: String,
        writeApproval: WriteApprovalData
    ): WriteGateDecision {
        val deferred = CompletableDeferred<WriteGateDecision>()
        pendingWriteDeferreds[writeApproval.id] = deferred
        attachWriteApprovalToMessage(assistantMsgId, writeApproval)
        uiState.update { it.copy(activeReviewWriteId = writeApproval.id) }
        return try {
            deferred.await()
        } finally {
            pendingWriteDeferreds.remove(writeApproval.id)
        }
    }

    fun onWriteResolved(
        writeGateId: String,
        status: WriteGateStatus,
        updatedProposedContent: String?,
        message: String,
        isCurrentStream: Boolean
    ) {
        resolvingWriteGateIds.remove(writeGateId)
        if (!isCurrentStream) return
        updateWriteApprovalById(writeGateId) { current ->
            val conflictMsg = if (status == WriteGateStatus.CONFLICT) message else null
            val expandCard = if (status == WriteGateStatus.CONFLICT) true else current.isExpandedInline
            if (updatedProposedContent != null && updatedProposedContent != current.proposedContent) {
                val recomputed = UnifiedDiffEngine.generateDiff(
                    current.originalContent,
                    updatedProposedContent
                )
                current.copy(
                    proposedContent = updatedProposedContent,
                    beforeLines = recomputed.beforeLines,
                    proposedLines = recomputed.proposedLines,
                    unifiedLines = recomputed.unifiedLines,
                    status = status,
                    conflictMessage = conflictMsg,
                    isExpandedInline = expandCard
                )
            } else {
                current.copy(
                    status = status,
                    conflictMessage = conflictMsg,
                    isExpandedInline = expandCard
                )
            }
        }
        uiState.update { it.copy(statusMessage = message) }
    }

    suspend fun awaitExecuteApproval(
        assistantMsgId: String,
        executeApproval: ExecuteApprovalData
    ): ExecuteGateDecision {
        val deferred = CompletableDeferred<ExecuteGateDecision>()
        pendingExecuteDeferreds[executeApproval.id] = deferred
        attachExecuteApprovalToMessage(assistantMsgId, executeApproval)
        return try {
            deferred.await()
        } finally {
            pendingExecuteDeferreds.remove(executeApproval.id)
        }
    }

    fun onExecuteResolved(
        executeGateId: String,
        status: ExecuteGateStatus,
        outputMessage: String,
        isCurrentStream: Boolean
    ) {
        resolvingExecuteGateIds.remove(executeGateId)
        if (!isCurrentStream) return
        updateExecuteApprovalById(executeGateId) { current ->
            current.copy(status = status, commandOutput = outputMessage)
        }
        uiState.update { it.copy(statusMessage = outputMessage) }
    }

    fun attachWriteApprovalToMessage(
        messageId: String,
        writeApproval: WriteApprovalData
    ) {
        uiState.update { state ->
            val updated = state.activeMessages.map { msg ->
                if (msg.id == messageId) {
                    val existingList = msg.allWriteApprovals.filterNot { it.id == writeApproval.id }
                    val combined = existingList + writeApproval
                    msg.copy(
                        writeApproval = writeApproval,
                        writeApprovals = combined,
                        traceSteps = enrichTraceStepsWithWriteApproval(msg.traceSteps, writeApproval)
                    )
                } else {
                    msg
                }
            }
            state.copy(activeMessages = updated)
        }
    }

    fun findWriteApproval(writeGateId: String): WriteApprovalData? =
        uiState.value.customReviewWriteApproval?.takeIf { it.id == writeGateId }
            ?: uiState.value.activeMessages.firstNotNullOfOrNull { msg ->
                msg.allWriteApprovals.firstOrNull { it.id == writeGateId }
            }

    fun cancelAndClearPendingGateDeferreds() {
        pendingWriteDeferreds.values.forEach { it.cancel() }
        pendingWriteDeferreds.clear()
        pendingExecuteDeferreds.values.forEach { it.cancel() }
        pendingExecuteDeferreds.clear()
        resolvingWriteGateIds.clear()
        resolvingExecuteGateIds.clear()
    }

    fun clearSessionAllowedCommands() {
        sessionAllowedCommands.clear()
    }

    fun addTestPendingWriteDeferred(gateId: String) {
        pendingWriteDeferreds[gateId] = CompletableDeferred()
    }

    fun addTestPendingExecuteDeferred(gateId: String) {
        pendingExecuteDeferreds[gateId] = CompletableDeferred()
    }

    fun hasPendingGateDeferreds(): Boolean =
        pendingWriteDeferreds.isNotEmpty() || pendingExecuteDeferreds.isNotEmpty()

    private fun enrichTraceStepsWithWriteApproval(
        steps: List<AgentTraceStep>,
        writeApproval: WriteApprovalData
    ): List<AgentTraceStep> {
        if (steps.isEmpty()) return steps
        val targetIdx = steps.indexOfLast { step ->
            step is AgentTraceStep.ProposedEdit &&
                (step.writeGateId == writeApproval.id ||
                    step.path.equals(writeApproval.filePath, ignoreCase = true) ||
                    step.path.substringAfterLast('/').equals(writeApproval.fileName, ignoreCase = true))
        }
        if (targetIdx < 0) return steps
        val target = steps[targetIdx] as AgentTraceStep.ProposedEdit
        val enriched = target.copy(
            applied = writeApproval.status == WriteGateStatus.ACCEPTED,
            isCreated = !writeApproval.originalFileExisted,
            writeGateId = writeApproval.id,
            unifiedLines = writeApproval.unifiedLines
        )
        return steps.toMutableList().also { it[targetIdx] = enriched }
    }

    private fun attachExecuteApprovalToMessage(
        messageId: String,
        executeApproval: ExecuteApprovalData
    ) {
        uiState.update { state ->
            val updated = mutableListOf<CoreMessage>()
            for (msg in state.activeMessages) {
                if (msg.id == messageId) {
                    val existing = msg.executeApproval
                    if (existing != null && existing.id != executeApproval.id) {
                        updated += CoreMessage(
                            id = "${msg.id}_exec_${existing.id}",
                            role = CoreMessageRole.ASSISTANT,
                            text = "",
                            timestampLabel = msg.timestampLabel,
                            executeApproval = existing,
                            isStreaming = false
                        )
                    }
                    updated += msg.copy(executeApproval = executeApproval)
                } else {
                    updated += msg
                }
            }
            state.copy(activeMessages = updated)
        }
    }

    private fun updateWriteApprovalById(
        writeGateId: String,
        transform: (WriteApprovalData) -> WriteApprovalData
    ) {
        var newPersistedStatus: WriteGateStatus? = null
        uiState.update { state ->
            val updatedCustom = state.customReviewWriteApproval?.let { custom ->
                if (custom.id == writeGateId) {
                    transform(custom).also { if (it.status != custom.status) newPersistedStatus = it.status }
                } else {
                    custom
                }
            }
            state.copy(
                customReviewWriteApproval = updatedCustom,
                activeMessages = state.activeMessages.map { msg ->
                    val list = msg.allWriteApprovals
                    if (list.any { it.id == writeGateId }) {
                        var changedGate: WriteApprovalData? = null
                        val nextList = list.map { gate ->
                            if (gate.id == writeGateId) {
                                transform(gate).also { next ->
                                    changedGate = next
                                    if (next.status != gate.status) {
                                        newPersistedStatus = next.status
                                    }
                                }
                            } else {
                                gate
                            }
                        }
                        val nextPrimary = changedGate?.let { updated ->
                            if (msg.writeApproval?.id == updated.id) updated else msg.writeApproval
                        } ?: msg.writeApproval
                        msg.copy(
                            writeApproval = nextPrimary,
                            writeApprovals = nextList,
                            traceSteps = changedGate?.let {
                                enrichTraceStepsWithWriteApproval(msg.traceSteps, it)
                            } ?: msg.traceSteps
                        )
                    } else {
                        msg
                    }
                }
            )
        }
        newPersistedStatus?.let { status ->
            onDiffStatusUpdated?.invoke(writeGateId, status)
        }
    }

    private fun updateExecuteApprovalById(
        executeGateId: String,
        transform: (ExecuteApprovalData) -> ExecuteApprovalData
    ) {
        uiState.update { state ->
            state.copy(
                activeMessages = state.activeMessages.map { msg ->
                    val gate = msg.executeApproval
                    if (gate != null && gate.id == executeGateId) {
                        msg.copy(executeApproval = transform(gate))
                    } else {
                        msg
                    }
                }
            )
        }
    }

    private fun findExecuteApproval(executeGateId: String): ExecuteApprovalData? =
        uiState.value.activeMessages.firstNotNullOfOrNull { msg ->
            msg.executeApproval?.takeIf { it.id == executeGateId }
        }
}
