package com.sidvean.codevean.core.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(
    tableName = "projects",
    indices = [
        Index(value = ["last_opened_at"]),
        Index(value = ["name"]),
        Index(value = ["workspace_path"], unique = true)
    ]
)
data class ProjectEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    @ColumnInfo(name = "template_id")
    val templateId: String,
    val source: String,
    val branch: String,
    @ColumnInfo(name = "remote_slug")
    val remoteSlug: String? = null,
    @ColumnInfo(name = "workspace_path")
    val workspacePath: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "last_opened_at")
    val lastOpenedAt: Long,
    @ColumnInfo(name = "is_offline_ready")
    val isOfflineReady: Boolean = true,
    @ColumnInfo(name = "git_status_symbol")
    val gitStatusSymbol: String? = null
) {
    val localPath: String
        get() = workspacePath
}

@Entity(
    tableName = "chat_sessions",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["project_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["project_id"]),
        Index(value = ["updated_at"])
    ]
)
data class ChatSessionEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "project_id")
    val projectId: String,
    val title: String,
    @ColumnInfo(name = "model_id")
    val modelId: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["session_id"]),
        Index(value = ["created_at"])
    ]
)
data class ChatMessageEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    val role: String,
    val content: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "token_count")
    val tokenCount: Int = 0,
    @ColumnInfo(name = "thought_text")
    val thoughtText: String? = null,
    @ColumnInfo(name = "thinking_duration_ms", defaultValue = "0")
    val thinkingDurationMs: Long = 0L,
    @ColumnInfo(name = "worked_duration_ms", defaultValue = "0")
    val workedDurationMs: Long = 0L,
    @ColumnInfo(name = "trace_steps_json")
    val traceStepsJson: String? = null,
    @ColumnInfo(name = "attachments_json")
    val attachmentsJson: String? = null
)

@Entity(
    tableName = "issues",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["project_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["project_id"]),
        Index(value = ["is_done"])
    ]
)
data class IssueEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "project_id")
    val projectId: String,
    val title: String,
    @ColumnInfo(name = "file_path")
    val filePath: String? = null,
    @ColumnInfo(name = "line_number")
    val lineNumber: Int? = null,
    val milestone: String? = null,
    @ColumnInfo(name = "is_done")
    val isDone: Boolean = false,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long
)

@Entity(
    tableName = "terminal_commands",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["project_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["project_id"]),
        Index(value = ["is_preset"]),
        Index(value = ["executed_at"])
    ]
)
data class TerminalCommandEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "project_id")
    val projectId: String,
    val command: String,
    val label: String? = null,
    @ColumnInfo(name = "is_preset")
    val isPreset: Boolean = false,
    @ColumnInfo(name = "executed_at")
    val executedAt: Long
) {
    val isPinned: Boolean
        get() = isPreset
}

@Entity(
    tableName = "workspace_checkpoints",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["project_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["project_id"]),
        Index(value = ["created_at"])
    ]
)
data class WorkspaceCheckpointEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "project_id")
    val projectId: String,
    val label: String,
    @ColumnInfo(name = "touched_files_json")
    val touchedFilesJson: String,
    @ColumnInfo(name = "snapshot_path")
    val snapshotPath: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)

@Entity(
    tableName = "message_diffs",
    foreignKeys = [
        ForeignKey(
            entity = ChatMessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["message_id"])
    ]
)
data class MessageDiffEntity(
    @PrimaryKey
    @ColumnInfo(name = "diff_id")
    val diffId: String,
    @ColumnInfo(name = "message_id")
    val messageId: String,
    @ColumnInfo(name = "file_path")
    val filePath: String,
    @ColumnInfo(name = "tool_call_id")
    val toolCallId: String? = null,
    @ColumnInfo(name = "added_lines")
    val addedLines: Int = 0,
    @ColumnInfo(name = "removed_lines")
    val removedLines: Int = 0,
    val status: String,
    @ColumnInfo(name = "diff_content")
    val diffContent: String? = null,
    @ColumnInfo(name = "diff_file_path")
    val diffFilePath: String? = null
)

data class ChatMessageWithDiffs(
    @Embedded
    val message: ChatMessageEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "message_id"
    )
    val diffs: List<MessageDiffEntity> = emptyList()
)
