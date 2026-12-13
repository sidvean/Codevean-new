package com.sidvean.codevean.core.data.social

import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import com.sidvean.codevean.feature.social.StoryPhotoProcessor
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * REST client for Codevean's lightweight developer Social backend
 * (`BuildConfig.DEFAULT_SOCIAL_API_URL`).
 *
 * Security invariants:
 * - Attaches `Authorization: Bearer <githubToken>` ONLY when targeting [trustedBaseUrl]
 *   (strictly `BuildConfig.DEFAULT_SOCIAL_API_URL` in production; never arbitrary hosts).
 * - Redacts tokens from all error messages and exceptions; never logs tokens.
 */
class SocialApiClient internal constructor(
    private val okHttpClient: OkHttpClient,
    private val tokenProvider: suspend () -> String?,
    private val baseUrl: String = BuildConfig.DEFAULT_SOCIAL_API_URL,
    private val trustedBaseUrl: String = baseUrl
) {

    constructor(
        secretVault: SecretVault,
        okHttpClient: OkHttpClient
    ) : this(
        okHttpClient = okHttpClient,
        tokenProvider = { secretVault.getGitHubToken() },
        baseUrl = BuildConfig.DEFAULT_SOCIAL_API_URL,
        trustedBaseUrl = BuildConfig.DEFAULT_SOCIAL_API_URL
    )

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
        explicitNulls = false
    }

    suspend fun updateMyProfile(request: UpdateMyProfileRequest): Result<SocialProfile> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val payload = json.encodeToString(request)
                val body = executeJson(
                    method = "PUT",
                    path = "/me/profile",
                    jsonBody = payload,
                    requireAuth = true
                )
                parseProfileResponse(body)
            }
        }

    suspend fun getUserProfile(handle: String): Result<SocialProfile> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = handle.trim().removePrefix("@")
                require(clean.isNotEmpty()) { "Handle cannot be empty." }
                val body = executeJson(
                    method = "GET",
                    path = "/users/${encodeSegment(clean)}",
                    requireAuth = false
                )
                parseProfileResponse(body)
            }
        }

    suspend fun searchUsers(query: String): Result<List<SocialProfile>> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = query.trim().removePrefix("@")
                if (clean.isEmpty()) return@suspendRunCatching emptyList()
                val encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8.name())
                val body = executeJson(
                    method = "GET",
                    path = "/users/search?q=$encoded",
                    requireAuth = false
                )
                parseProfilesListResponse(body)
            }
        }

    suspend fun followUser(githubId: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                require(githubId > 0L) { "Invalid GitHub user ID." }
                executeJson(
                    method = "POST",
                    path = "/follow/$githubId",
                    jsonBody = "{}",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun unfollowUser(githubId: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                require(githubId > 0L) { "Invalid GitHub user ID." }
                executeJson(
                    method = "DELETE",
                    path = "/follow/$githubId",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun getFollowing(): Result<List<SocialProfile>> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val body = executeJson(
                    method = "GET",
                    path = "/following",
                    requireAuth = true
                )
                parseProfilesListResponse(body)
            }
        }

    suspend fun createStory(request: CreateStoryRequest): Result<SocialStory> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                when (val guard = StorySecretGuard.inspect(request.code, request.caption)) {
                    is SecretGuardResult.Blocked -> throw SocialApiException(
                        statusCode = 400,
                        message = guard.warningMessage
                    )
                    SecretGuardResult.Safe -> Unit
                }
                val payload = json.encodeToString(request)
                val body = executeJson(
                    method = "POST",
                    path = "/stories",
                    jsonBody = payload,
                    requireAuth = true
                )
                parseStoryResponse(body)
            }
        }

    suspend fun createPhotoStory(
        imageFile: File,
        caption: String = "",
        repoSlug: String? = null,
        allowClone: Boolean = false
    ): Result<SocialStory> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val cleanCaption = caption.trim()
                when (val guard = StoryCaptionGuard.inspect(cleanCaption)) {
                    is SecretGuardResult.Blocked -> throw SocialApiException(
                        statusCode = 400,
                        message = guard.warningMessage
                    )
                    SecretGuardResult.Safe -> Unit
                }
                if (!imageFile.isFile || imageFile.length() <= 0L) {
                    throw SocialApiException(
                        statusCode = 400,
                        message = StoryPhotoProcessor.ERROR_IMAGE_UNREADABLE
                    )
                }
                if (imageFile.length() > StoryPhotoProcessor.MAX_UPLOAD_BYTES.toLong()) {
                    throw SocialApiException(
                        statusCode = 400,
                        message = StoryPhotoProcessor.ERROR_COMPRESSED_TOO_LARGE
                    )
                }

                val multipartBuilder = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart(
                        name = "image",
                        filename = imageFile.name.ifBlank { "story.webp" },
                        body = imageFile.asRequestBody(WEBP_MEDIA_TYPE)
                    )
                if (cleanCaption.isNotEmpty()) {
                    multipartBuilder.addFormDataPart("caption", cleanCaption)
                }
                val cleanRepo = repoSlug?.trim()?.takeIf { it.isNotEmpty() }
                if (cleanRepo != null) {
                    multipartBuilder.addFormDataPart("repoSlug", cleanRepo)
                    multipartBuilder.addFormDataPart("allowClone", allowClone.toString())
                }

                val body = executeMultipartPost(
                    path = "/stories/photo",
                    multipartBody = multipartBuilder.build()
                )
                parseStoryResponse(body)
            }
        }

    suspend fun getStoriesFeed(): Result<List<SocialStory>> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val body = executeJson(
                    method = "GET",
                    path = "/stories/feed",
                    requireAuth = true
                )
                parseStoriesListResponse(body)
            }
        }

    suspend fun markStoryViewed(storyId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = storyId.trim()
                require(clean.isNotEmpty()) { "Story ID cannot be empty." }
                executeJson(
                    method = "POST",
                    path = "/stories/${encodeSegment(clean)}/view",
                    jsonBody = "{}",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun deleteStory(storyId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = storyId.trim()
                require(clean.isNotEmpty()) { "Story ID cannot be empty." }
                executeJson(
                    method = "DELETE",
                    path = "/stories/${encodeSegment(clean)}",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun blockUser(githubId: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                require(githubId > 0L) { "Invalid GitHub user ID." }
                executeJson(
                    method = "POST",
                    path = "/block/$githubId",
                    jsonBody = "{}",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun unblockUser(githubId: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                require(githubId > 0L) { "Invalid GitHub user ID." }
                executeJson(
                    method = "DELETE",
                    path = "/block/$githubId",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun submitReport(request: SocialReportRequest): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val payload = json.encodeToString(request)
                executeJson(
                    method = "POST",
                    path = "/report",
                    jsonBody = payload,
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun adminDeleteStory(storyId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = storyId.trim()
                require(clean.isNotEmpty()) { "Story ID cannot be empty." }
                executeJson(
                    method = "DELETE",
                    path = "/admin/stories/${encodeSegment(clean)}",
                    requireAuth = true
                )
                Unit
            }
        }

    private suspend fun executeJson(
        method: String,
        path: String,
        jsonBody: String? = null,
        requireAuth: Boolean
    ): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val fullUrl = "$cleanBase$path".toHttpUrlOrNull()
            ?: throw SocialApiException(statusCode = 0, message = "Invalid Social API URL.")

        val token = tokenProvider()?.trim().orEmpty()
        if (requireAuth && token.isEmpty()) {
            throw SocialApiException(
                statusCode = 401,
                message = "Connect GitHub to use social features."
            )
        }

        val requestBuilder = Request.Builder()
            .url(fullUrl)
            .header("Accept", "application/json")

        if (token.isNotEmpty() && isTrustedSocialOrigin(fullUrl, trustedBaseUrl)) {
            requestBuilder.header("Authorization", "Bearer $token")
        }

        val body: RequestBody? = jsonBody?.toRequestBody(JSON_MEDIA_TYPE)
        when (method.uppercase()) {
            "GET" -> requestBuilder.get()
            "POST" -> requestBuilder.post(body ?: EMPTY_JSON_BODY)
            "PUT" -> requestBuilder.put(body ?: EMPTY_JSON_BODY)
            "DELETE" -> if (body != null) requestBuilder.delete(body) else requestBuilder.delete()
            else -> requestBuilder.method(method.uppercase(), body)
        }

        val response = try {
            okHttpClient.newCall(requestBuilder.build()).execute()
        } catch (io: IOException) {
            val safeMsg = AdminDiagnosticsHelper.redactSensitiveTokens(
                io.message ?: "Social service unreachable.",
                explicitSecret = token
            )
            throw SocialApiException(
                statusCode = 0,
                message = safeMsg,
                isOffline = true
            )
        }

        return response.use { res ->
            val rawBody = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
            if (!res.isSuccessful) {
                val parsedError = extractServerErrorMessage(rawBody, token)
                val friendlyMessage = when (res.code) {
                    409 -> parsedError.ifEmpty { "Handle already taken" }
                    403 -> parsedError.ifEmpty { "That handle is reserved." }
                    401 -> parsedError.ifEmpty { "GitHub authentication expired." }
                    404 -> parsedError.ifEmpty { "Profile not found." }
                    else -> parsedError.ifEmpty { "Social request failed (HTTP ${res.code})." }
                }
                throw SocialApiException(
                    statusCode = res.code,
                    message = AdminDiagnosticsHelper.redactSensitiveTokens(
                        friendlyMessage,
                        explicitSecret = token
                    )
                )
            }
            rawBody
        }
    }

    private suspend fun executeMultipartPost(
        path: String,
        multipartBody: RequestBody
    ): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val fullUrl = "$cleanBase$path".toHttpUrlOrNull()
            ?: throw SocialApiException(statusCode = 0, message = "Invalid Social API URL.")

        val token = tokenProvider()?.trim().orEmpty()
        if (token.isEmpty()) {
            throw SocialApiException(
                statusCode = 401,
                message = "Connect GitHub to use social features."
            )
        }
        if (!isTrustedSocialOrigin(fullUrl, trustedBaseUrl)) {
            throw SocialApiException(
                statusCode = 403,
                message = "Untrusted social upload origin."
            )
        }

        val request = Request.Builder()
            .url(fullUrl)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $token")
            .post(multipartBody)
            .build()

        val response = try {
            okHttpClient.newCall(request).execute()
        } catch (io: IOException) {
            val safeMsg = AdminDiagnosticsHelper.redactSensitiveTokens(
                io.message ?: "Social service unreachable.",
                explicitSecret = token
            )
            throw SocialApiException(
                statusCode = 0,
                message = safeMsg,
                isOffline = true
            )
        }

        return response.use { res ->
            val rawBody = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
            if (!res.isSuccessful) {
                val parsedError = extractServerErrorMessage(rawBody, token)
                val friendlyMessage = when (res.code) {
                    413 -> parsedError.ifEmpty { "Photo exceeds the 1 MB upload limit." }
                    401 -> parsedError.ifEmpty { "GitHub authentication expired." }
                    400 -> parsedError.ifEmpty { "Photo story rejected by server." }
                    else -> parsedError.ifEmpty { "Photo upload failed (HTTP ${res.code})." }
                }
                throw SocialApiException(
                    statusCode = res.code,
                    message = AdminDiagnosticsHelper.redactSensitiveTokens(
                        friendlyMessage,
                        explicitSecret = token
                    )
                )
            }
            rawBody
        }
    }

    private fun extractServerErrorMessage(rawBody: String, secretToken: String): String {
        if (rawBody.isBlank()) return ""
        val parsed = runCatching {
            val env = json.decodeFromString<SocialErrorEnvelope>(rawBody)
            env.message?.trim()?.takeIf { it.isNotEmpty() }
                ?: env.error?.trim()?.takeIf { it.isNotEmpty() }
                ?: env.detail?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
        return AdminDiagnosticsHelper.redactSensitiveTokens(
            parsed.orEmpty(),
            explicitSecret = secretToken
        ).take(160)
    }

    private fun parseProfileResponse(rawBody: String): SocialProfile {
        val element = json.parseToJsonElement(rawBody)
        if (element is JsonObject) {
            val wrapped = runCatching { json.decodeFromString<SocialProfileEnvelope>(rawBody) }.getOrNull()
            val dto = wrapped?.profile ?: wrapped?.user
            if (dto != null) return dto.toDomain()
        }
        return json.decodeFromString<SocialProfileDto>(rawBody).toDomain()
    }

    private fun parseProfilesListResponse(rawBody: String): List<SocialProfile> {
        if (rawBody.isBlank()) return emptyList()
        val element = json.parseToJsonElement(rawBody)
        if (element is JsonArray) {
            return json.decodeFromString<List<SocialProfileDto>>(rawBody).map { it.toDomain() }
        }
        val env = json.decodeFromString<SocialUsersEnvelope>(rawBody)
        val combined = when {
            env.users.isNotEmpty() -> env.users
            env.following.isNotEmpty() -> env.following
            else -> env.items
        }
        return combined.map { it.toDomain() }
    }

    private fun parseStoryResponse(rawBody: String): SocialStory {
        val element = json.parseToJsonElement(rawBody)
        if (element is JsonObject && element.jsonObject.containsKey("story")) {
            val wrapped = json.decodeFromString<SocialStoryEnvelope>(rawBody)
            if (wrapped.story != null) return wrapped.story.toDomain()
        }
        return json.decodeFromString<SocialStoryDto>(rawBody).toDomain()
    }

    private fun parseStoriesListResponse(rawBody: String): List<SocialStory> {
        if (rawBody.isBlank()) return emptyList()
        val element = json.parseToJsonElement(rawBody)
        if (element is JsonArray) {
            return json.decodeFromString<List<SocialStoryDto>>(rawBody).map { it.toDomain() }
        }
        val env = json.decodeFromString<SocialStoriesEnvelope>(rawBody)
        val combined = when {
            env.stories.isNotEmpty() -> env.stories
            env.feed.isNotEmpty() -> env.feed
            else -> env.items
        }
        return combined.map { it.toDomain() }
    }

    private fun encodeSegment(segment: String): String =
        URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20")

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val WEBP_MEDIA_TYPE = "image/webp".toMediaType()
        private val EMPTY_JSON_BODY = "{}".toRequestBody(JSON_MEDIA_TYPE)

        /**
         * Ensures GitHub Bearer tokens are strictly sent ONLY to the trusted Codevean Social API origin
         * (exact scheme, host, and port match).
         */
        internal fun isTrustedSocialOrigin(
            requestUrl: HttpUrl,
            trustedOriginUrl: String = BuildConfig.DEFAULT_SOCIAL_API_URL
        ): Boolean {
            val trusted = trustedOriginUrl.trim().toHttpUrlOrNull() ?: return false
            return requestUrl.scheme.equals(trusted.scheme, ignoreCase = true) &&
                requestUrl.host.equals(trusted.host, ignoreCase = true) &&
                requestUrl.port == trusted.port
        }
    }
}
