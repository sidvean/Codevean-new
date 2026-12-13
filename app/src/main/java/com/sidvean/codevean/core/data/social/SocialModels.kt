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
    val isFollowing: Boolean = false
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
    @SerialName("viewCount")
    val viewCount: Int = 0,
    @SerialName("hasViewed")
    val hasViewed: Boolean = false,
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
    val following: List<SocialProfileDto> = emptyList(),
    val items: List<SocialProfileDto> = emptyList()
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
    val isFollowing: Boolean
) {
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
    val viewCount: Int,
    val hasViewed: Boolean,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long
) {
    val isPhotoStory: Boolean
        get() = type.equals(STORY_TYPE_PHOTO, ignoreCase = true) && !imageUrl.isNullOrBlank()

    val normalizedAuthorHandle: String
        get() = authorHandle.trim().removePrefix("@").ifEmpty { authorLogin }

    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        expiresAtEpochMs in 1L..nowMs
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
        isFollowing = isFollowing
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
        viewCount = viewCount.coerceAtLeast(0),
        hasViewed = hasViewed,
        createdAtEpochMs = created,
        expiresAtEpochMs = expires
    )
}

internal const val TWENTY_FOUR_HOURS_MS = 24L * 60L * 60L * 1000L
