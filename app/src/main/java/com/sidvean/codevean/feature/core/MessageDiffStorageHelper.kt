package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.local.MessageDiffEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
private data class PersistedWriteDiffLineDto(
    val kind: String,
    val text: String,
    val oldLine: Int? = null,
    val newLine: Int? = null
)

@Serializable
private data class PersistedWriteApprovalPayloadDto(
    val fileName: String = "",
    val shortSummary: String = "",
    val hunkLabel: String = "Hunk 1 of 1",
    val beforeLines: List<String> = emptyList(),
    val proposedLines: List<String> = emptyList(),
    val unifiedLines: List<PersistedWriteDiffLineDto> = emptyList(),
    val originalContent: String = "",
    val proposedContent: String = "",
    val originalHash: String = "",
    val originalFileExisted: Boolean = true,
    val explanation: String = "",
    val conflictMessage: String? = null
)

/**
 * Serializes [WriteApprovalData] into Room `message_diffs` rows while spilling payloads larger
 * than 64 KB to `filesDir/diffs/<diffId>.patch` to avoid Android's 2 MB CursorWindow limit
 * (`SQLiteBlobTooBigException`). Enforces canonical-path confinement inside the diffs directory.
 */
object MessageDiffStorageHelper {

    const val INLINE_MAX_BYTES: Int = 64 * 1024
    const val DIFFS_DIR_NAME: String = "diffs"

    private val SAFE_ID_REGEX = Regex("[^A-Za-z0-9._-]")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun toEntity(
        messageId: String,
        data: WriteApprovalData,
        filesDir: File,
        toolCallId: String? = null
    ): MessageDiffEntity {
        val addedLines = data.unifiedLines.count { it.kind == DiffLineKind.ADDED }
        val removedLines = data.unifiedLines.count { it.kind == DiffLineKind.REMOVED }
        val payloadDto = PersistedWriteApprovalPayloadDto(
            fileName = data.fileName,
            shortSummary = data.shortSummary,
            hunkLabel = data.hunkLabel,
            beforeLines = data.beforeLines,
            proposedLines = data.proposedLines,
            unifiedLines = data.unifiedLines.map { line ->
                PersistedWriteDiffLineDto(
                    kind = line.kind.name,
                    text = line.text,
                    oldLine = line.oldLineNumber,
                    newLine = line.newLineNumber
                )
            },
            originalContent = data.originalContent,
            proposedContent = data.proposedContent,
            originalHash = data.originalHash,
            originalFileExisted = data.originalFileExisted,
            explanation = data.explanation,
            conflictMessage = data.conflictMessage
        )
        val encoded = json.encodeToString(payloadDto)
        val encodedBytes = encoded.toByteArray(Charsets.UTF_8)

        val inlineContent: String?
        val spilledFilePath: String?
        if (encodedBytes.size <= INLINE_MAX_BYTES) {
            inlineContent = encoded
            spilledFilePath = null
        } else {
            val diffsDir = File(filesDir, DIFFS_DIR_NAME).apply { mkdirs() }
            val safeName = data.id.replace(SAFE_ID_REGEX, "_").take(120).ifEmpty { "diff" } + ".patch"
            val target = resolveConfinedPatchFile(diffsDir, safeName)
            target.writeBytes(encodedBytes)
            inlineContent = null
            spilledFilePath = "$DIFFS_DIR_NAME/$safeName"
        }

        return MessageDiffEntity(
            diffId = data.id,
            messageId = messageId,
            filePath = data.filePath,
            toolCallId = toolCallId,
            addedLines = addedLines,
            removedLines = removedLines,
            status = data.status.name,
            diffContent = inlineContent,
            diffFilePath = spilledFilePath
        )
    }

    fun fromEntity(
        entity: MessageDiffEntity,
        filesDir: File
    ): WriteApprovalData {
        val rawJson = entity.diffContent?.takeIf { it.isNotBlank() }
            ?: entity.diffFilePath?.takeIf { it.isNotBlank() }?.let { relPath ->
                readSpilledPayload(filesDir, relPath)
            }
        val payload = rawJson?.let { raw ->
            runCatching { json.decodeFromString<PersistedWriteApprovalPayloadDto>(raw) }.getOrNull()
        }
        val parsedStatus = runCatching { WriteGateStatus.valueOf(entity.status) }
            .getOrDefault(WriteGateStatus.ACCEPTED)
        val lines = payload?.unifiedLines?.map { dto ->
            val kind = runCatching { DiffLineKind.valueOf(dto.kind) }
                .getOrDefault(DiffLineKind.CONTEXT)
            DiffLine(
                kind = kind,
                text = dto.text,
                oldLineNumber = dto.oldLine,
                newLineNumber = dto.newLine
            )
        }.orEmpty()
        val resolvedFileName = payload?.fileName?.takeIf { it.isNotBlank() }
            ?: entity.filePath.substringAfterLast('/')

        return WriteApprovalData(
            id = entity.diffId,
            filePath = entity.filePath,
            fileName = resolvedFileName,
            shortSummary = payload?.shortSummary.orEmpty().ifBlank {
                if (payload?.originalFileExisted == false) "Created $resolvedFileName"
                else "Updated $resolvedFileName"
            },
            hunkLabel = payload?.hunkLabel.orEmpty().ifBlank { "Hunk 1 of 1" },
            beforeLines = payload?.beforeLines.orEmpty(),
            proposedLines = payload?.proposedLines.orEmpty(),
            unifiedLines = lines,
            originalContent = payload?.originalContent.orEmpty(),
            proposedContent = payload?.proposedContent.orEmpty(),
            originalHash = payload?.originalHash.orEmpty(),
            originalFileExisted = payload?.originalFileExisted ?: true,
            explanation = payload?.explanation.orEmpty(),
            status = parsedStatus,
            conflictMessage = payload?.conflictMessage,
            isExpandedInline = false
        )
    }

    private fun readSpilledPayload(filesDir: File, relativePath: String): String? {
        return runCatching {
            val diffsDir = File(filesDir, DIFFS_DIR_NAME)
            val fileName = relativePath.removePrefix("$DIFFS_DIR_NAME/").trimStart('/')
            val target = resolveConfinedPatchFile(diffsDir, fileName)
            if (target.exists() && target.isFile) target.readText(Charsets.UTF_8) else null
        }.getOrNull()
    }

    private fun resolveConfinedPatchFile(diffsDir: File, fileName: String): File {
        val canonicalRoot = diffsDir.canonicalFile
        val candidate = File(canonicalRoot, fileName).canonicalFile
        val rootPath = canonicalRoot.path
        val candidatePath = candidate.path
        require(candidatePath.startsWith("$rootPath${File.separator}") || candidatePath == rootPath) {
            "Patch path escapes diffs directory"
        }
        return candidate
    }
}
