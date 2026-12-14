package com.sidvean.codevean.feature.social

import android.app.Application
import com.sidvean.codevean.core.data.social.SocialApiClient
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.core.data.social.SocialProfileDto
import com.sidvean.codevean.core.data.social.toDomain
import kotlinx.coroutines.test.runTest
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SocialFollowMutualTest {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    @Test
    fun `resolvedIsMutual is true when server flags isMutual or both directions follow`() {
        val mutualFromFlags = SocialProfile(
            githubId = 1L,
            githubLogin = "alice",
            handle = "alice",
            displayName = "Alice",
            bio = "",
            avatarUrl = "",
            languages = emptyList(),
            pinnedRepos = emptyList(),
            isFounder = false,
            followersCount = 10,
            followingCount = 5,
            isFollowing = true,
            followsYou = true,
            isMutual = false
        )
        assertTrue(mutualFromFlags.resolvedIsMutual)

        val mutualFromServerFlag = mutualFromFlags.copy(
            isFollowing = false,
            followsYou = false,
            isMutual = true
        )
        assertTrue(mutualFromServerFlag.resolvedIsMutual)

        val followsYouOnly = mutualFromFlags.copy(
            isFollowing = false,
            followsYou = true,
            isMutual = false
        )
        assertFalse(followsYouOnly.resolvedIsMutual)

        val followingOnly = mutualFromFlags.copy(
            isFollowing = true,
            followsYou = false,
            isMutual = false
        )
        assertFalse(followingOnly.resolvedIsMutual)

        val dtoMapped = SocialProfileDto(
            githubId = 2L,
            githubLogin = "bob",
            handle = "bob",
            displayName = "Bob",
            isFollowing = true,
            followsYou = true,
            isMutual = false
        ).toDomain()
        assertTrue(dtoMapped.followsYou)
        assertTrue(dtoMapped.isMutual)
        assertTrue(dtoMapped.resolvedIsMutual)
    }

    @Test
    fun `getFollowers fetches followers endpoint with optional bearer token and parses mutual fields`() = runTest {
        var capturedPath: String? = null
        var capturedAuth: String? = null
        val payload = """
            {
              "followers": [
                {
                  "githubId": 101,
                  "githubLogin": "ada",
                  "handle": "ada",
                  "displayName": "Ada Lovelace",
                  "isFounder": false,
                  "isFollowing": true,
                  "followsYou": true,
                  "isMutual": true
                },
                {
                  "githubId": 102,
                  "githubLogin": "linus",
                  "handle": "linus",
                  "displayName": "Linus",
                  "isFounder": false,
                  "isFollowing": false,
                  "followsYou": true,
                  "isMutual": false
                }
              ]
            }
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedPath = req.url.encodedPath
                capturedAuth = req.header("Authorization")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody(jsonMediaType))
                    .build()
            }
            .build()

        val api = SocialApiClient(
            okHttpClient = client,
            tokenProvider = { "gho_test_token" },
            baseUrl = "https://social.example.test",
            trustedBaseUrl = "https://social.example.test"
        )

        val result = api.getFollowers("@SidVean")
        assertTrue(result.isSuccess)
        assertEquals("/users/sidvean/followers", capturedPath)
        assertEquals("Bearer gho_test_token", capturedAuth)

        val followList = result.getOrThrow()
        assertFalse(followList.hidden)
        val list = followList.users
        assertEquals(2, list.size)
        assertEquals("ada", list[0].normalizedHandle)
        assertTrue(list[0].resolvedIsMutual)
        assertTrue(list[0].followsYou)
        assertEquals("linus", list[1].normalizedHandle)
        assertFalse(list[1].resolvedIsMutual)
        assertTrue(list[1].followsYou)
    }

    @Test
    fun `getFollowingForUser fetches following endpoint without requiring auth`() = runTest {
        var capturedPath: String? = null
        var capturedAuth: String? = "UNSET"
        val payload = """
            {
              "following": [
                {
                  "githubId": 201,
                  "githubLogin": "sidvean",
                  "handle": "sidvean",
                  "displayName": "Sid",
                  "isFounder": true,
                  "isFollowing": true,
                  "followsYou": true
                }
              ]
            }
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedPath = req.url.encodedPath
                capturedAuth = req.header("Authorization")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody(jsonMediaType))
                    .build()
            }
            .build()

        val api = SocialApiClient(
            okHttpClient = client,
            tokenProvider = { null },
            baseUrl = "https://social.example.test",
            trustedBaseUrl = "https://social.example.test"
        )

        val result = api.getFollowingForUser("dev_one")
        assertTrue(result.isSuccess)
        assertEquals("/users/dev_one/following", capturedPath)
        assertNull(capturedAuth)

        val followList = result.getOrThrow()
        assertFalse(followList.hidden)
        val list = followList.users
        assertEquals(1, list.size)
        assertTrue(list[0].isFounder)
        assertTrue(list[0].resolvedIsMutual)
    }

    @Test
    fun `filterFollowListUsers filters All vs Mutuals accurately`() {
        val mutualA = SocialProfile(
            githubId = 1L,
            githubLogin = "mutual_a",
            handle = "mutual_a",
            displayName = "Mutual A",
            bio = "",
            avatarUrl = "",
            languages = emptyList(),
            pinnedRepos = emptyList(),
            isFounder = false,
            followersCount = 2,
            followingCount = 2,
            isFollowing = true,
            followsYou = true,
            isMutual = false
        )
        val mutualB = mutualA.copy(
            githubId = 2L,
            githubLogin = "mutual_b",
            handle = "mutual_b",
            displayName = "Mutual B",
            isFollowing = false,
            followsYou = false,
            isMutual = true
        )
        val nonMutual = mutualA.copy(
            githubId = 3L,
            githubLogin = "one_way",
            handle = "one_way",
            displayName = "One Way",
            isFollowing = false,
            followsYou = true,
            isMutual = false
        )

        val all = listOf(mutualA, nonMutual, mutualB)
        assertEquals(3, filterFollowListUsers(all, FollowListFilter.ALL).size)

        val mutuals = filterFollowListUsers(all, FollowListFilter.MUTUALS)
        assertEquals(2, mutuals.size)
        assertEquals(listOf("mutual_a", "mutual_b"), mutuals.map { it.normalizedHandle })
    }
}
