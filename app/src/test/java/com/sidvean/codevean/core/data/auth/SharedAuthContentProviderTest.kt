package com.sidvean.codevean.core.data.auth

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SharedAuthContentProviderTest {

    private val sessionUri: Uri = Uri.parse("content://com.sidvean.codevean.sharedauth/session")

    @Test
    fun `query session returns disconnected row cleanly when signed out`() {
        val controller = Robolectric.buildContentProvider(SharedAuthContentProvider::class.java)
            .create(SharedAuthContentProvider.AUTHORITY)
        val provider = controller.get()
        provider.sessionResolverOverride = { SharedAuthSessionSnapshot.DISCONNECTED }

        val cursor = provider.query(sessionUri, null, null, null, null)
        assertNotNull(cursor)
        cursor!!.use { c ->
            assertArrayEquals(
                arrayOf(
                    "is_connected",
                    "github_username",
                    "github_display_name",
                    "github_avatar_url",
                    "github_token"
                ),
                c.columnNames
            )
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
            assertEquals("", c.getString(1))
            assertEquals("", c.getString(2))
            assertEquals("", c.getString(3))
            assertEquals("", c.getString(4))
        }
    }

    @Test
    fun `query session returns connected GitHub session columns accurately`() {
        val controller = Robolectric.buildContentProvider(SharedAuthContentProvider::class.java)
            .create(SharedAuthContentProvider.AUTHORITY)
        val provider = controller.get()
        provider.sessionResolverOverride = {
            SharedAuthSessionSnapshot(
                isConnected = true,
                githubUsername = "sidvean",
                githubDisplayName = "Sid Vean",
                githubAvatarUrl = "https://avatars.githubusercontent.com/u/42",
                githubToken = "gho_example_token_value"
            )
        }

        val cursor = provider.query(sessionUri, null, null, null, null)
        assertNotNull(cursor)
        cursor!!.use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(c.getColumnIndexOrThrow("is_connected")))
            assertEquals("sidvean", c.getString(c.getColumnIndexOrThrow("github_username")))
            assertEquals("Sid Vean", c.getString(c.getColumnIndexOrThrow("github_display_name")))
            assertEquals(
                "https://avatars.githubusercontent.com/u/42",
                c.getString(c.getColumnIndexOrThrow("github_avatar_url"))
            )
            assertEquals(
                "gho_example_token_value",
                c.getString(c.getColumnIndexOrThrow("github_token"))
            )
        }
    }

    @Test
    fun `connected flag with blank token normalizes to disconnected empty row`() {
        val cursor = SharedAuthContentProvider.buildSessionCursor(
            SharedAuthSessionSnapshot(
                isConnected = true,
                githubUsername = "sidvean",
                githubDisplayName = "Sid Vean",
                githubAvatarUrl = "https://avatars.githubusercontent.com/u/42",
                githubToken = "   "
            )
        )
        cursor.use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
            assertEquals("", c.getString(1))
            assertEquals("", c.getString(2))
            assertEquals("", c.getString(3))
            assertEquals("", c.getString(4))
        }
    }

    @Test
    fun `unknown uri returns null and write operations are rejected`() {
        val controller = Robolectric.buildContentProvider(SharedAuthContentProvider::class.java)
            .create(SharedAuthContentProvider.AUTHORITY)
        val provider = controller.get()

        val unknownUri = Uri.parse("content://com.sidvean.codevean.sharedauth/other")
        assertNull(provider.query(unknownUri, null, null, null, null))
        assertNull(provider.getType(unknownUri))
        assertEquals(SharedAuthContentProvider.MIME_TYPE_SESSION, provider.getType(sessionUri))

        try {
            provider.insert(sessionUri, ContentValues())
            fail("Expected insert to throw UnsupportedOperationException")
        } catch (_: UnsupportedOperationException) {
            // expected
        }
        try {
            provider.update(sessionUri, ContentValues(), null, null)
            fail("Expected update to throw UnsupportedOperationException")
        } catch (_: UnsupportedOperationException) {
            // expected
        }
        try {
            provider.delete(sessionUri, null, null)
            fail("Expected delete to throw UnsupportedOperationException")
        } catch (_: UnsupportedOperationException) {
            // expected
        }
    }

    @Test
    fun `SharedAuthProfileCache saves reads and clears non-sensitive profile metadata`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val cache = SharedAuthProfileCache(context)
        cache.clear()
        assertEquals(CachedGitHubProfile(), cache.read())

        cache.save(
            username = "sidvean",
            displayName = "Sid Vean",
            avatarUrl = "https://avatars.githubusercontent.com/u/42"
        )
        assertEquals(
            CachedGitHubProfile(
                username = "sidvean",
                displayName = "Sid Vean",
                avatarUrl = "https://avatars.githubusercontent.com/u/42"
            ),
            cache.read()
        )

        cache.clear()
        assertEquals(CachedGitHubProfile(), cache.read())
    }
}
