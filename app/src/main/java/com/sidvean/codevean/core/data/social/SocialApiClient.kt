package com.sidvean.codevean.core.data.social

import android.os.Build
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.OffsetDateTime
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

    suspend fun getFollowers(handle: String): Result<SocialFollowListResult> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = handle.trim().removePrefix("@").lowercase(java.util.Locale.US)
                require(clean.isNotEmpty()) { "Handle cannot be empty." }
                val body = executeJson(
                    method = "GET",
                    path = "/users/${encodeSegment(clean)}/followers",
                    requireAuth = false
                )
                parseFollowListResponse(body)
            }
        }

    suspend fun getFollowingForUser(handle: String): Result<SocialFollowListResult> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = handle.trim().removePrefix("@").lowercase(java.util.Locale.US)
                require(clean.isNotEmpty()) { "Handle cannot be empty." }
                val body = executeJson(
                    method = "GET",
                    path = "/users/${encodeSegment(clean)}/following",
                    requireAuth = false
                )
                parseFollowListResponse(body)
            }
        }

    suspend fun createStory(
        request: CreateStoryRequest,
        audience: String = STORY_AUDIENCE_FOLLOWERS
    ): Result<SocialStory> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                when (val guard = StorySecretGuard.inspect(request.code, request.caption)) {
                    is SecretGuardResult.Blocked -> throw SocialApiException(
                        statusCode = 400,
                        message = guard.warningMessage
                    )
                    SecretGuardResult.Safe -> Unit
                }
                val normalizedAudience = normalizeStoryAudience(audience)
                val payload = json.encodeToString(request)
                val body = executeJson(
                    method = "POST",
                    path = "/stories",
                    jsonBody = payload,
                    requireAuth = true,
                    extraHeaders = mapOf(HEADER_STORY_AUDIENCE to normalizedAudience)
                )
                parseStoryResponse(body)
            }
        }

    suspend fun createPhotoStory(
        imageFile: File,
        caption: String = "",
        repoSlug: String? = null,
        allowClone: Boolean = false,
        audience: String = STORY_AUDIENCE_FOLLOWERS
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

                val normalizedAudience = normalizeStoryAudience(audience)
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
                    multipartBody = multipartBuilder.build(),
                    extraHeaders = mapOf(HEADER_STORY_AUDIENCE to normalizedAudience)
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

    suspend fun getStoryViewers(storyId: String): Result<StoryViewersResponse> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = storyId.trim()
                require(clean.isNotEmpty()) { "Story ID cannot be empty." }
                val body = executeJson(
                    method = "GET",
                    path = "/stories/${encodeSegment(clean)}/viewers",
                    requireAuth = true
                )
                parseStoryViewersResponse(body)
            }
        }

    suspend fun starStory(storyId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = storyId.trim()
                require(clean.isNotEmpty()) { "Story ID cannot be empty." }
                executeJson(
                    method = "POST",
                    path = "/stories/${encodeSegment(clean)}/star",
                    jsonBody = "{}",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun unstarStory(storyId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = storyId.trim()
                require(clean.isNotEmpty()) { "Story ID cannot be empty." }
                executeJson(
                    method = "DELETE",
                    path = "/stories/${encodeSegment(clean)}/star",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun getPrivacySettings(): Result<PrivacySettingsDto> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val body = executeJson(
                    method = "GET",
                    path = "/me/privacy",
                    requireAuth = true
                )
                parsePrivacySettingsResponse(body)
            }
        }

    suspend fun updatePrivacySettings(hideFollowLists: Boolean): Result<PrivacySettingsDto> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val payload = json.encodeToString(UpdatePrivacyRequest(hideFollowLists = hideFollowLists))
                val body = executeJson(
                    method = "PUT",
                    path = "/me/privacy",
                    jsonBody = payload,
                    requireAuth = true
                )
                if (body.isBlank()) {
                    PrivacySettingsDto(hideFollowLists = hideFollowLists)
                } else {
                    parsePrivacySettingsResponse(body, fallbackHideFollowLists = hideFollowLists)
                }
            }
        }

    suspend fun hideStoriesFromUser(githubId: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                require(githubId > 0L) { "Invalid GitHub user ID." }
                executeJson(
                    method = "POST",
                    path = "/me/story-hidden/$githubId",
                    jsonBody = "{}",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun unhideStoriesFromUser(githubId: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                require(githubId > 0L) { "Invalid GitHub user ID." }
                executeJson(
                    method = "DELETE",
                    path = "/me/story-hidden/$githubId",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun getActivityFeed(limit: Int = 50): Result<ActivityFeedResponse> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val safeLimit = limit.coerceIn(1, 100)
                val body = executeJson(
                    method = "GET",
                    path = "/me/activity?limit=$safeLimit",
                    requireAuth = true
                )
                parseActivityFeedResponse(body)
            }
        }

    suspend fun markActivityRead(): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                executeJson(
                    method = "POST",
                    path = "/me/activity/read",
                    jsonBody = "{}",
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun getAdminReports(limit: Int = 50): Result<List<AdminReportItem>> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val safeLimit = limit.coerceIn(1, 200)
                val body = executeJson(
                    method = "GET",
                    path = "/admin/reports?limit=$safeLimit",
                    requireAuth = true
                )
                parseAdminReportsResponse(body)
            }
        }

    suspend fun resolveAdminReport(reportId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val clean = reportId.trim()
                require(clean.isNotEmpty()) { "Report ID cannot be empty." }
                executeJson(
                    method = "POST",
                    path = "/admin/reports/${encodeSegment(clean)}/resolve",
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

    suspend fun postLoginEvent(
        request: LoginEventRequest = LoginEventRequest(
            appVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            deviceModel = Build.MODEL.orEmpty().trim().ifEmpty { "Android" },
            androidApi = Build.VERSION.SDK_INT
        )
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val payload = json.encodeToString(request)
                executeJson(
                    method = "POST",
                    path = "/me/login-event",
                    jsonBody = payload,
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun getAdminLoginEvents(limit: Int = 50): Result<List<AdminLoginEvent>> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val safeLimit = limit.coerceIn(1, 200)
                val body = executeJson(
                    method = "GET",
                    path = "/admin/logins?limit=$safeLimit",
                    requireAuth = true
                )
                parseAdminLoginEventsResponse(body)
            }
        }

    suspend fun getLatestAnnouncement(): Result<SocialAnnouncement?> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                try {
                    val body = executeJson(
                        method = "GET",
                        path = "/announcements/latest",
                        requireAuth = false,
                        attachAuthIfPresent = false
                    )
                    parseLatestAnnouncementResponse(body)
                } catch (err: SocialApiException) {
                    if (err.isNotFound404) {
                        null
                    } else {
                        throw err
                    }
                }
            }
        }

    suspend fun publishAnnouncement(
        title: String,
        message: String,
        ctaLabel: String = "",
        ctaUrl: String = ""
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val cleanTitle = title.trim()
                val cleanMessage = message.trim()
                val cleanCtaLabel = ctaLabel.trim()
                val rawCtaUrl = ctaUrl.trim()
                if (cleanTitle.isEmpty()) {
                    throw SocialApiException(statusCode = 400, message = "Announcement title is required.")
                }
                if (cleanMessage.isEmpty()) {
                    throw SocialApiException(statusCode = 400, message = "Announcement message is required.")
                }
                val safeCtaUrl = if (rawCtaUrl.isEmpty()) {
                    ""
                } else {
                    SocialAnnouncement.sanitizeSafeHttpsUrl(rawCtaUrl)
                        ?: throw SocialApiException(
                            statusCode = 400,
                            message = "Action link must be a valid https:// URL."
                        )
                }
                val payload = json.encodeToString(
                    PublishAnnouncementRequest(
                        title = cleanTitle,
                        message = cleanMessage,
                        ctaLabel = cleanCtaLabel,
                        ctaUrl = safeCtaUrl
                    )
                )
                executeJson(
                    method = "POST",
                    path = "/admin/announcements",
                    jsonBody = payload,
                    requireAuth = true
                )
                Unit
            }
        }

    suspend fun clearAnnouncement(): Result<Unit> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                try {
                    executeJson(
                        method = "DELETE",
                        path = "/admin/announcements/latest",
                        requireAuth = true
                    )
                } catch (err: SocialApiException) {
                    if (!err.isNotFound404) throw err
                }
                Unit
            }
        }

    suspend fun fetchAdminSystemHealth(): Result<AdminSystemHealthSnapshot> =
        withContext(Dispatchers.IO) {
            suspendRunCatching {
                val body = executeJson(
                    method = "GET",
                    path = "/admin/system-health",
                    requireAuth = true
                )
                parseAdminSystemHealthResponse(body)
            }
        }

    suspend fun probeHealthEndpoint(
        name: String,
        url: String
    ): ServiceHealthProbeResult = withContext(Dispatchers.IO) {
        val parsedUrl = url.trim().toHttpUrlOrNull()
            ?: return@withContext ServiceHealthProbeResult(
                name = name,
                url = url,
                isHealthy = false,
                httpCode = 0,
                statusLabel = "Invalid URL",
                errorSummary = "$name invalid URL"
            )
        val probeClient = okHttpClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url(parsedUrl)
            .header("Accept", "application/json")
            .get()
            .build()
        val startNs = System.nanoTime()
        try {
            probeClient.newCall(request).execute().use { res ->
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val rawBody = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
                parseServiceHealthProbeResponse(
                    name = name,
                    url = url,
                    httpCode = res.code,
                    latencyMs = latencyMs,
                    rawBody = rawBody
                )
            }
        } catch (io: IOException) {
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val safeReason = AdminDiagnosticsHelper.redactSensitiveTokens(
                io.message?.takeIf { it.isNotBlank() } ?: "Unreachable"
            ).take(80)
            ServiceHealthProbeResult(
                name = name,
                url = url,
                isHealthy = false,
                httpCode = 0,
                statusLabel = "Offline",
                latencyMs = latencyMs,
                errorSummary = "$name unreachable ($safeReason)"
            )
        }
    }

    suspend fun fetchFounderServerHealthReport(
        bridgeHealthUrl: String = "${BuildConfig.DEFAULT_COPILOT_BRIDGE_URL.trimEnd('/')}/health",
        socialHealthUrl: String = "${baseUrl.trim().trimEnd('/')}/health",
        runnerHealthUrl: String = "${BuildConfig.DEFAULT_CLOUD_RUNNER_URL.trimEnd('/')}/health"
    ): FounderServerHealthReport = coroutineScope {
        val bridgeDeferred = async { probeHealthEndpoint("Bridge", bridgeHealthUrl) }
        val socialDeferred = async { probeHealthEndpoint("Social", socialHealthUrl) }
        val runnerDeferred = async { probeHealthEndpoint("Runner", runnerHealthUrl) }
        val systemDeferred = async { fetchAdminSystemHealth() }

        val systemResult = systemDeferred.await()
        FounderServerHealthReport(
            bridge = bridgeDeferred.await(),
            social = socialDeferred.await(),
            runner = runnerDeferred.await(),
            systemHealth = systemResult.getOrNull(),
            systemHealthError = systemResult.exceptionOrNull()?.let { err ->
                AdminDiagnosticsHelper.redactSensitiveTokens(
                    err.message?.takeIf { it.isNotBlank() } ?: "System health check failed"
                )
            },
            checkedAtEpochMs = System.currentTimeMillis()
        )
    }

    private suspend fun executeJson(
        method: String,
        path: String,
        jsonBody: String? = null,
        requireAuth: Boolean,
        attachAuthIfPresent: Boolean = true,
        extraHeaders: Map<String, String> = emptyMap()
    ): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val fullUrl = "$cleanBase$path".toHttpUrlOrNull()
            ?: throw SocialApiException(statusCode = 0, message = "Invalid Social API URL.")

        val token = if (requireAuth || attachAuthIfPresent) {
            tokenProvider()?.trim().orEmpty()
        } else {
            ""
        }
        if (requireAuth && token.isEmpty()) {
            throw SocialApiException(
                statusCode = 401,
                message = "Connect GitHub to use social features."
            )
        }
        val trustedOrigin = isTrustedSocialOrigin(fullUrl, trustedBaseUrl)
        if (requireAuth && !trustedOrigin) {
            throw SocialApiException(
                statusCode = 403,
                message = "Untrusted social API origin."
            )
        }

        val requestBuilder = Request.Builder()
            .url(fullUrl)
            .header("Accept", "application/json")

        extraHeaders.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) {
                requestBuilder.header(key, value)
            }
        }

        if (token.isNotEmpty() && trustedOrigin && (requireAuth || attachAuthIfPresent)) {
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
        multipartBody: RequestBody,
        extraHeaders: Map<String, String> = emptyMap()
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

        val requestBuilder = Request.Builder()
            .url(fullUrl)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $token")
            .post(multipartBody)

        extraHeaders.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) {
                requestBuilder.header(key, value)
            }
        }
        val request = requestBuilder.build()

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
                    413 -> parsedError.ifEmpty { "Photo exceeds the 2 MB upload limit." }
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

    private fun parseProfilesListResponse(rawBody: String): List<SocialProfile> =
        parseFollowListResponse(rawBody).users

    private fun parseFollowListResponse(rawBody: String): SocialFollowListResult {
        if (rawBody.isBlank()) return SocialFollowListResult()
        val element = json.parseToJsonElement(rawBody)
        if (element is JsonArray) {
            return SocialFollowListResult(
                users = json.decodeFromString<List<SocialProfileDto>>(rawBody).map { it.toDomain() },
                hidden = false
            )
        }
        val env = json.decodeFromString<SocialUsersEnvelope>(rawBody)
        val combined = when {
            env.users.isNotEmpty() -> env.users
            env.followers.isNotEmpty() -> env.followers
            env.following.isNotEmpty() -> env.following
            else -> env.items
        }
        return SocialFollowListResult(
            users = combined.map { it.toDomain() },
            hidden = env.hidden
        )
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
        const val HEADER_STORY_AUDIENCE = "X-Story-Audience"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val WEBP_MEDIA_TYPE = "image/webp".toMediaType()
        private val EMPTY_JSON_BODY = "{}".toRequestBody(JSON_MEDIA_TYPE)

        private val parserJson = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
        }

        internal fun parseAdminLoginEventsResponse(rawBody: String): List<AdminLoginEvent> {
            if (rawBody.isBlank()) return emptyList()
            val root = parserJson.parseToJsonElement(rawBody)
            val array: JsonArray = when (root) {
                is JsonArray -> root
                is JsonObject -> {
                    val candidate = root["users"]
                        ?: root["logins"]
                        ?: root["events"]
                        ?: root["items"]
                        ?: root["data"]
                    candidate as? JsonArray ?: return emptyList()
                }
                else -> return emptyList()
            }
            return array.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                parseAdminLoginEventObject(obj)
            }
        }

        private fun parseAdminLoginEventObject(obj: JsonObject): AdminLoginEvent {
            fun str(vararg keys: String): String {
                for (key in keys) {
                    val prim = obj[key] as? JsonPrimitive ?: continue
                    val value = prim.contentOrNull?.trim().orEmpty()
                    if (value.isNotEmpty()) return value
                }
                return ""
            }
            fun positiveLng(vararg keys: String): Long {
                for (key in keys) {
                    val prim = obj[key] as? JsonPrimitive ?: continue
                    val parsed = prim.longOrNull ?: prim.contentOrNull?.trim()?.toLongOrNull() ?: continue
                    if (parsed > 0L) return parsed
                }
                return 0L
            }
            fun integer(vararg keys: String): Int {
                for (key in keys) {
                    val prim = obj[key] as? JsonPrimitive ?: continue
                    prim.intOrNull?.let { return it }
                    prim.contentOrNull?.trim()?.toIntOrNull()?.let { return it }
                }
                return 0
            }

            val rawEpochMs = positiveLng(
                "lastActiveEpochMs",
                "last_active_epoch_ms",
                "lastActiveAtEpochMs",
                "last_active_at_epoch_ms",
                "createdAtEpochMs",
                "created_at_epoch_ms",
                "timestampMs",
                "timestamp_ms"
            )
            val resolvedEpochMs = if (rawEpochMs > 0L) {
                rawEpochMs
            } else {
                val isoKeys = arrayOf(
                    "lastActiveAt",
                    "last_active_at",
                    "lastActive",
                    "last_active",
                    "createdAt",
                    "created_at",
                    "loggedInAt",
                    "logged_in_at"
                )
                var parsedIsoEpoch = 0L
                for (key in isoKeys) {
                    val iso = str(key)
                    if (iso.isEmpty()) continue
                    val millis = runCatching { Instant.parse(iso).toEpochMilli() }
                        .recoverCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
                        .getOrDefault(0L)
                    if (millis > 0L) {
                        parsedIsoEpoch = millis
                        break
                    }
                }
                parsedIsoEpoch
            }

            val login = str("githubLogin", "github_login", "login").removePrefix("@")
            val handle = str("handle").removePrefix("@").ifEmpty { login }
            val displayName = str("displayName", "display_name", "name").ifEmpty { login.ifEmpty { handle } }

            return AdminLoginEvent(
                id = str("id", "eventId", "event_id"),
                githubId = positiveLng("githubId", "github_id"),
                githubLogin = login,
                handle = handle,
                displayName = displayName,
                avatarUrl = str("avatarUrl", "avatar_url"),
                appVersion = str("appVersion", "app_version", "versionName", "version_name"),
                versionCode = integer("versionCode", "version_code"),
                deviceModel = str("deviceModel", "device_model", "device"),
                androidApi = integer("androidApi", "android_api", "sdkInt", "sdk_int"),
                createdAtEpochMs = resolvedEpochMs.coerceAtLeast(0L)
            )
        }

        internal fun parseLatestAnnouncementResponse(rawBody: String): SocialAnnouncement? {
            if (rawBody.isBlank()) return null
            val root = runCatching { parserJson.parseToJsonElement(rawBody) }.getOrNull() ?: return null
            val obj: JsonObject = when (root) {
                is JsonObject -> {
                    val wrapped = root["announcement"] ?: root["data"] ?: root["item"]
                    when {
                        wrapped is JsonObject -> wrapped
                        root.containsKey("announcement") && wrapped !is JsonObject -> return null
                        root.containsKey("data") && wrapped !is JsonObject && !root.containsKey("title") -> return null
                        else -> root
                    }
                }
                else -> return null
            }

            fun str(vararg keys: String): String {
                for (key in keys) {
                    val prim = obj[key] as? JsonPrimitive ?: continue
                    val value = prim.contentOrNull?.trim().orEmpty()
                    if (value.isNotEmpty()) return value
                }
                return ""
            }
            fun lng(vararg keys: String): Long {
                for (key in keys) {
                    val prim = obj[key] as? JsonPrimitive ?: continue
                    prim.longOrNull?.let { return it }
                    prim.contentOrNull?.trim()?.toLongOrNull()?.let { return it }
                }
                return 0L
            }

            val id = str("id", "announcementId", "announcement_id")
            val title = str("title", "headline")
            val message = str("message", "body", "text")
            if (id.isEmpty() || (title.isEmpty() && message.isEmpty())) return null

            val rawEpochMs = lng("createdAtEpochMs", "created_at_epoch_ms", "timestampMs", "timestamp_ms")
            val resolvedEpochMs = if (rawEpochMs > 0L) {
                rawEpochMs
            } else {
                val iso = str("createdAt", "created_at", "publishedAt", "published_at")
                if (iso.isNotEmpty()) {
                    runCatching { Instant.parse(iso).toEpochMilli() }
                        .recoverCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
                        .getOrDefault(0L)
                } else {
                    0L
                }
            }

            return SocialAnnouncement(
                id = id,
                title = title,
                message = message,
                ctaLabel = str("ctaLabel", "cta_label", "actionLabel", "action_label", "buttonLabel", "button_label"),
                ctaUrl = str("ctaUrl", "cta_url", "actionUrl", "action_url", "buttonUrl", "button_url", "url"),
                createdAtEpochMs = resolvedEpochMs.coerceAtLeast(0L)
            )
        }

        private fun parseEpochMsField(obj: JsonObject, numericKeys: List<String>, isoKeys: List<String>): Long {
            for (key in numericKeys) {
                val prim = obj[key] as? JsonPrimitive ?: continue
                prim.longOrNull?.let { if (it > 0L) return it }
                prim.contentOrNull?.trim()?.toLongOrNull()?.let { if (it > 0L) return it }
            }
            for (key in isoKeys) {
                val prim = obj[key] as? JsonPrimitive ?: continue
                val iso = prim.contentOrNull?.trim().orEmpty()
                if (iso.isEmpty()) continue
                iso.toLongOrNull()?.let { if (it > 0L) return it }
                val parsed = runCatching { Instant.parse(iso).toEpochMilli() }
                    .recoverCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
                    .getOrNull()
                if (parsed != null && parsed > 0L) return parsed
            }
            return 0L
        }

        private fun readStringField(obj: JsonObject, vararg keys: String): String {
            for (key in keys) {
                val prim = obj[key] as? JsonPrimitive ?: continue
                val value = prim.contentOrNull?.trim().orEmpty()
                if (value.isNotEmpty()) return value
            }
            return ""
        }

        private fun readLongField(obj: JsonObject, vararg keys: String): Long {
            for (key in keys) {
                val prim = obj[key] as? JsonPrimitive ?: continue
                prim.longOrNull?.let { return it }
                prim.contentOrNull?.trim()?.toLongOrNull()?.let { return it }
            }
            return 0L
        }

        private fun readIntField(obj: JsonObject, vararg keys: String): Int {
            for (key in keys) {
                val prim = obj[key] as? JsonPrimitive ?: continue
                prim.intOrNull?.let { return it }
                prim.contentOrNull?.trim()?.toIntOrNull()?.let { return it }
            }
            return 0
        }

        private fun readBooleanField(obj: JsonObject, vararg keys: String, default: Boolean = false): Boolean {
            for (key in keys) {
                val prim = obj[key] as? JsonPrimitive ?: continue
                val content = prim.contentOrNull?.trim()?.lowercase(java.util.Locale.US) ?: continue
                when (content) {
                    "true", "1" -> return true
                    "false", "0" -> return false
                }
            }
            return default
        }

        internal fun parseStoryViewersResponse(rawBody: String): StoryViewersResponse {
            if (rawBody.isBlank()) return StoryViewersResponse()
            val root = runCatching { parserJson.parseToJsonElement(rawBody) }.getOrNull()
                ?: return StoryViewersResponse()
            val obj = root as? JsonObject ?: return StoryViewersResponse()
            val viewersArray = (obj["viewers"] ?: obj["items"] ?: obj["users"]) as? JsonArray
            val viewers = viewersArray?.mapNotNull { elem ->
                val vObj = elem as? JsonObject ?: return@mapNotNull null
                val login = readStringField(vObj, "githubLogin", "github_login", "login").removePrefix("@")
                val handle = readStringField(vObj, "handle").removePrefix("@").ifEmpty { login }
                val displayName = readStringField(vObj, "displayName", "display_name", "name").ifEmpty { handle }
                StoryViewerItem(
                    githubId = readLongField(vObj, "githubId", "github_id"),
                    handle = handle,
                    displayName = displayName,
                    avatarUrl = readStringField(vObj, "avatarUrl", "avatar_url"),
                    viewedAt = parseEpochMsField(
                        vObj,
                        numericKeys = listOf("viewedAt", "viewed_at", "viewedAtEpochMs", "viewed_at_epoch_ms"),
                        isoKeys = listOf("viewedAt", "viewed_at", "createdAt", "created_at")
                    ),
                    hasStarred = readBooleanField(vObj, "hasStarred", "has_starred", "starred", "isStarred")
                )
            }.orEmpty()
            val rawViewCount = readIntField(obj, "viewCount", "view_count")
            val rawStarCount = readIntField(obj, "starCount", "star_count")
            return StoryViewersResponse(
                viewers = viewers,
                viewCount = maxOf(rawViewCount, viewers.size).coerceAtLeast(0),
                starCount = maxOf(rawStarCount, viewers.count { it.hasStarred }).coerceAtLeast(0)
            )
        }

        internal fun parsePrivacySettingsResponse(
            rawBody: String,
            fallbackHideFollowLists: Boolean = false
        ): PrivacySettingsDto {
            if (rawBody.isBlank()) return PrivacySettingsDto(hideFollowLists = fallbackHideFollowLists)
            val root = runCatching { parserJson.parseToJsonElement(rawBody) }.getOrNull() as? JsonObject
                ?: return PrivacySettingsDto(hideFollowLists = fallbackHideFollowLists)
            val obj = (root["privacy"] as? JsonObject) ?: root
            val hideFollowLists = readBooleanField(
                obj,
                "hideFollowLists",
                "hide_follow_lists",
                default = fallbackHideFollowLists
            )
            val hiddenArray = (obj["hiddenStoryUsers"] ?: obj["hidden_story_users"] ?: obj["hiddenUsers"]) as? JsonArray
            val hiddenUsers = hiddenArray?.mapNotNull { elem ->
                val uObj = elem as? JsonObject ?: return@mapNotNull null
                val login = readStringField(uObj, "githubLogin", "github_login", "login").removePrefix("@")
                val handle = readStringField(uObj, "handle").removePrefix("@").ifEmpty { login }
                SocialUserSummary(
                    githubId = readLongField(uObj, "githubId", "github_id"),
                    handle = handle,
                    displayName = readStringField(uObj, "displayName", "display_name", "name").ifEmpty { handle },
                    avatarUrl = readStringField(uObj, "avatarUrl", "avatar_url"),
                    githubLogin = login
                )
            }.orEmpty()
            return PrivacySettingsDto(
                hideFollowLists = hideFollowLists,
                hiddenStoryUsers = hiddenUsers
            )
        }

        internal fun parseActivityFeedResponse(rawBody: String): ActivityFeedResponse {
            if (rawBody.isBlank()) return ActivityFeedResponse()
            val root = runCatching { parserJson.parseToJsonElement(rawBody) }.getOrNull()
                ?: return ActivityFeedResponse()
            val obj = root as? JsonObject
            val array = when (root) {
                is JsonArray -> root
                is JsonObject -> (root["items"] ?: root["events"] ?: root["activity"]) as? JsonArray
                else -> null
            }
            val items = array?.mapNotNull { elem ->
                val itemObj = elem as? JsonObject ?: return@mapNotNull null
                val actorObj = itemObj["actor"] as? JsonObject
                val actorHandle = readStringField(itemObj, "actorHandle", "actor_handle", "handle")
                    .ifEmpty { actorObj?.let { readStringField(it, "handle", "githubLogin", "login") }.orEmpty() }
                    .removePrefix("@")
                val actorDisplayName = readStringField(itemObj, "actorDisplayName", "actor_display_name", "displayName")
                    .ifEmpty { actorObj?.let { readStringField(it, "displayName", "display_name", "name") }.orEmpty() }
                    .ifEmpty { actorHandle }
                val actorAvatarUrl = readStringField(itemObj, "actorAvatarUrl", "actor_avatar_url", "avatarUrl")
                    .ifEmpty { actorObj?.let { readStringField(it, "avatarUrl", "avatar_url") }.orEmpty() }
                val actorGithubId = readLongField(itemObj, "actorGithubId", "actor_github_id", "githubId")
                    .takeIf { it > 0L }
                    ?: actorObj?.let { readLongField(it, "githubId", "github_id") }
                    ?: 0L
                val storyId = readStringField(itemObj, "storyId", "story_id").takeIf { it.isNotEmpty() }
                val eventType = readStringField(itemObj, "type", "eventType", "event_type")
                    .lowercase(java.util.Locale.US)
                if (eventType.isEmpty()) return@mapNotNull null
                ActivityEventItem(
                    id = readStringField(itemObj, "id", "eventId", "event_id")
                        .ifEmpty { "${eventType}_${actorGithubId}_${storyId.orEmpty()}_${parseEpochMsField(itemObj, listOf("createdAtEpochMs", "created_at_epoch_ms", "createdAt"), listOf("createdAt", "created_at"))}" },
                    type = eventType,
                    actorGithubId = actorGithubId,
                    actorHandle = actorHandle,
                    actorDisplayName = actorDisplayName,
                    actorAvatarUrl = actorAvatarUrl,
                    storyId = storyId,
                    isMutual = readBooleanField(itemObj, "isMutual", "is_mutual"),
                    isRead = readBooleanField(itemObj, "isRead", "is_read", "read"),
                    createdAtEpochMs = parseEpochMsField(
                        itemObj,
                        numericKeys = listOf("createdAtEpochMs", "created_at_epoch_ms", "timestampMs", "timestamp_ms", "createdAt"),
                        isoKeys = listOf("createdAt", "created_at", "timestamp")
                    )
                )
            }.orEmpty()
            val unreadCount = obj?.let { readIntField(it, "unreadCount", "unread_count") }
                ?: items.count { !it.isRead }
            return ActivityFeedResponse(
                items = items,
                unreadCount = unreadCount.coerceAtLeast(0)
            )
        }

        internal fun parseAdminReportsResponse(rawBody: String): List<AdminReportItem> {
            if (rawBody.isBlank()) return emptyList()
            val root = runCatching { parserJson.parseToJsonElement(rawBody) }.getOrNull() ?: return emptyList()
            val array = when (root) {
                is JsonArray -> root
                is JsonObject -> (root["reports"] ?: root["items"] ?: root["data"]) as? JsonArray
                else -> null
            } ?: return emptyList()

            return array.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = readStringField(obj, "id", "reportId", "report_id")
                if (id.isEmpty()) return@mapNotNull null
                val targetType = readStringField(obj, "targetType", "target_type")
                val targetId = readStringField(obj, "targetId", "target_id")
                val explicitStoryId = readStringField(obj, "storyId", "story_id").takeIf { it.isNotEmpty() }
                AdminReportItem(
                    id = id,
                    reporterGithubId = readLongField(obj, "reporterGithubId", "reporter_github_id", "reporter_id"),
                    reporterHandle = readStringField(
                        obj,
                        "reporterHandle",
                        "reporter_handle",
                        "reporterLogin",
                        "reporter_login",
                        "reporter"
                    ).removePrefix("@"),
                    targetType = targetType,
                    targetId = targetId,
                    targetHandle = readStringField(
                        obj,
                        "targetHandle",
                        "target_handle",
                        "targetLogin",
                        "target_login"
                    ).removePrefix("@"),
                    storyId = explicitStoryId ?: if (targetType.equals("story", ignoreCase = true)) {
                        targetId.takeIf { it.isNotEmpty() }
                    } else {
                        null
                    },
                    reason = readStringField(obj, "reason", "details", "message"),
                    status = readStringField(obj, "status").ifEmpty { "open" },
                    createdAtEpochMs = parseEpochMsField(
                        obj,
                        numericKeys = listOf("createdAtEpochMs", "created_at_epoch_ms", "createdAt"),
                        isoKeys = listOf("createdAt", "created_at")
                    )
                )
            }
        }

        internal fun parseAdminSystemHealthResponse(rawBody: String): AdminSystemHealthSnapshot {
            if (rawBody.isBlank()) {
                throw SocialApiException(statusCode = 502, message = "Empty system health response.")
            }
            val root = runCatching { parserJson.parseToJsonElement(rawBody) }.getOrNull() as? JsonObject
                ?: throw SocialApiException(statusCode = 502, message = "Invalid system health JSON.")
            val obj = (root["system"] as? JsonObject)
                ?: (root["health"] as? JsonObject)
                ?: (root["data"] as? JsonObject)
                ?: root
            val ramAvailableMb = readIntField(
                obj,
                "ramAvailableMb",
                "ram_available_mb",
                "memAvailableMb",
                "mem_available_mb"
            ).coerceAtLeast(0)
            val ramTotalMb = readIntField(
                obj,
                "ramTotalMb",
                "ram_total_mb",
                "memTotalMb",
                "mem_total_mb"
            ).coerceAtLeast(0)
            val swapUsedMb = readIntField(
                obj,
                "swapUsedMb",
                "swap_used_mb"
            ).coerceAtLeast(0)
            val diskUsedPct = readIntField(
                obj,
                "diskUsedPct",
                "disk_used_pct",
                "diskPercent",
                "disk_percent"
            ).coerceIn(0, 100)
            val uptimeSec = readLongField(
                obj,
                "uptimeSec",
                "uptime_sec",
                "uptimeSeconds",
                "uptime_seconds",
                "uptime"
            ).coerceAtLeast(0L)
            return AdminSystemHealthSnapshot(
                ramAvailableMb = ramAvailableMb,
                ramTotalMb = ramTotalMb,
                swapUsedMb = swapUsedMb,
                diskUsedPct = diskUsedPct,
                uptimeSec = uptimeSec
            )
        }

        internal fun parseServiceHealthProbeResponse(
            name: String,
            url: String,
            httpCode: Int,
            latencyMs: Long,
            rawBody: String
        ): ServiceHealthProbeResult {
            val trimmed = rawBody.trim()
            val obj = if (trimmed.isNotEmpty()) {
                runCatching { parserJson.parseToJsonElement(trimmed) }.getOrNull() as? JsonObject
            } else {
                null
            }
            val activeSessions = obj?.let { jsonObj ->
                readNullableIntField(
                    jsonObj,
                    "activeSessions",
                    "active_sessions",
                    "activeRuns",
                    "active_runs"
                )
            }
            val maxConcurrentSessions = obj?.let { jsonObj ->
                readNullableIntField(
                    jsonObj,
                    "maxConcurrentSessions",
                    "max_concurrent_sessions",
                    "maxConcurrentRuns",
                    "max_concurrent_runs",
                    "maxConcurrency"
                )
            }
            val rawStatus = obj?.let { readStringField(it, "status", "state", "health") }.orEmpty()
            val boolOk = obj?.let {
                if (it.containsKey("ok") || it.containsKey("healthy")) {
                    readBooleanField(it, "ok", "healthy", default = true)
                } else {
                    null
                }
            }
            val unhealthyKeywords = setOf(
                "error",
                "unhealthy",
                "down",
                "fail",
                "failed",
                "critical",
                "offline",
                "degraded"
            )
            val isJsonObjectPresent = obj != null
            val statusLower = rawStatus.lowercase(java.util.Locale.US)
            val isStatusHealthy = boolOk != false && statusLower !in unhealthyKeywords
            val isHealthy = httpCode == 200 && isJsonObjectPresent && isStatusHealthy

            val statusLabel = when {
                httpCode != 200 -> "HTTP $httpCode"
                !isJsonObjectPresent -> "Invalid JSON"
                !isStatusHealthy -> rawStatus.ifEmpty { "Unhealthy" }
                rawStatus.isNotEmpty() -> rawStatus.uppercase(java.util.Locale.US)
                else -> "OK"
            }

            val errorSummary = when {
                isHealthy -> null
                httpCode != 200 && httpCode > 0 -> "$name $httpCode"
                !isJsonObjectPresent -> "$name invalid health JSON"
                else -> "$name ${statusLabel.lowercase(java.util.Locale.US)}"
            }

            return ServiceHealthProbeResult(
                name = name,
                url = url,
                isHealthy = isHealthy,
                httpCode = httpCode,
                statusLabel = statusLabel,
                latencyMs = latencyMs,
                activeSessions = activeSessions?.coerceAtLeast(0),
                maxConcurrentSessions = maxConcurrentSessions?.coerceAtLeast(0),
                errorSummary = errorSummary
            )
        }

        private fun readNullableIntField(obj: JsonObject, vararg keys: String): Int? {
            for (key in keys) {
                val prim = obj[key] as? JsonPrimitive ?: continue
                prim.intOrNull?.let { return it }
                prim.contentOrNull?.trim()?.toIntOrNull()?.let { return it }
            }
            return null
        }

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
