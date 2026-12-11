package com.sidvean.codevean.core.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ProjectEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        IssueEntity::class,
        TerminalCommandEntity::class,
        WorkspaceCheckpointEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class CodeveanDatabase : RoomDatabase() {

    abstract fun projectDao(): ProjectDao
    abstract fun chatSessionDao(): ChatSessionDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun issueDao(): IssueDao
    abstract fun terminalCommandDao(): TerminalCommandDao
    abstract fun workspaceCheckpointDao(): WorkspaceCheckpointDao

    companion object {
        private const val DATABASE_NAME = "codevean.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    DELETE FROM `projects`
                    WHERE `rowid` NOT IN (
                        SELECT MAX(`rowid`) FROM `projects` GROUP BY `workspace_path`
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_projects_workspace_path` ON `projects` (`workspace_path`)")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `thought_text` TEXT")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `thinking_duration_ms` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `trace_steps_json` TEXT")
                db.execSQL("ALTER TABLE `chat_messages` ADD COLUMN `attachments_json` TEXT")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `terminal_commands` (
                        `id` TEXT NOT NULL,
                        `project_id` TEXT NOT NULL,
                        `command` TEXT NOT NULL,
                        `label` TEXT,
                        `is_preset` INTEGER NOT NULL,
                        `executed_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_terminal_commands_project_id` ON `terminal_commands` (`project_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_terminal_commands_is_preset` ON `terminal_commands` (`is_preset`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_terminal_commands_executed_at` ON `terminal_commands` (`executed_at`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `workspace_checkpoints` (
                        `id` TEXT NOT NULL,
                        `project_id` TEXT NOT NULL,
                        `label` TEXT NOT NULL,
                        `touched_files_json` TEXT NOT NULL,
                        `snapshot_path` TEXT NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_workspace_checkpoints_project_id` ON `workspace_checkpoints` (`project_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_workspace_checkpoints_created_at` ON `workspace_checkpoints` (`created_at`)")
            }
        }

        /**
         * Non-destructive migration from v2 (pre-Phase 1 identity hash `b98d5bdc927d49b4de60529cdd669491`
         * or post-Phase 1 v2) to v3:
         * - Deduplicates any duplicate `workspace_path` rows in `projects` and ensures the unique index
         *   `index_projects_workspace_path` exists.
         * - Rebuilds `chat_messages` so `thinking_duration_ms` has the exact `DEFAULT 0` column metadata
         *   expected by Room's schema validator while preserving all existing messages.
         * - Ensures `terminal_commands` and `workspace_checkpoints` tables and indices exist.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    DELETE FROM `projects`
                    WHERE `rowid` NOT IN (
                        SELECT MAX(`rowid`) FROM `projects` GROUP BY `workspace_path`
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_projects_last_opened_at` ON `projects` (`last_opened_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_projects_name` ON `projects` (`name`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_projects_workspace_path` ON `projects` (`workspace_path`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `chat_messages_new` (
                        `id` TEXT NOT NULL,
                        `session_id` TEXT NOT NULL,
                        `role` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        `token_count` INTEGER NOT NULL,
                        `thought_text` TEXT,
                        `thinking_duration_ms` INTEGER NOT NULL DEFAULT 0,
                        `trace_steps_json` TEXT,
                        `attachments_json` TEXT,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`session_id`) REFERENCES `chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `chat_messages_new` (
                        `id`, `session_id`, `role`, `content`, `created_at`, `token_count`,
                        `thought_text`, `thinking_duration_ms`, `trace_steps_json`, `attachments_json`
                    )
                    SELECT
                        `id`, `session_id`, `role`, `content`, `created_at`, `token_count`,
                        `thought_text`, COALESCE(`thinking_duration_ms`, 0), `trace_steps_json`, `attachments_json`
                    FROM `chat_messages`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `chat_messages`")
                db.execSQL("ALTER TABLE `chat_messages_new` RENAME TO `chat_messages`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_session_id` ON `chat_messages` (`session_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_created_at` ON `chat_messages` (`created_at`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `terminal_commands` (
                        `id` TEXT NOT NULL,
                        `project_id` TEXT NOT NULL,
                        `command` TEXT NOT NULL,
                        `label` TEXT,
                        `is_preset` INTEGER NOT NULL,
                        `executed_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_terminal_commands_project_id` ON `terminal_commands` (`project_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_terminal_commands_is_preset` ON `terminal_commands` (`is_preset`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_terminal_commands_executed_at` ON `terminal_commands` (`executed_at`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `workspace_checkpoints` (
                        `id` TEXT NOT NULL,
                        `project_id` TEXT NOT NULL,
                        `label` TEXT NOT NULL,
                        `touched_files_json` TEXT NOT NULL,
                        `snapshot_path` TEXT NOT NULL,
                        `created_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_workspace_checkpoints_project_id` ON `workspace_checkpoints` (`project_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_workspace_checkpoints_created_at` ON `workspace_checkpoints` (`created_at`)")
            }
        }

        fun create(context: Context): CodeveanDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                CodeveanDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}
