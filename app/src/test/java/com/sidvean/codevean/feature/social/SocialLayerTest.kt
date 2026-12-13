package com.sidvean.codevean.feature.social

import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.local.SocialCacheDao
import com.sidvean.codevean.core.data.local.SocialProfileCacheEntity
import com.sidvean.codevean.core.data.local.SocialStoryCacheEntity
import com.sidvean.codevean.core.data.social.BioLinkSanitizer
import com.sidvean.codevean.core.data.social.SecretGuardResult
import com.sidvean.codevean.core.data.social.SocialApiClient
import com.sidvean.codevean.core.data.social.SocialRepository
import com.sidvean.codevean.core.data.social.StorySecretGuard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SocialLayerTest {

    // -------------------------------------------------------------------------
    // 1. QR Payload Parsing Tests
    // -------------------------------------------------------------------------

    @Test
    fun `parseProfileHandle parses deep link, https link, and bare handle`() {
        assertEquals("sidvean", SocialQrCodec.parseProfileHandle("codevean://u/sidvean"))
        assertEquals("sidvean", SocialQrCodec.parseProfileHandle("CODEVEAN://u/Sidvean/"))
        assertEquals("dev_ash", SocialQrCodec.parseProfileHandle("https://codevean.sidvean.me/u/dev_ash"))
        assertEquals("dev-ash.01", SocialQrCodec.parseProfileHandle("https://www.codevean.sidvean.me/u/dev-ash.01"))
        assertEquals("sidvean", SocialQrCodec.parseProfileHandle("@sidvean"))
        assertEquals("sidvean", SocialQrCodec.parseProfileHandle("  @Sidvean  "))
    }

    @Test
    fun `parseProfileHandle rejects invalid, foreign, traversal, or bare non-at strings`() {
        assertNull(SocialQrCodec.parseProfileHandle(null))
        assertNull(SocialQrCodec.parseProfileHandle(""))
        assertNull(SocialQrCodec.parseProfileHandle("   "))
        assertNull(SocialQrCodec.parseProfileHandle("sidvean")) // bare text without @
        assertNull(SocialQrCodec.parseProfileHandle("https://evil.example.com/u/sidvean"))
        assertNull(SocialQrCodec.parseProfileHandle("http://codevean.sidvean.me/u/sidvean"))
        assertNull(SocialQrCodec.parseProfileHandle("codevean://u/../../etc/passwd"))
        assertNull(SocialQrCodec.parseProfileHandle("codevean://other/sidvean"))
        assertNull(SocialQrCodec.parseProfileHandle("javascript:alert(1)"))
        assertNull(SocialQrCodec.parseProfileHandle("codevean://u/a/b"))
        assertNull(SocialQrCodec.parseProfileHandle("@bad handle!"))
    }

    // -------------------------------------------------------------------------
    // 2. Bio Link Sanitization Tests
    // -------------------------------------------------------------------------

    @Test
    fun `BioLinkSanitizer allows only https github links and strips other URLs`() {
        assertTrue(BioLinkSanitizer.isAllowedGitHubUrl("https://github.com/sidvean/Codevean-new"))
        assertTrue(BioLinkSanitizer.isAllowedGitHubUrl("https://www.github.com/sidvean"))
        assertFalse(BioLinkSanitizer.isAllowedGitHubUrl("http://github.com/sidvean"))
        assertFalse(BioLinkSanitizer.isAllowedGitHubUrl("https://evil-github.com/sidvean"))
        assertFalse(BioLinkSanitizer.isAllowedGitHubUrl("https://phishing.example.com"))

        val segments = BioLinkSanitizer.parseBioSegments(
            "Check https://github.com/sidvean and https://evil.example.com/phish"
        )
        val clickableUrls = segments.mapNotNull { it.clickableUrl }
        assertEquals(listOf("https://github.com/sidvean"), clickableUrls)
    }

    // -------------------------------------------------------------------------
    // 3. Pre-Upload Secret-Leak Blocking Tests
    // -------------------------------------------------------------------------

    @Test
    fun `StorySecretGuard blocks GitHub tokens, API keys, Bearer tokens, and private keys`() {
        val secretSamples = listOf(
            "val token = \"ghp_1234567890abcdefghijklmnop1234567890\"",
            "const key = 'AIzaSyD-1234567890abcdefghijklmnopqrs'",
            "OPENAI_API_KEY=sk-1234567890abcdefghijklmnop1234",
            "Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.abc.def",
            "-----BEGIN RSA PRIVATE KEY-----\nMIIEpAIBAAKCAQEA..."
        )
        for (sample in secretSamples) {
            val result = StorySecretGuard.inspect(code = sample, caption = "clean caption")
            assertTrue("Expected blocked for sample: $sample", result is SecretGuardResult.Blocked)
            assertEquals(
                StorySecretGuard.SECRET_LEAK_WARNING,
                (result as SecretGuardResult.Blocked).warningMessage
            )
        }

        // Also blocks secrets placed inside the caption
        val captionLeak = StorySecretGuard.inspect(
            code = "fun main() = println(\"hello\")",
            caption = "using gho_1234567890abcdefghijklmnop1234567890"
        )
        assertTrue(captionLeak is SecretGuardResult.Blocked)

        // Safe code passes cleanly
        val safe = StorySecretGuard.inspect(
            code = "#include <stdio.h>\nint main(void) { printf(\"Hello!\\n\"); return 0; }",
            caption = "C hello world in Codevean"
        )
        assertEquals(SecretGuardResult.Safe, safe)
    }

    @Test
    fun `SocialRepository createStory blocks secret leaks before any network call`() = runTest {
        var networkInvoked = false
        val failingClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor {
                networkInvoked = true
                throw IOException("Network should never be called on secret leak")
            })
            .build()
        val apiClient = SocialApiClient(
            okHttpClient = failingClient,
            tokenProvider = { "gho_testtoken123456789012345678901234" }
        )
        val repo = SocialRepository(
            apiClient = apiClient,
            cacheDao = InMemorySocialCacheDao()
        )

        val result = repo.createStory(
            code = "val key = \"sk-1234567890abcdefghijklmnop1234\"",
            language = "Kotlin",
            caption = "oops",
            repoSlug = null,
            allowClone = false
        )

        assertTrue(result.isFailure)
        assertEquals(StorySecretGuard.SECRET_LEAK_WARNING, result.exceptionOrNull()?.message)
        assertFalse("Network must NOT be invoked when secret guard triggers", networkInvoked)
    }

    // -------------------------------------------------------------------------
    // 4. Offline Fallback & Trusted-Origin Token Guard Tests
    // -------------------------------------------------------------------------

    @Test
    fun `SocialRepository falls back to cached Room profile and preserves stories when offline`() = runTest {
        val now = 1_750_000_000_000L
        val fakeDao = InMemorySocialCacheDao()
        fakeDao.upsertProfile(
            SocialProfileCacheEntity(
                handleKey = "sidvean",
                githubId = 42L,
                githubLogin = "sidvean",
                handle = "sidvean",
                displayName = "Sidvean",
                bio = "Building Codevean",
                avatarUrl = "https://avatars.githubusercontent.com/u/42",
                languagesJson = "[\"Kotlin\",\"C\"]",
                pinnedReposJson = "[\"sidvean/Codevean-new\"]",
                isFounder = true,
                followersCount = 12,
                followingCount = 4,
                isFollowing = true,
                isBlocked = false,
                cachedAtMs = now - 5_000L
            )
        )
        fakeDao.upsertStory(
            SocialStoryCacheEntity(
                id = "story-1",
                authorGithubId = 42L,
                authorHandle = "sidvean",
                authorLogin = "sidvean",
                authorDisplayName = "Sidvean",
                authorAvatarUrl = "",
                authorIsFounder = true,
                code = "println(\"offline cached\")",
                language = "Kotlin",
                caption = "Still works offline",
                repoSlug = "sidvean/Codevean-new",
                allowClone = true,
                viewCount = 3,
                hasViewed = false,
                createdAtMs = now - 60_000L,
                expiresAtMs = now + 3_600_000L,
                cachedAtMs = now - 60_000L
            )
        )

        val offlineClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { throw IOException("Device offline") })
            .build()
        val apiClient = SocialApiClient(
            okHttpClient = offlineClient,
            tokenProvider = { "gho_testtoken123456789012345678901234" }
        )
        val repo = SocialRepository(
            apiClient = apiClient,
            cacheDao = fakeDao,
            clockMs = { now }
        )

        // Profile loads seamlessly from Room cache without noisy error message
        val profileFetch = repo.loadPublicProfile("@sidvean")
        assertNotNull(profileFetch.profile)
        assertEquals("sidvean", profileFetch.profile?.handle)
        assertTrue(profileFetch.isFromCache)
        assertNull(profileFetch.errorMessage)

        // Quiet feed refresh fails silently while preserving cached unexpired stories
        val refreshResult = repo.refreshStoriesFeedSilently()
        assertTrue(refreshResult.isFailure)
        val cachedStories = repo.observeActiveStories().first()
        assertEquals(1, cachedStories.size)
        assertEquals("story-1", cachedStories.first().id)
    }

    @Test
    fun `SocialApiClient enforces trusted origin before attaching GitHub Bearer token`() {
        assertTrue(SocialApiClient.isTrustedSocialOrigin(BuildConfig.DEFAULT_SOCIAL_API_URL.toHttpUrl()))
        assertFalse(SocialApiClient.isTrustedSocialOrigin("https://evil.example.com".toHttpUrl()))
        assertFalse(SocialApiClient.isTrustedSocialOrigin("http://social.65-52-164-114.sslip.io".toHttpUrl()))
        assertFalse(SocialApiClient.isTrustedSocialOrigin("https://social.65-52-164-114.sslip.io.evil.com".toHttpUrl()))
    }
}

