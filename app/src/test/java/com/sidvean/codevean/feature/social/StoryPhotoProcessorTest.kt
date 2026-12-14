package com.sidvean.codevean.feature.social

import com.sidvean.codevean.core.data.local.SocialCacheDao
import com.sidvean.codevean.core.data.local.SocialProfileCacheEntity
import com.sidvean.codevean.core.data.local.SocialStoryCacheEntity
import com.sidvean.codevean.core.data.social.STORY_TYPE_CODE
import com.sidvean.codevean.core.data.social.STORY_TYPE_PHOTO
import com.sidvean.codevean.core.data.social.SecretGuardResult
import com.sidvean.codevean.core.data.social.SocialApiClient
import com.sidvean.codevean.core.data.social.SocialRepository
import com.sidvean.codevean.core.data.social.SocialStoryDto
import com.sidvean.codevean.core.data.social.StoryCaptionGuard
import com.sidvean.codevean.core.data.social.StoryDto
import com.sidvean.codevean.core.data.social.StorySecretGuard
import com.sidvean.codevean.core.data.social.toDomain
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class StoryPhotoProcessorTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
        explicitNulls = false
    }

    // -------------------------------------------------------------------------
    // 1. Input Size Rejection (> 20 MB)
    // -------------------------------------------------------------------------

    @Test
    fun `validateInputSizeBytes accepts up to 20 MB and rejects over 20 MB or empty`() {
        assertEquals(20L * 1024L * 1024L, StoryPhotoProcessor.MAX_INPUT_BYTES)
        assertTrue(StoryPhotoProcessor.validateInputSizeBytes(1L).isSuccess)
        assertTrue(StoryPhotoProcessor.validateInputSizeBytes(StoryPhotoProcessor.MAX_INPUT_BYTES).isSuccess)

        val tooLarge = StoryPhotoProcessor.validateInputSizeBytes(StoryPhotoProcessor.MAX_INPUT_BYTES + 1L)
        assertTrue(tooLarge.isFailure)
        assertEquals(StoryPhotoProcessor.ERROR_IMAGE_TOO_LARGE, tooLarge.exceptionOrNull()?.message)

        assertTrue(StoryPhotoProcessor.validateInputSizeBytes(0L).isFailure)
        assertTrue(StoryPhotoProcessor.validateInputSizeBytes(-42L).isFailure)
    }

    // -------------------------------------------------------------------------
    // 2. 1920px Aspect-Preserving Scaling & inSampleSize
    // -------------------------------------------------------------------------

    @Test
    fun `computeTargetDimensions caps longest edge at 1920px without upscaling`() {
        // Landscape 2:1
        assertEquals(1920 to 960, StoryPhotoProcessor.computeTargetDimensions(4000, 2000))
        // Portrait 9:16
        assertEquals(1080 to 1920, StoryPhotoProcessor.computeTargetDimensions(2160, 3840))
        // Square > 1920
        assertEquals(1920 to 1920, StoryPhotoProcessor.computeTargetDimensions(2880, 2880))
        // Smaller than 1920 -> never upscaled
        assertEquals(800 to 600, StoryPhotoProcessor.computeTargetDimensions(800, 600))
        assertEquals(1920 to 1080, StoryPhotoProcessor.computeTargetDimensions(1920, 1080))
    }

    @Test
    fun `computeInSampleSize returns safe power of two downsampling`() {
        assertEquals(1, StoryPhotoProcessor.computeInSampleSize(1920, 1080))
        assertEquals(2, StoryPhotoProcessor.computeInSampleSize(4000, 3000))
        assertEquals(4, StoryPhotoProcessor.computeInSampleSize(8000, 6000))
    }

    // -------------------------------------------------------------------------
    // 3. Quality Stepping (88 -> 80 -> 72) & Strict < 2 MB Cap
    // -------------------------------------------------------------------------

    @Test
    fun `compressWithQualityStepping stops at 88 when output is under 1850 KB`() {
        val triedQualities = mutableListOf<Int>()
        val result = StoryPhotoProcessor.compressWithQualityStepping { q ->
            triedQualities += q
            ByteArray(920 * 1024)
        }
        assertTrue(result.isSuccess)
        assertEquals(listOf(88), triedQualities)
        assertEquals(88, result.getOrThrow().qualityUsed)
        assertTrue(result.getOrThrow().bytes.size < StoryPhotoProcessor.MAX_UPLOAD_BYTES)
    }

    @Test
    fun `compressWithQualityStepping steps down 88 to 80 to 72 when over 1850 KB`() {
        val triedQualities = mutableListOf<Int>()
        val result = StoryPhotoProcessor.compressWithQualityStepping { q ->
            triedQualities += q
            when (q) {
                88 -> ByteArray(2_120 * 1024)
                80 -> ByteArray(1_920 * 1024)
                72 -> ByteArray(1_740 * 1024)
                else -> ByteArray(500 * 1024)
            }
        }
        assertTrue(result.isSuccess)
        assertEquals(listOf(88, 80, 72), triedQualities)
        assertEquals(72, result.getOrThrow().qualityUsed)
        assertTrue(result.getOrThrow().bytes.size < StoryPhotoProcessor.MAX_UPLOAD_BYTES)
    }

    @Test
    fun `compressWithQualityStepping fails if even quality 72 reaches 2 MB cap`() {
        val triedQualities = mutableListOf<Int>()
        val result = StoryPhotoProcessor.compressWithQualityStepping { q ->
            triedQualities += q
            ByteArray(StoryPhotoProcessor.MAX_UPLOAD_BYTES) // exactly 2 MB -> must be strictly < 2 MB
        }
        assertTrue(result.isFailure)
        assertEquals(listOf(88, 80, 72), triedQualities)
        assertEquals(StoryPhotoProcessor.ERROR_COMPRESSED_TOO_LARGE, result.exceptionOrNull()?.message)
    }

    @Test
    fun `StoryCodeCardExporter maps extensions, scratchpad suffixes, and snippets accurately`() {
        assertEquals("C", StoryCodeCardExporter.detectStoryLanguageFromExtension("c"))
        assertEquals("Python", StoryCodeCardExporter.detectStoryLanguageFromExtension("py"))
        assertEquals("Kotlin", StoryCodeCardExporter.detectStoryLanguageFromExtension("kt"))
        assertEquals("JS/Web", StoryCodeCardExporter.detectStoryLanguageFromExtension("tsx"))
        assertEquals("Git", StoryCodeCardExporter.detectStoryLanguageFromExtension("sh"))

        assertEquals("c", StoryCodeCardExporter.scratchpadExtensionForLanguage("C"))
        assertEquals("py", StoryCodeCardExporter.scratchpadExtensionForLanguage("Python"))
        assertEquals("kt", StoryCodeCardExporter.scratchpadExtensionForLanguage("Kotlin"))
        assertEquals("js", StoryCodeCardExporter.scratchpadExtensionForLanguage("JS/Web"))
        assertEquals("sh", StoryCodeCardExporter.scratchpadExtensionForLanguage("Git"))

        // Prefers active selection over full file
        assertEquals(
            "val x = 1",
            StoryCodeCardExporter.extractSnippetForStory("  val x = 1  ", "fun main() {}")
        )
        // Falls back to first 40 non-empty lines when selection is blank
        val sixtyLines = (1..60).joinToString("\n") { "line $it" }
        val extracted = StoryCodeCardExporter.extractSnippetForStory("", sixtyLines)
        assertEquals(40, extracted.lines().size)
        assertEquals("line 1", extracted.lines().first())
        assertEquals("line 40", extracted.lines().last())
    }

    // -------------------------------------------------------------------------
    // 4. StoryDto / SocialStoryDto Serialization for Code & Photo Stories
    // -------------------------------------------------------------------------

    @Test
    fun `StoryDto serializes and deserializes both code and photo stories cleanly`() {
        val photoDto: StoryDto = SocialStoryDto(
            id = "story-photo-1",
            type = STORY_TYPE_PHOTO,
            imageUrl = "https://social.65-52-164-114.sslip.io/media/abc123.webp",
            authorGithubId = 42L,
            authorHandle = "sidvean",
            authorLogin = "sidvean",
            authorDisplayName = "Sidvean",
            caption = "Desk setup + C build https://github.com/sidvean/Codevean-new",
            repoSlug = "sidvean/Codevean-new",
            allowClone = true,
            viewCount = 7
        )
        val encodedPhoto = json.encodeToString(photoDto)
        val decodedPhoto = json.decodeFromString<StoryDto>(encodedPhoto)
        assertEquals(STORY_TYPE_PHOTO, decodedPhoto.type)
        assertEquals("https://social.65-52-164-114.sslip.io/media/abc123.webp", decodedPhoto.imageUrl)
        val photoDomain = decodedPhoto.toDomain()
        assertTrue(photoDomain.isPhotoStory)
        assertEquals(STORY_TYPE_PHOTO, photoDomain.type)

        // Legacy code story JSON omitting `type` and `imageUrl` defaults cleanly to "code"
        val legacyCodeJson = """
            {
              "id": "story-code-9",
              "authorGithubId": 99,
              "authorHandle": "ash",
              "authorLogin": "ash",
              "code": "print('hello')",
              "language": "Python",
              "caption": "Quick script"
            }
        """.trimIndent()
        val decodedCode = json.decodeFromString<StoryDto>(legacyCodeJson)
        assertEquals(STORY_TYPE_CODE, decodedCode.type)
        assertNull(decodedCode.imageUrl)
        val codeDomain = decodedCode.toDomain()
        assertFalse(codeDomain.isPhotoStory)
        assertEquals(STORY_TYPE_CODE, codeDomain.type)
    }

    // -------------------------------------------------------------------------
    // 5. Caption Guardrails & Temp File Cleanup
    // -------------------------------------------------------------------------

    @Test
    fun `StoryCaptionGuard blocks secrets, non-github URLs, and over-180 captions`() {
        assertEquals(
            SecretGuardResult.Safe,
            StoryCaptionGuard.inspect("Shipped main.py v2 -> https://github.com/sidvean/Codevean-new")
        )
        assertEquals(SecretGuardResult.Safe, StoryCaptionGuard.inspect(""))

        val secretResult = StoryCaptionGuard.inspect("Token ghp_1234567890abcdefghijklmnop1234567890")
        assertTrue(secretResult is SecretGuardResult.Blocked)
        assertEquals(StorySecretGuard.WARNING_MESSAGE, (secretResult as SecretGuardResult.Blocked).warningMessage)

        val badHttps = StoryCaptionGuard.inspect("Check out https://evil.example.com/steal")
        assertTrue(badHttps is SecretGuardResult.Blocked)
        assertEquals(StoryCaptionGuard.DISALLOWED_URL_WARNING, (badHttps as SecretGuardResult.Blocked).warningMessage)

        val badHttpGithub = StoryCaptionGuard.inspect("Insecure http://github.com/sidvean")
        assertTrue(badHttpGithub is SecretGuardResult.Blocked)

        val badWww = StoryCaptionGuard.inspect("Visit www.phishing.test/login")
        assertTrue(badWww is SecretGuardResult.Blocked)

        val tooLong = StoryCaptionGuard.inspect("a".repeat(StoryCaptionGuard.MAX_PHOTO_CAPTION_LENGTH + 1))
        assertTrue(tooLong is SecretGuardResult.Blocked)
    }

    @Test
    fun `SocialRepository createPhotoStory blocks disallowed captions before network and deletes temp file`() = runTest {
        val tempFile = File.createTempFile("story_upload_test_", ".webp")
        tempFile.writeBytes(byteArrayOf(1, 2, 3, 4))
        assertTrue(tempFile.exists())

        var networkCalled = false
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor {
                networkCalled = true
                throw IOException("Network should not be invoked when caption guard blocks")
            })
            .build()
        val apiClient = SocialApiClient(
            okHttpClient = client,
            tokenProvider = { "gho_testtoken123456789012345678901234" }
        )
        val repo = SocialRepository(
            apiClient = apiClient,
            cacheDao = NoOpPhotoSocialCacheDao()
        )

        val result = repo.createPhotoStory(
            imageFile = tempFile,
            caption = "Check https://not-github.example.com/demo",
            repoSlug = null,
            allowClone = false
        )

        assertTrue(result.isFailure)
        assertEquals(StoryCaptionGuard.DISALLOWED_URL_WARNING, result.exceptionOrNull()?.message)
        assertFalse("Network must not be called when caption guard blocks", networkCalled)
        assertFalse("Temp upload file must always be deleted after attempt", tempFile.exists())
    }

    // -------------------------------------------------------------------------
    // 6. 24h Viewed Story Image Cache Auto-Pruning
    // -------------------------------------------------------------------------

    @Test
    fun `StoryImageCache pruneExpired deletes files older than 24h and keeps fresh files`() {
        val tempDir = Files.createTempDirectory("story_media_cache_test").toFile()
        try {
            val now = 1_750_000_000_000L
            val staleFile = File(tempDir, "stale.img").apply {
                writeBytes(byteArrayOf(1, 2, 3))
                setLastModified(now - StoryImageCache.DEFAULT_MAX_AGE_MS - 60_000L)
            }
            val freshFile = File(tempDir, "fresh.img").apply {
                writeBytes(byteArrayOf(4, 5, 6))
                setLastModified(now - 60_000L)
            }

            val removedCount = StoryImageCache.pruneExpired(
                cacheDirectory = tempDir,
                maxAgeMs = StoryImageCache.DEFAULT_MAX_AGE_MS,
                nowMs = now
            )

            assertEquals(1, removedCount)
            assertFalse(staleFile.exists())
            assertTrue(freshFile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

private class NoOpPhotoSocialCacheDao : SocialCacheDao {
    private val profiles = MutableStateFlow<List<SocialProfileCacheEntity>>(emptyList())
    private val stories = MutableStateFlow<List<SocialStoryCacheEntity>>(emptyList())

    override fun observeFollowingProfiles(): Flow<List<SocialProfileCacheEntity>> = profiles
    override suspend fun getProfileByHandleKey(handleKey: String): SocialProfileCacheEntity? = null
    override suspend fun upsertProfile(entity: SocialProfileCacheEntity) = Unit
    override suspend fun upsertProfiles(entities: List<SocialProfileCacheEntity>) = Unit
    override suspend fun deleteStaleHandlesForGithubId(githubId: Long, handleKey: String) = Unit
    override suspend fun clearAllFollowingFlags() = Unit
    override suspend fun updateFollowingByGithubId(githubId: Long, isFollowing: Boolean) = Unit
    override suspend fun updateBlockedByGithubId(githubId: Long, isBlocked: Boolean) = Unit
    override suspend fun deleteProfileByGithubId(githubId: Long) = Unit
    override fun observeActiveStories(nowMs: Long): Flow<List<SocialStoryCacheEntity>> =
        stories.map { list -> list.filter { it.expiresAtMs > nowMs } }
    override suspend fun upsertStory(entity: SocialStoryCacheEntity) = Unit
    override suspend fun upsertStories(entities: List<SocialStoryCacheEntity>) = Unit
    override suspend fun markStoryViewed(storyId: String) = Unit
    override suspend fun updateStoryStarred(storyId: String, isStarred: Boolean) = Unit
    override suspend fun deleteStoryById(storyId: String) = Unit
    override suspend fun deleteStoriesByAuthor(githubId: Long) = Unit
    override suspend fun pruneExpiredStories(nowMs: Long) = Unit
    override suspend fun clearAllStories() = Unit
}
