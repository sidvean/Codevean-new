package com.sidvean.codevean.core.data.local

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CodeveanDatabaseMigrationTest {

    private lateinit var context: Context
    private val createdDbNames = mutableListOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        createdDbNames.forEach { name -> runCatching { context.deleteDatabase(name) } }
        createdDbNames.clear()
    }

    private fun newDbName(tag: String): String {
        val name = "mig_test_${tag}_${System.nanoTime()}.db"
        createdDbNames += name
        return name
    }

    private fun findSchemaFile(version: Int): File {
        val rel = "schemas/com.sidvean.codevean.core.data.local.CodeveanDatabase/$version.json"
        val candidates = listOf(File(rel), File("app/$rel"))
        return candidates.firstOrNull { it.isFile }
            ?: error("Exported Room schema $version.json not found in ${candidates.map { it.absolutePath }}")
    }

    private fun openSupportDb(
        dbName: String,
        version: Int,
        onCreateSql: (SupportSQLiteDatabase) -> Unit
    ): SupportSQLiteOpenHelper {
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    onCreateSql(db)
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        return FrameworkSQLiteOpenHelperFactory().create(config)
    }

    private fun createTablesFromExportedSchema(db: SupportSQLiteDatabase, version: Int) {
        val root = Json.parseToJsonElement(findSchemaFile(version).readText()).jsonObject
        val database = root["database"]!!.jsonObject
        val entities = database["entities"]!!.jsonArray
        for (entityEl in entities) {
            val entity = entityEl.jsonObject
            val tableName = entity["tableName"]!!.jsonPrimitive.content
            val createSql = entity["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)
            db.execSQL(createSql)
            val indices = entity["indices"]?.jsonArray.orEmpty()
            for (indexEl in indices) {
                val indexSql = indexEl.jsonObject["createSql"]!!.jsonPrimitive.content
                    .replace("\${TABLE_NAME}", tableName)
                db.execSQL(indexSql)
            }
        }
        val setupQueries = database["setupQueries"]?.jsonArray.orEmpty()
        for (q in setupQueries) {
            db.execSQL(q.jsonPrimitive.content)
        }
    }

    private fun readColumnNames(db: SupportSQLiteDatabase, table: String): Set<String> {
        val cols = mutableSetOf<String>()
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) {
                cols += cursor.getString(nameIdx)
            }
        }
        return cols
    }

    private fun buildMigratedRoomDb(dbName: String): CodeveanDatabase =
        Room.databaseBuilder(context, CodeveanDatabase::class.java, dbName)
            .addMigrations(
                CodeveanDatabase.MIGRATION_1_2,
                CodeveanDatabase.MIGRATION_2_3,
                CodeveanDatabase.MIGRATION_3_4,
                CodeveanDatabase.MIGRATION_4_5,
                CodeveanDatabase.MIGRATION_5_6,
                CodeveanDatabase.MIGRATION_6_7,
                CodeveanDatabase.MIGRATION_7_8,
                CodeveanDatabase.MIGRATION_8_9
            )
            .allowMainThreadQueries()
            .build()

    @Test
    fun migration1To8_deduplicatesProjectsRebuildsMessagesAndValidatesSchema() = runBlocking {
        val dbName = newDbName("v1_to_v8")
        openSupportDb(dbName, version = 1) { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `template_id` TEXT NOT NULL, `source` TEXT NOT NULL, `branch` TEXT NOT NULL, `remote_slug` TEXT, `workspace_path` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `last_opened_at` INTEGER NOT NULL, `is_offline_ready` INTEGER NOT NULL, `git_status_symbol` TEXT, PRIMARY KEY(`id`))"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `chat_sessions` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `title` TEXT NOT NULL, `model_id` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_sessions_project_id` ON `chat_sessions` (`project_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_sessions_updated_at` ON `chat_sessions` (`updated_at`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `chat_messages` (`id` TEXT NOT NULL, `session_id` TEXT NOT NULL, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `token_count` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`session_id`) REFERENCES `chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_session_id` ON `chat_messages` (`session_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_created_at` ON `chat_messages` (`created_at`)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `issues` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `title` TEXT NOT NULL, `file_path` TEXT, `line_number` INTEGER, `milestone` TEXT, `is_done` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_issues_project_id` ON `issues` (`project_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_issues_is_done` ON `issues` (`is_done`)")

            // Two projects with duplicate workspace_path; newer rowid ('proj_v1_keep') should survive.
            db.execSQL(
                "INSERT INTO `projects` VALUES ('proj_v1_old', 'OldName', 'C', 'local', 'main', NULL, '/tmp/ws_dup', 10, 10, 1, NULL)"
            )
            db.execSQL(
                "INSERT INTO `projects` VALUES ('proj_v1_keep', 'KeepName', 'C', 'local', 'main', NULL, '/tmp/ws_dup', 20, 30, 1, NULL)"
            )
            db.execSQL(
                "INSERT INTO `chat_sessions` VALUES ('sess_v1', 'proj_v1_keep', 'Debug C', 'gpt-4.1', 100, 200)"
            )
            db.execSQL(
                "INSERT INTO `chat_messages` VALUES ('msg_v1', 'sess_v1', 'user', 'Fix segfault', 150, 12)"
            )
        }.use { helper ->
            helper.writableDatabase.close()
        }

        val roomDb = buildMigratedRoomDb(dbName)
        try {
            val projects = roomDb.projectDao().observeAll().first()
            assertEquals(listOf("proj_v1_keep"), projects.map { it.id })
            val msgs = roomDb.chatMessageDao().getBySessionOnce("sess_v1")
            assertEquals(1, msgs.size)
            assertEquals("Fix segfault", msgs.first().content)
            assertEquals(0L, msgs.first().thinkingDurationMs)
            assertEquals(0L, msgs.first().workedDurationMs)
        } finally {
            roomDb.close()
        }
    }

    @Test
    fun migration2To3_rebuildsChatMessagesDefaultMetadataAndCreatesV3Tables() {
        val dbName = newDbName("v2_to_v3")
        val helper = openSupportDb(dbName, version = 2) { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `template_id` TEXT NOT NULL, `source` TEXT NOT NULL, `branch` TEXT NOT NULL, `remote_slug` TEXT, `workspace_path` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `last_opened_at` INTEGER NOT NULL, `is_offline_ready` INTEGER NOT NULL, `git_status_symbol` TEXT, PRIMARY KEY(`id`))"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `chat_sessions` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `title` TEXT NOT NULL, `model_id` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `chat_messages` (`id` TEXT NOT NULL, `session_id` TEXT NOT NULL, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `token_count` INTEGER NOT NULL, `thought_text` TEXT, `thinking_duration_ms` INTEGER, `trace_steps_json` TEXT, `attachments_json` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`session_id`) REFERENCES `chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            db.execSQL("INSERT INTO `projects` VALUES ('p2', 'P2', 'PYTHON', 'local', 'main', NULL, '/tmp/p2', 1, 2, 1, NULL)")
            db.execSQL("INSERT INTO `chat_sessions` VALUES ('s2', 'p2', 'Help', 'gpt-4o', 1, 2)")
            db.execSQL("INSERT INTO `chat_messages` VALUES ('m2', 's2', 'assistant', 'Done', 3, 5, 'thought', NULL, NULL, NULL)")
        }

        try {
            val db = helper.writableDatabase
            CodeveanDatabase.MIGRATION_2_3.migrate(db)

            val tables = mutableSetOf<String>()
            db.query("SELECT name FROM sqlite_master WHERE type='table'").use { c ->
                while (c.moveToNext()) tables += c.getString(0)
            }
            assertTrue("terminal_commands" in tables)
            assertTrue("workspace_checkpoints" in tables)

            db.query("SELECT thinking_duration_ms, content FROM chat_messages WHERE id = 'm2'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0L, c.getLong(0))
                assertEquals("Done", c.getString(1))
            }
        } finally {
            helper.close()
        }
    }

    @Test
    fun migration3To8_fullChainFromExportedSchema3_preservesDataAndCleansOrphans() = runBlocking {
        val dbName = newDbName("v3_to_v8")
        openSupportDb(dbName, version = 3) { db ->
            createTablesFromExportedSchema(db, 3)

            db.execSQL(
                "INSERT INTO `projects` VALUES ('p1', 'LabOne', 'C', 'local', 'main', NULL, '/tmp/lab1', 100, 200, 1, NULL)"
            )
            db.execSQL(
                "INSERT INTO `chat_sessions` VALUES ('s1', 'p1', 'Session One', 'gpt-4.1', 110, 210)"
            )
            db.execSQL(
                "INSERT INTO `chat_messages` VALUES ('m1', 's1', 'assistant', 'Compiled ok', 120, 42, 'step1', 900, '[]', '[]')"
            )
            db.execSQL(
                "INSERT INTO `issues` VALUES ('iss1', 'p1', 'Add edge tests', 'main.c', 12, 'M1', 0, 130, 131)"
            )
            db.execSQL(
                "INSERT INTO `workspace_checkpoints` VALUES ('cp1', 'p1', 'Initial', '[\"main.c\"]', '/tmp/cp1', 140)"
            )
            db.execSQL(
                "INSERT INTO `terminal_commands` VALUES ('cmd_keep', 'p1', 'clang main.c', 'Build', 1, 150)"
            )
            db.execSQL(
                "INSERT INTO `terminal_commands` VALUES ('cmd_orphan', 'missing_proj', 'rm -rf ?', NULL, 0, 151)"
            )
        }.use { helper ->
            helper.writableDatabase.close()
        }

        val migratedDb = buildMigratedRoomDb(dbName)
        try {
            val projects = migratedDb.projectDao().observeAll().first()
            assertEquals(1, projects.size)
            assertEquals("LabOne", projects.first().name)

            val sessions = migratedDb.chatSessionDao().observeByProject("p1").first()
            assertEquals(listOf("Session One"), sessions.map { it.title })

            val messages = migratedDb.chatMessageDao().getBySessionOnce("s1")
            assertEquals(1, messages.size)
            assertEquals("Compiled ok", messages.first().content)
            assertEquals(900L, messages.first().thinkingDurationMs)
            assertEquals(0L, messages.first().workedDurationMs)

            val issues = migratedDb.issueDao().observeByProject("p1").first()
            assertEquals(listOf("Add edge tests"), issues.map { it.title })

            val checkpoints = migratedDb.workspaceCheckpointDao().getByProjectOnce("p1")
            assertEquals(listOf("Initial"), checkpoints.map { it.label })

            val commands = migratedDb.terminalCommandDao().observeByProject("p1").first()
            assertEquals(listOf("cmd_keep"), commands.map { it.id })
            assertTrue(migratedDb.terminalCommandDao().observeByProject("missing_proj").first().isEmpty())

            // Deleting project cascades to all child entities including terminal_commands
            migratedDb.projectDao().deleteById("p1")
            assertTrue(migratedDb.terminalCommandDao().observeByProject("p1").first().isEmpty())
            assertTrue(migratedDb.chatSessionDao().observeByProject("p1").first().isEmpty())
            assertTrue(migratedDb.issueDao().observeByProject("p1").first().isEmpty())
            assertTrue(migratedDb.workspaceCheckpointDao().getByProjectOnce("p1").isEmpty())
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun migration5To8_fromExportedSchema5_preservesSocialProfilesAndStoriesWithDefaults() = runBlocking {
        val dbName = newDbName("v5_to_v8")
        openSupportDb(dbName, version = 5) { db ->
            createTablesFromExportedSchema(db, 5)

            db.execSQL(
                """
                INSERT INTO `social_profiles_cache` (
                    `handle_key`, `github_id`, `github_login`, `handle`, `display_name`,
                    `bio`, `avatar_url`, `languages_json`, `pinned_repos_json`, `is_founder`,
                    `followers_count`, `following_count`, `is_following`, `is_blocked`, `cached_at_ms`
                ) VALUES (
                    'sidvean', 42, 'sidvean', 'sidvean', 'Sidvean',
                    'Builder', 'https://example.test/a.png', '["Kotlin"]', '["sidvean/Codevean-new"]', 1,
                    99, 10, 1, 0, 1700000000000
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO `social_stories_cache` (
                    `id`, `author_github_id`, `author_handle`, `author_login`, `author_display_name`,
                    `author_avatar_url`, `author_is_founder`, `code`, `language`, `caption`,
                    `repo_slug`, `allow_clone`, `view_count`, `has_viewed`, `created_at_ms`,
                    `expires_at_ms`, `cached_at_ms`, `story_type`, `image_url`
                ) VALUES (
                    'story_5', 42, 'sidvean', 'sidvean', 'Sidvean',
                    '', 1, 'println("hi")', 'Kotlin', 'v5 story',
                    NULL, 1, 5, 0, 1700000000000,
                    9999999999999, 1700000000000, 'photo', 'https://cdn.example.test/img.webp'
                )
                """.trimIndent()
            )
        }.use { helper ->
            helper.writableDatabase.close()
        }

        val migratedDb = buildMigratedRoomDb(dbName)
        try {
            val cachedProfile = migratedDb.socialCacheDao().getProfileByHandleKey("sidvean")
            assertNotNull(cachedProfile)
            assertEquals("Sidvean", cachedProfile!!.displayName)
            assertTrue(cachedProfile.isFounder)
            assertTrue(cachedProfile.isFollowing)

            val activeStories = migratedDb.socialCacheDao().observeActiveStories(1700000000001L).first()
            assertEquals(1, activeStories.size)
            val story = activeStories.first()
            assertEquals("story_5", story.id)
            assertEquals("photo", story.storyType)
            assertEquals("https://cdn.example.test/img.webp", story.imageUrl)
            assertEquals("followers", story.audience)
            assertFalse(story.isStarred)
            assertEquals(0, story.starCount)
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun individualMigrations3To4_4To5_5To6_6To7_7To8_applyExactColumnAndConstraintChanges() {
        val dbName = newDbName("step_by_step")
        val helper = openSupportDb(dbName, version = 3) { db ->
            createTablesFromExportedSchema(db, 3)
            db.execSQL(
                "INSERT INTO `projects` VALUES ('p_step', 'StepProj', 'C', 'local', 'main', NULL, '/tmp/step', 1, 2, 1, NULL)"
            )
            db.execSQL(
                "INSERT INTO `chat_sessions` VALUES ('s_step', 'p_step', 'Chat', 'gpt-4.1', 1, 2)"
            )
            db.execSQL(
                "INSERT INTO `chat_messages` VALUES ('m_step', 's_step', 'assistant', 'Hi', 3, 2, NULL, 0, NULL, NULL)"
            )
        }

        try {
            val db = helper.writableDatabase

            // 3 -> 4 adds social cache tables
            CodeveanDatabase.MIGRATION_3_4.migrate(db)
            val v4ProfileCols = readColumnNames(db, "social_profiles_cache")
            assertTrue("handle_key" in v4ProfileCols)
            assertTrue("is_blocked" in v4ProfileCols)
            val v4StoryCols = readColumnNames(db, "social_stories_cache")
            assertFalse("story_type" in v4StoryCols)

            db.execSQL(
                """
                INSERT INTO `social_stories_cache` (
                    `id`, `author_github_id`, `author_handle`, `author_login`, `author_display_name`,
                    `author_avatar_url`, `author_is_founder`, `code`, `language`, `caption`,
                    `repo_slug`, `allow_clone`, `view_count`, `has_viewed`, `created_at_ms`,
                    `expires_at_ms`, `cached_at_ms`
                ) VALUES ('st_step', 7, 'dev', 'dev', 'Dev', '', 0, 'x', 'C', 'cap', NULL, 0, 0, 0, 1, 9, 1)
                """.trimIndent()
            )

            // 4 -> 5 adds story_type + image_url
            CodeveanDatabase.MIGRATION_4_5.migrate(db)
            val v5StoryCols = readColumnNames(db, "social_stories_cache")
            assertTrue("story_type" in v5StoryCols)
            assertTrue("image_url" in v5StoryCols)
            db.query("SELECT story_type, image_url FROM social_stories_cache WHERE id = 'st_step'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("code", c.getString(0))
                assertNull(c.getString(1))
            }

            // 5 -> 6 adds audience, is_starred, star_count
            CodeveanDatabase.MIGRATION_5_6.migrate(db)
            val v6StoryCols = readColumnNames(db, "social_stories_cache")
            assertTrue("audience" in v6StoryCols)
            assertTrue("is_starred" in v6StoryCols)
            assertTrue("star_count" in v6StoryCols)
            db.query("SELECT audience, is_starred, star_count FROM social_stories_cache WHERE id = 'st_step'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("followers", c.getString(0))
                assertEquals(0, c.getInt(1))
                assertEquals(0, c.getInt(2))
            }

            // 6 -> 7 adds worked_duration_ms on chat_messages
            CodeveanDatabase.MIGRATION_6_7.migrate(db)
            assertTrue("worked_duration_ms" in readColumnNames(db, "chat_messages"))
            db.query("SELECT worked_duration_ms FROM chat_messages WHERE id = 'm_step'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0L, c.getLong(0))
            }

            // 7 -> 8 adds ON DELETE CASCADE FK to terminal_commands and removes orphans
            db.execSQL(
                "INSERT INTO `terminal_commands` VALUES ('cmd_valid', 'p_step', 'ls', NULL, 0, 10), ('cmd_orphan', 'gone', 'pwd', NULL, 0, 11)"
            )
            CodeveanDatabase.MIGRATION_7_8.migrate(db)

            var hasCascadeFk = false
            db.query("PRAGMA foreign_key_list(`terminal_commands`)").use { c ->
                val tableIdx = c.getColumnIndexOrThrow("table")
                val onDeleteIdx = c.getColumnIndexOrThrow("on_delete")
                while (c.moveToNext()) {
                    if (c.getString(tableIdx) == "projects" && c.getString(onDeleteIdx) == "CASCADE") {
                        hasCascadeFk = true
                    }
                }
            }
            assertTrue("Expected CASCADE FK from terminal_commands to projects", hasCascadeFk)
            db.query("SELECT id FROM terminal_commands").use { c ->
                val ids = mutableListOf<String>()
                while (c.moveToNext()) ids += c.getString(0)
                assertEquals(listOf("cmd_valid"), ids)
            }
        } finally {
            helper.close()
        }
    }
}
