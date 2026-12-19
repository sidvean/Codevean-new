package com.sidvean.codevean.core.data.remote

import android.util.Base64
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

@Serializable
data class GitHubUserDto(
    val login: String,
    val name: String? = null,
    val email: String? = null,
    @SerialName("avatar_url")
    val avatarUrl: String? = null,
    @kotlinx.serialization.Transient
    val scopes: Set<String> = emptySet()
)

@Serializable
data class GitHubRepoDto(
    val id: Long = 0L,
    val name: String,
    @SerialName("full_name")
    val fullName: String,
    val private: Boolean = false,
    @SerialName("default_branch")
    val defaultBranch: String = "main",
    val language: String? = null,
    val description: String? = null,
    @SerialName("stargazers_count")
    val stargazersCount: Int = 0,
    val size: Int = 0,
    @SerialName("updated_at")
    val updatedAt: String? = null
)

@Serializable
data class GitHubRepoSearchResponseDto(
    @SerialName("total_count")
    val totalCount: Int = 0,
    @SerialName("incomplete_results")
    val incompleteResults: Boolean = false,
    val items: List<GitHubRepoDto> = emptyList()
)

@Serializable
data class GitHubGistDto(
    val id: String = "",
    @SerialName("html_url")
    val htmlUrl: String = "",
    val description: String? = null,
    val public: Boolean = true
)

@Serializable
data class GitHubBranchDto(
    val name: String
)

@Serializable
private data class GitHubContentEntryDto(
    val name: String = "",
    val path: String = "",
    val type: String = "file",
    val size: Long = 0L
)

@Serializable
private data class GitHubReadmeDto(
    val name: String = "README.md",
    val content: String? = null,
    val encoding: String? = null
)

@Serializable
data class GitHubWorkflowDto(
    val id: Long,
    val name: String,
    val path: String = "",
    val state: String = "active"
)

@Serializable
private data class GitHubWorkflowsResponse(
    val workflows: List<GitHubWorkflowDto> = emptyList()
)

@Serializable
data class GitHubWorkflowRunDto(
    val id: Long,
    val name: String = "Workflow",
    @SerialName("workflow_id")
    val workflowId: Long = 0L,
    val event: String = "",
    @SerialName("run_number")
    val runNumber: Int = 0,
    val status: String = "completed",
    val conclusion: String? = null,
    @SerialName("head_branch")
    val headBranch: String = "main",
    @SerialName("head_sha")
    val headSha: String = "",
    @SerialName("created_at")
    val createdAt: String = "",
    @SerialName("updated_at")
    val updatedAt: String = "",
    @SerialName("html_url")
    val htmlUrl: String = ""
)

@Serializable
data class GitHubRepoCommitSummary(
    val sha: String = "",
    val message: String = ""
)

@Serializable
private data class GitHubCommitSummaryResponseDto(
    val sha: String = "",
    val commit: GitHubCommitSummaryInnerDto = GitHubCommitSummaryInnerDto()
)

@Serializable
private data class GitHubCommitSummaryInnerDto(
    val message: String = ""
)

data class FailedJobLogSummary(
    val jobId: Long,
    val jobName: String,
    val conclusion: String?,
    val failedStepNames: List<String> = emptyList(),
    val failedStepNumbers: List<Int> = emptyList()
)

data class WorkflowFailureLogReport(
    val owner: String,
    val repo: String,
    val runId: Long,
    val runNumber: Int = 0,
    val workflowName: String = "GitHub Actions",
    val branch: String = "main",
    val headSha: String = "",
    val status: String = "completed",
    val conclusion: String? = "failure",
    val htmlUrl: String = "",
    val totalJobs: Int = 0,
    val failedJobs: List<FailedJobLogSummary> = emptyList(),
    val primaryFailedJobName: String? = null,
    val primaryFailedStepName: String? = null,
    val logExcerpt: String = "",
    val wasTruncated: Boolean = false
)

@Serializable
private data class GitHubWorkflowRunsResponse(
    @SerialName("workflow_runs")
    val workflowRuns: List<GitHubWorkflowRunDto> = emptyList()
)

@Serializable
data class GitHubJobStepDto(
    val name: String,
    val status: String = "",
    val conclusion: String? = null,
    val number: Int = 0
)

@Serializable
data class GitHubWorkflowJobDto(
    val id: Long,
    val name: String,
    val status: String = "",
    val conclusion: String? = null,
    val steps: List<GitHubJobStepDto> = emptyList()
)

@Serializable
private data class GitHubWorkflowJobsResponse(
    val jobs: List<GitHubWorkflowJobDto> = emptyList()
)

@Serializable
data class GitHubArtifactDto(
    val id: Long,
    val name: String,
    @SerialName("size_in_bytes")
    val sizeInBytes: Long = 0L,
    val expired: Boolean = false
)

@Serializable
private data class GitHubArtifactsResponse(
    val artifacts: List<GitHubArtifactDto> = emptyList()
)

@Serializable
data class GitHubCodespaceDto(
    val name: String,
    val state: String = "Unknown",
    @SerialName("web_url")
    val webUrl: String = "",
    val repository: GitHubCodespaceRepoDto? = null
)

@Serializable
data class GitHubCodespaceRepoDto(
    @SerialName("full_name")
    val fullName: String = ""
)

@Serializable
private data class GitHubCodespacesResponse(
    val codespaces: List<GitHubCodespaceDto> = emptyList()
)

@Serializable
private data class GitRefResponse(
    val ref: String = "",
    @SerialName("object")
    val refObject: GitRefObjectDto
)

@Serializable
private data class GitRefObjectDto(
    val sha: String
)

@Serializable
private data class GitCommitResponse(
    val sha: String,
    val tree: GitRefObjectDto
)

@Serializable
private data class CreateBlobRequest(
    val content: String,
    val encoding: String = "base64"
)

@Serializable
private data class CreateBlobResponse(
    val sha: String
)

@Serializable
private data class CreateTreeEntry(
    val path: String,
    val mode: String = "100644",
    val type: String = "blob",
    val sha: String
)

@Serializable
private data class CreateTreeRequest(
    @SerialName("base_tree")
    val baseTree: String,
    val tree: List<CreateTreeEntry>
)

@Serializable
private data class CreateTreeResponse(
    val sha: String
)

@Serializable
private data class CreateCommitAuthor(
    val name: String,
    val email: String
)

@Serializable
private data class CreateCommitRequest(
    val message: String,
    val tree: String,
    val parents: List<String>,
    val author: CreateCommitAuthor? = null
)

@Serializable
private data class UpdateRefRequest(
    val sha: String,
    val force: Boolean = false
)

@Serializable
private data class WorkflowDispatchRequest(
    val ref: String,
    val inputs: Map<String, String>? = null
)

@Serializable
private data class CreateCodespaceRequest(
    val ref: String? = null
)

@Serializable
private data class CreateRepositoryRequest(
    val name: String,
    val description: String = "",
    val private: Boolean = true,
    @SerialName("auto_init")
    val autoInit: Boolean = true
)

@Serializable
private data class PutContentFileRequest(
    val message: String,
    val content: String,
    val branch: String,
    val author: CreateCommitAuthor? = null
)

@Serializable
private data class PutContentFileResponse(
    val commit: GitRefObjectDto? = null
)

@Serializable
private data class GitHubErrorBody(
    val message: String? = null
)

@Serializable
private data class CreateGitRefRequest(
    val ref: String,
    val sha: String
)

@Serializable
private data class CreatePullRequestBody(
    val title: String,
    val head: String,
    val base: String,
    val body: String = ""
)

@Serializable
data class GitHubPullRequestDto(
    val id: Long = 0L,
    val number: Int,
    val title: String,
    val state: String = "open",
    @SerialName("html_url")
    val htmlUrl: String = ""
)

@Serializable
data class GitHubIssueMilestoneDto(
    val number: Int = 0,
    val title: String = ""
)

@Serializable
data class GitHubIssueDto(
    val id: Long = 0L,
    val number: Int,
    val title: String,
    val state: String = "open",
    val body: String? = null,
    @SerialName("html_url")
    val htmlUrl: String = "",
    @SerialName("updated_at")
    val updatedAt: String = "",
    val milestone: GitHubIssueMilestoneDto? = null,
    @SerialName("pull_request")
    val pullRequest: JsonElement? = null
)

@Serializable
private data class CreateIssueRequest(
    val title: String,
    val body: String = ""
)

@Serializable
private data class UpdateIssueStateRequest(
    val state: String
)

@Serializable
private data class GitTreeItemDto(
    val path: String = "",
    val mode: String = "",
    val type: String = "",
    val sha: String = ""
)

@Serializable
private data class GitTreeResponse(
    val sha: String = "",
    val tree: List<GitTreeItemDto> = emptyList(),
    val truncated: Boolean = false
)

data class GitHubCommitResult(
    val commitSha: String,
    val filesCommitted: Int
)

data class RepoCloneResult(
    val filesExtracted: Int,
    val detectedTemplateHint: String
)

@Serializable
data class GitHubPagesInfo(
    val isEnabled: Boolean = false,
    @SerialName("html_url")
    val htmlUrl: String? = null,
    val status: String? = null,
    val branch: String? = null,
    val path: String? = null
)

@Serializable
private data class GitHubPagesSourceDto(
    val branch: String? = null,
    val path: String? = null
)

@Serializable
private data class GitHubPagesApiResponseDto(
    @SerialName("html_url")
    val htmlUrl: String? = null,
    val status: String? = null,
    val source: GitHubPagesSourceDto? = null
)

@Serializable
private data class EnableGitHubPagesRequest(
    val source: EnableGitHubPagesSourceRequest
)

@Serializable
private data class EnableGitHubPagesSourceRequest(
    val branch: String,
    val path: String
)

sealed class GitHubApiException(
    val userMessage: String,
    val isAuthIssue: Boolean = false,
    val isConflict: Boolean = false
) : Exception(userMessage) {

    data object MissingToken : GitHubApiException(
        userMessage = "Add a GitHub Personal Access Token (Fine-Grained PAT) in Tools -> GitHub & builds first.",
        isAuthIssue = true
    )

    data class Unauthorized(
        val httpCode: Int,
        val detail: String? = null
    ) : GitHubApiException(
        userMessage = if (!detail.isNullOrBlank()) {
            "GitHub authorization error ($httpCode): $detail"
        } else {
            "GitHub token rejected (HTTP $httpCode). Check GitHub login or PAT scopes (Contents, Actions, Codespaces)."
        },
        isAuthIssue = true
    )

    data class EmptyRepository(
        val detail: String = "Remote repository is empty — ready for initial push"
    ) : GitHubApiException(
        userMessage = detail,
        isAuthIssue = false,
        isConflict = false
    )

    data class Conflict(val detail: String) : GitHubApiException(
        userMessage = "Pull/Sync required — $detail",
        isConflict = true
    )

    data class NotFound(val detail: String) : GitHubApiException(
        userMessage = detail
    )

    data class HttpFailure(val httpCode: Int, val detail: String) : GitHubApiException(
        userMessage = "GitHub API error ($httpCode): $detail"
    )

    data class WorkspaceLimitExceeded(val detail: String) : GitHubApiException(
        userMessage = detail
    )

    data class PagesPlanRestriction(
        val detail: String = GitHubApiClient.PRIVATE_REPO_PAGES_MESSAGE
    ) : GitHubApiException(
        userMessage = detail
    )

    data class NetworkFailure(val detail: String) : GitHubApiException(
        userMessage = "Network error reaching GitHub: $detail"
    )
}

/**
 * Production GitHub REST API client powered by OkHttp + kotlinx.serialization.
 * Reads the user's Fine-Grained PAT / OAuth token strictly at request time from [SecretVault]
 * and never logs or surfaces credential material.
 */
