package com.sidvean.codevean.core.data.social

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.local.CodeveanDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SocialRepositoryTest {

    private lateinit var database: CodeveanDatabase
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private var nowMs: Long = 1_700_000_000_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, CodeveanDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun buildRepo(handler: (okhttp3.Request) -> Response): SocialRepository {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()
        val apiClient = SocialApiClient(
            okHttpClient = okHttp,
            tokenProvider = { "gho_test_social_token_123456" },
            baseUrl = "https://social.example.test",
            trustedBaseUrl = "https://social.example.test"
        )
        return SocialRepository(
            apiClient = apiClient,
            cacheDao = database.socialCacheDao(),
            clockMs = { nowMs }
        )
    }

    private fun jsonResponse(request: okhttp3.Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody(jsonMediaType))
            .build()

    @Test
    fun refreshFollowingSilently_reconcilesRoomCacheAndClearsUnfollowedUsers() = runBlocking {
        var followingCallCount = 0
        val repo = buildRepo { request ->
            if (request.url.encodedPath == "/following") {
                followingCallCount++
                val body = if (followingCallCount == 1) {
                    """
                    {
                      "users": [
                        {"githubId": 101, "githubLogin": "alice", "handle": "alice", "displayName": "Alice Dev"},
                        {"githubId": 102, "githubLogin": "bob", "handle": "bob", "displayName": "Bob Dev"}
                      ]
                    }
                    """.trimIndent()
                } else {
                    """
                    {
                      "users": [
                        {"githubId": 102, "githubLogin": "bob", "handle": "bob", "displayName": "Bob Updated"}
                      ]
                    }
                    """.trimIndent()
                }
                jsonResponse(request, 200, body)
            } else {
                jsonResponse(request, 404, """{"message":"Not found"}""")
            }
        }

        val first = repo.refreshFollowingSilently()
        assertTrue(first.isSuccess)
        assertEquals(listOf("alice", "bob"), repo.followingFlow.first().map { it.handle })

        val second = repo.refreshFollowingSilently()
        assertTrue(second.isSuccess)
        val cachedFollowing = repo.followingFlow.first()
        assertEquals(listOf("bob"), cachedFollowing.map { it.handle })
        assertEquals("Bob Updated", cachedFollowing.single().displayName)
    }

    @Test
    fun refreshStoriesFeedSilently_cachesActiveStoriesAndPrunesExpired() = runBlocking {
        val repo = buildRepo { request ->
            if (request.url.encodedPath == "/stories/feed") {
                jsonResponse(
                    request,
                    200,
                    """
                    {
                      "stories": [
                        {
                          "id": "story_fresh",
                          "authorGithubId": 101,
                          "authorHandle": "alice",
                          "authorLogin": "alice",
                          "authorDisplayName": "Alice",
                          "code": "fun main() = println(\"hi\")",
                          "language": "Kotlin",
                          "caption": "Fresh snippet",
                          "createdAtEpochMs": ${nowMs - 10_000L},
                          "expiresAtEpochMs": ${nowMs + 3_600_000L}
                        },
                        {
                          "id": "story_expired",
                          "authorGithubId": 102,
                          "authorHandle": "bob",
                          "authorLogin": "bob",
                          "authorDisplayName": "Bob",
                          "code": "print('old')",
                          "language": "Python",
                          "caption": "Old snippet",
                          "createdAtEpochMs": ${nowMs - 90_000_000L},
                          "expiresAtEpochMs": ${nowMs - 1_000L}
                        }
                      ]
                    }
                    """.trimIndent()
                )
            } else {
                jsonResponse(request, 404, """{"message":"Not found"}""")
            }
        }

        val result = repo.refreshStoriesFeedSilently()
        assertTrue(result.isSuccess)
        val activeStories = repo.observeActiveStories().first()
        assertEquals(1, activeStories.size)
        assertEquals("story_fresh", activeStories.single().id)
    }

    @Test
    fun loadPublicProfile_fallsBackToCacheOffline_andEnforcesTwoWayBlockInvalidation() = runBlocking {
        var simulateOffline = false
        val repo = buildRepo { request ->
            if (simulateOffline) {
                throw IOException("Network unreachable")
            }
            when ("${request.method} ${request.url.encodedPath}") {
                "GET /users/alice" -> jsonResponse(
                    request,
                    200,
                    """
                    {
                      "profile": {
                        "githubId": 101,
                        "githubLogin": "alice",
                        "handle": "alice",
                        "displayName": "Alice",
                        "isFollowing": true,
                        "followersCount": 12
                      }
                    }
                    """.trimIndent()
                )
                "GET /stories/feed" -> jsonResponse(
                    request,
                    200,
                    """
                    {
                      "stories": [
                        {
                          "id": "story_alice_1",
                          "authorGithubId": 101,
                          "authorHandle": "alice",
                          "authorLogin": "alice",
                          "code": "puts(1);",
                          "language": "C",
                          "createdAtEpochMs": ${nowMs - 5_000L},
                          "expiresAtEpochMs": ${nowMs + 86_400_000L}
                        },
                        {
                          "id": "story_bob_1",
                          "authorGithubId": 102,
                          "authorHandle": "bob",
                          "authorLogin": "bob",
                          "code": "puts(2);",
                          "language": "C",
                          "createdAtEpochMs": ${nowMs - 4_000L},
                          "expiresAtEpochMs": ${nowMs + 86_400_000L}
                        }
                      ]
                    }
                    """.trimIndent()
                )
                "POST /block/101" -> jsonResponse(request, 200, "{}")
                "DELETE /block/101" -> jsonResponse(request, 200, "{}")
                else -> jsonResponse(request, 404, """{"message":"Not found"}""")
            }
        }

        // Seed cached profile + following + stories online
        val onlineLoad = repo.loadPublicProfile("@Alice")
        assertFalse(onlineLoad.isFromCache)
        assertNotNull(onlineLoad.profile)
        assertTrue(onlineLoad.profile!!.isFollowing)
        assertTrue(repo.refreshStoriesFeedSilently().isSuccess)
        assertEquals(2, repo.observeActiveStories().first().size)

        // Go offline -> serves cached profile seamlessly
        simulateOffline = true
        val offlineLoad = repo.loadPublicProfile("alice")
        assertTrue(offlineLoad.isFromCache)
        assertEquals(null, offlineLoad.errorMessage)
        assertEquals("alice", offlineLoad.profile?.handle)

        // Come online & block Alice -> purges Alice's stories, clears following, persists block flag
        simulateOffline = false
        val blockRes = repo.blockUser(101L)
        assertTrue(blockRes.isSuccess)
        assertTrue(repo.isHandleBlocked("@alice"))
        assertTrue(repo.followingFlow.first().none { it.githubId == 101L })
        val remainingStories = repo.observeActiveStories().first()
        assertEquals(listOf("story_bob_1"), remainingStories.map { it.id })

        // Even if backend profile payload still says isFollowing=true during sync skew, repo sanitizes it
        val blockedLoad = repo.loadPublicProfile("alice")
        assertTrue(blockedLoad.isBlocked)
        assertFalse(blockedLoad.profile!!.isFollowing)
        assertFalse(blockedLoad.profile!!.isMutual)

        // Unblock clears local block state
        val unblockRes = repo.unblockUser(101L)
        assertTrue(unblockRes.isSuccess)
        assertFalse(repo.isHandleBlocked("alice"))
    }

    @Test
    fun setStoryStarred_appliesOptimisticUpdateAndRollsBackOnServerFailure() = runBlocking {
        var failUnstar = true
        val repo = buildRepo { request ->
            when ("${request.method} ${request.url.encodedPath}") {
                "GET /stories/feed" -> jsonResponse(
                    request,
                    200,
                    """
                    {
                      "stories": [
                        {
                          "id": "s_star_1",
                          "authorGithubId": 101,
                          "authorHandle": "alice",
                          "authorLogin": "alice",
                          "code": "print(42)",
                          "language": "Python",
                          "isStarred": false,
                          "createdAtEpochMs": ${nowMs - 2_000L},
                          "expiresAtEpochMs": ${nowMs + 86_400_000L}
                        }
                      ]
                    }
                    """.trimIndent()
                )
                "POST /stories/s_star_1/star" -> jsonResponse(request, 200, "{}")
                "DELETE /stories/s_star_1/star" -> {
                    if (failUnstar) {
                        jsonResponse(request, 500, """{"message":"Server error"}""")
                    } else {
                        jsonResponse(request, 200, "{}")
                    }
                }
                else -> jsonResponse(request, 404, "{}")
            }
        }

        assertTrue(repo.refreshStoriesFeedSilently().isSuccess)
        assertFalse(repo.observeActiveStories().first().single().isStarred)

        assertTrue(repo.setStoryStarred("s_star_1", starred = true).isSuccess)
        assertTrue(repo.observeActiveStories().first().single().isStarred)

        // Server rejects unstar -> optimistic flag must roll back to true
        val failedUnstar = repo.setStoryStarred("s_star_1", starred = false)
        assertTrue(failedUnstar.isFailure)
        assertTrue(repo.observeActiveStories().first().single().isStarred)

        // Server succeeds unstar -> false persists
        failUnstar = false
        assertTrue(repo.setStoryStarred("s_star_1", starred = false).isSuccess)
        assertFalse(repo.observeActiveStories().first().single().isStarred)
    }
}
