package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.feature.projects.GlobalRepoSearchCoordinator
import com.sidvean.codevean.feature.projects.formatGitHubRepoSize
import com.sidvean.codevean.feature.projects.formatGitHubStars
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GitHubGlobalRepoSearchTest {

    private fun stubClient(
        token: String? = null,
        handler: (Request) -> Response
    ): GitHubApiClient {
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain -> handler(chain.request()) }
            .build()
        return GitHubApiClient(
            secretVault = null,
            okHttpClient = okHttp,
            tokenProvider = { token }
        )
    }

    private fun jsonResponse(
        request: Request,
        code: Int = 200,
        body: String,
        headers: Map<String, String> = emptyMap()
    ): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
        headers.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    @Test
    fun `searchPublicRepositories url encodes query and language qualifier and parses stargazers_count and size`() = runTest {
        var capturedRequest: Request? = null
        val payload = """
            {
              "total_count": 2,
              "incomplete_results": false,
              "items": [
                {
                  "id": 101,
                  "name": "llama.cpp",
                  "full_name": "ggerganov/llama.cpp",
                  "private": false,
                  "default_branch": "master",
                  "language": "C++",
                  "description": "LLM inference in C/C++",
                  "stargazers_count": 72450,
                  "size": 124928,
                  "updated_at": "2026-12-01T10:00:00Z"
                }
              ]
            }
        """.trimIndent()

        val client = stubClient(token = "gho_test_token") { req ->
            capturedRequest = req
            jsonResponse(req, body = payload)
        }

        val result = client.searchPublicRepositories(
            query = "llama inference",
            language = "C++",
            sort = "stars",
            perPage = 20,
            page = 1
        )

        assertTrue(result.isSuccess)
        val req = capturedRequest!!
        assertEquals("Bearer gho_test_token", req.header("Authorization"))
        assertEquals("/search/repositories", req.url.encodedPath)
        assertEquals("llama inference language:C++", req.url.queryParameter("q"))
        assertEquals("stars", req.url.queryParameter("sort"))
        assertEquals("desc", req.url.queryParameter("order"))
        assertEquals("20", req.url.queryParameter("per_page"))
        assertEquals("1", req.url.queryParameter("page"))
        assertTrue(req.url.encodedQuery.orEmpty().contains("language%3AC%2B%2B"))

        val items = result.getOrThrow()
        assertEquals(1, items.size)
        val repo = items.first()
        assertEquals("ggerganov/llama.cpp", repo.fullName)
        assertEquals("master", repo.defaultBranch)
        assertEquals("C++", repo.language)
        assertEquals(72450, repo.stargazersCount)
        assertEquals(124928, repo.size)
        assertEquals("2026-12-01T10:00:00Z", repo.updatedAt)
    }

    @Test
    fun `searchPublicRepositories succeeds unauthenticated without Authorization header`() = runTest {
        var capturedAuthHeader: String? = "unexpected"
        var capturedSort: String? = "unexpected"
        val payload = """
            {
              "total_count": 1,
              "items": [
                {
                  "id": 202,
                  "name": "compose-samples",
                  "full_name": "android/compose-samples",
                  "default_branch": "main",
                  "language": "Kotlin",
                  "stargazers_count": 21500,
                  "size": 4300
                }
              ]
            }
        """.trimIndent()

        val client = stubClient(token = null) { req ->
            capturedAuthHeader = req.header("Authorization")
            capturedSort = req.url.queryParameter("sort")
            jsonResponse(req, body = payload)
        }

        val result = client.searchPublicRepositories(
            query = "compose",
            language = "Kotlin",
            sort = ""
        )

        assertTrue(result.isSuccess)
        assertNull(capturedAuthHeader)
        assertNull(capturedSort)
        val repo = result.getOrThrow().single()
        assertEquals("android/compose-samples", repo.fullName)
        assertEquals(21500, repo.stargazersCount)
        assertEquals(4300, repo.size)
    }

    @Test
    fun `searchPublicRepositories maps 403 rate limit and 429 to friendly rate limit message`() = runTest {
        val client403 = stubClient(token = null) { req ->
            jsonResponse(
                request = req,
                code = 403,
                body = """{"message":"API rate limit exceeded for 1.2.3.4"}""",
                headers = mapOf("X-RateLimit-Remaining" to "0")
            )
        }
        val res403 = client403.searchPublicRepositories(query = "android")
        assertTrue(res403.isFailure)
        val err403 = res403.exceptionOrNull() as GitHubApiException.HttpFailure
        assertEquals(403, err403.httpCode)
        assertEquals(GitHubApiClient.SEARCH_RATE_LIMIT_MESSAGE, err403.detail)

        val client429 = stubClient(token = null) { req ->
            jsonResponse(
                request = req,
                code = 429,
                body = """{"message":"Secondary rate limit"}"""
            )
        }
        val res429 = client429.searchPublicRepositories(query = "android")
        assertTrue(res429.isFailure)
        val err429 = res429.exceptionOrNull() as GitHubApiException.HttpFailure
        assertEquals(429, err429.httpCode)
        assertEquals(GitHubApiClient.SEARCH_RATE_LIMIT_MESSAGE, err429.detail)
    }

    @Test
    fun `rapid typing cancels prior debounced search jobs so only latest query executes`() = runTest {
        val executedQueries = mutableListOf<String>()
        var startedCount = 0
        val completedResults = mutableListOf<List<GitHubRepoDto>>()

        val coordinator = GlobalRepoSearchCoordinator(
            scope = this,
            debounceMs = 450L,
            searchFn = { query, language, sortApiValue ->
                executedQueries += "$query|${language.orEmpty()}|$sortApiValue"
                Result.success(
                    listOf(
                        GitHubRepoDto(
                            id = 1L,
                            name = query,
                            fullName = "owner/$query",
                            stargazersCount = 42,
                            size = 512
                        )
                    )
                )
            }
        )

        coordinator.schedule("ko", null, "stars", immediate = false, onStart = { startedCount++ }) {
            it.getOrNull()?.let { list -> completedResults += list }
        }
        advanceTimeBy(200L)
        coordinator.schedule("kotl", null, "stars", immediate = false, onStart = { startedCount++ }) {
            it.getOrNull()?.let { list -> completedResults += list }
        }
        advanceTimeBy(200L)
        coordinator.schedule("kotlin", "Kotlin", "stars", immediate = false, onStart = { startedCount++ }) {
            it.getOrNull()?.let { list -> completedResults += list }
        }

        // Before 450ms elapses from the final keystroke, nothing should have executed
        advanceTimeBy(449L)
        assertTrue(executedQueries.isEmpty())
        assertEquals(0, startedCount)

        // After 450ms elapses, only the latest query executes
        advanceTimeBy(2L)
        advanceUntilIdle()
        assertEquals(listOf("kotlin|Kotlin|stars"), executedQueries)
        assertEquals(1, startedCount)
        assertEquals(1, completedResults.size)
        assertEquals("owner/kotlin", completedResults.single().single().fullName)
    }

    @Test
    fun `formatting helpers format star counts and repository sizes cleanly`() {
        assertEquals("950", formatGitHubStars(950))
        assertEquals("1.4k", formatGitHubStars(1420))
        assertEquals("2k", formatGitHubStars(2000))
        assertEquals("125k", formatGitHubStars(125400))

        assertEquals("320 KB", formatGitHubRepoSize(320))
        assertEquals("4.2 MB", formatGitHubRepoSize(4300))
        assertEquals("122 MB", formatGitHubRepoSize(124928))
    }

    @Test
    fun `searchPublicRepositories falls back to unauthenticated retry on HTTP 401 and notifies callback`() = runTest {
        val observedAuthHeaders = mutableListOf<String?>()
        var unauthorizedCallbackCount = 0
        val payload = """
            {
              "total_count": 1,
              "items": [
                {
                  "id": 303,
                  "name": "okhttp",
                  "full_name": "square/okhttp",
                  "default_branch": "master",
                  "language": "Kotlin",
                  "stargazers_count": 46200,
                  "size": 24800
                }
              ]
            }
        """.trimIndent()

        val client = stubClient(token = "gho_expired_token") { req ->
            val auth = req.header("Authorization")
            observedAuthHeaders += auth
            if (auth != null) {
                jsonResponse(
                    request = req,
                    code = 401,
                    body = """{"message":"Bad credentials"}"""
                )
            } else {
                jsonResponse(request = req, code = 200, body = payload)
            }
        }

        val result = client.searchPublicRepositories(
            query = "okhttp",
            language = "Kotlin",
            onUnauthorized = { unauthorizedCallbackCount++ }
        )

        assertTrue(result.isSuccess)
        assertEquals(listOf("Bearer gho_expired_token", null), observedAuthHeaders)
        assertEquals(1, unauthorizedCallbackCount)
        assertEquals("square/okhttp", result.getOrThrow().single().fullName)
    }

    @Test
    fun `searchPublicRepositories 401 fallback still maps retry 403 rate limit cleanly`() = runTest {
        var calls = 0
        var unauthorizedNotified = false
        val client = stubClient(token = "gho_expired_token") { req ->
            calls++
            if (req.header("Authorization") != null) {
                jsonResponse(req, code = 401, body = """{"message":"Bad credentials"}""")
            } else {
                jsonResponse(req, code = 403, body = """{"message":"API rate limit exceeded"}""")
            }
        }

        val result = client.searchPublicRepositories(
            query = "compose",
            onUnauthorized = { unauthorizedNotified = true }
        )

        assertTrue(result.isFailure)
        assertEquals(2, calls)
        assertTrue(unauthorizedNotified)
        val err = result.exceptionOrNull() as GitHubApiException.HttpFailure
        assertEquals(403, err.httpCode)
        assertEquals(GitHubApiClient.SEARCH_RATE_LIMIT_MESSAGE, err.detail)
    }
}
