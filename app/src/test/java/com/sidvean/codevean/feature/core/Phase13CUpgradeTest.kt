package com.sidvean.codevean.feature.core

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.local.ChatMessageEntity
import com.sidvean.codevean.core.data.local.ChatSessionEntity
import com.sidvean.codevean.core.data.local.CodeveanDatabase
import com.sidvean.codevean.core.data.local.ProjectEntity
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiClient
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiGenerateRequest
import com.sidvean.codevean.core.data.remote.GeminiGenerationConfig
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.ModelCapabilities
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.remote.RunRetryBudget
import com.sidvean.codevean.core.data.remote.StreamRetryPolicy
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.feature.core.components.buildActivitySummaryLabel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class Phase13CUpgradeTest {

    private fun simpleRequest(temp: Double = 0.25, maxTokens: Int = 8_192) = GeminiGenerateRequest(
        contents = listOf(GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Hello")))),
        generationConfig = GeminiGenerationConfig(temperature = temp, maxOutputTokens = maxTokens)
    )

    private fun createClient(okHttpClient: OkHttpClient = OkHttpClient()): MultiProviderAiClient =
        MultiProviderAiClient.forTesting(
            secrets = mapOf(
                SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_test_token",
                SecretVault.KEY_OPENROUTER_API_KEY to "sk-or-test-key",
                SecretVault.KEY_OPENAI_API_KEY to "sk-test-key"
            ),
            okHttpClient = okHttpClient
        )

    @Test
    fun reasoningModelsOnCopilotAndOpenRouter_omitTemperature_andEmitMaxCompletionTokens() {
        val client = createClient()
        val cases = listOf(
            AiProvider.GITHUB_COPILOT to "o3",
            AiProvider.GITHUB_COPILOT to "gpt-5",
            AiProvider.OPENROUTER to "openai/o3",
            AiProvider.OPENROUTER to "openai/gpt-5"
        )
        for ((provider, modelId) in cases) {
            val payload = client.buildOpenAiChatPayload(
                provider = provider,
                modelId = modelId,
                requestPayload = simpleRequest(temp = 0.25, maxTokens = 20_000),
                enableThinking = true,
                effortLevel = AiEffortLevel.HIGH
            )
            assertFalse(
                "Expected temperature omitted for $provider / $modelId, got: $payload",
                payload.containsKey("temperature")
            )
            assertTrue(
                "Expected max_completion_tokens for $provider / $modelId, got: $payload",
                payload.containsKey("max_completion_tokens")
            )
            assertFalse(
                "Did not expect legacy max_tokens for $provider / $modelId, got: $payload",
                payload.containsKey("max_tokens")
            )
            assertEquals(
                "Expected reasoning output cap of 16384 for $provider / $modelId",
                16_384,
                payload["max_completion_tokens"]?.jsonPrimitive?.intOrNull
            )
        }

        // Non-reasoning gpt-4.1 still emits max_completion_tokens and retains temperature capped at 8192
        val gpt41Payload = client.buildOpenAiChatPayload(
            provider = AiProvider.OPENROUTER,
            modelId = "openai/gpt-4.1",
            requestPayload = simpleRequest(temp = 0.25, maxTokens = 12_000),
            enableThinking = false,
            effortLevel = AiEffortLevel.STANDARD
        )
        assertTrue(gpt41Payload.containsKey("temperature"))
        assertTrue(gpt41Payload.containsKey("max_completion_tokens"))
        assertEquals(8_192, gpt41Payload["max_completion_tokens"]?.jsonPrimitive?.intOrNull)

        // DeepSeek-R1 and QwQ omit temperature across providers
        assertFalse(
            client.buildOpenAiChatPayload(
                provider = AiProvider.OPENROUTER,
                modelId = "deepseek/deepseek-r1",
                requestPayload = simpleRequest()
            ).containsKey("temperature")
        )
        assertFalse(
            client.buildOpenAiChatPayload(
                provider = AiProvider.CUSTOM_OPENAI,
                modelId = "qwq-32b",
                requestPayload = simpleRequest()
            ).containsKey("temperature")
        )
        // Gemini reasoning model omits temperature
        val geminiReq = GeminiApiClient.buildEffectiveRequest(
            requestPayload = simpleRequest(),
            enableThinking = true,
            modelId = "gemini-2.5-pro",
            effortLevel = AiEffortLevel.HIGH
        )
        assertNull(geminiReq.generationConfig?.temperature)
    }

    @Test
    fun copilotEnableThinkingFalse_explicitlySendsReasoningEffortLow() {
        val client = createClient()
        val autoPayload = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = AiProvider.COPILOT_AUTO_MODEL_ID,
            requestPayload = simpleRequest(),
            enableThinking = false,
            effortLevel = AiEffortLevel.MAX
        )
        assertEquals(
            "low",
            autoPayload["reasoning_effort"]?.jsonPrimitive?.content
        )

        val fusionPayload = client.buildOpenAiChatPayload(
            provider = AiProvider.GITHUB_COPILOT,
            modelId = AiProvider.COPILOT_FUSION_MODEL_ID,
            requestPayload = simpleRequest(),
            enableThinking = false,
            effortLevel = AiEffortLevel.HIGH
        )
        assertEquals(
            "low",
            fusionPayload["reasoning_effort"]?.jsonPrimitive?.content
        )
    }

    @Test
    fun copilotFusionCollapsedContextWindow_usesMinOfOrNull() = runTest {
        val modelsJson = """
            {
              "data": [
                {"id": "auto", "context_length": 128000},
                {"id": "fusion:standard", "context_length": 64000},
                {"id": "fusion:max", "context_length": 200000}
              ]
            }
        """.trimIndent()
        val fakeOkHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(modelsJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val client = MultiProviderAiClient.forTesting(
            secrets = mapOf(SecretVault.KEY_COPILOT_BRIDGE_TOKEN to "cvb1_token"),
            okHttpClient = fakeOkHttp,
            copilotBridgeBaseUrl = "https://bridge.example"
        )
        val models = client.fetchAvailableModels(AiProvider.GITHUB_COPILOT).getOrThrow()
        val fusion = models.firstOrNull { it.id == AiProvider.COPILOT_FUSION_MODEL_ID }
        assertNotNull(fusion)
        assertEquals(64_000, fusion!!.contextWindowTokens)
    }

    @Test
    fun lockedTimeoutConstants_matchPhase13CSpec() {
        assertEquals(45_000L, ModelCapabilities.sseIdleTimeoutMs(AiProvider.OPENAI, "gpt-4.1"))
        assertEquals(60_000L, ModelCapabilities.sseIdleTimeoutMs(AiProvider.OPENAI, "o3"))
        assertEquals(90_000L, ModelCapabilities.sseTotalTimeoutMs(AiProvider.OPENAI, "gpt-4.1"))
        assertEquals(120_000L, ModelCapabilities.sseTotalTimeoutMs(AiProvider.OPENAI, "o3"))
        assertEquals(60_000L, ModelCapabilities.sseTotalTimeoutMs(AiProvider.CODEVEAN_CLOUD, "deep"))

        assertEquals(240_000L, ModelCapabilities.outerTurnTimeoutMs(AiProvider.GITHUB_COPILOT))
        assertEquals(210_000L, ModelCapabilities.outerSoftWrapUpMs(AiProvider.GITHUB_COPILOT))
        assertEquals(360_000L, ModelCapabilities.outerTurnTimeoutMs(AiProvider.OPENROUTER))
        assertEquals(330_000L, ModelCapabilities.outerSoftWrapUpMs(AiProvider.OPENROUTER))
        assertEquals(90_000L, ModelCapabilities.outerTurnTimeoutMs(AiProvider.CODEVEAN_CLOUD))
        assertEquals(75_000L, ModelCapabilities.outerSoftWrapUpMs(AiProvider.CODEVEAN_CLOUD))
    }

    @Test
    fun retryMatrix_bridgeCapacity503ZeroRetries_504ZeroRetries_globalCapThree() {
        // 503 bridge capacity -> 0 retries
        val capBudget = RunRetryBudget()
        val capDecision = StreamRetryPolicy.evaluateAndConsume(
            error = GeminiApiException.ServerError(503, "Bridge capacity reached, queue full", isBridgeCapacity = true),
            hasReceivedAnyOutput = false,
            budget = capBudget,
            random = Random(1)
        )
        assertFalse(capDecision.shouldRetry)
        assertEquals(0, capBudget.totalRetriesUsed)

        // 503 normal (body text doesn't indicate capacity) -> max 1 retry in [5s, 10s]
        val normal503Budget = RunRetryBudget()
        val first503 = StreamRetryPolicy.evaluateAndConsume(
            error = GeminiApiException.ServerError(503, "Temporary upstream error"),
            hasReceivedAnyOutput = false,
            budget = normal503Budget,
            random = Random(7)
        )
        assertTrue(first503.shouldRetry)
        assertTrue(first503.delayMs in 5_000L..10_000L)
        assertFalse(
            StreamRetryPolicy.evaluateAndConsume(
                error = GeminiApiException.ServerError(503, "Temporary upstream error"),
                hasReceivedAnyOutput = false,
                budget = normal503Budget
            ).shouldRetry
        )

        // 504 -> 0 retries
        assertFalse(
            StreamRetryPolicy.evaluateAndConsume(
                error = GeminiApiException.ServerError(504, "Gateway timeout"),
                hasReceivedAnyOutput = false,
                budget = RunRetryBudget()
            ).shouldRetry
        )

        // 502 / IOException -> 0 retries if bytes already received
        assertFalse(
            StreamRetryPolicy.evaluateAndConsume(
                error = IOException("reset"),
                hasReceivedAnyOutput = true,
                budget = RunRetryBudget()
            ).shouldRetry
        )
        val ioBudget = RunRetryBudget()
        val ioFirst = StreamRetryPolicy.evaluateAndConsume(
            error = IOException("reset"),
            hasReceivedAnyOutput = false,
            budget = ioBudget,
            random = Random(3)
        )
        assertTrue(ioFirst.shouldRetry)
        assertTrue(ioFirst.delayMs in 1_500L..2_000L)

        // Retry-After header clamping [2s, 30s]
        assertEquals(2_000L, StreamRetryPolicy.parseRetryAfterHeaderMs("1"))
        assertEquals(12_000L, StreamRetryPolicy.parseRetryAfterHeaderMs("12"))
        assertEquals(30_000L, StreamRetryPolicy.parseRetryAfterHeaderMs("120"))

        // Global cap stops strictly at 3 retries across categories
        val globalBudget = RunRetryBudget()
        assertTrue(StreamRetryPolicy.evaluateAndConsume(GeminiApiException.RateLimited("rl", retryAfterMs = 4_000L), false, globalBudget).shouldRetry)
        assertTrue(StreamRetryPolicy.evaluateAndConsume(GeminiApiException.RateLimited("rl", retryAfterMs = 6_000L), false, globalBudget).shouldRetry)
        assertTrue(StreamRetryPolicy.evaluateAndConsume(GeminiApiException.ServerError(502, "bad gw"), false, globalBudget).shouldRetry)
        assertEquals(3, globalBudget.totalRetriesUsed)
        val fourth = StreamRetryPolicy.evaluateAndConsume(
            error = GeminiApiException.ServerError(503, "transient"),
            hasReceivedAnyOutput = false,
            budget = globalBudget
        )
        assertFalse(fourth.shouldRetry)
        assertEquals(3, globalBudget.totalRetriesUsed)
    }

    @Test
    fun inspectedFilesPill_deduplicatesReadsAndExcludesListFiles() {
        val steps = listOf(
            AgentTraceStep.ReadFile(path = "Main.java", lineCount = 50),
            AgentTraceStep.ReadFile(path = "./Main.java", lineCount = 50),
            AgentTraceStep.ReadFile(path = "src/../Main.java".replace("src/../", ""), lineCount = 50),
            AgentTraceStep.ListFiles(path = ".", count = 12),
            AgentTraceStep.ListFiles(path = "src", count = 4)
        )
        assertEquals("Inspected 1 file", buildActivitySummaryLabel(steps))

        val searchOnly = listOf(AgentTraceStep.SearchedFiles(query = "TODO", matchCount = 3))
        assertEquals("Searched workspace (1)", buildActivitySummaryLabel(searchOnly))

        val listOnly = listOf(AgentTraceStep.ListFiles(path = ".", count = 8))
        assertEquals("Explored project tree", buildActivitySummaryLabel(listOnly))

        val searchWithPaths = listOf(
            AgentTraceStep.SearchedFiles(query = "onCreate", matchCount = 2, matchedPaths = listOf("Main.java", "App.java")),
            AgentTraceStep.ReadFile(path = "./Main.java", lineCount = 40)
        )
        assertEquals("Inspected 2 files", buildActivitySummaryLabel(searchWithPaths))
    }

    @Test
    fun incrementalStreamDeltaBuffer_accumulatesChunksAndFlushesOn50msThrottle() = runTest {
        val emitted = mutableListOf<Pair<String?, String?>>()
        val buffer = CoreStreamDeltaBuffer(scope = this) { _, text, thought ->
            emitted += text to thought
        }
        buffer.appendDelta("tok1", "msg1", textDelta = "Hel")
        buffer.appendDelta("tok1", "msg1", textDelta = "lo ")
        buffer.appendDelta("tok1", "msg1", textDelta = "world", thoughtDelta = "Think")
        runCurrent()
        assertTrue("Expected throttled flush before 50ms", emitted.isEmpty())

        advanceTimeBy(CoreStreamDeltaBuffer.DELTA_THROTTLE_MS)
        runCurrent()
        assertEquals(1, emitted.size)
        assertEquals("Hello world", emitted[0].first)
        assertEquals("Think", emitted[0].second)

        // Immediate flush on ToolCall / Done / Error
        buffer.appendDelta("tok1", "msg1", textDelta = "!")
        buffer.flushPendingDeltas("tok1")
        assertEquals(2, emitted.size)
        assertEquals("Hello world!", emitted[1].first)
    }

    @Test
    fun roomMigration8To9_preservesMessagesAndPersistsMultiWriteDiffsAndLargeSpill() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "phase13c_migration_test_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        // Create a real v8 SQLite database matching CodeveanDatabase v8 schema
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE `projects` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `template_id` TEXT NOT NULL, `source` TEXT NOT NULL, `branch` TEXT NOT NULL, `remote_slug` TEXT, `workspace_path` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `last_opened_at` INTEGER NOT NULL, `is_offline_ready` INTEGER NOT NULL, `git_status_symbol` TEXT, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX `index_projects_last_opened_at` ON `projects` (`last_opened_at`)")
                    db.execSQL("CREATE INDEX `index_projects_name` ON `projects` (`name`)")
                    db.execSQL("CREATE UNIQUE INDEX `index_projects_workspace_path` ON `projects` (`workspace_path`)")
                    db.execSQL("CREATE TABLE `chat_sessions` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `title` TEXT NOT NULL, `model_id` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                    db.execSQL("CREATE INDEX `index_chat_sessions_project_id` ON `chat_sessions` (`project_id`)")
                    db.execSQL("CREATE INDEX `index_chat_sessions_updated_at` ON `chat_sessions` (`updated_at`)")
                    db.execSQL("CREATE TABLE `chat_messages` (`id` TEXT NOT NULL, `session_id` TEXT NOT NULL, `role` TEXT NOT NULL, `content` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `token_count` INTEGER NOT NULL, `thought_text` TEXT, `thinking_duration_ms` INTEGER NOT NULL DEFAULT 0, `worked_duration_ms` INTEGER NOT NULL DEFAULT 0, `trace_steps_json` TEXT, `attachments_json` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`session_id`) REFERENCES `chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                    db.execSQL("CREATE INDEX `index_chat_messages_session_id` ON `chat_messages` (`session_id`)")
                    db.execSQL("CREATE INDEX `index_chat_messages_created_at` ON `chat_messages` (`created_at`)")
                    db.execSQL("CREATE TABLE `issues` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `title` TEXT NOT NULL, `file_path` TEXT, `line_number` INTEGER, `milestone` TEXT, `is_done` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                    db.execSQL("CREATE INDEX `index_issues_project_id` ON `issues` (`project_id`)")
                    db.execSQL("CREATE INDEX `index_issues_is_done` ON `issues` (`is_done`)")
                    db.execSQL("CREATE TABLE `terminal_commands` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `command` TEXT NOT NULL, `label` TEXT, `is_preset` INTEGER NOT NULL, `executed_at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                    db.execSQL("CREATE INDEX `index_terminal_commands_project_id` ON `terminal_commands` (`project_id`)")
                    db.execSQL("CREATE INDEX `index_terminal_commands_is_preset` ON `terminal_commands` (`is_preset`)")
                    db.execSQL("CREATE INDEX `index_terminal_commands_executed_at` ON `terminal_commands` (`executed_at`)")
                    db.execSQL("CREATE TABLE `workspace_checkpoints` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `label` TEXT NOT NULL, `touched_files_json` TEXT NOT NULL, `snapshot_path` TEXT NOT NULL, `created_at` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`project_id`) REFERENCES `projects`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                    db.execSQL("CREATE INDEX `index_workspace_checkpoints_project_id` ON `workspace_checkpoints` (`project_id`)")
                    db.execSQL("CREATE INDEX `index_workspace_checkpoints_created_at` ON `workspace_checkpoints` (`created_at`)")
                    db.execSQL("CREATE TABLE `social_profiles_cache` (`handle_key` TEXT NOT NULL, `github_id` INTEGER NOT NULL, `github_login` TEXT NOT NULL, `handle` TEXT NOT NULL, `display_name` TEXT NOT NULL, `bio` TEXT NOT NULL, `avatar_url` TEXT NOT NULL, `languages_json` TEXT NOT NULL, `pinned_repos_json` TEXT NOT NULL, `is_founder` INTEGER NOT NULL, `followers_count` INTEGER NOT NULL, `following_count` INTEGER NOT NULL, `is_following` INTEGER NOT NULL, `is_blocked` INTEGER NOT NULL, `cached_at_ms` INTEGER NOT NULL, PRIMARY KEY(`handle_key`))")
                    db.execSQL("CREATE INDEX `index_social_profiles_cache_github_id` ON `social_profiles_cache` (`github_id`)")
                    db.execSQL("CREATE INDEX `index_social_profiles_cache_is_following` ON `social_profiles_cache` (`is_following`)")
                    db.execSQL("CREATE TABLE `social_stories_cache` (`id` TEXT NOT NULL, `author_github_id` INTEGER NOT NULL, `author_handle` TEXT NOT NULL, `author_login` TEXT NOT NULL, `author_display_name` TEXT NOT NULL, `author_avatar_url` TEXT NOT NULL, `author_is_founder` INTEGER NOT NULL, `code` TEXT NOT NULL, `language` TEXT NOT NULL, `caption` TEXT NOT NULL, `repo_slug` TEXT, `allow_clone` INTEGER NOT NULL, `view_count` INTEGER NOT NULL, `has_viewed` INTEGER NOT NULL, `created_at_ms` INTEGER NOT NULL, `expires_at_ms` INTEGER NOT NULL, `cached_at_ms` INTEGER NOT NULL, `story_type` TEXT NOT NULL DEFAULT 'code', `image_url` TEXT, `audience` TEXT NOT NULL DEFAULT 'followers', `is_starred` INTEGER NOT NULL DEFAULT 0, `star_count` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))")
                    db.execSQL("CREATE INDEX `index_social_stories_cache_author_github_id` ON `social_stories_cache` (`author_github_id`)")
                    db.execSQL("CREATE INDEX `index_social_stories_cache_expires_at_ms` ON `social_stories_cache` (`expires_at_ms`)")

                    // Pre-populate v8 data
                    db.execSQL("INSERT INTO `projects` VALUES ('p1','Demo','android','local','main',NULL,'/tmp/demo',1,1,1,NULL)")
                    db.execSQL("INSERT INTO `chat_sessions` VALUES ('s1','p1','Thread 1','auto',1,1)")
                    db.execSQL("INSERT INTO `chat_messages` VALUES ('m1','s1','assistant','Migrated message',10,4,NULL,0,0,NULL,NULL)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val v8Helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        v8Helper.writableDatabase.close()
        v8Helper.close()

        val tempFilesDir: File = createTempDirectory("phase13c_diffs").toFile()
        try {
            // Open with Room v9 + MIGRATION_8_9 (no destructive fallback!)
            var db = Room.databaseBuilder(context, CodeveanDatabase::class.java, dbName)
                .addMigrations(CodeveanDatabase.MIGRATION_8_9)
                .build()

            val preserved = db.chatMessageDao().getWithDiffsBySessionOnce("s1")
            assertEquals(1, preserved.size)
            assertEquals("Migrated message", preserved[0].message.content)

            // Persist two multi-write diffs on m1: one small (inline) and one > 64KB (spilled to file)
            val smallDiff = WriteApprovalData(
                id = "diff_small",
                filePath = "A.kt",
                fileName = "A.kt",
                shortSummary = "Updated A.kt",
                beforeLines = listOf("fun a() = 0"),
                proposedLines = listOf("fun a() = 1"),
                unifiedLines = listOf(
                    DiffLine(DiffLineKind.REMOVED, "fun a() = 0", oldLineNumber = 1),
                    DiffLine(DiffLineKind.ADDED, "fun a() = 1", newLineNumber = 1)
                ),
                originalContent = "fun a() = 0",
                proposedContent = "fun a() = 1",
                status = WriteGateStatus.PENDING
            )
            val largeContent = "x".repeat(80 * 1024)
            val largeDiff = WriteApprovalData(
                id = "diff_large",
                filePath = "Big.kt",
                fileName = "Big.kt",
                shortSummary = "Updated Big.kt",
                beforeLines = emptyList(),
                proposedLines = listOf(largeContent),
                unifiedLines = listOf(
                    DiffLine(DiffLineKind.ADDED, "large update", newLineNumber = 1)
                ),
                proposedContent = largeContent,
                status = WriteGateStatus.ACCEPTED
            )
            val smallEntity = MessageDiffStorageHelper.toEntity("m1", smallDiff, tempFilesDir, "call_1")
            val largeEntity = MessageDiffStorageHelper.toEntity("m1", largeDiff, tempFilesDir, "call_2")

            assertNotNull(smallEntity.diffContent)
            assertNull(smallEntity.diffFilePath)
            assertNull(largeEntity.diffContent)
            assertNotNull(largeEntity.diffFilePath)

            db.messageDiffDao().insertAll(listOf(smallEntity, largeEntity))
            db.messageDiffDao().updateStatus("diff_small", WriteGateStatus.ACCEPTED.name)
            db.close()

            // Reopen DB to verify durability across app kill / restart
            db = Room.databaseBuilder(context, CodeveanDatabase::class.java, dbName)
                .addMigrations(CodeveanDatabase.MIGRATION_8_9)
                .build()
            val reloaded = db.chatMessageDao().getWithDiffsBySessionOnce("s1")
            assertEquals(1, reloaded.size)
            assertEquals(2, reloaded[0].diffs.size)

            val restoredSmall = MessageDiffStorageHelper.fromEntity(reloaded[0].diffs.first { it.diffId == "diff_small" }, tempFilesDir)
            val restoredLarge = MessageDiffStorageHelper.fromEntity(reloaded[0].diffs.first { it.diffId == "diff_large" }, tempFilesDir)
            assertEquals(WriteGateStatus.ACCEPTED, restoredSmall.status)
            assertEquals("fun a() = 1", restoredSmall.proposedContent)
            assertEquals(largeContent, restoredLarge.proposedContent)
            db.close()
        } finally {
            dbFile.delete()
            tempFilesDir.deleteRecursively()
        }
    }
}
