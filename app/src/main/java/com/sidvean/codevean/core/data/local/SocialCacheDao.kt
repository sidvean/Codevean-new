package com.sidvean.codevean.core.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SocialCacheDao {

    @Query("SELECT * FROM social_profiles_cache WHERE is_following = 1 AND is_blocked = 0 ORDER BY handle ASC")
    fun observeFollowingProfiles(): Flow<List<SocialProfileCacheEntity>>

    @Query("SELECT * FROM social_profiles_cache WHERE handle_key = :handleKey LIMIT 1")
    suspend fun getProfileByHandleKey(handleKey: String): SocialProfileCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(entity: SocialProfileCacheEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfiles(entities: List<SocialProfileCacheEntity>)

    @Query("DELETE FROM social_profiles_cache WHERE github_id = :githubId AND handle_key != :handleKey")
    suspend fun deleteStaleHandlesForGithubId(githubId: Long, handleKey: String)

    @Query("UPDATE social_profiles_cache SET is_following = 0 WHERE is_following = 1")
    suspend fun clearAllFollowingFlags()

    @Query("UPDATE social_profiles_cache SET is_following = :isFollowing WHERE github_id = :githubId")
    suspend fun updateFollowingByGithubId(githubId: Long, isFollowing: Boolean)

    @Query("UPDATE social_profiles_cache SET is_blocked = :isBlocked, is_following = CASE WHEN :isBlocked = 1 THEN 0 ELSE is_following END WHERE github_id = :githubId")
    suspend fun updateBlockedByGithubId(githubId: Long, isBlocked: Boolean)

    @Query(
        """
        SELECT * FROM social_stories_cache
        WHERE expires_at_ms > :nowMs
        ORDER BY created_at_ms DESC
        """
    )
    fun observeActiveStories(nowMs: Long): Flow<List<SocialStoryCacheEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStory(entity: SocialStoryCacheEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStories(entities: List<SocialStoryCacheEntity>)

    @Query("DELETE FROM social_stories_cache")
    suspend fun clearAllStories()

    @Query("DELETE FROM social_stories_cache WHERE id = :storyId")
    suspend fun deleteStoryById(storyId: String)

    @Query("DELETE FROM social_stories_cache WHERE author_github_id = :githubId")
    suspend fun deleteStoriesByAuthor(githubId: Long)

    @Query("DELETE FROM social_profiles_cache WHERE github_id = :githubId")
    suspend fun deleteProfileByGithubId(githubId: Long)

    @Query("UPDATE social_stories_cache SET has_viewed = 1 WHERE id = :storyId")
    suspend fun markStoryViewed(storyId: String)

    @Query("UPDATE social_stories_cache SET is_starred = :isStarred WHERE id = :storyId")
    suspend fun updateStoryStarred(storyId: String, isStarred: Boolean)

    @Query("DELETE FROM social_stories_cache WHERE expires_at_ms <= :nowMs")
    suspend fun pruneExpiredStories(nowMs: Long)
}
