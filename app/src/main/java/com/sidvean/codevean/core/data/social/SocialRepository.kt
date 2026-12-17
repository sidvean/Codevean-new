package com.sidvean.codevean.core.data.social

import com.sidvean.codevean.core.data.local.SocialCacheDao
import com.sidvean.codevean.core.data.local.SocialProfileCacheEntity
import com.sidvean.codevean.core.data.local.SocialStoryCacheEntity
import com.sidvean.codevean.feature.social.StoryPhotoProcessor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale

data class PublicProfileFetchResult(
    val profile: SocialProfile?,
    val isFromCache: Boolean,
    val errorMessage: String? = null,
    val isBlocked: Boolean = false
)

/**
 * Offline-first repository for Codevean's lightweight developer Social layer.
 *
 * - Caches Following, Profiles, and 24h Code Stories in Room ([SocialCacheDao]) so Projects Home
 *   and Profile screens never block or show noisy errors when offline or when the social server is unreachable.
 * - Enforces [StorySecretGuard] before any story upload leaves the device.
 */
class SocialRepository(
    private val apiClient: SocialApiClient,
    private val cacheDao: SocialCacheDao,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    private val cacheJson = Json { ignoreUnknownKeys = true }

    val followingFlow: Flow<List<SocialProfile>> = cacheDao.observeFollowingProfiles()
        .map { rows -> rows.map { it.toDomain(cacheJson) } }

    fun observeActiveStories(): Flow<List<SocialStory>> =
        cacheDao.observeActiveStories(clockMs())
            .map { rows ->
                val now = clockMs()
                rows.map { it.toDomain() }.filterNot { it.isExpired(now) }
            }

    /**
     * Silently refreshes the 24h stories feed into Room. Swallows offline/server errors so
     * Projects Home stays calm and responsive using cached stories.
     */
    suspend fun refreshStoriesFeedSilently(): Result<List<SocialStory>> {
        val now = clockMs()
        cacheDao.pruneExpiredStories(now)
        val result = apiClient.getStoriesFeed()
        result.onSuccess { stories ->
            val fresh = stories.filterNot { it.isExpired(now) }
            cacheDao.clearAllStories()
            if (fresh.isNotEmpty()) {
                cacheDao.upsertStories(fresh.map { it.toEntity(now) })
            }
        }
        return result
    }

    private suspend fun upsertDeduplicatedProfile(entity: SocialProfileCacheEntity) {
        if (entity.githubId > 0L) {
            cacheDao.deleteStaleHandlesForGithubId(entity.githubId, entity.handleKey)
        }
        cacheDao.upsertProfile(entity)
    }

    private suspend fun upsertDeduplicatedProfiles(entities: List<SocialProfileCacheEntity>) {
        entities.forEach { entity ->
            if (entity.githubId > 0L) {
                cacheDao.deleteStaleHandlesForGithubId(entity.githubId, entity.handleKey)
            }
        }
        if (entities.isNotEmpty()) {
            cacheDao.upsertProfiles(entities)
        }
    }

    /**
     * Silently refreshes the authenticated user's Following list into Room.
     */
    suspend fun refreshFollowingSilently(): Result<List<SocialProfile>> {
        val now = clockMs()
        val result = apiClient.getFollowing()
        result.onSuccess { profiles ->
            cacheDao.clearAllFollowingFlags()
            if (profiles.isNotEmpty()) {
                upsertDeduplicatedProfiles(
                    profiles.map { it.copy(isFollowing = true).toEntity(cacheJson, now) }
                )
            }
        }
        return result
    }

    suspend fun syncMyProfile(request: UpdateMyProfileRequest): Result<SocialProfile> {
        val result = apiClient.updateMyProfile(request)
        result.onSuccess { synced ->
            upsertDeduplicatedProfile(synced.toEntity(cacheJson, clockMs()))
        }
        return result
    }

    /**
     * Silently posts a session login ping to `POST /me/login-event`.
     * Never blocks sign-in or app startup when offline or if the backend returns 404/5xx.
     */
    suspend fun recordLoginEventSilently(): Result<Unit> =
        apiClient.postLoginEvent()

    /**
     * Founder-only fetch of recent live login events (`GET /admin/logins`).
     */
    suspend fun getAdminLoginEvents(limit: Int = 50): Result<List<AdminLoginEvent>> =
        apiClient.getAdminLoginEvents(limit = limit)

    /**
     * Public fetch of the latest Founder announcement (`GET /announcements/latest`).
     * No auth required; callers handle failures silently when offline.
     */
    suspend fun getLatestAnnouncement(): Result<SocialAnnouncement?> =
        apiClient.getLatestAnnouncement()

    /**
     * Founder-only broadcast of a new announcement (`POST /admin/announcements`).
     */
    suspend fun publishAnnouncement(
        title: String,
        message: String,
        ctaLabel: String = "",
        ctaUrl: String = ""
    ): Result<Unit> =
        apiClient.publishAnnouncement(
            title = title,
            message = message,
            ctaLabel = ctaLabel,
            ctaUrl = ctaUrl
        )

    /**
     * Founder-only removal of the active announcement (`DELETE /admin/announcements/latest`).
     */
    suspend fun clearAnnouncement(): Result<Unit> =
        apiClient.clearAnnouncement()

    suspend fun isHandleBlocked(handle: String): Boolean {
        val key = normalizeHandleKey(handle)
        if (key.isEmpty()) return false
        return cacheDao.getProfileByHandleKey(key)?.isBlocked == true
    }

    /**
     * Fetches a developer's public profile, caching successful responses in Room and falling back
     * gracefully to the cached Room profile when offline or unreachable.
     */
    suspend fun loadPublicProfile(handle: String): PublicProfileFetchResult {
        val key = normalizeHandleKey(handle)
        if (key.isEmpty()) {
            return PublicProfileFetchResult(
                profile = null,
                isFromCache = false,
                errorMessage = "Invalid developer handle."
            )
        }
        val existingEntity = cacheDao.getProfileByHandleKey(key)
        val isCachedBlocked = existingEntity?.isBlocked == true
        val cached = existingEntity?.takeIf { !it.isBlocked }?.toDomain(cacheJson)
        val remote = apiClient.getUserProfile(key)
        return remote.fold(
            onSuccess = { fresh ->
                val sanitizedFresh = if (isCachedBlocked) {
                    fresh.copy(isFollowing = false, followsYou = false, isMutual = false)
                } else {
                    fresh
                }
                upsertDeduplicatedProfile(
                    sanitizedFresh.toEntity(cacheJson, clockMs()).copy(isBlocked = isCachedBlocked)
                )
                PublicProfileFetchResult(
                    profile = sanitizedFresh,
                    isFromCache = false,
                    errorMessage = null,
                    isBlocked = isCachedBlocked
                )
            },
            onFailure = { err ->
                val apiErr = err as? SocialApiException
                if (cached != null && (apiErr == null || apiErr.isOffline || apiErr.statusCode >= 500 || apiErr.statusCode == 0)) {
                    PublicProfileFetchResult(
                        profile = cached,
                        isFromCache = true,
                        errorMessage = null,
                        isBlocked = isCachedBlocked
                    )
                } else {
                    PublicProfileFetchResult(
                        profile = cached,
                        isFromCache = cached != null,
                        errorMessage = apiErr?.message ?: "Profile unavailable offline.",
                        isBlocked = isCachedBlocked
                    )
                }
            }
        )
    }

    suspend fun searchUsers(query: String): Result<List<SocialProfile>> {
        val result = apiClient.searchUsers(query)
        result.onSuccess { users ->
            val now = clockMs()
            if (users.isNotEmpty()) {
                upsertDeduplicatedProfiles(users.map { it.toEntity(cacheJson, now) })
            }
        }
        return result
    }

    suspend fun getFollowers(handle: String): Result<SocialFollowListResult> {
        val clean = normalizeHandleKey(handle)
        if (clean.isEmpty()) {
            return Result.failure(SocialApiException(statusCode = 400, message = "Invalid developer handle."))
        }
        return apiClient.getFollowers(clean)
    }

    suspend fun getFollowingForUser(handle: String): Result<SocialFollowListResult> {
        val clean = normalizeHandleKey(handle)
        if (clean.isEmpty()) {
            return Result.failure(SocialApiException(statusCode = 400, message = "Invalid developer handle."))
        }
        return apiClient.getFollowingForUser(clean)
    }

    suspend fun followUser(profile: SocialProfile): Result<Unit> {
        val result = apiClient.followUser(profile.githubId)
        result.onSuccess {
            upsertDeduplicatedProfile(
                profile.copy(
                    isFollowing = true,
                    isMutual = profile.followsYou,
                    followersCount = profile.followersCount + 1
                ).toEntity(cacheJson, clockMs())
            )
        }
        return result
    }

    suspend fun unfollowUser(profile: SocialProfile): Result<Unit> {
        val result = apiClient.unfollowUser(profile.githubId)
        result.onSuccess {
            upsertDeduplicatedProfile(
                profile.copy(
                    isFollowing = false,
                    isMutual = false,
                    followersCount = (profile.followersCount - 1).coerceAtLeast(0)
                ).toEntity(cacheJson, clockMs())
            )
            cacheDao.updateFollowingByGithubId(profile.githubId, isFollowing = false)
        }
        return result
    }

    suspend fun createStory(
        code: String,
        language: String,
        caption: String,
        repoSlug: String?,
        allowClone: Boolean,
        audience: String = STORY_AUDIENCE_FOLLOWERS
    ): Result<SocialStory> {
        when (val guard = StorySecretGuard.inspect(code, caption)) {
            is SecretGuardResult.Blocked -> {
                return Result.failure(
                    SocialApiException(
                        statusCode = 400,
                        message = guard.warningMessage
                    )
                )
            }
            SecretGuardResult.Safe -> Unit
        }
        val result = apiClient.createStory(
            request = CreateStoryRequest(
                code = code,
                language = language.trim().ifEmpty { "Text" },
                caption = caption.trim(),
                repoSlug = repoSlug?.trim()?.takeIf { it.isNotEmpty() },
                allowClone = allowClone
            ),
            audience = normalizeStoryAudience(audience)
        )
        result.onSuccess { story ->
            cacheDao.upsertStory(story.toEntity(clockMs()))
        }
        return result
    }

    /**
     * Uploads a preprocessed WebP Photo Story (`<= 1 MB`) and always deletes [imageFile] in a
     * `finally` block once the upload succeeds, fails, or is rejected by pre-upload guardrails.
     */
    suspend fun createPhotoStory(
        imageFile: File,
        caption: String,
        repoSlug: String?,
        allowClone: Boolean,
        audience: String = STORY_AUDIENCE_FOLLOWERS
    ): Result<SocialStory> = try {
        val cleanCaption = caption.trim()
        when (val guard = StoryCaptionGuard.inspect(cleanCaption)) {
            is SecretGuardResult.Blocked -> Result.failure(
                SocialApiException(
                    statusCode = 400,
                    message = guard.warningMessage
                )
            )
            SecretGuardResult.Safe -> {
                val result = apiClient.createPhotoStory(
                    imageFile = imageFile,
                    caption = cleanCaption,
                    repoSlug = repoSlug?.trim()?.takeIf { it.isNotEmpty() },
                    allowClone = allowClone,
                    audience = normalizeStoryAudience(audience)
                )
                result.onSuccess { story ->
                    cacheDao.upsertStory(story.toEntity(clockMs()))
                }
                result
            }
        }
    } finally {
        StoryPhotoProcessor.deleteTempUploadFile(imageFile)
    }

    suspend fun markStoryViewed(storyId: String) {
        cacheDao.markStoryViewed(storyId)
        apiClient.markStoryViewed(storyId)
    }

    suspend fun getStoryViewers(storyId: String): Result<StoryViewersResponse> =
        apiClient.getStoryViewers(storyId)

    suspend fun setStoryStarred(storyId: String, starred: Boolean): Result<Unit> {
        cacheDao.updateStoryStarred(storyId, starred)
        val result = if (starred) {
            apiClient.starStory(storyId)
        } else {
            apiClient.unstarStory(storyId)
        }
        result.onFailure {
            cacheDao.updateStoryStarred(storyId, !starred)
        }
        return result
    }

    suspend fun getPrivacySettings(): Result<PrivacySettingsDto> =
        apiClient.getPrivacySettings()

    suspend fun updatePrivacySettings(hideFollowLists: Boolean): Result<PrivacySettingsDto> =
        apiClient.updatePrivacySettings(hideFollowLists)

    suspend fun hideStoriesFromUser(githubId: Long): Result<Unit> =
        apiClient.hideStoriesFromUser(githubId)

    suspend fun unhideStoriesFromUser(githubId: Long): Result<Unit> =
        apiClient.unhideStoriesFromUser(githubId)

    suspend fun getActivityFeed(limit: Int = 50): Result<ActivityFeedResponse> =
        apiClient.getActivityFeed(limit = limit)

    suspend fun markActivityRead(): Result<Unit> =
        apiClient.markActivityRead()

    suspend fun getAdminReports(limit: Int = 50): Result<List<AdminReportItem>> =
        apiClient.getAdminReports(limit = limit)

    suspend fun resolveAdminReport(reportId: String): Result<Unit> =
        apiClient.resolveAdminReport(reportId)

    suspend fun deleteStory(storyId: String): Result<Unit> {
        val result = apiClient.deleteStory(storyId)
        result.onSuccess {
            cacheDao.deleteStoryById(storyId)
        }
        return result
    }

    suspend fun adminDeleteStory(storyId: String): Result<Unit> {
        val result = apiClient.adminDeleteStory(storyId)
        result.onSuccess {
            cacheDao.deleteStoryById(storyId)
        }
        return result
    }

    suspend fun blockUser(githubId: Long): Result<Unit> {
        val result = apiClient.blockUser(githubId)
        result.onSuccess {
            // Strict 2-way block: purge stories and mark profile blocked + unfollowed in Room cache.
            cacheDao.deleteStoriesByAuthor(githubId)
            cacheDao.updateBlockedByGithubId(githubId, isBlocked = true)
        }
        return result
    }

    suspend fun unblockUser(githubId: Long): Result<Unit> {
        val result = apiClient.unblockUser(githubId)
        result.onSuccess {
            cacheDao.updateBlockedByGithubId(githubId, isBlocked = false)
        }
        return result
    }

    suspend fun submitReport(targetType: String, targetId: String, reason: String): Result<Unit> =
        apiClient.submitReport(
            SocialReportRequest(
                targetType = targetType,
                targetId = targetId,
                reason = reason.trim().ifEmpty { "Inappropriate content" }
            )
        )

    companion object {
        fun normalizeHandleKey(raw: String): String =
            raw.trim().removePrefix("@").lowercase(Locale.US)

        fun groupStoriesIntoRings(
            stories: List<SocialStory>,
            ownHandle: String?,
            ownGithubLogin: String?
        ): List<StoryAuthorRing> {
            val cleanOwnHandle = ownHandle?.trim()?.removePrefix("@")?.lowercase(Locale.US).orEmpty()
            val cleanOwnLogin = ownGithubLogin?.trim()?.removePrefix("@")?.lowercase(Locale.US).orEmpty()

            val grouped = stories
                .sortedBy { it.createdAtEpochMs }
                .groupBy { story ->
                    if (story.authorGithubId > 0L) {
                        "id:${story.authorGithubId}"
                    } else {
                        "h:${normalizeHandleKey(story.normalizedAuthorHandle)}"
                    }
                }

            val rings = grouped.values.mapNotNull { authorStories ->
                val latest = authorStories.lastOrNull() ?: return@mapNotNull null
                val authorH = normalizeHandleKey(latest.normalizedAuthorHandle)
                val authorL = normalizeHandleKey(latest.authorLogin)
                val isOwn = (cleanOwnHandle.isNotEmpty() && authorH == cleanOwnHandle) ||
                    (cleanOwnLogin.isNotEmpty() && authorL == cleanOwnLogin)
                StoryAuthorRing(
                    authorGithubId = latest.authorGithubId,
                    authorHandle = latest.normalizedAuthorHandle,
                    authorLogin = latest.authorLogin,
                    authorDisplayName = latest.authorDisplayName,
                    authorAvatarUrl = latest.authorAvatarUrl,
                    authorIsFounder = latest.authorIsFounder,
                    isOwnRing = isOwn,
                    stories = authorStories
                )
            }

            return rings.sortedWith(
                compareByDescending<StoryAuthorRing> { it.isOwnRing }
                    .thenByDescending { it.hasUnviewed }
                    .thenByDescending { it.stories.maxOfOrNull { s -> s.createdAtEpochMs } ?: 0L }
            )
        }
    }
}

