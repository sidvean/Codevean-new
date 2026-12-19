package com.sidvean.codevean.feature.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
private data class PersistedDiffLineDto(
    val kind: String,
    val text: String,
    val oldLine: Int? = null,
    val newLine: Int? = null
)

@Serializable
private data class PersistedTraceStepDto(
    val type: String,
    val path: String = "",
    val secondaryPath: String = "",
    val lineCount: Int = 0,
    val count: Int = 0,
    val added: Int = 0,
    val removed: Int = 0,
    val command: String = "",
    val success: Boolean = true,
    val query: String = "",
    val isCreated: Boolean = false,
    val writeGateId: String? = null,
    val diffLines: List<PersistedDiffLineDto> = emptyList(),
    val matchedPaths: List<String> = emptyList()
)

@Serializable
private data class PersistedAttachmentDto(
    val id: String,
    val kind: String,
    val displayName: String,
    val subtitle: String? = null,
    val mimeType: String? = null
)

/**
 * Clean isolated JSON serializer for persisting Core AI reasoning trace steps and attachment
 * badges inside Room `chat_messages` without storing heavyweight binary base64 blobs in SQLite.
 */
object CoreTraceSerializer {

    private const val MAX_PERSISTED_DIFF_LINES = 140

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun encodeTraceSteps(steps: List<AgentTraceStep>): String? {
        if (steps.isEmpty()) return null
        val dtos = steps.map { step ->
            when (step) {
                is AgentTraceStep.ReadFile -> PersistedTraceStepDto(
                    type = "read_file",
                    path = step.path,
                    lineCount = step.lineCount
                )
                is AgentTraceStep.ListFiles -> PersistedTraceStepDto(
                    type = "list_files",
                    path = step.path,
                    count = step.count
                )
                is AgentTraceStep.ProposedEdit -> PersistedTraceStepDto(
                    type = "proposed_edit",
                    path = step.path,
                    added = step.added,
                    removed = step.removed,
                    success = step.applied,
                    isCreated = step.isCreated,
                    writeGateId = step.writeGateId,
                    diffLines = step.unifiedLines.take(MAX_PERSISTED_DIFF_LINES).map { line ->
                        PersistedDiffLineDto(
                            kind = line.kind.name,
                            text = line.text,
                            oldLine = line.oldLineNumber,
                            newLine = line.newLineNumber
                        )
                    }
                )
                is AgentTraceStep.ExecutedCommand -> PersistedTraceStepDto(
                    type = "executed_command",
                    command = step.cmd,
                    success = step.success
                )
                is AgentTraceStep.SearchedFiles -> PersistedTraceStepDto(
                    type = "searched_files",
                    query = step.query,
                    count = step.matchCount,
                    matchedPaths = step.matchedPaths
                )
                is AgentTraceStep.FileOperation -> PersistedTraceStepDto(
                    type = "file_operation",
                    path = step.path,
                    secondaryPath = step.actionLabel,
                    success = step.success
                )
                is AgentTraceStep.MemoryUpdated -> PersistedTraceStepDto(
                    type = "memory_updated",
                    path = step.summary,
                    secondaryPath = step.actionLabel,
                    success = step.success
                )
            }
        }
        return runCatching { json.encodeToString(dtos) }.getOrNull()
    }

    fun decodeTraceSteps(raw: String?): List<AgentTraceStep> {
        if (raw.isNullOrBlank()) return emptyList()
        val dtos = runCatching { json.decodeFromString<List<PersistedTraceStepDto>>(raw) }
            .getOrDefault(emptyList())
        return dtos.mapNotNull { dto ->
            when (dto.type) {
                "read_file" -> AgentTraceStep.ReadFile(path = dto.path, lineCount = dto.lineCount)
                "list_files" -> AgentTraceStep.ListFiles(path = dto.path, count = dto.count)
                "proposed_edit" -> AgentTraceStep.ProposedEdit(
                    path = dto.path,
                    added = dto.added,
                    removed = dto.removed,
                    applied = dto.success,
                    isCreated = dto.isCreated,
                    writeGateId = dto.writeGateId,
                    unifiedLines = dto.diffLines.map { lineDto ->
                        val kind = runCatching { DiffLineKind.valueOf(lineDto.kind) }
                            .getOrDefault(DiffLineKind.CONTEXT)
                        DiffLine(
                            kind = kind,
                            text = lineDto.text,
                            oldLineNumber = lineDto.oldLine,
                            newLineNumber = lineDto.newLine
                        )
                    }
                )
                "executed_command" -> AgentTraceStep.ExecutedCommand(
                    cmd = dto.command,
                    success = dto.success
                )
                "searched_files" -> AgentTraceStep.SearchedFiles(
                    query = dto.query,
                    matchCount = dto.count,
                    matchedPaths = dto.matchedPaths
                )
                "file_operation" -> AgentTraceStep.FileOperation(
                    actionLabel = dto.secondaryPath.ifBlank { "Updated" },
                    path = dto.path,
                    success = dto.success
                )
                "memory_updated" -> AgentTraceStep.MemoryUpdated(
                    actionLabel = dto.secondaryPath.ifBlank { "Saved to memory" },
                    summary = dto.path,
                    success = dto.success
                )
                else -> null
            }
        }
    }

    fun encodeAttachments(attachments: List<ComposerAttachment>): String? {
        if (attachments.isEmpty()) return null
        val dtos = attachments.map { item ->
            PersistedAttachmentDto(
                id = item.id,
                kind = item.kind.name,
                displayName = item.displayName,
                subtitle = item.subtitle,
                mimeType = item.mimeType ?: item.inlineDataMimeType
            )
        }
        return runCatching { json.encodeToString(dtos) }.getOrNull()
    }

    fun decodeAttachments(raw: String?): List<ComposerAttachment> {
        if (raw.isNullOrBlank()) return emptyList()
        val dtos = runCatching { json.decodeFromString<List<PersistedAttachmentDto>>(raw) }
            .getOrDefault(emptyList())
        return dtos.map { dto ->
            val kind = runCatching { CoreAttachmentKind.valueOf(dto.kind) }
                .getOrDefault(CoreAttachmentKind.FILE)
            ComposerAttachment(
                id = dto.id,
                kind = kind,
                displayName = dto.displayName,
                subtitle = dto.subtitle,
                mimeType = dto.mimeType,
                inlineDataMimeType = dto.mimeType
            )
        }
    }

    fun encodeAttachmentBadges(badges: List<String>): String? {
        if (badges.isEmpty()) return null
        return runCatching { json.encodeToString(badges) }.getOrNull()
    }

    fun decodeAttachmentBadges(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }
}
