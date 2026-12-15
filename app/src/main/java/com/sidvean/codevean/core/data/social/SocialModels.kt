package com.sidvean.codevean.core.data.social

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SocialProfileDto(
    @SerialName("githubId")
    val githubId: Long = 0L,
    @SerialName("githubLogin")
    val githubLogin: String = "",
    @SerialName("handle")
    val handle: String = "",
    @SerialName("displayName")
    val displayName: String = "",
    @SerialName("bio")
    val bio: String = "",
    @SerialName("avatarUrl")
    val avatarUrl: String = "",
    @SerialName("languages")
    val languages: List<String> = emptyList(),
    @SerialName("pinnedRepos")
    val pinnedRepos: List<String> = emptyList(),
    @SerialName("isFounder")
    val isFounder: Boolean = false,
    @SerialName("followersCount")
    val followersCount: Int = 0,
    @SerialName("followingCount")
    val followingCount: Int = 0,
    @SerialName("isFollowing")
    val isFollowing: Boolean = false,
    @SerialName("followsYou")
    val followsYou: Boolean = false,
    @SerialName("isMutual")
    val isMutual: Boolean = false
)

@Serializable
data class UpdateMyProfileRequest(
    val handle: String,
    val displayName: String,
    val bio: String,
    val languages: List<String>,
    val pinnedRepos: List<String>,
    val avatarUrl: String
)

const val STORY_TYPE_CODE = "code"
const val STORY_TYPE_PHOTO = "photo"
const val STORY_AUDIENCE_FOLLOWERS = "followers"
const val STORY_AUDIENCE_MUTUALS = "mutuals"

fun normalizeStoryAudience(raw: String?): String =
    if (raw?.trim().equals(STORY_AUDIENCE_MUTUALS, ignoreCase = true)) {
        STORY_AUDIENCE_MUTUALS
    } else {
        STORY_AUDIENCE_FOLLOWERS
    }

@Serializable
data class SocialStoryDto(
    @SerialName("id")
    val id: String = "",
    @SerialName("type")
    val type: String = STORY_TYPE_CODE,
    @SerialName("imageUrl")
    val imageUrl: String? = null,
    @SerialName("authorGithubId")
    val authorGithubId: Long = 0L,
    @SerialName("authorHandle")
    val authorHandle: String = "",
    @SerialName("authorLogin")
    val authorLogin: String = "",
    @SerialName("authorDisplayName")
    val authorDisplayName: String = "",
    @SerialName("authorAvatarUrl")
    val authorAvatarUrl: String = "",
    @SerialName("authorIsFounder")
    val authorIsFounder: Boolean = false,
    @SerialName("code")
    val code: String = "",
    @SerialName("language")
    val language: String = "Text",
    @SerialName("caption")
    val caption: String = "",
    @SerialName("repoSlug")
    val repoSlug: String? = null,
    @SerialName("allowClone")
    val allowClone: Boolean = false,
    @SerialName("audience")
    val audience: String = STORY_AUDIENCE_FOLLOWERS,
    @SerialName("viewCount")
    val viewCount: Int = 0,
    @SerialName("hasViewed")
    val hasViewed: Boolean = false,
    @SerialName("isStarred")
    val isStarred: Boolean = false,
    @SerialName("starCount")
    val starCount: Int = 0,
    @SerialName("createdAtEpochMs")
    val createdAtEpochMs: Long = 0L,
    @SerialName("expiresAtEpochMs")
    val expiresAtEpochMs: Long = 0L
)

typealias StoryDto = SocialStoryDto

@Serializable
data class CreateStoryRequest(
    val code: String,
    val language: String,
    val caption: String,
    val repoSlug: String? = null,
    val allowClone: Boolean = false
)

@Serializable
data class SocialReportRequest(
    val targetType: String,
    val targetId: String,
    val reason: String
)

@Serializable
internal data class SocialErrorEnvelope(
    val error: String? = null,
    val message: String? = null,
    val detail: String? = null
)

@Serializable
internal data class SocialUsersEnvelope(
    val users: List<SocialProfileDto> = emptyList(),
    val followers: List<SocialProfileDto> = emptyList(),
    val following: List<SocialProfileDto> = emptyList(),
    val items: List<SocialProfileDto> = emptyList(),
    val hidden: Boolean = false
)

data class SocialFollowListResult(
    val users: List<SocialProfile> = emptyList(),
    val hidden: Boolean = false
)

@Serializable
internal data class SocialStoriesEnvelope(
    val stories: List<SocialStoryDto> = emptyList(),
    val feed: List<SocialStoryDto> = emptyList(),
    val items: List<SocialStoryDto> = emptyList()
)