class GitHubApiClient(
    private val secretVault: SecretVault?,
    private val okHttpClient: OkHttpClient = defaultOkHttpClient(),
    private val tokenProvider: (suspend () -> String?)? = null
) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
    }

    suspend fun getAuthenticatedUser(): Result<GitHubUserDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val response = executeJsonRequestWithHeaders(
                method = "GET",
                path = "/user",
                token = token
            )
            val parsedScopes = parseOAuthScopesHeader(response.headers["X-OAuth-Scopes"])
            json.decodeFromString<GitHubUserDto>(response.body).copy(scopes = parsedScopes)
        }
    }

    suspend fun listUserRepos(
        perPage: Int = 100,
        page: Int = 1,
        sort: String = "updated",
        fetchAllPages: Boolean = true,
        maxPages: Int = 10
    ): Result<List<GitHubRepoDto>> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val safePerPage = perPage.coerceIn(1, 100)
            val safeSort = when (sort.trim().lowercase()) {
                "created", "updated", "pushed", "full_name" -> sort.trim().lowercase()
                else -> "updated"
            }
            val startPage = page.coerceAtLeast(1)
            val pageLimit = if (fetchAllPages) maxPages.coerceIn(1, 20) else 1

            val seenIds = LinkedHashSet<Long>()
            val accumulated = mutableListOf<GitHubRepoDto>()
            for (offset in 0 until pageLimit) {
                val currentPage = startPage + offset
                val body = executeJsonRequest(
                    method = "GET",
                    path = "/user/repos?sort=$safeSort&per_page=$safePerPage&page=$currentPage&affiliation=owner,collaborator,organization_member",
                    token = token
                )
                val pageItems = json.decodeFromString<List<GitHubRepoDto>>(body)
                pageItems.forEach { repo ->
                    if (repo.id == 0L || seenIds.add(repo.id)) {
                        accumulated += repo
                    }
                }
                if (pageItems.size < safePerPage) {
                    break
                }
            }
            accumulated
        }
    }

    /**
     * Lists public repositories owned by [username] via `GET /users/{username}/repos`.
     * Works with or without a stored GitHub token (retries unauthenticated once on HTTP 401).
     */
    suspend fun listPublicReposForUsername(
        username: String,
        perPage: Int = 30
    ): Result<List<GitHubRepoDto>> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val cleanUser = username.trim().removePrefix("@")
            if (cleanUser.isEmpty()) return@suspendRunCatching emptyList()
            val safeUser = encodeSegment(cleanUser)
            val safePerPage = perPage.coerceIn(1, 50)
            val optionalToken = resolveOptionalToken()
            val path = "/users/$safeUser/repos?type=owner&sort=updated&per_page=$safePerPage"
            val body = try {
                executeJsonRequest(method = "GET", path = path, token = optionalToken)
            } catch (unauthorized: GitHubApiException.Unauthorized) {
                if (optionalToken != null) {
                    executeJsonRequest(method = "GET", path = path, token = null)
                } else {
                    throw unauthorized
                }
            }
            json.decodeFromString<List<GitHubRepoDto>>(body)
        }
    }

    /**
     * Creates a public GitHub Gist (`POST /gists`) for small 1–3 file projects published to Profile.
     */
    suspend fun createPublicGist(
        description: String,
        files: Map<String, String>
    ): Result<GitHubGistDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val nonEmptyFiles = files.entries
                .mapNotNull { (name, content) ->
                    val safeName = name.trim().replace('/', '_')
                    if (safeName.isEmpty() || content.isBlank()) null else safeName to content
                }
                .toMap()
            require(nonEmptyFiles.isNotEmpty()) { "At least one non-empty file is required to publish a Gist." }
            val token = requireToken()
            val payload = buildJsonObject {
                put("description", description.trim())
                put("public", true)
                put(
                    "files",
                    buildJsonObject {
                        nonEmptyFiles.forEach { (fileName, content) ->
                            put(
                                fileName,
                                buildJsonObject {
                                    put("content", content)
                                }
                            )
                        }
                    }
                )
            }.toString()
            val body = executeJsonRequest(
                method = "POST",
                path = "/gists",
                token = token,
                jsonBody = payload
            )
            json.decodeFromString<GitHubGistDto>(body)
        }
    }

    /**
     * Searches public GitHub repositories via `GET /search/repositories`.
     * Attaches the user's GitHub token only if present so unauthenticated browsing works
     * seamlessly (10 req/min unauthenticated, 30 req/min authenticated).
     * If an attached token returns HTTP 401 Unauthorized (expired/revoked), notifies [onUnauthorized]
     * and retries once without credentials so public repository search never breaks.
     */
    suspend fun searchPublicRepositories(
        query: String,
        language: String? = null,
        sort: String = "stars",
        perPage: Int = 20,
        page: Int = 1,
        onUnauthorized: (() -> Unit)? = null
    ): Result<List<GitHubRepoDto>> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@suspendRunCatching emptyList()

            val optionalToken = (tokenProvider?.invoke() ?: secretVault?.getGitHubToken())
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val path = buildSearchRepositoriesPath(
                query = trimmed,
                language = language,
                sort = sort,
                perPage = perPage,
                page = page
            )

            fun executeSearch(tokenToUse: String?): String = try {
                executeJsonRequest(
                    method = "GET",
                    path = path,
                    token = tokenToUse
                )
            } catch (httpErr: GitHubApiException.HttpFailure) {
                if (httpErr.httpCode == 403 || httpErr.httpCode == 429) {
                    throw GitHubApiException.HttpFailure(
                        httpCode = httpErr.httpCode,
                        detail = SEARCH_RATE_LIMIT_MESSAGE
                    )
                }
                throw httpErr
            }

            val body = try {
                executeSearch(optionalToken)
            } catch (unauthorized: GitHubApiException.Unauthorized) {
                if (optionalToken != null) {
                    onUnauthorized?.invoke()
                    executeSearch(null)
                } else {
                    throw unauthorized
                }
            }
            json.decodeFromString<GitHubRepoSearchResponseDto>(body).items
        }
    }

    suspend fun createRepository(
        name: String,
        description: String = "",
        isPrivate: Boolean = true
    ): Result<GitHubRepoDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val cleanName = name.trim()
            require(cleanName.isNotEmpty()) { "Repository name cannot be empty." }
            val token = requireToken()
            val payload = json.encodeToString(
                CreateRepositoryRequest(
                    name = cleanName,
                    description = description.trim(),
                    private = isPrivate,
                    autoInit = true
                )
            )
            val body = executeJsonRequest(
                method = "POST",
                path = "/user/repos",
                token = token,
                jsonBody = payload
            )
            json.decodeFromString<GitHubRepoDto>(body)
        }
    }

    /**
     * Fetches the current HEAD commit SHA for [branch], optionally polling briefly right after
     * `auto_init` repository creation while GitHub finalizes the initial branch commit.
     * Returns `null` if the repository is completely empty (0 commits).
     */
    suspend fun fetchBranchHeadSha(
        owner: String,
        repo: String,
        branch: String,
        maxAttempts: Int = 1,
        retryDelayMs: Long = 350L
    ): Result<String?> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = resolveOptionalToken()
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val safeBranch = encodeRefPath(branch.ifBlank { "main" })
            val attempts = maxAttempts.coerceAtLeast(1)

            for (attempt in 1..attempts) {
                try {
                    val refBody = executeJsonRequest(
                        method = "GET",
                        path = "/repos/$safeOwner/$safeRepo/git/ref/heads/$safeBranch",
                        token = token
                    )
                    val sha = json.decodeFromString<GitRefResponse>(refBody).refObject.sha.trim()
                    if (sha.isNotEmpty()) return@suspendRunCatching sha
                } catch (empty: GitHubApiException.EmptyRepository) {
                    if (attempt < attempts) {
                        delay(retryDelayMs)
                        continue
                    }
                    return@suspendRunCatching null
                } catch (notFound: GitHubApiException.NotFound) {
                    if (attempt < attempts) {
                        delay(retryDelayMs)
                        continue
                    }
                    if (isRemoteRepoEmpty(safeOwner, safeRepo, token)) {
                        return@suspendRunCatching null
                    }
                    throw notFound
                }
            }
            null
        }
    }

    suspend fun listBranches(owner: String, repo: String): Result<List<GitHubBranchDto>> =
        withContext(Dispatchers.IO) {
            com.sidvean.codevean.core.util.suspendRunCatching {
                val safeOwner = encodeSegment(owner)
                val safeRepo = encodeSegment(repo)
                val token = resolveOptionalToken()
                val body = executeJsonRequest(
                    method = "GET",
                    path = "/repos/$safeOwner/$safeRepo/branches?per_page=100",
                    token = token
                )
                json.decodeFromString<List<GitHubBranchDto>>(body)
            }
        }

    /**
     * Creates a new remote branch (`POST /repos/{owner}/{repo}/git/refs`) pointing to the HEAD SHA
     * of [fromBranch].
     */
    suspend fun createBranch(
        owner: String,
        repo: String,
        newBranchName: String,
        fromBranch: String
    ): Result<GitHubBranchDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val cleanNewBranch = validateGitBranchName(newBranchName)
            val token = requireToken()
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val baseSha = fetchBranchHeadSha(owner, repo, fromBranch.ifBlank { "main" })
                .getOrThrow()
                ?.takeIf { it.isNotBlank() }
                ?: throw GitHubApiException.EmptyRepository(
                    "Cannot create branch on an empty repository. Push an initial commit first."
                )
            val payload = json.encodeToString(
                CreateGitRefRequest(
                    ref = "refs/heads/$cleanNewBranch",
                    sha = baseSha
                )
            )
            executeJsonRequest(
                method = "POST",
                path = "/repos/$safeOwner/$safeRepo/git/refs",
                token = token,
                jsonBody = payload
            )
            GitHubBranchDto(name = cleanNewBranch)
        }
    }

    /**
     * Opens a real GitHub Pull Request (`POST /repos/{owner}/{repo}/pulls`).
     */
    suspend fun createPullRequest(
        owner: String,
        repo: String,
        title: String,
        head: String,
        base: String,
        body: String = ""
    ): Result<GitHubPullRequestDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val cleanTitle = title.trim()
            val cleanHead = head.trim()
            val cleanBase = base.trim()
            require(cleanTitle.isNotEmpty()) { "Pull request title cannot be empty." }
            require(cleanHead.isNotEmpty() && cleanBase.isNotEmpty()) {
                "Both head and base branches are required."
            }
            require(!cleanHead.equals(cleanBase, ignoreCase = false)) {
                "Head and base branches must be different."
            }
            val token = requireToken()
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val payload = json.encodeToString(
                CreatePullRequestBody(
                    title = cleanTitle,
                    head = cleanHead,
                    base = cleanBase,
                    body = body.trim()
                )
            )
            val resp = executeJsonRequest(
                method = "POST",
                path = "/repos/$safeOwner/$safeRepo/pulls",
                token = token,
                jsonBody = payload
            )
            json.decodeFromString<GitHubPullRequestDto>(resp)
        }
    }

    /**
     * Lists real GitHub Issues (excluding Pull Requests) for a linked repository.
     */
    suspend fun listIssues(
        owner: String,
        repo: String,
        state: String = "all",
        perPage: Int = 50
    ): Result<List<GitHubIssueDto>> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val safeState = when (state.trim().lowercase()) {
                "open", "closed", "all" -> state.trim().lowercase()
                else -> "all"
            }
            val safePerPage = perPage.coerceIn(1, 100)
            val token = resolveOptionalToken()
            val resp = executeJsonRequest(
                method = "GET",
                path = "/repos/$safeOwner/$safeRepo/issues?state=$safeState&per_page=$safePerPage",
                token = token
            )
            json.decodeFromString<List<GitHubIssueDto>>(resp)
                .filter { it.pullRequest == null }
        }
    }

    /**
     * Creates a new GitHub Issue (`POST /repos/{owner}/{repo}/issues`).
     */
    suspend fun createIssue(
        owner: String,
        repo: String,
        title: String,
        body: String = ""
    ): Result<GitHubIssueDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val cleanTitle = title.trim()
            require(cleanTitle.isNotEmpty()) { "Issue title cannot be empty." }
            val token = requireToken()
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val payload = json.encodeToString(
                CreateIssueRequest(
                    title = cleanTitle,
                    body = body.trim()
                )
            )
            val resp = executeJsonRequest(
                method = "POST",
                path = "/repos/$safeOwner/$safeRepo/issues",
                token = token,
                jsonBody = payload
            )
            json.decodeFromString<GitHubIssueDto>(resp)
        }
    }

    /**
     * Opens or closes an existing GitHub Issue (`PATCH /repos/{owner}/{repo}/issues/{number}`).
     */
    suspend fun updateIssueState(
        owner: String,
        repo: String,
        issueNumber: Int,
        state: String
    ): Result<GitHubIssueDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            require(issueNumber > 0) { "Invalid issue number." }
            val normalizedState = when (state.trim().lowercase()) {
                "open", "closed" -> state.trim().lowercase()
                else -> throw IllegalArgumentException("Issue state must be 'open' or 'closed'.")
            }
            val token = requireToken()
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val payload = json.encodeToString(UpdateIssueStateRequest(state = normalizedState))
            val resp = executeJsonRequest(
                method = "PATCH",
                path = "/repos/$safeOwner/$safeRepo/issues/$issueNumber",
                token = token,
                jsonBody = payload
            )
            json.decodeFromString<GitHubIssueDto>(resp)
        }
    }

    /**
     * Fetches the recursive remote Git tree blob SHAs (`path -> sha`) for [branch].
     * Returns an empty map for empty repositories.
     */
    suspend fun fetchRemoteTreeBlobShas(
        owner: String,
        repo: String,
        branch: String
    ): Result<Map<String, String>> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = resolveOptionalToken()
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val headSha = fetchBranchHeadSha(owner, repo, branch).getOrThrow()
                ?: return@suspendRunCatching emptyMap()
            val commitBody = executeJsonRequest(
                method = "GET",
                path = "/repos/$safeOwner/$safeRepo/git/commits/$headSha",
                token = token
            )
            val treeSha = json.decodeFromString<GitCommitResponse>(commitBody).tree.sha
            val treeBody = executeJsonRequest(
                method = "GET",
                path = "/repos/$safeOwner/$safeRepo/git/trees/$treeSha?recursive=1",
                token = token
            )
            val parsed = json.decodeFromString<GitTreeResponse>(treeBody)
            buildMap {
                parsed.tree.forEach { item ->
                    if (item.type == "blob" && item.path.isNotBlank() && item.sha.isNotBlank()) {
                        put(item.path.replace('\\', '/').trimStart('/'), item.sha)
                    }
                }
            }
        }
    }

    /**
     * Fetches a concise structured snapshot (top-level file tree + decoded README excerpt)
     * of a GitHub repository so Core can reason about it as attached chat context.
     */
    suspend fun fetchRepoContextSummary(
        owner: String,
        repo: String,
        branch: String,
        description: String? = null,
        language: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val safeRef = encodeRefPath(branch.ifBlank { "main" })
            val token = resolveOptionalToken()

            val entries = suspendRunCatching {
                val body = executeJsonRequest(
                    method = "GET",
                    path = "/repos/$safeOwner/$safeRepo/contents?ref=$safeRef",
                    token = token
                )
                json.decodeFromString<List<GitHubContentEntryDto>>(body)
            }.getOrDefault(emptyList())

            val readmeText = suspendRunCatching {
                val body = executeJsonRequest(
                    method = "GET",
                    path = "/repos/$safeOwner/$safeRepo/readme?ref=$safeRef",
                    token = token
                )
                val dto = json.decodeFromString<GitHubReadmeDto>(body)
                val encoded = dto.content?.replace("\n", "")?.replace("\r", "").orEmpty()
                if (encoded.isNotBlank() && dto.encoding.equals("base64", ignoreCase = true)) {
                    String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
                } else {
                    ""
                }
            }.getOrDefault("")

            buildString {
                appendLine("Repository: $owner/$repo")
                appendLine("Branch: ${branch.ifBlank { "main" }}")
                if (!language.isNullOrBlank()) appendLine("Primary language: $language")
                if (!description.isNullOrBlank()) appendLine("Description: ${description.trim()}")
                if (entries.isNotEmpty()) {
                    appendLine()
                    appendLine("Top-level files:")
                    entries
                        .sortedWith(compareByDescending<GitHubContentEntryDto> { it.type == "dir" }.thenBy { it.name.lowercase() })
                        .take(45)
                        .forEach { entry ->
                            val suffix = if (entry.type == "dir") "/" else " (${entry.size} B)"
                            appendLine("- ${entry.path.ifBlank { entry.name }}$suffix")
                        }
                }
                if (readmeText.isNotBlank()) {
                    appendLine()
                    appendLine("README excerpt:")
                    appendLine(readmeText.trim().take(6_000))
                }
            }.trim()
        }
    }

    /**
     * Downloads a GitHub repository ZIP archive (`GET /repos/{owner}/{repo}/zipball/{branch}`)
     * and safely extracts it into a staging directory before swapping into [destDir] with
     * canonical Zip Slip protection and size caps.
     */
    suspend fun downloadRepoZipball(
        owner: String,
        repo: String,
        branch: String,
        destDir: File
    ): Result<RepoCloneResult> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val safeRef = encodeRefPath(branch.ifBlank { "main" })
            val token = resolveOptionalToken()

            val requestBuilder = Request.Builder()
                .url("$API_BASE/repos/$safeOwner/$safeRepo/zipball/$safeRef")
                .header("Accept", GITHUB_ACCEPT)
                .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                .header("User-Agent", USER_AGENT)
                .get()

            if (token != null) {
                requestBuilder.header("Authorization", "Bearer $token")
            }

            val response = try {
                okHttpClient.newCall(requestBuilder.build()).execute()
            } catch (io: IOException) {
                throw GitHubApiException.NetworkFailure(io.message ?: "Unable to connect.")
            }

            response.use { res ->
                if (!res.isSuccessful) {
                    val mapped = mapHttpError(res)
                    if (mapped is GitHubApiException.NotFound && isRemoteRepoEmpty(safeOwner, safeRepo, token)) {
                        throw GitHubApiException.EmptyRepository()
                    }
                    throw mapped
                }
                val bodyStream = res.body?.byteStream()
                    ?: throw GitHubApiException.NetworkFailure("Empty repository archive stream.")

                val canonicalDest = destDir.canonicalFile
                val parentDir = canonicalDest.parentFile ?: canonicalDest
                if (!parentDir.exists()) {
                    parentDir.mkdirs()
                }
                val stagingDir = File(parentDir, ".clone_stage_${System.nanoTime()}").canonicalFile
                stagingDir.mkdirs()

                var filesExtracted = 0
                var totalBytes = 0L
                var hasGradleOrKt = false
                var hasHtml = false
                var hasPy = false
                var hasC = false

                try {
                    ZipInputStream(BufferedInputStream(bodyStream)).use { zipIn ->
                        val buffer = ByteArray(ZIP_BUFFER_BYTES)
                        var entry = zipIn.nextEntry
                        while (entry != null) {
                            if (filesExtracted >= MAX_CLONE_FILES) {
                                throw GitHubApiException.WorkspaceLimitExceeded(
                                    "Local workspace limit reached: repository has more than $MAX_CLONE_FILES files."
                                )
                            }
                            val rawName = entry.name.replace('\\', '/')
                            // Strip GitHub's top-level "<owner>-<repo>-<sha>/" prefix
                            val stripped = rawName.substringAfter('/', missingDelimiterValue = "")
                            if (stripped.isNotBlank() && !stripped.startsWith(".git/")) {
                                val target = File(stagingDir, stripped).canonicalFile
                                val stagePrefix = stagingDir.path + File.separator
                                if (!target.path.startsWith(stagePrefix)) {
                                    throw SecurityException("Blocked unsafe archive entry path.")
                                }

                                if (entry.isDirectory) {
                                    target.mkdirs()
                                } else {
                                    target.parentFile?.mkdirs()
                                    BufferedOutputStream(FileOutputStream(target)).use { out ->
                                        while (true) {
                                            val read = zipIn.read(buffer)
                                            if (read < 0) break
                                            totalBytes += read
                                            if (totalBytes > MAX_CLONE_TOTAL_BYTES) {
                                                throw GitHubApiException.WorkspaceLimitExceeded(
                                                    "Local workspace limit reached: repository exceeds ${MAX_CLONE_TOTAL_BYTES / (1024L * 1024L)} MB."
                                                )
                                            }
                                            out.write(buffer, 0, read)
                                        }
                                    }
                                    filesExtracted++
                                    val lower = stripped.lowercase()
                                    when {
                                        lower.endsWith(".kt") || lower.endsWith("build.gradle.kts") -> hasGradleOrKt = true
                                        lower.endsWith("index.html") || lower.endsWith(".html") -> hasHtml = true
                                        lower.endsWith(".py") -> hasPy = true
                                        lower.endsWith(".c") || lower.endsWith(".h") -> hasC = true
                                    }
                                }
                            }
                            zipIn.closeEntry()
                            entry = zipIn.nextEntry
                        }
                    }

                    if (!canonicalDest.exists()) {
                        if (!stagingDir.renameTo(canonicalDest)) {
                            stagingDir.copyRecursively(canonicalDest, overwrite = true)
                        }
                    } else {
                        val backupDir = File(parentDir, ".clone_backup_${System.nanoTime()}").canonicalFile
                        if (canonicalDest.renameTo(backupDir)) {
                            val swapped = if (stagingDir.renameTo(canonicalDest)) {
                                true
                            } else {
                                suspendRunCatching {
                                    stagingDir.copyRecursively(canonicalDest, overwrite = true)
                                    true
                                }.getOrDefault(false)
                            }
                            if (swapped) {
                                backupDir.deleteRecursively()
                            } else {
                                suspendRunCatching { canonicalDest.deleteRecursively() }
                                backupDir.renameTo(canonicalDest)
                                throw IOException("Failed to swap updated repository directory into place.")
                            }
                        } else {
                            // Fallback when filesystem disallows renaming destination directly:
                            // clear stale files first so deleted remote files and file<->dir swaps don't collide.
                            canonicalDest.listFiles()?.forEach { child ->
                                child.deleteRecursively()
                            }
                            stagingDir.copyRecursively(canonicalDest, overwrite = true)
                        }
                    }
                } finally {
                    if (stagingDir.exists()) {
                        stagingDir.deleteRecursively()
                    }
                }

                val hint = when {
                    hasGradleOrKt -> "KOTLIN_ANDROID"
                    hasHtml -> "WEB"
                    hasPy -> "PYTHON"
                    hasC -> "C"
                    else -> "KOTLIN_ANDROID"
                }

                RepoCloneResult(
                    filesExtracted = filesExtracted,
                    detectedTemplateHint = hint
                )
            }
        }
    }

    /**
     * Commits and pushes one or more local files atomically via the GitHub Git Data API
     * (blobs -> tree -> commit -> update ref without force).
     *
     * If the remote repository has 0 commits ("Git Repository is empty"), automatically
     * bootstraps the default branch by uploading an initial file via the Contents API
     * (`PUT /repos/{owner}/{repo}/contents/{path}`) to create commit #1, then commits
     * the remaining files via the Git Data API.
     */
    suspend fun commitAndPushFiles(
        owner: String,
        repo: String,
        branch: String,
        message: String,
        changedFiles: Map<String, ByteArray>,
        deletedFiles: Set<String> = emptySet(),
        authorName: String? = null,
        authorEmail: String? = null
    ): Result<GitHubCommitResult> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            require(changedFiles.isNotEmpty() || deletedFiles.isNotEmpty()) {
                "No files selected to commit."
            }
            require(message.isNotBlank()) { "Commit message must not be empty." }

            val sanitizedChangedFiles = linkedMapOf<String, ByteArray>()
            for ((rawPath, bytes) in changedFiles) {
                val cleanPath = sanitizeGitRelativePath(rawPath)
                sanitizedChangedFiles[cleanPath] = bytes
            }
            val sanitizedDeletedFiles = linkedSetOf<String>()
            for (rawPath in deletedFiles) {
                val cleanPath = sanitizeGitRelativePath(rawPath)
                if (cleanPath !in sanitizedChangedFiles) {
                    sanitizedDeletedFiles += cleanPath
                }
            }
            val totalTouchedFiles = sanitizedChangedFiles.size + sanitizedDeletedFiles.size

            val token = requireToken()
            val cleanBranch = branch.ifBlank { "main" }
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val safeBranch = encodeRefPath(cleanBranch)

            var headSha: String? = try {
                val refBody = executeJsonRequest(
                    method = "GET",
                    path = "/repos/$safeOwner/$safeRepo/git/ref/heads/$safeBranch",
                    token = token
                )
                json.decodeFromString<GitRefResponse>(refBody).refObject.sha.trim()
            } catch (empty: GitHubApiException.EmptyRepository) {
                null
            } catch (notFound: GitHubApiException.NotFound) {
                if (isRemoteRepoEmpty(safeOwner, safeRepo, token)) {
                    null
                } else {
                    throw notFound
                }
            }

            var remainingFiles: Map<String, ByteArray> = sanitizedChangedFiles
            if (headSha.isNullOrBlank()) {
                require(sanitizedChangedFiles.isNotEmpty()) {
                    "Cannot push deletions only to an empty repository."
                }
                val bootstrapEntry = sanitizedChangedFiles.entries.firstOrNull { (path, _) ->
                    path.equals("README.md", ignoreCase = true)
                } ?: sanitizedChangedFiles.entries.first()

                val resolvedInitialAuthor = buildCommitAuthor(authorName, authorEmail)
                val bootstrapSha = bootstrapEmptyRepoWithContentsApi(
                    safeOwner = safeOwner,
                    safeRepo = safeRepo,
                    branch = cleanBranch,
                    message = message.trim(),
                    relativePath = bootstrapEntry.key,
                    fileBytes = bootstrapEntry.value,
                    token = token,
                    author = resolvedInitialAuthor
                )
                remainingFiles = sanitizedChangedFiles.filterKeys { it != bootstrapEntry.key }
                if (remainingFiles.isEmpty() && sanitizedDeletedFiles.isEmpty()) {
                    return@suspendRunCatching GitHubCommitResult(
                        commitSha = bootstrapSha,
                        filesCommitted = totalTouchedFiles
                    )
                }
                headSha = bootstrapSha.ifBlank {
                    val refBody = executeJsonRequest(
                        method = "GET",
                        path = "/repos/$safeOwner/$safeRepo/git/ref/heads/$safeBranch",
                        token = token
                    )
                    json.decodeFromString<GitRefResponse>(refBody).refObject.sha.trim()
                }
            }

            val resolvedHeadSha = headSha
            // 2. Read HEAD commit to obtain base tree SHA
            val commitBody = executeJsonRequest(
                method = "GET",
                path = "/repos/$safeOwner/$safeRepo/git/commits/$resolvedHeadSha",
                token = token
            )
            val baseTreeSha = json.decodeFromString<GitCommitResponse>(commitBody).tree.sha

            // 3. Create Git blob for each added/modified file + null-SHA entries for deletions
            val blobShasByPath = linkedMapOf<String, String>()
            for ((cleanPath, bytes) in remainingFiles) {
                val blobPayload = json.encodeToString(
                    CreateBlobRequest(
                        content = Base64.encodeToString(bytes, Base64.NO_WRAP),
                        encoding = "base64"
                    )
                )
                val blobResp = executeJsonRequest(
                    method = "POST",
                    path = "/repos/$safeOwner/$safeRepo/git/blobs",
                    token = token,
                    jsonBody = blobPayload
                )
                blobShasByPath[cleanPath] = json.decodeFromString<CreateBlobResponse>(blobResp).sha
            }

            // 4. Create new Git tree anchored to base_tree (explicitly emitting `"sha": null` for deletions)
            val treePayload = buildGitTreePayloadJson(
                baseTreeSha = baseTreeSha,
                blobShasByPath = blobShasByPath,
                deletedPaths = sanitizedDeletedFiles
            )
            val treeResp = executeJsonRequest(
                method = "POST",
                path = "/repos/$safeOwner/$safeRepo/git/trees",
                token = token,
                jsonBody = treePayload
            )
            val newTreeSha = json.decodeFromString<CreateTreeResponse>(treeResp).sha

            // 5. Create commit object
            val resolvedAuthor = buildCommitAuthor(authorName, authorEmail)
            val newCommitPayload = json.encodeToString(
                CreateCommitRequest(
                    message = message.trim(),
                    tree = newTreeSha,
                    parents = listOf(resolvedHeadSha),
                    author = resolvedAuthor
                )
            )
            val newCommitResp = executeJsonRequest(
                method = "POST",
                path = "/repos/$safeOwner/$safeRepo/git/commits",
                token = token,
                jsonBody = newCommitPayload
            )
            val newCommitSha = json.decodeFromString<GitCommitResponse>(newCommitResp).sha

            // 6. Fast-forward update ref (force = false so remote divergence triggers HTTP 422 conflict)
            val updateRefPayload = json.encodeToString(
                UpdateRefRequest(sha = newCommitSha, force = false)
            )
            executeJsonRequest(
                method = "PATCH",
                path = "/repos/$safeOwner/$safeRepo/git/refs/heads/$safeBranch",
                token = token,
                jsonBody = updateRefPayload
            )

            GitHubCommitResult(
                commitSha = newCommitSha,
                filesCommitted = totalTouchedFiles
            )
        }
    }

    private fun sanitizeGitRelativePath(rawPath: String): String {
        val segments = rawPath.replace('\\', '/').trim('/').split('/')
            .filter { it.isNotEmpty() }
        require(segments.isNotEmpty()) { "Invalid empty file path in commit." }
        require(segments.first() != ".git" && segments.none { it == "." || it == ".." || it.contains('\u0000') }) {
            "Unsafe relative path rejected: $rawPath"
        }
        return segments.joinToString("/")
    }

    private fun bootstrapEmptyRepoWithContentsApi(
        safeOwner: String,
        safeRepo: String,
        branch: String,
        message: String,
        relativePath: String,
        fileBytes: ByteArray,
        token: String,
        author: CreateCommitAuthor? = null
    ): String {
        val encodedRelPath = sanitizeGitRelativePath(relativePath)
            .split('/')
            .joinToString("/") { encodeSegment(it) }

        val payload = json.encodeToString(
            PutContentFileRequest(
                message = message,
                content = Base64.encodeToString(fileBytes, Base64.NO_WRAP),
                branch = branch,
                author = author
            )
        )
        val respBody = executeJsonRequest(
            method = "PUT",
            path = "/repos/$safeOwner/$safeRepo/contents/$encodedRelPath",
            token = token,
            jsonBody = payload
        )
        return suspendRunCatching {
            json.decodeFromString<PutContentFileResponse>(respBody).commit?.sha.orEmpty()
        }.getOrDefault("")
    }

    private fun isRemoteRepoEmpty(
        safeOwner: String,
        safeRepo: String,
        token: String?
    ): Boolean {
        return try {
            val body = executeJsonRequest(
                method = "GET",
                path = "/repos/$safeOwner/$safeRepo/branches?per_page=1",
                token = token
            )
            json.decodeFromString<List<GitHubBranchDto>>(body).isEmpty()
        } catch (empty: GitHubApiException.EmptyRepository) {
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            false
        }
    }

    suspend fun listWorkflows(owner: String, repo: String): Result<List<GitHubWorkflowDto>> =
        withContext(Dispatchers.IO) {
            com.sidvean.codevean.core.util.suspendRunCatching {
                val token = requireToken()
                val body = executeJsonRequest(
                    method = "GET",
                    path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/workflows",
                    token = token
                )
                json.decodeFromString<GitHubWorkflowsResponse>(body).workflows
            }
        }

    suspend fun listWorkflowRuns(
        owner: String,
        repo: String,
        perPage: Int = 8
    ): Result<List<GitHubWorkflowRunDto>> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val body = executeJsonRequest(
                method = "GET",
                path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/runs?per_page=$perPage",
                token = token
            )
            json.decodeFromString<GitHubWorkflowRunsResponse>(body).workflowRuns
        }
    }

    suspend fun getWorkflowRun(
        owner: String,
        repo: String,
        runId: Long
    ): Result<GitHubWorkflowRunDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val body = executeJsonRequest(
                method = "GET",
                path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/runs/$runId",
                token = token
            )
            json.decodeFromString<GitHubWorkflowRunDto>(body)
        }
    }

    suspend fun listRunJobs(
        owner: String,
        repo: String,
        runId: Long
    ): Result<List<GitHubWorkflowJobDto>> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val body = executeJsonRequest(
                method = "GET",
                path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/runs/$runId/jobs",
                token = token
            )
            json.decodeFromString<GitHubWorkflowJobsResponse>(body).jobs
        }
    }

    /**
     * Fetches plain-text logs for a GitHub Actions job, keeping at most the trailing [maxTailBytes]
     * in memory so large CI build logs never cause OOM and never leaking the auth token.
     */
    suspend fun fetchJobLogs(
        owner: String,
        repo: String,
        jobId: Long,
        maxTailBytes: Int = MAX_JOB_LOG_TAIL_BYTES
    ): Result<String> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val request = Request.Builder()
                .url("$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/jobs/$jobId/logs")
                .header("Authorization", "Bearer $token")
                .header("Accept", GITHUB_ACCEPT)
                .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            val response = try {
                okHttpClient.newCall(request).execute()
            } catch (io: IOException) {
                throw GitHubApiException.NetworkFailure(io.message ?: "Unable to fetch job logs.")
            }

            response.use { res ->
                if (!res.isSuccessful) {
                    throw mapHttpError(res)
                }
                val stream = res.body?.byteStream() ?: return@use ""
                val safeLimit = maxTailBytes.coerceIn(4_096, 1_024 * 1024)
                val ring = ByteArray(safeLimit)
                var writePos = 0
                var totalRead = 0L
                val chunk = ByteArray(8192)
                while (true) {
                    val read = stream.read(chunk)
                    if (read <= 0) break
                    var offset = 0
                    while (offset < read) {
                        val space = safeLimit - writePos
                        val toCopy = minOf(read - offset, space)
                        System.arraycopy(chunk, offset, ring, writePos, toCopy)
                        writePos = (writePos + toCopy) % safeLimit
                        offset += toCopy
                    }
                    totalRead += read
                    if (totalRead >= MAX_JOB_LOG_DOWNLOAD_BYTES) break
                }
                val bytes = if (totalRead <= safeLimit) {
                    ring.copyOf(totalRead.toInt())
                } else {
                    val ordered = ByteArray(safeLimit)
                    val firstLen = safeLimit - writePos
                    System.arraycopy(ring, writePos, ordered, 0, firstLen)
                    System.arraycopy(ring, 0, ordered, firstLen, writePos)
                    ordered
                }
                String(bytes, StandardCharsets.UTF_8)
            }
        }
    }

    /**
     * Fetches details for a specific workflow run ([runId] != null) or the latest workflow run
     * on [branch] ([runId] == null).
     */
    suspend fun fetchWorkflowRunDetails(
        owner: String,
        repo: String,
        branch: String = "main",
        token: String? = null,
        runId: Long? = null
    ): Result<GitHubWorkflowRunDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val activeToken = token?.trim()?.takeIf { it.isNotEmpty() } ?: requireToken()
            if (runId != null) {
                val body = executeJsonRequest(
                    method = "GET",
                    path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/runs/$runId",
                    token = activeToken
                )
                json.decodeFromString<GitHubWorkflowRunDto>(body)
            } else {
                val body = executeJsonRequest(
                    method = "GET",
                    path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/runs?per_page=10",
                    token = activeToken
                )
                val runs = json.decodeFromString<GitHubWorkflowRunsResponse>(body).workflowRuns
                val cleanBranch = branch.trim()
                runs.firstOrNull { cleanBranch.isEmpty() || it.headBranch.equals(cleanBranch, ignoreCase = true) }
                    ?: runs.firstOrNull()
                    ?: throw GitHubApiException.NotFound("No GitHub Actions workflow runs found for $owner/$repo.")
            }
        }
    }

    /**
     * Extracts failed jobs, failed steps, and prioritized error log lines for [runId]:
     * 1. Queries `/repos/{owner}/{repo}/actions/runs/{runId}/jobs` to locate failed jobs & steps.
     * 2. Downloads `/repos/{owner}/{repo}/actions/runs/{runId}/logs` (following GitHub's 302 redirect
     *    to the log ZIP archive via [ZipInputStream] in memory with strict byte caps so large archives
     *    cannot OOM), with transparent fallback to per-job `/actions/jobs/{jobId}/logs`.
     * 3. Strips ANSI escape sequences and noisy ISO timestamps, prioritizes compiler/Gradle error lines
     *    while keeping tail context, redacts any token/bearer patterns, and truncates to [maxLines].
     */
    suspend fun fetchFailedWorkflowLogs(
        owner: String,
        repo: String,
        runId: Long,
        token: String? = null,
        maxLines: Int = 120,
        runHint: GitHubWorkflowRunDto? = null
    ): Result<WorkflowFailureLogReport> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val activeToken = token?.trim()?.takeIf { it.isNotEmpty() } ?: requireToken()
            val runDto = runHint ?: suspendRunCatching {
                fetchWorkflowRunDetails(
                    owner = owner,
                    repo = repo,
                    token = activeToken,
                    runId = runId
                ).getOrNull()
            }.getOrNull()

            val jobsBody = executeJsonRequest(
                method = "GET",
                path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/runs/$runId/jobs",
                token = activeToken
            )
            val allJobs = json.decodeFromString<GitHubWorkflowJobsResponse>(jobsBody).jobs
            val failedJobDtos = allJobs.filter { job ->
                job.conclusion.equals("failure", ignoreCase = true) ||
                    job.conclusion.equals("cancelled", ignoreCase = true) ||
                    job.conclusion.equals("timed_out", ignoreCase = true) ||
                    job.steps.any { step -> step.conclusion.equals("failure", ignoreCase = true) }
            }
            val targetJobs = failedJobDtos.ifEmpty { allJobs.takeLast(1) }

            val failedSummaries = failedJobDtos.map { job ->
                val failedSteps = job.steps.filter { it.conclusion.equals("failure", ignoreCase = true) }
                FailedJobLogSummary(
                    jobId = job.id,
                    jobName = job.name,
                    conclusion = job.conclusion,
                    failedStepNames = failedSteps.map { it.name },
                    failedStepNumbers = failedSteps.map { it.number }
                )
            }

            val primaryJobName = failedSummaries.firstOrNull()?.jobName ?: targetJobs.firstOrNull()?.name
            val primaryStepName = failedSummaries.firstOrNull()?.failedStepNames?.firstOrNull()

            // 1. Try run-level ZIP logs archive (/actions/runs/{runId}/logs) in memory with strict byte cap
            val zipSections = suspendRunCatching {
                downloadAndExtractRunLogsZip(
                    owner = owner,
                    repo = repo,
                    runId = runId,
                    token = activeToken,
                    targetJobs = targetJobs
                )
            }.getOrDefault(emptyList())

            // 2. Fallback to per-job plain-text logs (/actions/jobs/{jobId}/logs) when ZIP isn't available
            val logSections = if (zipSections.isNotEmpty()) {
                zipSections
            } else {
                targetJobs.take(2).mapNotNull { job ->
                    val failedStepLabel = job.steps
                        .filter { it.conclusion.equals("failure", ignoreCase = true) }
                        .joinToString(", ") { it.name }
                        .ifBlank { job.conclusion ?: job.status }
                    val raw = fetchJobLogsWithToken(
                        owner = owner,
                        repo = repo,
                        jobId = job.id,
                        token = activeToken
                    ).getOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    "=== Job: ${job.name} ($failedStepLabel) ===" to raw
                }
            }

            val (formattedExcerpt, wasTruncated) = formatAndPrioritizeWorkflowLogs(
                sections = logSections,
                activeToken = activeToken,
                maxLines = maxLines.coerceIn(20, 500)
            )

            WorkflowFailureLogReport(
                owner = owner,
                repo = repo,
                runId = runId,
                runNumber = runDto?.runNumber ?: 0,
                workflowName = runDto?.name?.ifBlank { "GitHub Actions" } ?: "GitHub Actions",
                branch = runDto?.headBranch?.ifBlank { "main" } ?: "main",
                headSha = runDto?.headSha.orEmpty(),
                status = runDto?.status ?: "completed",
                conclusion = runDto?.conclusion ?: if (failedSummaries.isNotEmpty()) "failure" else null,
                htmlUrl = runDto?.htmlUrl.orEmpty(),
                totalJobs = allJobs.size,
                failedJobs = failedSummaries,
                primaryFailedJobName = primaryJobName,
                primaryFailedStepName = primaryStepName,
                logExcerpt = formattedExcerpt,
                wasTruncated = wasTruncated
            )
        }
    }

    private fun fetchJobLogsWithToken(
        owner: String,
        repo: String,
        jobId: Long,
        token: String,
        maxTailBytes: Int = MAX_JOB_LOG_TAIL_BYTES
    ): Result<String> = suspendRunCatching {
        val request = Request.Builder()
            .url("$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/jobs/$jobId/logs")
            .header("Authorization", "Bearer $token")
            .header("Accept", GITHUB_ACCEPT)
            .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        val response = try {
            okHttpClient.newCall(request).execute()
        } catch (io: IOException) {
            throw GitHubApiException.NetworkFailure(io.message ?: "Unable to fetch job logs.")
        }

        response.use { res ->
            if (!res.isSuccessful) {
                throw mapHttpError(res)
            }
            val stream = res.body?.byteStream() ?: return@use ""
            readTailStringFromStream(
                stream = stream,
                maxTailBytes = maxTailBytes,
                maxTotalBytes = MAX_JOB_LOG_DOWNLOAD_BYTES
            )
        }
    }

    private fun downloadAndExtractRunLogsZip(
        owner: String,
        repo: String,
        runId: Long,
        token: String,
        targetJobs: List<GitHubWorkflowJobDto>
    ): List<Pair<String, String>> {
        val request = Request.Builder()
            .url("$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/runs/$runId/logs")
            .header("Authorization", "Bearer $token")
            .header("Accept", GITHUB_ACCEPT)
            .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        val response = try {
            okHttpClient.newCall(request).execute()
        } catch (io: IOException) {
            throw GitHubApiException.NetworkFailure(io.message ?: "Unable to download workflow run logs.")
        }

        response.use { res ->
            if (!res.isSuccessful) {
                throw mapHttpError(res)
            }
            val bodyStream = res.body?.byteStream() ?: return emptyList()
            return extractFailedEntriesFromRunLogZipStream(
                inputStream = bodyStream,
                targetJobs = targetJobs
            )
        }
    }

    suspend fun listRecentCommits(
        owner: String,
        repo: String,
        perPage: Int = 10
    ): Result<List<GitHubRepoCommitSummary>> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = resolveOptionalToken()
            val count = perPage.coerceIn(1, 50)
            val body = executeJsonRequest(
                method = "GET",
                path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/commits?per_page=$count",
                token = token
            )
            json.decodeFromString<List<GitHubCommitSummaryResponseDto>>(body)
                .map { dto ->
                    GitHubRepoCommitSummary(
                        sha = dto.sha.trim(),
                        message = dto.commit.message.trim()
                    )
                }
        }
    }

    suspend fun triggerWorkflowDispatch(
        owner: String,
        repo: String,
        workflowId: String,
        ref: String,
        inputs: Map<String, String> = emptyMap()
    ): Result<Unit> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val cleanInputs = inputs.entries
                .mapNotNull { (k, v) ->
                    val cleanKey = k.trim()
                    if (cleanKey.isEmpty()) null else cleanKey to v
                }
                .toMap()
                .takeIf { it.isNotEmpty() }
            val payload = json.encodeToString(
                WorkflowDispatchRequest(
                    ref = ref.ifBlank { "main" },
                    inputs = cleanInputs
                )
            )
            val url = (API_BASE + "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/workflows/${encodeSegment(workflowId)}/dispatches")
                .toHttpUrl()
            val request = Request.Builder()
                .url(url)
                .header("Accept", GITHUB_ACCEPT)
                .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                .header("User-Agent", USER_AGENT)
                .header("Authorization", "Bearer $token")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val response = try {
                okHttpClient.newCall(request).execute()
            } catch (io: IOException) {
                throw GitHubApiException.NetworkFailure(io.message ?: "Connection failed.")
            }

            response.use { res ->
                val responseText = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    if (res.code in setOf(401, 403, 404)) {
                        val scopes = parseOAuthScopesHeader(res.header("X-OAuth-Scopes"))
                        val lacksWorkflowScope = scopes.isNotEmpty() &&
                            scopes.none { it.equals("workflow", ignoreCase = true) }
                        if (lacksWorkflowScope || res.code == 403 || res.code == 404) {
                            val scopeHint = if (lacksWorkflowScope) {
                                "Your GitHub token is missing the 'workflow' scope."
                            } else {
                                "Check that your GitHub token includes the 'workflow' scope (and Actions write permission for fine-grained PATs)."
                            }
                            throw GitHubApiException.Unauthorized(
                                httpCode = res.code,
                                detail = "Unable to trigger OTA release workflow (HTTP ${res.code}). $scopeHint"
                            )
                        }
                    }
                    throw mapHttpError(res, responseText)
                }
            }
            Unit
        }
    }

    suspend fun listRunArtifacts(
        owner: String,
        repo: String,
        runId: Long
    ): Result<List<GitHubArtifactDto>> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val body = executeJsonRequest(
                method = "GET",
                path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/runs/$runId/artifacts",
                token = token
            )
            json.decodeFromString<GitHubArtifactsResponse>(body).artifacts
        }
    }

    /**
     * Downloads a GitHub Actions artifact ZIP to [destZip] and extracts the first `.apk`
     * safely into [apkOutputDir] with strict canonical path confinement.
     */
    suspend fun downloadArtifactZipAndExtractApk(
        owner: String,
        repo: String,
        artifactId: Long,
        destZip: File,
        apkOutputDir: File
    ): Result<File> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val request = Request.Builder()
                .url("$API_BASE/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/actions/artifacts/$artifactId/zip")
                .header("Authorization", "Bearer $token")
                .header("Accept", GITHUB_ACCEPT)
                .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            val response = try {
                okHttpClient.newCall(request).execute()
            } catch (io: IOException) {
                throw GitHubApiException.NetworkFailure(io.message ?: "Unable to download artifact.")
            }

            response.use { res ->
                if (!res.isSuccessful) {
                    throw mapHttpError(res)
                }
                val stream = res.body?.byteStream()
                    ?: throw GitHubApiException.NetworkFailure("Artifact download returned an empty body.")
                destZip.parentFile?.mkdirs()
                BufferedOutputStream(FileOutputStream(destZip)).use { out ->
                    val buffer = ByteArray(ZIP_BUFFER_BYTES)
                    var written = 0L
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        written += read
                        if (written > MAX_ARTIFACT_BYTES) {
                            throw GitHubApiException.HttpFailure(
                                413,
                                "Artifact exceeds 150 MB safety download cap."
                            )
                        }
                        out.write(buffer, 0, read)
                    }
                }
            }

            extractApkFromZip(destZip, apkOutputDir)
        }
    }

    /**
     * Safely extracts the best non-test `.apk` entry (excluding `*androidTest*.apk`, preferring
     * `*debug*.apk` or `*release*.apk`) from [zipFile] into [outputDir] with Zip Slip confinement.
     */
    fun extractApkFromZip(zipFile: File, outputDir: File): File {
        val canonicalOutDir = outputDir.canonicalFile
        if (!canonicalOutDir.exists()) {
            canonicalOutDir.mkdirs()
        }

        val apkEntryNames = mutableListOf<String>()
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zipIn ->
            var entry = zipIn.nextEntry
            while (entry != null) {
                val entryName = entry.name.replace('\\', '/')
                if (!entry.isDirectory && entryName.endsWith(".apk", ignoreCase = true)) {
                    apkEntryNames += entryName
                }
                zipIn.closeEntry()
                entry = zipIn.nextEntry
            }
        }

        val preferredEntryName = selectPreferredApkEntry(apkEntryNames)
            ?: throw GitHubApiException.NotFound("No .apk file found inside the GitHub Actions artifact ZIP.")

        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zipIn ->
            val buffer = ByteArray(ZIP_BUFFER_BYTES)
            var entry = zipIn.nextEntry
            while (entry != null) {
                val entryName = entry.name.replace('\\', '/')
                if (!entry.isDirectory && entryName == preferredEntryName) {
                    val safeFileName = entryName.substringAfterLast('/')
                        .replace(SAFE_FILENAME_SANITIZE_REGEX, "_")
                        .ifBlank { "app-debug.apk" }
                    val target = File(canonicalOutDir, safeFileName).canonicalFile
                    if (!target.path.startsWith(canonicalOutDir.path + File.separator)) {
                        throw SecurityException("Blocked unsafe APK archive path.")
                    }
                    var extractedBytes = 0L
                    BufferedOutputStream(FileOutputStream(target)).use { out ->
                        while (true) {
                            val read = zipIn.read(buffer)
                            if (read < 0) break
                            extractedBytes += read
                            if (extractedBytes > MAX_ARTIFACT_BYTES) {
                                throw GitHubApiException.HttpFailure(
                                    413,
                                    "Extracted APK exceeds 150 MB safety cap."
                                )
                            }
                            out.write(buffer, 0, read)
                        }
                    }
                    zipIn.closeEntry()
                    return target
                }
                zipIn.closeEntry()
                entry = zipIn.nextEntry
            }
        }
        throw GitHubApiException.NotFound("No .apk file found inside the GitHub Actions artifact ZIP.")
    }

    internal fun selectPreferredApkEntry(entries: List<String>): String? {
        val nonTestApks = entries.filterNot {
            it.substringAfterLast('/').contains("androidTest", ignoreCase = true)
        }
        if (nonTestApks.isEmpty()) return null
        return nonTestApks.minByOrNull { raw ->
            val fileName = raw.substringAfterLast('/').lowercase()
            when {
                fileName.contains("debug") || fileName.contains("release") -> 0
                else -> 1
            }
        }
    }

    // -------------------------------------------------------------------------
    // GitHub Codespaces (Cloud Shell)
    // -------------------------------------------------------------------------

    suspend fun listCodespaces(): Result<List<GitHubCodespaceDto>> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val body = executeJsonRequest(
                method = "GET",
                path = "/user/codespaces",
                token = token
            )
            json.decodeFromString<GitHubCodespacesResponse>(body).codespaces
        }
    }

    suspend fun getCodespace(name: String): Result<GitHubCodespaceDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val body = executeJsonRequest(
                method = "GET",
                path = "/user/codespaces/${encodeSegment(name)}",
                token = token
            )
            json.decodeFromString<GitHubCodespaceDto>(body)
        }
    }

    suspend fun createCodespace(
        owner: String,
        repo: String,
        ref: String? = null
    ): Result<GitHubCodespaceDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val cleanRef = ref?.trim()?.takeIf { it.isNotEmpty() }
            val payload = if (cleanRef != null) {
                json.encodeToString(CreateCodespaceRequest(ref = cleanRef))
            } else {
                "{}"
            }
            val body = executeJsonRequest(
                method = "POST",
                path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/codespaces",
                token = token,
                jsonBody = payload
            )
            json.decodeFromString<GitHubCodespaceDto>(body)
        }
    }

    suspend fun startCodespace(name: String): Result<GitHubCodespaceDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val body = executeJsonRequest(
                method = "POST",
                path = "/user/codespaces/${encodeSegment(name)}/start",
                token = token,
                jsonBody = "{}"
            )
            json.decodeFromString<GitHubCodespaceDto>(body)
        }
    }

    suspend fun stopCodespace(name: String): Result<GitHubCodespaceDto> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val body = executeJsonRequest(
                method = "POST",
                path = "/user/codespaces/${encodeSegment(name)}/stop",
                token = token,
                jsonBody = "{}"
            )
            json.decodeFromString<GitHubCodespaceDto>(body)
        }
    }

    // -------------------------------------------------------------------------
    // GitHub Pages (Static Web Publishing)
    // -------------------------------------------------------------------------

    suspend fun getGitHubPagesStatus(
        owner: String,
        repo: String
    ): Result<GitHubPagesInfo> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val request = Request.Builder()
                .url("$API_BASE/repos/$safeOwner/$safeRepo/pages")
                .header("Accept", GITHUB_ACCEPT)
                .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                .header("User-Agent", USER_AGENT)
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            val response = try {
                okHttpClient.newCall(request).execute()
            } catch (io: IOException) {
                throw GitHubApiException.NetworkFailure(io.message ?: "Connection failed.")
            }

            response.use { res ->
                val responseText = res.body?.string().orEmpty()
                if (res.code == 404) {
                    return@suspendRunCatching GitHubPagesInfo(
                        isEnabled = false,
                        htmlUrl = null,
                        status = null,
                        branch = null,
                        path = null
                    )
                }
                if (!res.isSuccessful) {
                    val parsedMsg = runCatching {
                        json.decodeFromString<GitHubErrorBody>(responseText).message
                    }.getOrNull()
                    if ((res.code == 403 || res.code == 422) &&
                        isGitHubPagesPlanOrPrivacyError(responseText, parsedMsg)
                    ) {
                        throw GitHubApiException.PagesPlanRestriction()
                    }
                    throw mapHttpError(res, responseText)
                }
                val dto = json.decodeFromString<GitHubPagesApiResponseDto>(responseText)
                GitHubPagesInfo(
                    isEnabled = true,
                    htmlUrl = dto.htmlUrl?.trim()?.takeIf { it.isNotEmpty() },
                    status = dto.status?.trim()?.takeIf { it.isNotEmpty() },
                    branch = dto.source?.branch?.trim()?.takeIf { it.isNotEmpty() },
                    path = dto.source?.path?.trim()?.takeIf { it.isNotEmpty() }
                )
            }
        }
    }

    suspend fun enableGitHubPages(
        owner: String,
        repo: String,
        branch: String,
        path: String = "/"
    ): Result<GitHubPagesInfo> = withContext(Dispatchers.IO) {
        com.sidvean.codevean.core.util.suspendRunCatching {
            val token = requireToken()
            val safeOwner = encodeSegment(owner)
            val safeRepo = encodeSegment(repo)
            val cleanBranch = branch.trim().ifBlank { "main" }
            val cleanPath = when (path.trim().lowercase(java.util.Locale.US)) {
                "/docs", "docs", "/docs/" -> "/docs"
                else -> "/"
            }
            val payload = json.encodeToString(
                EnableGitHubPagesRequest(
                    source = EnableGitHubPagesSourceRequest(
                        branch = cleanBranch,
                        path = cleanPath
                    )
                )
            )
            val request = Request.Builder()
                .url("$API_BASE/repos/$safeOwner/$safeRepo/pages")
                .header("Accept", GITHUB_ACCEPT)
                .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                .header("User-Agent", USER_AGENT)
                .header("Authorization", "Bearer $token")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val response = try {
                okHttpClient.newCall(request).execute()
            } catch (io: IOException) {
                throw GitHubApiException.NetworkFailure(io.message ?: "Connection failed.")
            }

            response.use { res ->
                val responseText = res.body?.string().orEmpty()
                if (res.code == 409) {
                    return@suspendRunCatching getGitHubPagesStatus(owner, repo).getOrThrow()
                }
                if (!res.isSuccessful) {
                    val parsedMsg = runCatching {
                        json.decodeFromString<GitHubErrorBody>(responseText).message
                    }.getOrNull()
                    if ((res.code == 403 || res.code == 422) &&
                        isGitHubPagesPlanOrPrivacyError(responseText, parsedMsg)
                    ) {
                        throw GitHubApiException.PagesPlanRestriction()
                    }
                    throw mapHttpError(res, responseText)
                }
                val dto = json.decodeFromString<GitHubPagesApiResponseDto>(responseText)
                GitHubPagesInfo(
                    isEnabled = true,
                    htmlUrl = dto.htmlUrl?.trim()?.takeIf { it.isNotEmpty() },
                    status = dto.status?.trim()?.takeIf { it.isNotEmpty() },
                    branch = dto.source?.branch?.trim()?.takeIf { it.isNotEmpty() } ?: cleanBranch,
                    path = dto.source?.path?.trim()?.takeIf { it.isNotEmpty() } ?: cleanPath
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Internal HTTP & Validation Helpers
    // -------------------------------------------------------------------------

    private suspend fun resolveOptionalToken(): String? =
        (tokenProvider?.invoke() ?: secretVault?.getGitHubToken())?.trim()?.takeIf { it.isNotEmpty() }

    private suspend fun requireToken(): String {
        val token = resolveOptionalToken().orEmpty()
        if (token.isEmpty()) throw GitHubApiException.MissingToken
        return token
    }

    private data class JsonHttpResponse(
        val body: String,
        val headers: okhttp3.Headers
    )

    private fun executeJsonRequest(
        method: String,
        path: String,
        token: String?,
        jsonBody: String? = null
    ): String = executeJsonRequestWithHeaders(method, path, token, jsonBody).body

    private fun executeJsonRequestWithHeaders(
        method: String,
        path: String,
        token: String?,
        jsonBody: String? = null
    ): JsonHttpResponse {
        val url = (API_BASE + path).toHttpUrl()
        val builder = Request.Builder()
            .url(url)
            .header("Accept", GITHUB_ACCEPT)
            .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
            .header("User-Agent", USER_AGENT)

        if (!token.isNullOrEmpty()) {
            builder.header("Authorization", "Bearer $token")
        }

        val requestBody = jsonBody?.toRequestBody(JSON_MEDIA_TYPE)
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(requestBody ?: "{}".toRequestBody(JSON_MEDIA_TYPE))
            "PATCH" -> builder.patch(requestBody ?: "{}".toRequestBody(JSON_MEDIA_TYPE))
            "PUT" -> builder.put(requestBody ?: "{}".toRequestBody(JSON_MEDIA_TYPE))
            else -> builder.method(method, requestBody)
        }

        val response = try {
            okHttpClient.newCall(builder.build()).execute()
        } catch (io: IOException) {
            throw GitHubApiException.NetworkFailure(io.message ?: "Connection failed.")
        }

        response.use { res ->
            val responseText = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw mapHttpError(res, responseText)
            }
            return JsonHttpResponse(body = responseText, headers = res.headers)
        }
    }

    private fun buildCommitAuthor(name: String?, email: String?): CreateCommitAuthor? {
        val cleanName = name?.trim()?.replace("\n", " ")?.replace("\r", " ").orEmpty()
        val cleanEmail = email?.trim()?.replace("\n", "")?.replace("\r", "").orEmpty()
        if (cleanName.isEmpty() || cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
            return null
        }
        return CreateCommitAuthor(name = cleanName, email = cleanEmail)
    }

    private fun parseOAuthScopesHeader(headerValue: String?): Set<String> {
        if (headerValue.isNullOrBlank()) return emptySet()
        return headerValue
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toCollection(LinkedHashSet())
    }

    private fun mapHttpError(response: Response, cachedBody: String? = null): GitHubApiException {
        val code = response.code
        val rawBody = cachedBody ?: runCatching { response.body?.string().orEmpty() }.getOrDefault("")
        val parsedMsg = runCatching {
            json.decodeFromString<GitHubErrorBody>(rawBody).message
        }.getOrNull()?.takeIf { it.isNotBlank() }

        if ((code == 409 || code == 404 || code == 422) &&
            (isEmptyRepositoryMessage(parsedMsg) || isEmptyRepositoryMessage(rawBody))
        ) {
            return GitHubApiException.EmptyRepository()
        }

        val lowerMsg = parsedMsg?.lowercase().orEmpty()
        return when (code) {
            401 -> GitHubApiException.Unauthorized(code, parsedMsg)
            403 -> {
                val rateRemaining = response.header("X-RateLimit-Remaining")
                if (rateRemaining == "0" || lowerMsg.contains("rate limit") || lowerMsg.contains("abuse detection")) {
                    GitHubApiException.HttpFailure(
                        httpCode = 403,
                        detail = parsedMsg ?: "GitHub API rate limit exceeded. Wait a few minutes or authenticate with a PAT."
                    )
                } else {
                    GitHubApiException.Unauthorized(code, parsedMsg)
                }
            }
            429 -> GitHubApiException.HttpFailure(
                httpCode = 429,
                detail = parsedMsg ?: SEARCH_RATE_LIMIT_MESSAGE
            )
            404 -> GitHubApiException.NotFound(
                parsedMsg ?: "Repository, branch, or resource not found (check repo slug or PAT access)."
            )
            409 -> GitHubApiException.Conflict(
                parsedMsg ?: "Remote branch moved ahead or rejected commit. Sync before pushing."
            )
            422 -> {
                if (
                    lowerMsg.contains("fast forward") ||
                    lowerMsg.contains("fast-forward") ||
                    lowerMsg.contains("update is not a fast forward") ||
                    lowerMsg.contains("reference already exists") ||
                    lowerMsg.contains("reference does not exist") ||
                    lowerMsg.contains("sha")
                ) {
                    GitHubApiException.Conflict(
                        parsedMsg ?: "Remote branch moved ahead or rejected commit. Sync before pushing."
                    )
                } else {
                    GitHubApiException.HttpFailure(
                        httpCode = 422,
                        detail = parsedMsg ?: "Validation failed on GitHub API request (HTTP 422)."
                    )
                }
            }
            else -> GitHubApiException.HttpFailure(
                httpCode = code,
                detail = parsedMsg ?: response.message.ifBlank { "Request failed." }
            )
        }
    }

    companion object {
        internal const val PRIVATE_REPO_PAGES_MESSAGE =
            "GitHub Pages requires a public repository on free GitHub accounts (or GitHub Pro / Student Pack). Switch the repo to Public on GitHub and retry."

        internal fun isGitHubPagesPlanOrPrivacyError(
            rawBody: String,
            parsedMsg: String?
        ): Boolean {
            val combined = "${parsedMsg.orEmpty()} $rawBody".lowercase(java.util.Locale.US)
            return combined.contains("private") ||
                combined.contains("plan") ||
                combined.contains("upgrade") ||
                combined.contains("github pro") ||
                combined.contains("does not support") ||
                combined.contains("visibility") ||
                combined.contains("public repository")
        }

        private const val API_BASE = "https://api.github.com"
        private const val GITHUB_ACCEPT = "application/vnd.github+json"
        private const val GITHUB_API_VERSION = "2022-11-28"
        private const val USER_AGENT = "Codevean-Android-IDE"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ZIP_BUFFER_BYTES = 16 * 1024
        internal const val MAX_CLONE_FILES = 6_000
        internal const val MAX_CLONE_TOTAL_BYTES = 128L * 1024L * 1024L
        private const val MAX_ARTIFACT_BYTES = 150L * 1024L * 1024L
        private const val MAX_JOB_LOG_TAIL_BYTES = 256 * 1024
        private const val MAX_JOB_LOG_DOWNLOAD_BYTES = 8L * 1024L * 1024L
        private const val MAX_RUN_LOG_ZIP_ENTRY_TAIL_BYTES = 192 * 1024
        internal const val MAX_RUN_LOG_ZIP_TOTAL_UNCOMPRESSED_BYTES = 4L * 1024L * 1024L
        private const val MAX_RUN_LOG_ZIP_ENTRIES = 120

        private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]""")
        private val ISO_TIMESTAMP_PREFIX_REGEX =
            Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z\s+""")
        private val GITHUB_TOKEN_PATTERN_REGEX = Regex(
            """(ghp_[A-Za-z0-9_]{8,}|github_pat_[A-Za-z0-9_]{8,}|gho_[A-Za-z0-9_]{8,}|ghu_[A-Za-z0-9_]{8,}|ghs_[A-Za-z0-9_]{8,}|ghr_[A-Za-z0-9_]{8,}|glpat-[A-Za-z0-9_\-]{8,})"""
        )
        private val BEARER_HEADER_REGEX = Regex(
            """(?i)(Authorization\s*:\s*(?:Bearer|token)\s+)([^\s"']+)"""
        )
        private val ACCESS_TOKEN_PARAM_REGEX = Regex(
            """(?i)((?:access_token|client_secret|password|token)\s*[=:]\s*)([^\s&"']+)"""
        )
        private val ERROR_PRIORITY_LINE_REGEX = Regex(
            """(?i)(\berror:|\be:\s|FAILURE:|Execution failed|Exception\b|FATAL\b|\bFAILED\b|Caused by:|Unresolved reference|Cannot find symbol|SyntaxError|Traceback|::error::|[A-Za-z0-9_./\\-]+\.(?:kt|java|kts|xml|c|cpp|h|py|js|ts|gradle):\d+(?::\d+)?)"""
        )
        private val SAFE_FILENAME_SANITIZE_REGEX = Regex("[^A-Za-z0-9._-]")
        private val LOWER_SLUG_SANITIZE_REGEX = Regex("[^a-z0-9._-]")

        internal fun readTailStringFromStream(
            stream: java.io.InputStream,
            maxTailBytes: Int,
            maxTotalBytes: Long
        ): String = readTailWithCountFromStream(stream, maxTailBytes, maxTotalBytes).first

        internal fun readTailWithCountFromStream(
            stream: java.io.InputStream,
            maxTailBytes: Int,
            maxTotalBytes: Long
        ): Pair<String, Long> {
            val safeLimit = maxTailBytes.coerceIn(4_096, 1_024 * 1024)
            val ring = ByteArray(safeLimit)
            var writePos = 0
            var totalRead = 0L
            val chunk = ByteArray(8192)
            while (totalRead < maxTotalBytes) {
                val maxThisRead = minOf(chunk.size.toLong(), maxTotalBytes - totalRead).toInt()
                val read = stream.read(chunk, 0, maxThisRead)
                if (read <= 0) break
                var offset = 0
                while (offset < read) {
                    val space = safeLimit - writePos
                    val toCopy = minOf(read - offset, space)
                    System.arraycopy(chunk, offset, ring, writePos, toCopy)
                    writePos = (writePos + toCopy) % safeLimit
                    offset += toCopy
                }
                totalRead += read
            }
            val bytes = if (totalRead <= safeLimit) {
                ring.copyOf(totalRead.toInt())
            } else {
                val ordered = ByteArray(safeLimit)
                val firstLen = safeLimit - writePos
                System.arraycopy(ring, writePos, ordered, 0, firstLen)
                System.arraycopy(ring, 0, ordered, firstLen, writePos)
                ordered
            }
            return String(bytes, StandardCharsets.UTF_8) to totalRead
        }

        internal fun extractFailedEntriesFromRunLogZipStream(
            inputStream: java.io.InputStream,
            targetJobs: List<GitHubWorkflowJobDto>,
            maxTotalUncompressedBytes: Long = MAX_RUN_LOG_ZIP_TOTAL_UNCOMPRESSED_BYTES
        ): List<Pair<String, String>> {
            data class ZipLogEntry(
                val entryName: String,
                val score: Int,
                val content: String
            )

            val entries = mutableListOf<ZipLogEntry>()
            var totalUncompressedRead = 0L
            var entryCount = 0

            ZipInputStream(BufferedInputStream(inputStream)).use { zipIn ->
                var entry = zipIn.nextEntry
                while (entry != null &&
                    entryCount < MAX_RUN_LOG_ZIP_ENTRIES &&
                    totalUncompressedRead < maxTotalUncompressedBytes
                ) {
                    val rawName = entry.name.replace('\\', '/').trimStart('/')
                    if (!entry.isDirectory &&
                        rawName.endsWith(".txt", ignoreCase = true) &&
                        !rawName.contains("..")
                    ) {
                        entryCount++
                        val score = scoreRunLogZipEntry(rawName, targetJobs)
                        if (score > 0) {
                            val remainingBudget =
                                (maxTotalUncompressedBytes - totalUncompressedRead)
                                    .coerceAtLeast(0L)
                            if (remainingBudget > 0L) {
                                val (text, bytesRead) = readTailWithCountFromStream(
                                    stream = zipIn,
                                    maxTailBytes = MAX_RUN_LOG_ZIP_ENTRY_TAIL_BYTES,
                                    maxTotalBytes = minOf(remainingBudget, MAX_JOB_LOG_DOWNLOAD_BYTES)
                                )
                                totalUncompressedRead += bytesRead
                                if (text.isNotBlank()) {
                                    entries += ZipLogEntry(
                                        entryName = rawName,
                                        score = score,
                                        content = text
                                    )
                                }
                            }
                        }
                    }
                    zipIn.closeEntry()
                    entry = zipIn.nextEntry
                }
            }

            if (entries.isEmpty()) return emptyList()
            val maxScore = entries.maxOf { it.score }
            val chosen = entries
                .filter { it.score >= maxOf(2, maxScore - 1) }
                .sortedWith(compareByDescending<ZipLogEntry> { it.score }.thenBy { it.entryName })
                .take(3)
                .ifEmpty { entries.sortedByDescending { it.score }.take(2) }

            return chosen.map { item ->
                val cleanHeader = item.entryName.removeSuffix(".txt").replace('/', ' ')
                "=== $cleanHeader ===" to item.content
            }
        }

        private fun scoreRunLogZipEntry(
            entryName: String,
            targetJobs: List<GitHubWorkflowJobDto>
        ): Int {
            val normalizedEntry = entryName.lowercase()
            if (targetJobs.isEmpty()) return 1
            var best = 0
            for (job in targetJobs) {
                val jobNameLower = job.name.lowercase()
                val sanitizedJobName = jobNameLower.replace(LOWER_SLUG_SANITIZE_REGEX, "_")
                val matchesJob = normalizedEntry.startsWith("$jobNameLower/") ||
                    normalizedEntry.startsWith("$sanitizedJobName/") ||
                    normalizedEntry.contains(jobNameLower) ||
                    normalizedEntry.contains(sanitizedJobName)

                val failedSteps = job.steps.filter { it.conclusion.equals("failure", ignoreCase = true) }
                val filePart = normalizedEntry.substringAfterLast('/').removeSuffix(".txt")
                val matchesFailedStep = failedSteps.any { step ->
                    val stepNumPrefix = "${step.number}_"
                    val stepNameLower = step.name.lowercase()
                    val sanitizedStep = stepNameLower.replace(LOWER_SLUG_SANITIZE_REGEX, "_")
                    filePart.startsWith(stepNumPrefix) ||
                        filePart.contains(stepNameLower) ||
                        filePart.contains(sanitizedStep)
                }

                val candidateScore = when {
                    matchesJob && matchesFailedStep -> 4
                    matchesFailedStep -> 3
                    matchesJob && !normalizedEntry.contains("/system") -> 2
                    else -> 1
                }
                if (candidateScore > best) best = candidateScore
            }
            return best
        }

        internal fun sanitizeWorkflowLogLine(
            rawLine: String,
            activeToken: String? = null
        ): String {
            var line = rawLine.trimEnd('\r')
            line = ANSI_ESCAPE_REGEX.replace(line, "")
            line = ISO_TIMESTAMP_PREFIX_REGEX.replace(line, "")
            if (line.startsWith("##[group]") || line.startsWith("##[endgroup]")) {
                line = line.removePrefix("##[group]").removePrefix("##[endgroup]").trim()
            } else if (line.startsWith("##[error]")) {
                line = "error: " + line.removePrefix("##[error]").trim()
            } else if (line.startsWith("##[command]")) {
                line = "$ " + line.removePrefix("##[command]").trim()
            }
            return redactSensitiveTokens(line, activeToken)
        }

        internal fun redactSensitiveTokens(
            input: String,
            activeToken: String? = null
        ): String {
            var scrubbed = input
            if (!activeToken.isNullOrBlank()) {
                scrubbed = scrubbed.replace(activeToken, "[REDACTED_TOKEN]")
            }
            scrubbed = BEARER_HEADER_REGEX.replace(scrubbed) { match ->
                "${match.groupValues[1]}[REDACTED_TOKEN]"
            }
            scrubbed = ACCESS_TOKEN_PARAM_REGEX.replace(scrubbed) { match ->
                "${match.groupValues[1]}[REDACTED_TOKEN]"
            }
            scrubbed = GITHUB_TOKEN_PATTERN_REGEX.replace(scrubbed, "[REDACTED_TOKEN]")
            return scrubbed
        }

        /**
         * Strips ANSI codes & noisy ISO timestamps, redacts secrets, prioritizes compiler/Gradle error
         * lines while preserving tail context at the bottom of the log, and caps output to [maxLines].
         */
        internal fun formatAndPrioritizeWorkflowLogs(
            sections: List<Pair<String, String>>,
            activeToken: String? = null,
            maxLines: Int = 120
        ): Pair<String, Boolean> {
            if (sections.isEmpty()) {
                return "No failure log lines returned by GitHub Actions." to false
            }
            val safeMaxLines = maxLines.coerceIn(10, 500)
            val cleanedLines = mutableListOf<String>()

            sections.forEach { (header, rawBody) ->
                val cleanHeader = redactSensitiveTokens(header.trim(), activeToken)
                if (cleanHeader.isNotEmpty()) {
                    cleanedLines += cleanHeader
                }
                rawBody.lineSequence().forEach { rawLine ->
                    val sanitized = sanitizeWorkflowLogLine(rawLine, activeToken)
                    if (sanitized.isNotBlank()) {
                        cleanedLines += sanitized
                    }
                }
            }

            if (cleanedLines.size <= safeMaxLines) {
                return cleanedLines.joinToString("\n") to false
            }

            // Tail-biased selection: reserve up to ~65% for the bottom tail where the failure summary lives,
            // and fill the top ~35% with high-priority error/exception/file:line lines (+1 following line)
            // that occurred earlier in the log.
            val tailBudget = (safeMaxLines * 65 / 100).coerceIn(10, safeMaxLines - 4)
            val tailStartIndex = (cleanedLines.size - tailBudget).coerceAtLeast(0)
            val priorityBudget = (safeMaxLines - tailBudget - 1).coerceAtLeast(0)

            val selectedIndices = sortedSetOf<Int>()
            for (i in 0 until tailStartIndex) {
                if (selectedIndices.size >= priorityBudget) break
                val line = cleanedLines[i]
                if ( line.startsWith("===") || ERROR_PRIORITY_LINE_REGEX.containsMatchIn(line)) {
                    selectedIndices += i
                    if (i + 1 < tailStartIndex && selectedIndices.size < priorityBudget) {
                        selectedIndices += (i + 1)
                    }
                }
            }

            val resultLines = ArrayList<String>(safeMaxLines)
            var lastIdx = -1
            for (idx in selectedIndices) {
                if (lastIdx >= 0 && idx > lastIdx + 1 && resultLines.size < priorityBudget) {
                    resultLines += "…"
                }
                resultLines += cleanedLines[idx]
                lastIdx = idx
            }
            if (selectedIndices.isNotEmpty() && tailStartIndex > (selectedIndices.last() + 1)) {
                resultLines += "… (${tailStartIndex - selectedIndices.last() - 1} lines omitted) …"
            }
            for (i in tailStartIndex until cleanedLines.size) {
                resultLines += cleanedLines[i]
            }

            val finalLines = if (resultLines.size > safeMaxLines) {
                resultLines.takeLast(safeMaxLines)
            } else {
                resultLines
            }
            return finalLines.joinToString("\n") to true
        }

        internal fun encodeSegment(raw: String): String =
            URLEncoder.encode(raw.trim(), "UTF-8").replace("+", "%20")

        internal fun encodeRefPath(rawRef: String): String =
            rawRef.trim()
                .trim('/')
                .split('/')
                .filter { it.isNotEmpty() && it != "." && it != ".." }
                .joinToString("/") { encodeSegment(it) }
                .ifEmpty { "main" }

        fun isEmptyRepositoryMessage(message: String?): Boolean {
            if (message.isNullOrBlank()) return false
            val lower = message.lowercase()
            return lower.contains("git repository is empty") ||
                lower.contains("this repository is empty") ||
                lower.contains("repository is empty")
        }

        internal fun resolveGitFileMode(cleanPath: String): String =
            if (
                cleanPath == "gradlew" ||
                cleanPath.endsWith("/gradlew") ||
                cleanPath.endsWith(".sh", ignoreCase = true)
            ) {
                "100755"
            } else {
                "100644"
            }

        internal fun buildGitTreePayloadJson(
            baseTreeSha: String,
            blobShasByPath: Map<String, String>,
            deletedPaths: Set<String>
        ): String = buildJsonObject {
            put("base_tree", baseTreeSha)
            put(
                "tree",
                buildJsonArray {
                    blobShasByPath.forEach { (cleanPath, blobSha) ->
                        add(
                            buildJsonObject {
                                put("path", cleanPath)
                                put("mode", resolveGitFileMode(cleanPath))
                                put("type", "blob")
                                put("sha", blobSha)
                            }
                        )
                    }
                    deletedPaths.forEach { deletedPath ->
                        add(
                            buildJsonObject {
                                put("path", deletedPath)
                                put("mode", resolveGitFileMode(deletedPath))
                                put("type", "blob")
                                put("sha", JsonNull)
                            }
                        )
                    }
                }
            )
        }.toString()

        internal fun validateGitBranchName(rawName: String): String {
            val cleaned = rawName.trim().removePrefix("refs/heads/")
            require(cleaned.isNotEmpty()) { "Branch name cannot be empty." }
            require(!cleaned.startsWith("/") && !cleaned.endsWith("/") && !cleaned.endsWith(".")) {
                "Branch name cannot start or end with '/' or end with '.'."
            }
            require(
                !cleaned.contains("..") &&
                    !cleaned.contains("//") &&
                    !cleaned.contains("@{") &&
                    !cleaned.contains(' ') &&
                    !cleaned.any { it in "~^:?*[\\]" || it.code < 32 }
            ) {
                "Branch name contains unsupported Git ref characters."
            }
            require(!cleaned.endsWith(".lock", ignoreCase = true)) {
                "Branch name cannot end with '.lock'."
            }
            return cleaned
        }

        fun isTrustedCodespaceUrl(rawUrl: String): Boolean {
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase().orEmpty()
            return host == "github.com" ||
                host.endsWith(".github.com") ||
                host.endsWith(".github.dev") ||
                host.endsWith(".app.github.dev")
        }

        fun isAllowedCodespaceWebViewUrl(rawUrl: String): Boolean {
            if (isTrustedCodespaceUrl(rawUrl)) return true
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase().orEmpty()
            return host == "github.com" ||
                host.endsWith(".github.com") ||
                host.endsWith(".github.dev") ||
                host.endsWith(".app.github.dev") ||
                host.endsWith(".githubusercontent.com") ||
                host.endsWith(".githubassets.com") ||
                host.endsWith(".visualstudio.com") ||
                host.endsWith(".vscode-cdn.net") ||
                host == "login.microsoftonline.com" ||
                host.endsWith(".msauth.net") ||
                host.endsWith(".msftauth.net") ||
                host == "login.live.com" ||
                host.endsWith(".live.com")
        }

        internal const val SEARCH_RATE_LIMIT_MESSAGE =
            "GitHub search rate limit reached. Sign in with GitHub for higher limits or try again in a minute."

        internal fun buildSearchRepositoriesPath(
            query: String,
            language: String? = null,
            sort: String = "stars",
            perPage: Int = 20,
            page: Int = 1
        ): String {
            val cleanQuery = query.trim().replace("\n", " ").replace("\r", " ")
            val normalizedLang = language?.trim()
                ?.replace("\"", "")
                ?.replace("\n", "")
                ?.replace("\r", "")
                ?.takeIf { it.isNotEmpty() }
                ?.let { if (it.equals("Web", ignoreCase = true)) "JavaScript" else it }
            val fullQuery = if (normalizedLang != null) {
                val langQualifier = if (normalizedLang.contains(' ')) {
                    "\"$normalizedLang\""
                } else {
                    normalizedLang
                }
                "$cleanQuery language:$langQualifier"
            } else {
                cleanQuery
            }
            val encodedQuery = URLEncoder.encode(fullQuery, StandardCharsets.UTF_8.name())
            val safePerPage = perPage.coerceIn(1, 50)
            val safePage = page.coerceAtLeast(1)
            val safeSort = when (sort.trim().lowercase()) {
                "stars", "updated" -> sort.trim().lowercase()
                else -> ""
            }
            val sortClause = if (safeSort.isNotEmpty()) "&sort=$safeSort&order=desc" else ""
            return "/search/repositories?q=$encodedQuery$sortClause&per_page=$safePerPage&page=$safePage"
        }

        private val COMMIT_HASH_REGEX = Regex("""\b[0-9a-f]{7,40}\b""", RegexOption.IGNORE_CASE)
        private val TRAILING_PARENS_HASH_REGEX = Regex("""\s*\(([0-9a-f]{7,40})\)\s*$""", RegexOption.IGNORE_CASE)

        internal fun filterUserFacingCommitMessages(messages: List<String>): List<String> {
            return messages.mapNotNull { raw ->
                val title = raw.lineSequence()
                    .firstOrNull()
                    ?.trim()
                    ?.replace(TRAILING_PARENS_HASH_REGEX, "")
                    ?.replace(COMMIT_HASH_REGEX, "")
                    ?.replace(Regex("""\s{2,}"""), " ")
                    ?.trim()
                    .orEmpty()
                if (title.isBlank()) return@mapNotNull null
                val lower = title.lowercase(java.util.Locale.US)
                val isMergeOrCi = lower.startsWith("merge pull request") ||
                    lower.startsWith("merge branch") ||
                    lower.startsWith("merge ") ||
                    lower.contains("release-apk.yml") ||
                    lower.contains(".github/workflows") ||
                    lower.startsWith("ci:") ||
                    lower.startsWith("ci(") ||
                    lower.startsWith("chore(ci)") ||
                    lower.startsWith("chore(release)") ||
                    lower.startsWith("workflow:") ||
                    lower.startsWith("bump version") ||
                    lower.startsWith("update workflow")
                if (isMergeOrCi) null else title
            }.distinct()
        }

        private fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }
}
