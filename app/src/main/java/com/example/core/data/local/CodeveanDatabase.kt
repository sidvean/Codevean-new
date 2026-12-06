package com.example.core.data.local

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
    version = 2,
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

        fun create(context: Context): CodeveanDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                CodeveanDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
