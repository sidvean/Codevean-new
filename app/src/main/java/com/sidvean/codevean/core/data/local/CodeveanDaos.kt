package com.sidvean.codevean.core.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {

    @Query("SELECT * FROM projects ORDER BY last_opened_at DESC, created_at DESC, rowid DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects ORDER BY last_opened_at DESC, created_at DESC, rowid DESC LIMIT 1")
    fun observeRecent(): Flow<ProjectEntity?>

    @Query(
        """
        SELECT * FROM projects
        WHERE name LIKE '%' || :escapedQuery || '%' ESCAPE '\'
           OR branch LIKE '%' || :escapedQuery || '%' ESCAPE '\'
           OR COALESCE(remote_slug, '') LIKE '%' || :escapedQuery || '%' ESCAPE '\'
           OR template_id LIKE '%' || :escapedQuery || '%' ESCAPE '\'
        ORDER BY last_opened_at DESC, created_at DESC, rowid DESC
        """
    )
    fun searchByNameEscaped(escapedQuery: String): Flow<List<ProjectEntity>>

    fun searchByName(query: String): Flow<List<ProjectEntity>> =
        searchByNameEscaped(escapeLikeWildcards(query))

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProjectEntity?

    @Upsert
    suspend fun insert(project: ProjectEntity)

    @Query("UPDATE projects SET last_opened_at = :timestamp WHERE id = :id")
    suspend fun updateLastOpened(id: String, timestamp: Long)

    @Query("UPDATE projects SET name = :name WHERE id = :id")
    suspend fun updateName(id: String, name: String)

    @Query("UPDATE projects SET branch = :branch WHERE id = :id")
    suspend fun updateBranch(id: String, branch: String)

    @Query("UPDATE projects SET remote_slug = :remoteSlug, source = :source, branch = :branch WHERE id = :id")
    suspend fun updateRemoteLink(id: String, remoteSlug: String, source: String, branch: String)

    @Delete
    suspend fun delete(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteById(id: String)

    companion object {
        fun escapeLikeWildcards(raw: String): String =
            raw.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")
    }
}

@Dao
interface ChatSessionDao {

    @Query("SELECT * FROM chat_sessions WHERE project_id = :projectId ORDER BY updated_at DESC, created_at DESC, rowid DESC")
    fun observeByProject(projectId: String): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getById(sessionId: String): ChatSessionEntity?

    @Upsert
    suspend fun insert(session: ChatSessionEntity)

    @Query("UPDATE chat_sessions SET updated_at = :timestamp WHERE id = :sessionId")
    suspend fun touch(sessionId: String, timestamp: Long)

    @Query("UPDATE chat_sessions SET title = :title, model_id = :modelId, updated_at = :timestamp WHERE id = :sessionId")
    suspend fun updateMetadata(sessionId: String, title: String, modelId: String, timestamp: Long)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteById(sessionId: String)
}

data class SessionTokenSum(
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    @ColumnInfo(name = "total_tokens")
    val totalTokens: Int
)

@Dao
interface ChatMessageDao {

    @Query("SELECT * FROM chat_messages WHERE session_id = :sessionId ORDER BY created_at ASC, rowid ASC")
    fun observeBySession(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE session_id = :sessionId ORDER BY created_at ASC, rowid ASC")
    suspend fun getBySessionOnce(sessionId: String): List<ChatMessageEntity>

    @androidx.room.Transaction
    @Query("SELECT * FROM chat_messages WHERE session_id = :sessionId ORDER BY created_at ASC, rowid ASC")
    fun observeWithDiffsBySession(sessionId: String): Flow<List<ChatMessageWithDiffs>>

    @androidx.room.Transaction
    @Query("SELECT * FROM chat_messages WHERE session_id = :sessionId ORDER BY created_at ASC, rowid ASC")
    suspend fun getWithDiffsBySessionOnce(sessionId: String): List<ChatMessageWithDiffs>

    @Query("SELECT COALESCE(SUM(token_count), 0) FROM chat_messages WHERE session_id = :sessionId")
    suspend fun sumTokensBySession(sessionId: String): Int

    @Query(
        """
        SELECT m.session_id AS session_id, COALESCE(SUM(m.token_count), 0) AS total_tokens
        FROM chat_messages m
        INNER JOIN chat_sessions s ON s.id = m.session_id
        WHERE s.project_id = :projectId
        GROUP BY m.session_id
        """
    )
    suspend fun sumTokensByProject(projectId: String): List<SessionTokenSum>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages WHERE id = :messageId")
    suspend fun deleteById(messageId: String)

    @Query("DELETE FROM chat_messages WHERE session_id = :sessionId")
    suspend fun clearSession(sessionId: String)
}

@Dao
interface MessageDiffDao {

    @Query("SELECT * FROM message_diffs WHERE message_id = :messageId ORDER BY rowid ASC")
    suspend fun getByMessageId(messageId: String): List<MessageDiffEntity>

    @Query("SELECT * FROM message_diffs WHERE diff_id = :diffId LIMIT 1")
    suspend fun getById(diffId: String): MessageDiffEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(diff: MessageDiffEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(diffs: List<MessageDiffEntity>)

    @Query("UPDATE message_diffs SET status = :status WHERE diff_id = :diffId")
    suspend fun updateStatus(diffId: String, status: String)

    @Query("DELETE FROM message_diffs WHERE message_id = :messageId")
    suspend fun deleteByMessageId(messageId: String)
}

@Dao
interface IssueDao {

    @Query("SELECT * FROM issues WHERE project_id = :projectId ORDER BY is_done ASC, updated_at DESC")
    fun observeByProject(projectId: String): Flow<List<IssueEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(issue: IssueEntity)

    @Query("UPDATE issues SET is_done = :isDone, updated_at = :updatedAt WHERE id = :issueId")
    suspend fun setDone(issueId: String, isDone: Boolean, updatedAt: Long)

    @Query("DELETE FROM issues WHERE id = :issueId")
    suspend fun deleteById(issueId: String)
}

@Dao
interface TerminalCommandDao {

    @Query("SELECT * FROM terminal_commands WHERE project_id = :projectId ORDER BY executed_at DESC LIMIT 40")
    fun observeByProject(projectId: String): Flow<List<TerminalCommandEntity>>

    @Query("SELECT * FROM terminal_commands WHERE project_id = :projectId AND is_preset = 0 ORDER BY executed_at DESC LIMIT 20")
    fun observeRecentByProject(projectId: String): Flow<List<TerminalCommandEntity>>

    @Query("SELECT * FROM terminal_commands WHERE (project_id = :projectId OR project_id = '*') AND is_preset = 1 ORDER BY executed_at ASC")
    fun observePresetsForProject(projectId: String): Flow<List<TerminalCommandEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(command: TerminalCommandEntity)

    @Query(
        """
        DELETE FROM terminal_commands
        WHERE project_id = :projectId
          AND is_preset = 0
          AND id NOT IN (
              SELECT id FROM terminal_commands
              WHERE project_id = :projectId AND is_preset = 0
              ORDER BY executed_at DESC
              LIMIT 20
          )
        """
    )
    suspend fun pruneOldNonPinned(projectId: String)

    @Query("DELETE FROM terminal_commands WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM terminal_commands WHERE project_id = :projectId")
    suspend fun deleteByProject(projectId: String)
}

@Dao
interface WorkspaceCheckpointDao {

    @Query("SELECT * FROM workspace_checkpoints WHERE project_id = :projectId ORDER BY created_at DESC")
    fun observeByProject(projectId: String): Flow<List<WorkspaceCheckpointEntity>>

    @Query("SELECT * FROM workspace_checkpoints WHERE project_id = :projectId ORDER BY created_at DESC")
    suspend fun getByProjectOnce(projectId: String): List<WorkspaceCheckpointEntity>

    @Query("SELECT * FROM workspace_checkpoints WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): WorkspaceCheckpointEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(checkpoint: WorkspaceCheckpointEntity)

    @Query("DELETE FROM workspace_checkpoints WHERE id = :id")
    suspend fun deleteById(id: String)
}