private fun SocialProfile.toEntity(json: Json, nowMs: Long): SocialProfileCacheEntity =
    SocialProfileCacheEntity(
        handleKey = SocialRepository.normalizeHandleKey(handle),
        githubId = githubId,
        githubLogin = githubLogin,
        handle = normalizedHandle,
        displayName = displayName,
        bio = bio,
        avatarUrl = avatarUrl,
        languagesJson = json.encodeToString(languages),
        pinnedReposJson = json.encodeToString(pinnedRepos),
        isFounder = isFounder,
        followersCount = followersCount,
        followingCount = followingCount,
        isFollowing = isFollowing,
        isBlocked = false,
        cachedAtMs = nowMs
    )

private fun SocialProfileCacheEntity.toDomain(json: Json): SocialProfile =
    SocialProfile(
        githubId = githubId,
        githubLogin = githubLogin,
        handle = handle,
        displayName = displayName,
        bio = bio,
        avatarUrl = avatarUrl,
        languages = runCatching { json.decodeFromString<List<String>>(languagesJson) }.getOrDefault(emptyList()),
        pinnedRepos = runCatching { json.decodeFromString<List<String>>(pinnedReposJson) }.getOrDefault(emptyList()),
        isFounder = isFounder,
        followersCount = followersCount,
        followingCount = followingCount,
        isFollowing = isFollowing
    )