private class InMemorySocialCacheDao : SocialCacheDao {
    private val profiles = MutableStateFlow<Map<String, SocialProfileCacheEntity>>(emptyMap())
    private val stories = MutableStateFlow<Map<String, SocialStoryCacheEntity>>(emptyMap())

    override fun observeFollowingProfiles(): Flow<List<SocialProfileCacheEntity>> =
        profiles.map { map -> map.values.filter { it.isFollowing && !it.isBlocked } }

    override suspend fun getProfileByHandleKey(handleKey: String): SocialProfileCacheEntity? =
        profiles.value[handleKey]

    override suspend fun upsertProfile(entity: SocialProfileCacheEntity) {
        profiles.value = profiles.value + (entity.handleKey to entity)
    }

    override suspend fun upsertProfiles(entities: List<SocialProfileCacheEntity>) {
        profiles.value = profiles.value + entities.associateBy { it.handleKey }
    }

    override suspend fun clearAllFollowingFlags() {
        profiles.value = profiles.value.mapValues { (_, v) -> v.copy(isFollowing = false) }
    }

    override suspend fun updateFollowingByGithubId(githubId: Long, isFollowing: Boolean) {
        profiles.value = profiles.value.mapValues { (_, v) ->
            if (v.githubId == githubId) v.copy(isFollowing = isFollowing) else v
        }
    }

