package com.sidvean.codevean.feature.social

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.social.SocialAnnouncement
import com.sidvean.codevean.core.data.social.SocialApiClient
import com.sidvean.codevean.core.data.social.SocialApiException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class FounderAnnouncementTest {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    @Test
    fun `sanitizeSafeHttpsUrl allows valid https URLs and blocks unsafe schemes`() {
        assertEquals(
            "https://github.com/sidvean/Codevean-new/releases",
            SocialAnnouncement.sanitizeSafeHttpsUrl("  https://github.com/sidvean/Codevean-new/releases  ")
        )
        assertNull(SocialAnnouncement.sanitizeSafeHttpsUrl(""))
        assertNull(SocialAnnouncement.sanitizeSafeHttpsUrl("   "))
        assertNull(SocialAnnouncement.sanitizeSafeHttpsUrl("http://example.com"))
        assertNull(SocialAnnouncement.sanitizeSafeHttpsUrl("javascript:alert(1)"))
        assertNull(SocialAnnouncement.sanitizeSafeHttpsUrl("file:///etc/passwd"))
        assertNull(SocialAnnouncement.sanitizeSafeHttpsUrl("intent://scan/#Intent;end"))
        assertNull(SocialAnnouncement.sanitizeSafeHttpsUrl("https://"))
        assertNull(SocialAnnouncement.sanitizeSafeHttpsUrl("https://example.com/path with space"))
    }

    @Test
    fun `parseLatestAnnouncementResponse parses wrapped, top-level, snake_case, and null payloads`() {
        val wrapped = SocialApiClient.parseLatestAnnouncementResponse(
            """
            {
              "announcement": {
                "id": "ann_2026_12",
                "title": "Codevean v16.4 is live",
                "message": "Universal ARM32 + ARM64 APK and instant GitHub session recovery.",
                "ctaLabel": "Release Notes",
                "ctaUrl": "https://github.com/sidvean/Codevean-new/releases",
                "createdAtEpochMs": 1765700000000
              }
            }
            """.trimIndent()
        )
        assertNotNull(wrapped)
        assertEquals("ann_2026_12", wrapped?.id)
        assertEquals("Codevean v16.4 is live", wrapped?.title)
        assertEquals("Release Notes", wrapped?.ctaLabel)
        assertEquals("https://github.com/sidvean/Codevean-new/releases", wrapped?.safeCtaUrl)
        assertTrue(wrapped?.hasActionButton == true)
        assertEquals(1765700000000L, wrapped?.createdAtEpochMs)

        val snakeCase = SocialApiClient.parseLatestAnnouncementResponse(
            """
            {
              "id": "ann_snake",
              "title": "Maintenance Complete",
              "message": "Cloud runner latency reduced by 40%.",
              "cta_label": "Status",
              "cta_url": "https://status.sidvean.me",
              "created_at": "2026-12-14T10:00:00Z"
            }
            """.trimIndent()
        )
        assertNotNull(snakeCase)
        assertEquals("ann_snake", snakeCase?.id)
        assertEquals("Status", snakeCase?.ctaLabel)
        assertEquals("https://status.sidvean.me", snakeCase?.ctaUrl)
        assertTrue((snakeCase?.createdAtEpochMs ?: 0L) > 0L)

        assertNull(SocialApiClient.parseLatestAnnouncementResponse("""{"announcement": null}"""))
        assertNull(SocialApiClient.parseLatestAnnouncementResponse(""))
        assertNull(SocialApiClient.parseLatestAnnouncementResponse("""{"title": "Missing ID"}"""))
    }

    @Test
    fun `getLatestAnnouncement calls public endpoint without Authorization header and handles 404`() = runTest {
        var capturedAuthHeader: String? = "UNSET"
        var capturedPath: String? = null
        var responseCode = 200
        var responseJson = """{"announcement":{"id":"ann_1","title":"Hello","message":"World"}}"""

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedAuthHeader = req.header("Authorization")
                capturedPath = req.url.encodedPath
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(responseCode)
                    .message(if (responseCode == 200) "OK" else "Not Found")
                    .body(responseJson.toResponseBody(jsonMediaType))
                    .build()
            }
            .build()

        val api = SocialApiClient(
            okHttpClient = client,
            tokenProvider = { "gho_secret_token_should_not_be_sent" },
            baseUrl = "https://social.codevean.test",
            trustedBaseUrl = "https://social.codevean.test"
        )

        val ok = api.getLatestAnnouncement()
        assertTrue(ok.isSuccess)
        assertEquals("/announcements/latest", capturedPath)
        assertNull("Public announcement endpoint must not attach Authorization header", capturedAuthHeader)
        assertEquals("ann_1", ok.getOrNull()?.id)

        responseCode = 404
        responseJson = """{"error":"No active announcement"}"""
        val empty = api.getLatestAnnouncement()
        assertTrue(empty.isSuccess)
        assertNull(empty.getOrNull())
    }

    @Test
    fun `publishAnnouncement and clearAnnouncement attach Bearer auth and validate https CTA URL`() = runTest {
        var lastMethod: String? = null
        var lastPath: String? = null
        var lastAuth: String? = null
        var lastBody = ""

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                lastMethod = req.method
                lastPath = req.url.encodedPath
                lastAuth = req.header("Authorization")
                val buffer = Buffer()
                req.body?.writeTo(buffer)
                lastBody = buffer.readUtf8()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"ok":true}""".toResponseBody(jsonMediaType))
                    .build()
            }
            .build()

        val api = SocialApiClient(
            okHttpClient = client,
            tokenProvider = { "gho_founder_token" },
            baseUrl = "https://social.codevean.test",
            trustedBaseUrl = "https://social.codevean.test"
        )

        val invalidUrl = api.publishAnnouncement(
            title = "Bad Link",
            message = "Test",
            ctaLabel = "Click",
            ctaUrl = "http://insecure.example.com"
        )
        assertTrue(invalidUrl.isFailure)
        assertEquals(400, (invalidUrl.exceptionOrNull() as? SocialApiException)?.statusCode)

        val published = api.publishAnnouncement(
            title = "New Release",
            message = "Update now for ARM32 support.",
            ctaLabel = "Details",
            ctaUrl = "https://github.com/sidvean/Codevean-new"
        )
        assertTrue(published.isSuccess)
        assertEquals("POST", lastMethod)
        assertEquals("/admin/announcements", lastPath)
        assertEquals("Bearer gho_founder_token", lastAuth)
        assertTrue(lastBody.contains("New Release"))
        assertTrue(lastBody.contains("https://github.com/sidvean/Codevean-new"))

        val cleared = api.clearAnnouncement()
        assertTrue(cleared.isSuccess)
        assertEquals("DELETE", lastMethod)
        assertEquals("/admin/announcements/latest", lastPath)
        assertEquals("Bearer gho_founder_token", lastAuth)

        // Untrusted origin must be rejected before sending Founder token
        val untrustedApi = SocialApiClient(
            okHttpClient = client,
            tokenProvider = { "gho_founder_token" },
            baseUrl = "https://evil.example.com",
            trustedBaseUrl = "https://social.codevean.test"
        )
        val blocked = untrustedApi.publishAnnouncement(title = "Test", message = "Body")
        assertTrue(blocked.isFailure)
        assertEquals(403, (blocked.exceptionOrNull() as? SocialApiException)?.statusCode)
    }

    @Test
    fun `SettingsRepository persists and clears dismissedAnnouncementId`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SettingsRepository(context)

        repo.setDismissedAnnouncementId(null)
        assertNull(repo.settingsFlow.first().dismissedAnnouncementId)

        repo.setDismissedAnnouncementId("ann_2026_01")
        assertEquals("ann_2026_01", repo.settingsFlow.first().dismissedAnnouncementId)

        // Publishing a new announcement with a different ID is not dismissed
        val newerAnnouncement = SocialAnnouncement(
            id = "ann_2026_02",
            title = "Fresh update",
            message = "Ready now."
        )
        val dismissedId = repo.settingsFlow.first().dismissedAnnouncementId
        assertFalse(newerAnnouncement.id == dismissedId)

        repo.setDismissedAnnouncementId(null)
        assertNull(repo.settingsFlow.first().dismissedAnnouncementId)
    }
}
