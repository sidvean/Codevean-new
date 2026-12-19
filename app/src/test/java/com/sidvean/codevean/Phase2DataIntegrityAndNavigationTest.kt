package com.sidvean.codevean

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.local.CodeveanDatabase
import com.sidvean.codevean.core.data.local.SocialProfileCacheEntity
import com.sidvean.codevean.core.data.local.SocialStoryCacheEntity
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.social.SocialApiClient
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.core.data.social.SocialRepository
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointItem
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.core.navigation.OnboardingGateDecision
import com.sidvean.codevean.core.navigation.ROUTE_PROJECTS_HOME
import com.sidvean.codevean.core.navigation.ROUTE_WORKSPACE
import com.sidvean.codevean.core.navigation.evaluateOnboardingGate
import com.sidvean.codevean.core.navigation.isProjectsLoadReady
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import com.sidvean.codevean.feature.core.CheckpointsBottomSheet
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.ProjectSource
import com.sidvean.codevean.feature.projects.ProjectsLoadState
import com.sidvean.codevean.feature.projects.WorkspaceProject
import com.sidvean.codevean.feature.social.PublicProfileScreen
import com.sidvean.codevean.feature.social.PublicProfileUiState
import com.sidvean.codevean.feature.social.SocialViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase2DataIntegrityAndNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val createdProjectDirs = mutableListOf<File>()
    private val createdDbNames = mutableListOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        createdProjectDirs.forEach { runCatching { it.deleteRecursively() } }
        createdProjectDirs.clear()
        createdDbNames.forEach { name -> runCatching { context.deleteDatabase(name) } }
        createdDbNames.clear()
    }

    @Test
    fun workspaceFileManager_atomicWrite_succeedsAndCleansTempFilesOnFailure() = runBlocking {
        val fileManager = WorkspaceFileManager(context)
        val projectDir = fileManager.createCustomStarterFiles(
            name = "AtomicWriteProj",
            files = mapOf("src/main.kt" to "fun main() = println(1)\n")
        )
        createdProjectDirs += projectDir

        // Overwrite existing file atomically
        fileManager.writeFileText(
            projectPath = projectDir.absolutePath,
            relativePath = "src/main.kt",
            content = "fun main() = println(\"atomic-utf8-✓\")\n"
        )
        assertEquals(
            "fun main() = println(\"atomic-utf8-✓\")\n",
            fileManager.readFileText(projectDir.absolutePath, "src/main.kt")
        )
        fileManager.createWorkspaceFile(projectDir.absolutePath, "src/Helper.kt")
        val srcDir = File(projectDir, "src")
        assertTrue(
            "No .codevean_tmp_* files should remain after successful writes",
            srcDir.listFiles().orEmpty().none { it.name.startsWith(".codevean_tmp_") }
        )

        // Simulate failure when target path is an existing directory
        val dirConflict = File(srcDir, "locked_dir").apply { mkdirs() }
        val siblingBefore = fileManager.readFileText(projectDir.absolutePath, "src/main.kt")
        val writeFailed = runCatching {
            fileManager.writeFileText(
                projectPath = projectDir.absolutePath,
                relativePath = "src/locked_dir",
                content = "should fail"
            )
        }.isFailure
        assertTrue("Writing onto an existing directory must fail", writeFailed)
        assertTrue(dirConflict.isDirectory)
        assertEquals(siblingBefore, fileManager.readFileText(projectDir.absolutePath, "src/main.kt"))
        assertTrue(
            "Temp file must be cleaned up in finally on failure",
            srcDir.listFiles().orEmpty().none { it.name.startsWith(".codevean_tmp_") }
        )
    }

    @Test
    fun codeveanDatabase_migration7To8_purgesOrphansAndCascadesProjectDeletes() = runBlocking {
        val dbName = "phase2_migration_test_${System.nanoTime()}.db"
        createdDbNames += dbName
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // Create v7 SQLite database matching 7.json (terminal_commands without FK)
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `template_id` TEXT NOT NULL, `source` TEXT NOT NULL, `branch` TEXT NOT NULL, `remote_slug` TEXT, `workspace_path` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `last_opened_at` INTEGER NOT NULL, `is_offline_ready` INTEGER NOT NULL, `git_status_symbol` TEXT, PRIMARY KEY(`id`))"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_projects_last_opened_at` ON `projects` (`last_opened_at`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_projects_name` ON `projects` (`name`)")
            sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_projects_workspace_path` ON `projects` (`workspace_path`)")

            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `chat_sessions` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `title` TEXT NOT NULL, `model_id` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_sessions_project_id` ON `chat_sessions` (`project_id`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_sessions_updated_at` ON `chat_sessions` (`updated_at`)")

            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `chat_messages` (`id` TEXT NOT NULL, `session_id` TEXT NOT NULL, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `token_count` INTEGER NOT NULL, `thought_text` TEXT, `thinking_duration_ms` INTEGER NOT NULL DEFAULT 0, `worked_duration_ms` INTEGER NOT NULL DEFAULT 0, `trace_steps_json` TEXT, `attachments_json` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`session_id`) REFERENCES `chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_session_id` ON `chat_messages` (`session_id`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_created_at` ON `chat_messages` (`created_at`)")

            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `issues` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `title` TEXT NOT NULL, `file_path` TEXT, `line_number` INTEGER, `milestone` TEXT, `is_done` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_issues_project_id` ON `issues` (`project_id`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_issues_is_done` ON `issues` (`is_done`)")

            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `terminal_commands` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `command` TEXT NOT NULL, `label` TEXT, `is_preset` INTEGER NOT NULL, `executed_at` INTEGER NOT NULL, PRIMARY KEY(`id`))"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_terminal_commands_project_id` ON `terminal_commands` (`project_id`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_terminal_commands_is_preset` ON `terminal_commands` (`is_preset`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_terminal_commands_executed_at` ON `terminal_commands` (`executed_at`)")

            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `workspace_checkpoints` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `label` TEXT NOT NULL, `touched_files_json` TEXT NOT NULL, `snapshot_path` TEXT NOT NULL, `created_at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_workspace_checkpoints_project_id` ON `workspace_checkpoints` (`project_id`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_workspace_checkpoints_created_at` ON `workspace_checkpoints` (`created_at`)")

            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `social_profiles_cache` (`handle_key` TEXT NOT NULL, `github_id` INTEGER NOT NULL, `github_login` TEXT NOT NULL, `handle` TEXT NOT NULL, `display_name` TEXT NOT NULL, `bio` TEXT NOT NULL, `avatar_url` TEXT NOT NULL, `languages_json` TEXT NOT NULL, `pinned_repos_json` TEXT NOT NULL, `is_founder` INTEGER NOT NULL, `followers_count` INTEGER NOT NULL, `following_count` INTEGER NOT NULL, `is_following` INTEGER NOT NULL, `is_blocked` INTEGER NOT NULL, `cached_at_ms` INTEGER NOT NULL, PRIMARY KEY(`handle_key`))"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_social_profiles_cache_github_id` ON `social_profiles_cache` (`github_id`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_social_profiles_cache_is_following` ON `social_profiles_cache` (`is_following`)")

            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `social_stories_cache` (`id` TEXT NOT NULL, `author_github_id` INTEGER NOT NULL, `author_handle` TEXT NOT NULL, `author_login` TEXT NOT NULL, `author_display_name` TEXT NOT NULL, `author_avatar_url` TEXT NOT NULL, `author_is_founder` INTEGER NOT NULL, `code` TEXT NOT NULL, `language` TEXT NOT NULL, `caption` TEXT NOT NULL, `repo_slug` TEXT, `allow_clone` INTEGER NOT NULL, `view_count` INTEGER NOT NULL, `has_viewed` INTEGER NOT NULL, `created_at_ms` INTEGER NOT NULL, `expires_at_ms` INTEGER NOT NULL, `cached_at_ms` INTEGER NOT NULL, `story_type` TEXT NOT NULL DEFAULT 'code', `image_url` TEXT, `audience` TEXT NOT NULL DEFAULT 'followers', `is_starred` INTEGER NOT NULL DEFAULT 0, `star_count` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_social_stories_cache_author_github_id` ON `social_stories_cache` (`author_github_id`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_social_stories_cache_expires_at_ms` ON `social_stories_cache` (`expires_at_ms`)")

            sqlite.execSQL(
                """
                INSERT INTO `projects` (`id`, `name`, `template_id`, `source`, `branch`, `remote_slug`, `workspace_path`, `created_at`, `last_opened_at`, `is_offline_ready`, `git_status_symbol`)
                VALUES ('proj_valid', 'ValidProject', 'KOTLIN_ANDROID', 'local', 'main', NULL, '/tmp/valid_proj', 100, 200, 1, NULL)
                """.trimIndent()
            )
            sqlite.execSQL(
                """
                INSERT INTO `terminal_commands` (`id`, `project_id`, `command`, `label`, `is_preset`, `executed_at`)
                VALUES ('cmd_valid', 'proj_valid', 'ls -la', NULL, 0, 300),
                       ('cmd_orphan', 'proj_deleted', 'echo orphan', NULL, 0, 301)
                """.trimIndent()
            )
            sqlite.version = 7
        }

        val migratedDb = Room.databaseBuilder(context, CodeveanDatabase::class.java, dbName)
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

        try {
            val validCommandsAfterMigration = migratedDb.terminalCommandDao().observeByProject("proj_valid").first()
            assertEquals(listOf("cmd_valid"), validCommandsAfterMigration.map { it.id })

            val orphanCommandsAfterMigration = migratedDb.terminalCommandDao().observeByProject("proj_deleted").first()
            assertTrue("Orphaned terminal_commands rows must be purged by MIGRATION_7_8", orphanCommandsAfterMigration.isEmpty())

            // Deleting the parent project must cascade to terminal_commands via FK
            migratedDb.projectDao().deleteById("proj_valid")
            val commandsAfterProjectDelete = migratedDb.terminalCommandDao().observeByProject("proj_valid").first()
            assertTrue("Deleting project must cascade delete terminal_commands", commandsAfterProjectDelete.isEmpty())
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun socialViewModel_blockActiveProfile_clearsFollowStateCachesAndBlockedUi() {
        val db = Room.inMemoryDatabaseBuilder(context, CodeveanDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val now = 1_700_000_000_000L
        val blockedUserJson = """
            {
              "user": {
                "githubId": 77,
                "githubLogin": "alicegh",
                "handle": "alice",
                "displayName": "Alice Dev",
                "bio": "Systems engineer",
                "avatarUrl": "",
                "languages": ["Kotlin"],
                "pinnedRepos": [],
                "isFounder": false,
                "followersCount": 12,
                "followingCount": 8,
                "isFollowing": true,
                "followsYou": true,
                "isMutual": true
              }
            }
        """.trimIndent()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val (code, body) = when {
                    path.endsWith("/users/alice") -> 200 to blockedUserJson
                    path.endsWith("/blocks/77") -> 200 to """{"ok":true}"""
                    else -> 200 to """{"ok":true}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val apiClient = SocialApiClient(
            okHttpClient = client,
            tokenProvider = { "gho_test" },
            baseUrl = "https://social.example.test",
            trustedBaseUrl = "https://social.example.test"
        )
        val dao = db.socialCacheDao()
        val repo = SocialRepository(apiClient = apiClient, cacheDao = dao, clockMs = { now })

        val mainDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(mainDispatcher)
        val vmStore = ViewModelStore()
        var vmJob: Job? = null
        try {
            runBlocking {
                dao.upsertProfile(
                    SocialProfileCacheEntity(
                        handleKey = "alice",
                        githubId = 77L,
                        githubLogin = "alicegh",
                        handle = "alice",
                        displayName = "Alice Dev",
                        bio = "Systems engineer",
                        avatarUrl = "",
                        languagesJson = "[\"Kotlin\"]",
                        pinnedReposJson = "[]",
                        isFounder = false,
                        followersCount = 12,
                        followingCount = 8,
                        isFollowing = true,
                        isBlocked = false,
                        cachedAtMs = now
                    )
                )
                dao.upsertStory(
                    SocialStoryCacheEntity(
                        id = "st_alice",
                        authorGithubId = 77L,
                        authorHandle = "alice",
                        authorLogin = "alicegh",
                        authorDisplayName = "Alice Dev",
                        authorAvatarUrl = "",
                        authorIsFounder = false,
                        code = "fun hi() = 1",
                        language = "Kotlin",
                        caption = "hi",
                        repoSlug = null,
                        allowClone = true,
                        viewCount = 1,
                        hasViewed = false,
                        createdAtMs = now - 1000L,
                        expiresAtMs = now + 86_400_000L,
                        cachedAtMs = now
                    )
                )
            }

            val vm = SocialViewModel(repo, GitHubApiClient(secretVault = null))
            vmStore.put("social", vm)
            vmJob = vm.viewModelScope.coroutineContext[Job]

            vm.loadPublicProfile("alice")
            val loadDeadline = System.currentTimeMillis() + 3_000L
            while (vm.uiState.value.publicProfile.profile == null && System.currentTimeMillis() < loadDeadline) {
                mainDispatcher.scheduler.advanceUntilIdle()
                Thread.sleep(10L)
            }
            mainDispatcher.scheduler.advanceUntilIdle()
            assertEquals("alice", vm.uiState.value.publicProfile.profile?.normalizedHandle)
            assertTrue(vm.uiState.value.following.any { it.githubId == 77L })
            assertTrue(vm.uiState.value.stories.any { it.authorGithubId == 77L })

            var blockedCallbackCount = 0
            vm.blockActiveProfile { blockedCallbackCount += 1 }
            val blockDeadline = System.currentTimeMillis() + 3_000L
            while (!vm.uiState.value.publicProfile.isBlocked && System.currentTimeMillis() < blockDeadline) {
                mainDispatcher.scheduler.advanceUntilIdle()
                Thread.sleep(10L)
            }
            mainDispatcher.scheduler.advanceUntilIdle()

            assertEquals(1, blockedCallbackCount)
            assertTrue(vm.uiState.value.publicProfile.isBlocked)
            val cleared = vm.uiState.value.publicProfile.profile!!
            assertFalse(cleared.isFollowing)
            assertFalse(cleared.followsYou)
            assertFalse(cleared.isMutual)
            assertTrue(vm.uiState.value.publicProfile.repos.isEmpty())
            assertFalse(vm.uiState.value.following.any { it.githubId == 77L })
            assertFalse(vm.uiState.value.stories.any { it.authorGithubId == 77L })

            // Re-opening handle initializes isBlocked from Room cache
            vm.loadPublicProfile("alice")
            mainDispatcher.scheduler.runCurrent()
            assertTrue(vm.uiState.value.publicProfile.isBlocked)
            val reopenDeadline = System.currentTimeMillis() + 3_000L
            while (vm.uiState.value.publicProfile.isLoading && System.currentTimeMillis() < reopenDeadline) {
                mainDispatcher.scheduler.advanceUntilIdle()
                Thread.sleep(10L)
            }
            mainDispatcher.scheduler.advanceUntilIdle()
            assertTrue(vm.uiState.value.publicProfile.isBlocked)
            assertTrue(vm.uiState.value.publicProfile.repos.isEmpty())
        } finally {
            vmStore.clear()
            val deadline = System.currentTimeMillis() + 2_000L
            while (vmJob != null && !vmJob.isCompleted && System.currentTimeMillis() < deadline) {
                mainDispatcher.scheduler.advanceUntilIdle()
                if (!vmJob.isCompleted) Thread.sleep(10L)
            }
            mainDispatcher.scheduler.advanceUntilIdle()
            Dispatchers.resetMain()
            db.close()
        }
    }

    @Test
    fun publicProfileScreen_whenBlocked_hidesStatsAndReposAndShowsUnblockBanner() {
        var unblockClicks = 0
        val sampleProfile = SocialProfile(
            githubId = 77L,
            githubLogin = "alicegh",
            handle = "alice",
            displayName = "Alice Dev",
            bio = "Systems engineer",
            avatarUrl = "",
            languages = listOf("Kotlin"),
            pinnedRepos = emptyList(),
            isFounder = false,
            followersCount = 12,
            followingCount = 8,
            isFollowing = false,
            followsYou = false,
            isMutual = false
        )
        val sampleRepo = GitHubRepoDto(
            id = 1001L,
            name = "secret-repo",
            fullName = "alicegh/secret-repo",
            private = false,
            defaultBranch = "main",
            language = "Kotlin",
            description = "Sample",
            stargazersCount = 5,
            updatedAt = "2026-01-01T00:00:00Z"
        )

        composeRule.setContent {
            CodeveanTheme {
                PublicProfileScreen(
                    uiState = PublicProfileUiState(
                        requestedHandle = "alice",
                        isLoading = false,
                        profile = sampleProfile,
                        repos = listOf(sampleRepo),
                        isBlocked = true
                    ),
                    ownGitHubLogin = "sidvean",
                    isGitHubConnected = true,
                    onNavigateBack = {},
                    onRetry = {},
                    onToggleFollow = {},
                    onShareQr = {},
                    onBlockUser = {},
                    onUnblockUser = { unblockClicks += 1 },
                    onReportUser = {},
                    onCloneRepo = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("public_profile_followers_stat").assertDoesNotExist()
        composeRule.onNodeWithTag("public_profile_following_stat").assertDoesNotExist()
        composeRule.onNodeWithText("secret-repo").assertDoesNotExist()
        composeRule.onNodeWithTag("public_profile_blocked_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("public_profile_unblock_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, unblockClicks)
    }

    @Test
    fun onboardingGate_doesNotLatchOnErrorAndRoutesWhenEmptyReady() {
        assertEquals(
            OnboardingGateDecision.WAIT,
            evaluateOnboardingGate(
                hasEvaluated = false,
                hasCompletedOnboarding = false,
                loadState = ProjectsLoadState.Error("DB busy"),
                currentRoute = ROUTE_PROJECTS_HOME
            )
        )
        assertEquals(
            OnboardingGateDecision.WAIT,
            evaluateOnboardingGate(
                hasEvaluated = false,
                hasCompletedOnboarding = false,
                loadState = ProjectsLoadState.Loading,
                currentRoute = ROUTE_PROJECTS_HOME
            )
        )
        assertEquals(
            OnboardingGateDecision.SHOW_ONBOARDING,
            evaluateOnboardingGate(
                hasEvaluated = false,
                hasCompletedOnboarding = false,
                loadState = ProjectsLoadState.Empty,
                currentRoute = ROUTE_PROJECTS_HOME
            )
        )
        assertEquals(
            OnboardingGateDecision.SKIP_TO_HOME,
            evaluateOnboardingGate(
                hasEvaluated = false,
                hasCompletedOnboarding = false,
                loadState = ProjectsLoadState.Content(
                    recentProject = null,
                    workspaces = listOf(
                        WorkspaceProject(
                            id = "p1",
                            name = "App",
                            template = LanguageTemplate.KOTLIN_ANDROID,
                            source = ProjectSource.LOCAL,
                            branch = "main",
                            remoteSlug = null,
                            workspacePath = "/tmp/p1",
                            createdAt = 1L,
                            lastOpenedAt = 2L,
                            lastOpenedLabel = "Just now"
                        )
                    )
                ),
                currentRoute = ROUTE_PROJECTS_HOME
            )
        )
        assertFalse(isProjectsLoadReady(ProjectsLoadState.Loading))
        assertFalse(isProjectsLoadReady(ProjectsLoadState.Error("transient")))
        assertTrue(isProjectsLoadReady(ProjectsLoadState.Empty))
        assertTrue(isProjectsLoadReady(ProjectsLoadState.Content(null, emptyList())))
        assertEquals(
            OnboardingGateDecision.SKIP_TO_HOME,
            evaluateOnboardingGate(
                hasEvaluated = false,
                hasCompletedOnboarding = false,
                loadState = ProjectsLoadState.Empty,
                currentRoute = ROUTE_WORKSPACE
            )
        )
    }

    @Test
    fun checkpointsBottomSheet_requiresConfirmationDialogBeforeRestoring() {
        val restoredIds = mutableListOf<String>()
        val checkpoint = WorkspaceCheckpointItem(
            id = "cp1",
            projectId = "proj_1",
            label = "Before Core edit",
            touchedFiles = listOf("Main.kt"),
            createdAt = 1_700_000_000_000L
        )

        composeRule.setContent {
            CodeveanTheme {
                CheckpointsBottomSheet(
                    checkpoints = listOf(checkpoint),
                    onRestoreCheckpoint = { restoredIds += it },
                    onDeleteCheckpoint = {},
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("checkpoint_restore_cp1").performClick()
        composeRule.waitForIdle()
        assertTrue("Single tap must not immediately restore checkpoint", restoredIds.isEmpty())
        composeRule.onNodeWithText("Restore checkpoint? Unsaved edits in modified files will be replaced.")
            .assertIsDisplayed()

        composeRule.onNodeWithTag("checkpoint_restore_cancel_button").performClick()
        composeRule.waitForIdle()
        assertTrue(restoredIds.isEmpty())

        composeRule.onNodeWithTag("checkpoint_restore_cp1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("checkpoint_restore_confirm_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("cp1"), restoredIds)
    }

    @Test
    fun mainActivity_saveAndRestoreInstanceState_preservesPendingDeepLinks() {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            data = Uri.parse("codevean://u/dev_alice")
            putExtra(CodeveanMessagingService.EXTRA_BACKGROUND_JOB_ID, "job_42")
            putExtra(CodeveanMessagingService.EXTRA_WORKFLOW_RUN_ID, 909L)
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, launchIntent).create()
        val firstActivity = controller.get()
        // Intents were cleared in onCreate; simulate OS process death saving state into Bundle
        assertNull(firstActivity.intent.data)
        assertFalse(firstActivity.intent.hasExtra(CodeveanMessagingService.EXTRA_BACKGROUND_JOB_ID))
        assertFalse(firstActivity.intent.hasExtra(CodeveanMessagingService.EXTRA_WORKFLOW_RUN_ID))

        val savedState = Bundle()
        controller.saveInstanceState(savedState)
        assertEquals("job_42", savedState.getString(MainActivity.STATE_PENDING_BACKGROUND_JOB_ID))
        assertEquals(909L, savedState.getLong(MainActivity.STATE_PENDING_WORKFLOW_RUN_ID))
        assertEquals("dev_alice", savedState.getString(MainActivity.STATE_PENDING_PUBLIC_PROFILE_HANDLE))

        controller.destroy()

        // Recreate with empty Intent + savedState (simulating post-process-death restart)
        val recreatedController = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(context, MainActivity::class.java)
        ).create(savedState)
        val roundTrippedState = Bundle()
        recreatedController.saveInstanceState(roundTrippedState)

        assertNotNull(roundTrippedState.getString(MainActivity.STATE_PENDING_BACKGROUND_JOB_ID))
        assertEquals("job_42", roundTrippedState.getString(MainActivity.STATE_PENDING_BACKGROUND_JOB_ID))
        assertEquals(909L, roundTrippedState.getLong(MainActivity.STATE_PENDING_WORKFLOW_RUN_ID))
        assertEquals("dev_alice", roundTrippedState.getString(MainActivity.STATE_PENDING_PUBLIC_PROFILE_HANDLE))
        recreatedController.destroy()
    }
}