@Serializable
internal data class SocialProfileEnvelope(
    val profile: SocialProfileDto? = null,
    val user: SocialProfileDto? = null
)

@Serializable
data class LoginEventRequest(
    val appVersion: String,
    val versionCode: Int,
    val deviceModel: String,
    val androidApi: Int
)

@Serializable
data class AdminLoginEvent(
    val id: String = "",
    val githubId: Long = 0L,
    val githubLogin: String = "",
    val handle: String = "",
    val displayName: String = "",
    val avatarUrl: String = "",
    val appVersion: String = "",
    val versionCode: Int = 0,
    val deviceModel: String = "",
    val androidApi: Int = 0,
    val createdAtEpochMs: Long = 0L
) {
    val normalizedHandle: String
        get() = handle.trim().removePrefix("@").ifEmpty { githubLogin.trim().removePrefix("@") }

    val displayHandle: String
        get() = if (normalizedHandle.isNotEmpty()) "@$normalizedHandle" else "@unknown"

    val resolvedDisplayName: String
        get() = displayName.trim()
            .ifEmpty { githubLogin.trim() }
            .ifEmpty { normalizedHandle.ifEmpty { "Developer" } }
}

/**
 * Deduplicates Founder user-activity entries by `githubId` / normalized `githubLogin`,
 * preserving only the most recently active record per user, sorted descending by timestamp.
 */
fun deduplicateAdminLoginUsers(events: List<AdminLoginEvent>): List<AdminLoginEvent> {
    if (events.size <= 1) return events
    val sorted = events.sortedByDescending { it.createdAtEpochMs }
    val seenGithubIds = HashSet<Long>(sorted.size)
    val seenLogins = HashSet<String>(sorted.size)
    val result = ArrayList<AdminLoginEvent>(sorted.size)
    for (event in sorted) {
        val hasId = event.githubId > 0L
        val loginKey = event.githubLogin
            .trim()
            .removePrefix("@")
            .lowercase()
            .ifEmpty { event.normalizedHandle.lowercase() }
        if (hasId && seenGithubIds.contains(event.githubId)) continue
        if (loginKey.isNotEmpty() && seenLogins.contains(loginKey)) continue
        if (hasId) seenGithubIds.add(event.githubId)
        if (loginKey.isNotEmpty()) seenLogins.add(loginKey)
        result.add(event)
    }
    return result
}

@Serializable
data class SocialAnnouncement(
    val id: String = "",
    val title: String = "",
    val message: String = "",
    val ctaLabel: String = "",
    val ctaUrl: String = "",
    val createdAtEpochMs: Long = 0L
) {
    val safeCtaUrl: String?
        get() = sanitizeSafeHttpsUrl(ctaUrl)

    val hasActionButton: Boolean
        get() = ctaLabel.trim().isNotEmpty() && safeCtaUrl != null

    val isDisplayable: Boolean
        get() = id.trim().isNotEmpty() && (title.trim().isNotEmpty() || message.trim().isNotEmpty())

    companion object {
        /**
         * Strictly validates that an announcement CTA URL uses `https://` with a non-blank host
         * and contains no control characters or unsafe schemes (`http`, `javascript`, `file`, `intent`).
         */
        fun sanitizeSafeHttpsUrl(rawUrl: String?): String? {
            val cleaned = rawUrl?.trim().orEmpty()
            if (cleaned.isEmpty()) return null
            if (cleaned.any { it.isISOControl() || it.isWhitespace() }) return null
            val uri = runCatching { java.net.URI(cleaned) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true)) return null
            val host = uri.host?.trim().orEmpty()
            if (host.isEmpty()) return null
            return cleaned
        }
    }
}

@Serializable
data class PublishAnnouncementRequest(
    val title: String,
    val message: String,
    val ctaLabel: String = "",
    val ctaUrl: String = ""
)

@Serializable
internal data class SocialStoryEnvelope(
    val story: SocialStoryDto? = null
)

data class SocialProfile(
    val githubId: Long,
    val githubLogin: String,
    val handle: String,
    val displayName: String,
    val bio: String,
    val avatarUrl: String,
    val languages: List<String>,
    val pinnedRepos: List<String>,
    val isFounder: Boolean,
    val followersCount: Int,
    val followingCount: Int,
    val isFollowing: Boolean,
    val followsYou: Boolean = false,
    val isMutual: Boolean = false
) {
    val resolvedIsMutual: Boolean
        get() = isMutual || (isFollowing && followsYou)

    val normalizedHandle: String
        get() = handle.trim().removePrefix("@")

    val displayHandle: String
        get() = "@$normalizedHandle"

    val resolvedDisplayName: String
        get() = displayName.trim().ifEmpty { githubLogin.ifEmpty { normalizedHandle } }
}