    override suspend fun updateBlockedByGithubId(githubId: Long, isBlocked: Boolean) {
        profiles.value = profiles.value.mapValues { (_, v) ->
            if (v.githubId == githubId) v.copy(isBlocked = isBlocked, isFollowing = false) else v
        }
    }

    override fun observeActiveStories(nowMs: Long): Flow<List<SocialStoryCacheEntity>> =
        stories.map { map -> map.values.filter { it.expiresAtMs > nowMs } }

    override suspend fun upsertStory(entity: SocialStoryCacheEntity) {
        stories.value = stories.value + (entity.id to entity)
    }

    override suspend fun upsertStories(entities: List<SocialStoryCacheEntity>) {
        stories.value = stories.value + entities.associateBy { it.id }
    }

    override suspend fun markStoryViewed(storyId: String) {
        val existing = stories.value[storyId] ?: return
        stories.value = stories.value + (storyId to existing.copy(hasViewed = true))
    }

    override suspend fun deleteStoryById(storyId: String) {
        stories.value = stories.value - storyId
    }

    override suspend fun deleteStoriesByAuthor(githubId: Long) {
        stories.value = stories.value.filterValues { it.authorGithubId != githubId }
    }

    override suspend fun pruneExpiredStories(nowMs: Long) {
        stories.value = stories.value.filterValues { it.expiresAtMs > nowMs }
    }

    override suspend fun clearAllStories() {
        stories.value = emptyMap()
    }
}
