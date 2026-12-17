package com.sidvean.codevean.feature.social

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import com.sidvean.codevean.core.data.local.SocialStoryCacheEntity
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.social.CreateStoryRequest
import com.sidvean.codevean.core.data.social.STORY_AUDIENCE_FOLLOWERS
import com.sidvean.codevean.core.data.social.STORY_AUDIENCE_MUTUALS
import com.sidvean.codevean.core.data.social.SocialApiClient
import com.sidvean.codevean.core.data.social.SocialRepository
import com.sidvean.codevean.core.data.social.SocialStory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SocialPrivacyAndActivityTest {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun buildApi(
        token: String? = "gho_test_token",
        handler: (okhttp3.Request) -> Pair<Int, String>
    ): SocialApiClient {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val (code, body) = handler(req)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "ERR")
                    .body(body.toResponseBody(jsonMediaType))
                    .build()
            }
            .build()
        return SocialApiClient(
            okHttpClient = client,
            tokenProvider = { token },
            baseUrl = "https://social.example.test",
            trustedBaseUrl = "https://social.example.test"
        )
    }

    @Test
    fun `createStory and createPhotoStory send X-Story-Audience header for followers and mutuals`() = runTest {
        val capturedHeaders = mutableListOf<Pair<String, String?>>()
        val storyJson = """
            {
              "story": {
                "id": "st_1",
                "authorGithubId": 10,
                "authorLogin": "sidvean",
                "authorHandle": "sidvean",
                "authorDisplayName": "Sid",
                "language": "Kotlin",
                "code": "println(1)",
                "caption": "shipping",
                "audience": "mutuals",
                "isStarred": false,
                "starCount": 0,
                "viewCount": 0
              }
            }
        """.trimIndent()
        val api = buildApi { req ->
            capturedHeaders += req.url.encodedPath to req.header("X-Story-Audience")
            200 to storyJson
        }

        val codeRes = api.createStory(
            request = CreateStoryRequest(
                code = "println(1)",
                language = "Kotlin",
                caption = "shipping",
                repoSlug = null,
                allowClone = false
            ),
            audience = STORY_AUDIENCE_MUTUALS
        )
        assertTrue(codeRes.isSuccess)
        assertEquals(STORY_AUDIENCE_MUTUALS, codeRes.getOrThrow().audience)

        val tempImage = File.createTempFile("story_test_", ".webp").apply {
            writeBytes(byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x00, 0x00))
            deleteOnExit()
        }
        val photoRes = api.createPhotoStory(
            imageFile = tempImage,
            caption = "desk setup",
            repoSlug = null,
            allowClone = false,
            audience = STORY_AUDIENCE_FOLLOWERS
        )
        assertTrue(photoRes.isSuccess)

        assertEquals(
            listOf(
                "/stories" to "mutuals",
                "/stories/photo" to "followers"
            ),
            capturedHeaders
        )
    }

    @Test
    fun `getFollowers returns hidden flag when target keeps connections private`() = runTest {
        val api = buildApi {
            200 to """{"followers":[],"hidden":true}"""
        }
        val res = api.getFollowers("private_dev").getOrThrow()
        assertTrue(res.hidden)
        assertTrue(res.users.isEmpty())
    }

    @Test
    fun `getStoryViewers parses viewers and sorts starred viewers to the top`() = runTest {
        var capturedPath: String? = null
        val payload = """
            {
              "viewCount": 3,
              "starCount": 1,
              "viewers": [
                {
                  "githubId": 1,
                  "handle": "alpha",
                  "displayName": "Alpha",
                  "avatarUrl": "",
                  "viewedAt": 2000,
                  "hasStarred": false
                },
                {
                  "githubId": 2,
                  "handle": "beta",
                  "displayName": "Beta",
                  "avatarUrl": "",
                  "viewedAt": 1000,
                  "hasStarred": true
                },
                {
                  "githubId": 3,
                  "handle": "gamma",
                  "displayName": "Gamma",
                  "avatarUrl": "",
                  "viewedAt": 3000,
                  "hasStarred": false
                }
              ]
            }
        """.trimIndent()
        val api = buildApi { req ->
            capturedPath = req.url.encodedPath
            200 to payload
        }

        val resp = api.getStoryViewers("story_42").getOrThrow()
        assertEquals("/stories/story_42/viewers", capturedPath)
        assertEquals(3, resp.viewCount)
        assertEquals(1, resp.starCount)
        assertEquals(
            listOf("beta", "gamma", "alpha"),
            resp.sortedViewers.map { it.normalizedHandle }
        )
        assertTrue(resp.sortedViewers.first().hasStarred)
    }

    @Test
    fun `starStory and unstarStory hit POST and DELETE star endpoints`() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val api = buildApi { req ->
            calls += req.method to req.url.encodedPath
            200 to """{"ok":true}"""
        }

        assertTrue(api.starStory("st_99").isSuccess)
        assertTrue(api.unstarStory("st_99").isSuccess)
        assertEquals(
            listOf(
                "POST" to "/stories/st_99/star",
                "DELETE" to "/stories/st_99/star"
            ),
            calls
        )
    }

    @Test
    fun `privacy endpoints get, update, hide, and unhide stories work end-to-end`() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val api = buildApi { req ->
            calls += req.method to req.url.encodedPath
            when (req.url.encodedPath) {
                "/me/privacy" -> 200 to """
                    {
                      "hideFollowLists": true,
                      "hiddenStoryUsers": [
                        {
                          "githubId": 77,
                          "handle": "muted_dev",
                          "displayName": "Muted Dev",
                          "avatarUrl": ""
                        }
                      ]
                    }
                """.trimIndent()
                else -> 200 to """{"ok":true}"""
            }
        }

        val loaded = api.getPrivacySettings().getOrThrow()
        assertTrue(loaded.hideFollowLists)
        assertEquals(1, loaded.hiddenStoryUsers.size)
        assertEquals(77L, loaded.hiddenStoryUsers.first().githubId)

        val updated = api.updatePrivacySettings(hideFollowLists = true).getOrThrow()
        assertTrue(updated.hideFollowLists)

        assertTrue(api.hideStoriesFromUser(77L).isSuccess)
        assertTrue(api.unhideStoriesFromUser(77L).isSuccess)
        assertEquals(
            listOf(
                "GET" to "/me/privacy",
                "PUT" to "/me/privacy",
                "POST" to "/me/story-hidden/77",
                "DELETE" to "/me/story-hidden/77"
            ),
            calls
        )
    }

    @Test
    fun `activity feed get and markActivityRead parse follow and story_star events`() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val api = buildApi { req ->
            calls += req.method to req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" }.orEmpty())
            when (req.url.encodedPath) {
                "/me/activity" -> 200 to """
                    {
                      "unreadCount": 2,
                      "events": [
                        {
                          "id": "ev_1",
                          "type": "follow",
                          "actorGithubId": 501,
                          "actorHandle": "ada",
                          "actorDisplayName": "Ada",
                          "actorAvatarUrl": "",
                          "isMutual": false,
                          "createdAt": 1700000000000
                        },
                        {
                          "id": "ev_2",
                          "type": "story_star",
                          "actorGithubId": 502,
                          "actorHandle": "grace",
                          "actorDisplayName": "Grace",
                          "actorAvatarUrl": "",
                          "storyId": "st_88",
                          "isMutual": true,
                          "createdAt": 1700000005000
                        }
                      ]
                    }
                """.trimIndent()
                else -> 200 to """{"ok":true}"""
            }
        }

        val feed = api.getActivityFeed(limit = 50).getOrThrow()
        assertEquals(2, feed.unreadCount)
        assertEquals(2, feed.items.size)
        assertEquals("follow", feed.items[0].type)
        assertFalse(feed.items[0].isMutual)
        assertEquals("story_star", feed.items[1].type)
        assertEquals("st_88", feed.items[1].storyId)

        assertTrue(api.markActivityRead().isSuccess)
        assertEquals(
            listOf(
                "GET" to "/me/activity?limit=50",
                "POST" to "/me/activity/read"
            ),
            calls
        )
    }

    @Test
    fun `admin reports list and resolve endpoints parse storyId and status`() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val api = buildApi { req ->
            calls += req.method to req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" }.orEmpty())
            when (req.url.encodedPath) {
                "/admin/reports" -> 200 to """
                    {
                      "reports": [
                        {
                          "id": "rep_1",
                          "reporterHandle": "alice",
                          "targetType": "story",
                          "targetId": "st_555",
                          "targetHandle": "spammer",
                          "storyId": "st_555",
                          "reason": "spam link",
                          "status": "open",
                          "createdAt": 1700000000000
                        },
                        {
                          "id": "rep_2",
                          "reporterHandle": "bob",
                          "targetType": "user",
                          "targetId": "999",
                          "targetHandle": "impostor",
                          "reason": "impersonation",
                          "status": "resolved",
                          "createdAt": 1700000000000
                        }
                      ]
                    }
                """.trimIndent()
                else -> 200 to """{"ok":true}"""
            }
        }

        val reports = api.getAdminReports(limit = 50).getOrThrow()
        assertEquals(2, reports.size)
        assertEquals("st_555", reports[0].effectiveStoryId)
        assertFalse(reports[0].isResolved)
        assertNull(reports[1].effectiveStoryId)
        assertTrue(reports[1].isResolved)

        assertTrue(api.resolveAdminReport("rep_1").isSuccess)
        assertEquals(
            listOf(
                "GET" to "/admin/reports?limit=50",
                "POST" to "/admin/reports/rep_1/resolve"
            ),
            calls
        )
    }

    @Test
    fun `SettingsRepository persists one-time has_seen_star_hint flag`() = runTest {
        val repo = SettingsRepository(RuntimeEnvironment.getApplication())
        assertFalse(repo.settingsFlow.first().hasSeenStarHint)

        repo.setHasSeenStarHint(true)
        assertTrue(repo.settingsFlow.first().hasSeenStarHint)
    }

    @Test
    fun `admin reports parser accepts reporter_id fallback key`() = runTest {
        val api = buildApi {
            200 to """
                {
                  "reports": [
                    {
                      "id": "rep_fallback_1",
                      "reporter_id": 424242,
                      "reporterHandle": "dev_reporter",
                      "targetType": "user",
                      "targetId": "999",
                      "targetHandle": "spam_dev",
                      "reason": "spam",
                      "status": "open",
                      "createdAt": 1700000000000
                    }
                  ]
                }
            """.trimIndent()
        }

        val reports = api.getAdminReports(limit = 10).getOrThrow()
        assertEquals(1, reports.size)
        assertEquals(424242L, reports.first().reporterGithubId)
    }

    @Test
    fun `signed-out guards hide story star, story report, and public profile moderation actions`() {
        assertFalse(canShowStoryStarAction(isOwnStory = false, isGitHubConnected = false))
        assertFalse(canShowStoryStarAction(isOwnStory = true, isGitHubConnected = true))
        assertTrue(canShowStoryStarAction(isOwnStory = false, isGitHubConnected = true))

        assertFalse(canShowStoryReportAction(isOwnStory = false, isGitHubConnected = false))
        assertFalse(canShowStoryReportAction(isOwnStory = true, isGitHubConnected = true))
        assertTrue(canShowStoryReportAction(isOwnStory = false, isGitHubConnected = true))

        assertFalse(canShowPublicProfileModerationActions(isSelf = false, isGitHubConnected = false))
        assertFalse(canShowPublicProfileModerationActions(isSelf = true, isGitHubConnected = true))
        assertTrue(canShowPublicProfileModerationActions(isSelf = false, isGitHubConnected = true))
    }

    @Test
    fun `toggleStarStory locks per story against double-taps and only invokes onStarredSuccess after server confirmation`() {
        val now = 1_750_000_000_000L
        val storyId = "st_lock_test"
        val sampleStory = SocialStory(
            id = storyId,
            authorGithubId = 101L,
            authorHandle = "otherdev",
            authorLogin = "otherdev",
            authorDisplayName = "Other Dev",
            authorAvatarUrl = "",
            authorIsFounder = false,
            code = "println(1)",
            language = "Kotlin",
            caption = "hello",
            repoSlug = null,
            allowClone = false,
            viewCount = 0,
            hasViewed = false,
            isStarred = false,
            createdAtEpochMs = now - 5_000L,
            expiresAtEpochMs = now + 3_600_000L
        )
        val cachedEntity = SocialStoryCacheEntity(
            id = storyId,
            authorGithubId = 101L,
            authorHandle = "otherdev",
            authorLogin = "otherdev",
            authorDisplayName = "Other Dev",
            authorAvatarUrl = "",
            authorIsFounder = false,
            code = "println(1)",
            language = "Kotlin",
            caption = "hello",
            repoSlug = null,
            allowClone = false,
            viewCount = 0,
            hasViewed = false,
            isStarred = false,
            createdAtMs = now - 5_000L,
            expiresAtMs = now + 3_600_000L,
            cachedAtMs = now - 5_000L
        )

        // 1. Concurrent double-tap lock + success callback
        val requestStarted = CountDownLatch(1)
        val allowResponse = CountDownLatch(1)
        val networkCalls = AtomicInteger(0)
        val successApi = buildApi {
            networkCalls.incrementAndGet()
            requestStarted.countDown()
            allowResponse.await(5, TimeUnit.SECONDS)
            200 to """{"ok":true}"""
        }
        val dao = InMemorySocialCacheDao()
        runBlocking { dao.upsertStory(cachedEntity) }
        val repo = SocialRepository(apiClient = successApi, cacheDao = dao, clockMs = { now })

        val mainDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(mainDispatcher)
        val vmStore = ViewModelStore()
        val vmJobs = mutableListOf<Job?>()
        try {
            val viewModel = SocialViewModel(
                socialRepository = repo,
                gitHubApiClient = GitHubApiClient(secretVault = null)
            )
            vmStore.put("vm_success", viewModel)
            vmJobs += viewModel.viewModelScope.coroutineContext[Job]
            var confirmedCallbacks = 0
            val doneSignal = CompletableDeferred<Unit>()

            viewModel.toggleStarStory(sampleStory) {
                confirmedCallbacks += 1
                doneSignal.complete(Unit)
            }
            mainDispatcher.scheduler.runCurrent()
            assertTrue(storyId in viewModel.uiState.value.busyStarStoryIds)
            assertTrue(requestStarted.await(3, TimeUnit.SECONDS))

            // Second rapid tap while in flight must be ignored
            viewModel.toggleStarStory(sampleStory.copy(isStarred = true)) {
                confirmedCallbacks += 1
            }
            mainDispatcher.scheduler.runCurrent()
            assertEquals(1, networkCalls.get())

            allowResponse.countDown()
            runBlocking {
                val deadline = System.currentTimeMillis() + 3_000L
                while (storyId in viewModel.uiState.value.busyStarStoryIds && System.currentTimeMillis() < deadline) {
                    mainDispatcher.scheduler.runCurrent()
                    Thread.sleep(10L)
                }
            }
            mainDispatcher.scheduler.runCurrent()

            assertFalse(storyId in viewModel.uiState.value.busyStarStoryIds)
            assertEquals(1, networkCalls.get())
            assertEquals(1, confirmedCallbacks)
            assertTrue(doneSignal.isCompleted)

            // 2. Server 401 failure rolls back and NEVER fires onStarredSuccess
            val failingApi = buildApi { 401 to """{"error":"Unauthorized"}""" }
            val failingDao = InMemorySocialCacheDao()
            runBlocking { failingDao.upsertStory(cachedEntity) }
            val failingVm = SocialViewModel(
                socialRepository = SocialRepository(apiClient = failingApi, cacheDao = failingDao, clockMs = { now }),
                gitHubApiClient = GitHubApiClient(secretVault = null)
            )
            vmStore.put("vm_failing", failingVm)
            vmJobs += failingVm.viewModelScope.coroutineContext[Job]
            var failedCallbackCount = 0
            failingVm.toggleStarStory(sampleStory) {
                failedCallbackCount += 1
            }
            runBlocking {
                val deadline = System.currentTimeMillis() + 3_000L
                while (storyId in failingVm.uiState.value.busyStarStoryIds && System.currentTimeMillis() < deadline) {
                    mainDispatcher.scheduler.runCurrent()
                    Thread.sleep(10L)
                }
                mainDispatcher.scheduler.runCurrent()
            }
            assertFalse(storyId in failingVm.uiState.value.busyStarStoryIds)
            assertEquals(0, failedCallbackCount)
            val persisted = runBlocking { failingDao.observeActiveStories(now).first().first() }
            assertFalse("Failed 401 star must roll back cached state", persisted.isStarred)
        } finally {
            vmStore.clear()
            val deadline = System.currentTimeMillis() + 2_000L
            while (vmJobs.any { it != null && !it.isCompleted } && System.currentTimeMillis() < deadline) {
                mainDispatcher.scheduler.advanceUntilIdle()
                if (vmJobs.any { it != null && !it.isCompleted }) Thread.sleep(10L)
            }
            mainDispatcher.scheduler.advanceUntilIdle()
            Dispatchers.resetMain()
        }
    }
}