private fun SocialStory.toEntity(nowMs: Long): SocialStoryCacheEntity =
    SocialStoryCacheEntity(
        id = id,
        authorGithubId = authorGithubId,
        authorHandle = normalizedAuthorHandle,
        authorLogin = authorLogin,
        authorDisplayName = authorDisplayName,
        authorAvatarUrl = authorAvatarUrl,
        authorIsFounder = authorIsFounder,
        code = code,
        language = language,
        caption = caption,
        repoSlug = repoSlug,
        allowClone = allowClone,
        viewCount = viewCount,
        hasViewed = hasViewed,
        createdAtMs = createdAtEpochMs,
        expiresAtMs = expiresAtEpochMs,
        cachedAtMs = nowMs,
        storyType = type,
        imageUrl = imageUrl,
        audience = normalizeStoryAudience(audience),
        isStarred = isStarred,
        starCount = starCount
    )

private fun SocialStoryCacheEntity.toDomain(): SocialStory =
    SocialStory(
        id = id,
        type = storyType,
        imageUrl = imageUrl,
        authorGithubId = authorGithubId,
        authorHandle = authorHandle,
        authorLogin = authorLogin,
        authorDisplayName = authorDisplayName,
        authorAvatarUrl = authorAvatarUrl,
        authorIsFounder = authorIsFounder,
        code = code,
        language = language,
        caption = caption,
        repoSlug = repoSlug,
        allowClone = allowClone,
        audience = normalizeStoryAudience(audience),
        viewCount = viewCount,
        hasViewed = hasViewed,
        isStarred = isStarred,
        starCount = starCount,
        createdAtEpochMs = createdAtMs,
        expiresAtEpochMs = expiresAtMs
    )