data class SocialStory(
    val id: String,
    val type: String = STORY_TYPE_CODE,
    val imageUrl: String? = null,
    val authorGithubId: Long,
    val authorHandle: String,
    val authorLogin: String,
    val authorDisplayName: String,
    val authorAvatarUrl: String,
    val authorIsFounder: Boolean,
    val code: String,
    val language: String,
    val caption: String,
    val repoSlug: String?,
    val allowClone: Boolean,
    val audience: String = STORY_AUDIENCE_FOLLOWERS,
    val viewCount: Int,
    val hasViewed: Boolean,
    val isStarred: Boolean = false,
    val starCount: Int = 0,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long
) {
    val isPhotoStory: Boolean
        get() = type.equals(STORY_TYPE_PHOTO, ignoreCase = true) && !imageUrl.isNullOrBlank()

    val isMutualsOnly: Boolean
        get() = audience.equals(STORY_AUDIENCE_MUTUALS, ignoreCase = true)

    val normalizedAuthorHandle: String
        get() = authorHandle.trim().removePrefix("@").ifEmpty { authorLogin }

    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        expiresAtEpochMs in 1L..nowMs
}

typealias StoryItem = SocialStory

@Serializable
data class StoryViewerItem(
    val githubId: Long = 0L,
    val handle: String = "",
    val displayName: String = "",
    val avatarUrl: String = "",
    val viewedAt: Long = 0L,
    val hasStarred: Boolean = false
) {
    val normalizedHandle: String
        get() = handle.trim().removePrefix("@")

    val resolvedDisplayName: String
        get() = displayName.trim().ifEmpty { normalizedHandle.ifEmpty { "Developer" } }
}

@Serializable
data class StoryViewersResponse(
    val viewers: List<StoryViewerItem> = emptyList(),
    val viewCount: Int = 0,
    val starCount: Int = 0
) {
    val sortedViewers: List<StoryViewerItem>
        get() = viewers.sortedWith(
            compareByDescending<StoryViewerItem> { it.hasStarred }
                .thenByDescending { it.viewedAt }
        )
}

@Serializable
data class SocialUserSummary(
    val githubId: Long = 0L,
    val handle: String = "",
    val displayName: String = "",
    val avatarUrl: String = "",
    val githubLogin: String = ""
) {
    val normalizedHandle: String
        get() = handle.trim().removePrefix("@").ifEmpty { githubLogin.trim().removePrefix("@") }

    val resolvedDisplayName: String
        get() = displayName.trim().ifEmpty { normalizedHandle.ifEmpty { "Developer" } }
}

@Serializable
data class PrivacySettingsDto(
    val hideFollowLists: Boolean = false,
    val hiddenStoryUsers: List<SocialUserSummary> = emptyList()
)

@Serializable
data class UpdatePrivacyRequest(
    val hideFollowLists: Boolean
)

@Serializable
data class ActivityEventItem(
    val id: String = "",
    val type: String = "",
    val actorGithubId: Long = 0L,
    val actorHandle: String = "",
    val actorDisplayName: String = "",
    val actorAvatarUrl: String = "",
    val storyId: String? = null,
    val isMutual: Boolean = false,
    val isRead: Boolean = false,
    val createdAtEpochMs: Long = 0L
) {
    val normalizedActorHandle: String
        get() = actorHandle.trim().removePrefix("@")

    val resolvedActorDisplayName: String
        get() = actorDisplayName.trim().ifEmpty { normalizedActorHandle.ifEmpty { "Developer" } }
}

@Serializable
data class ActivityFeedResponse(
    val items: List<ActivityEventItem> = emptyList(),
    val unreadCount: Int = 0
)

@Serializable
data class AdminReportItem(
    val id: String = "",
    val reporterGithubId: Long = 0L,
    val reporterHandle: String = "",
    val targetType: String = "",
    val targetId: String = "",
    val targetHandle: String = "",
    val storyId: String? = null,
    val reason: String = "",
    val status: String = "open",
    val createdAtEpochMs: Long = 0L
) {
    val isResolved: Boolean
        get() = status.equals("resolved", ignoreCase = true) ||
            status.equals("dismissed", ignoreCase = true)

    val effectiveStoryId: String?
        get() = storyId?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (targetType.equals("story", ignoreCase = true)) {
                targetId.trim().takeIf { it.isNotEmpty() }
            } else {
                null
            }
}

@Serializable
data class AdminSystemHealthSnapshot(
    val ramAvailableMb: Int = 0,
    val ramTotalMb: Int = 0,
    val swapUsedMb: Int = 0,
    val diskUsedPct: Int = 0,
    val uptimeSec: Long = 0L
)

