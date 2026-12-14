package com.sidvean.codevean.core.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "social_profiles_cache",
    indices = [
        Index(value = ["github_id"]),
        Index(value = ["is_following"])
    ]
)
data class SocialProfileCacheEntity(
    @PrimaryKey
    @ColumnInfo(name = "handle_key")
    val handleKey: String,
    @ColumnInfo(name = "github_id")
    val githubId: Long,
    @ColumnInfo(name = "github_login")
    val githubLogin: String,
    @ColumnInfo(name = "handle")
    val handle: String,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    @ColumnInfo(name = "bio")
    val bio: String,
    @ColumnInfo(name = "avatar_url")
    val avatarUrl: String,
    @ColumnInfo(name = "languages_json")
    val languagesJson: String,
    @ColumnInfo(name = "pinned_repos_json")
    val pinnedReposJson: String,
    @ColumnInfo(name = "is_founder")
    val isFounder: Boolean,
    @ColumnInfo(name = "followers_count")
    val followersCount: Int,
    @ColumnInfo(name = "following_count")
    val followingCount: Int,
    @ColumnInfo(name = "is_following")
    val isFollowing: Boolean,
    @ColumnInfo(name = "is_blocked")
    val isBlocked: Boolean = false,
    @ColumnInfo(name = "cached_at_ms")
    val cachedAtMs: Long
)

@Entity(
    tableName = "social_stories_cache",
    indices = [
        Index(value = ["author_github_id"]),
        Index(value = ["expires_at_ms"])
    ]
)
data class SocialStoryCacheEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "author_github_id")
    val authorGithubId: Long,
    @ColumnInfo(name = "author_handle")
    val authorHandle: String,
    @ColumnInfo(name = "author_login")
    val authorLogin: String,
    @ColumnInfo(name = "author_display_name")
    val authorDisplayName: String,
    @ColumnInfo(name = "author_avatar_url")
    val authorAvatarUrl: String,
    @ColumnInfo(name = "author_is_founder")
    val authorIsFounder: Boolean,
    @ColumnInfo(name = "code")
    val code: String,
    @ColumnInfo(name = "language")
    val language: String,
    @ColumnInfo(name = "caption")
    val caption: String,
    @ColumnInfo(name = "repo_slug")
    val repoSlug: String?,
    @ColumnInfo(name = "allow_clone")
    val allowClone: Boolean,
    @ColumnInfo(name = "view_count")
    val viewCount: Int,
    @ColumnInfo(name = "has_viewed")
    val hasViewed: Boolean,
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long,
    @ColumnInfo(name = "expires_at_ms")
    val expiresAtMs: Long,
    @ColumnInfo(name = "cached_at_ms")
    val cachedAtMs: Long,
    @ColumnInfo(name = "story_type", defaultValue = "code")
    val storyType: String = "code",
    @ColumnInfo(name = "image_url")
    val imageUrl: String? = null,
    @ColumnInfo(name = "audience", defaultValue = "followers")
    val audience: String = "followers",
    @ColumnInfo(name = "is_starred", defaultValue = "0")
    val isStarred: Boolean = false,
    @ColumnInfo(name = "star_count", defaultValue = "0")
    val starCount: Int = 0
)