data class ServiceHealthProbeResult(
    val name: String,
    val url: String,
    val isHealthy: Boolean,
    val httpCode: Int = 0,
    val statusLabel: String = "",
    val latencyMs: Long = 0L,
    val activeSessions: Int? = null,
    val maxConcurrentSessions: Int? = null,
    val errorSummary: String? = null
) {
    val sessionsSummary: String?
        get() = when {
            activeSessions != null && maxConcurrentSessions != null ->
                "$activeSessions/$maxConcurrentSessions"
            activeSessions != null -> activeSessions.toString()
            else -> null
        }
}

data class FounderServerHealthReport(
    val bridge: ServiceHealthProbeResult,
    val social: ServiceHealthProbeResult,
    val runner: ServiceHealthProbeResult,
    val systemHealth: AdminSystemHealthSnapshot? = null,
    val systemHealthError: String? = null,
    val checkedAtEpochMs: Long = System.currentTimeMillis()
) {
    val serviceProbes: List<ServiceHealthProbeResult>
        get() = listOf(bridge, social, runner)
}

data class StoryAuthorRing(
    val authorGithubId: Long,
    val authorHandle: String,
    val authorLogin: String,
    val authorDisplayName: String,
    val authorAvatarUrl: String,
    val authorIsFounder: Boolean,
    val isOwnRing: Boolean,
    val stories: List<SocialStory>
) {
    val hasUnviewed: Boolean
        get() = stories.any { !it.hasViewed }
}

class SocialApiException(
    val statusCode: Int,
    override val message: String,
    val isOffline: Boolean = false
) : Exception(message) {
    val isConflict409: Boolean get() = statusCode == 409
    val isForbidden403: Boolean get() = statusCode == 403
    val isNotFound404: Boolean get() = statusCode == 404
    val isUnauthorized401: Boolean get() = statusCode == 401
}

internal fun SocialProfileDto.toDomain(): SocialProfile {
    val cleanHandle = handle.trim().removePrefix("@").ifEmpty { githubLogin.trim() }
    return SocialProfile(
        githubId = githubId,
        githubLogin = githubLogin.trim().removePrefix("@"),
        handle = cleanHandle,
        displayName = displayName.trim().ifEmpty { cleanHandle },
        bio = bio.trim(),
        avatarUrl = avatarUrl.trim(),
        languages = languages.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        pinnedRepos = pinnedRepos.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        isFounder = isFounder,
        followersCount = followersCount.coerceAtLeast(0),
        followingCount = followingCount.coerceAtLeast(0),
        isFollowing = isFollowing,
        followsYou = followsYou,
        isMutual = isMutual || (isFollowing && followsYou)
    )
}

internal fun SocialStoryDto.toDomain(): SocialStory {
    val now = System.currentTimeMillis()
    val created = if (createdAtEpochMs > 0L) createdAtEpochMs else now
    val expires = if (expiresAtEpochMs > 0L) expiresAtEpochMs else created + TWENTY_FOUR_HOURS_MS
    val cleanHandle = authorHandle.trim().removePrefix("@").ifEmpty { authorLogin.trim() }
    val cleanImageUrl = imageUrl?.trim()?.takeIf { it.isNotEmpty() }
    val resolvedType = if (
        type.equals(STORY_TYPE_PHOTO, ignoreCase = true) ||
        (cleanImageUrl != null && code.isBlank())
    ) {
        STORY_TYPE_PHOTO
    } else {
        STORY_TYPE_CODE
    }
    return SocialStory(
        id = id.trim(),
        type = resolvedType,
        imageUrl = cleanImageUrl,
        authorGithubId = authorGithubId,
        authorHandle = cleanHandle,
        authorLogin = authorLogin.trim().removePrefix("@"),
        authorDisplayName = authorDisplayName.trim().ifEmpty { cleanHandle },
        authorAvatarUrl = authorAvatarUrl.trim(),
        authorIsFounder = authorIsFounder,
        code = code,
        language = language.trim().ifEmpty { "Text" },
        caption = caption.trim(),
        repoSlug = repoSlug?.trim()?.takeIf { it.isNotEmpty() },
        allowClone = allowClone,
        audience = normalizeStoryAudience(audience),
        viewCount = viewCount.coerceAtLeast(0),
        hasViewed = hasViewed,
        isStarred = isStarred,
        starCount = starCount.coerceAtLeast(0),
        createdAtEpochMs = created,
        expiresAtEpochMs = expires
    )
}

internal const val TWENTY_FOUR_HOURS_MS = 24L * 60L * 60L * 1000L
