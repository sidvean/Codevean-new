package com.sidvean.codevean.core.data.auth

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.UriMatcher
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Process
import com.sidvean.codevean.CodeveanApplication
import com.sidvean.codevean.core.data.security.SecretVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Snapshot of the active GitHub session exposed to signature-matched companion apps (Veanter).
 * Never log [githubToken].
 */
internal data class SharedAuthSessionSnapshot(
    val isConnected: Boolean,
    val githubUsername: String,
    val githubDisplayName: String,
    val githubAvatarUrl: String,
    val githubToken: String
) {
    companion object {
        val DISCONNECTED = SharedAuthSessionSnapshot(
            isConnected = false,
            githubUsername = "",
            githubDisplayName = "",
            githubAvatarUrl = "",
            githubToken = ""
        )
    }
}

/**
 * Read-only, signature-protected [ContentProvider] exposing Codevean's active GitHub session
 * to companion apps signed with the same certificate (`com.sidvean.permission.SHARED_AUTH`).
 *
 * URI: `content://com.sidvean.codevean.sharedauth/session`
 * Columns: `[is_connected, github_username, github_display_name, github_avatar_url, github_token]`
 */
class SharedAuthContentProvider : ContentProvider() {

    internal var sessionResolverOverride: (() -> SharedAuthSessionSnapshot)? = null

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        if (URI_MATCHER.match(uri) != CODE_SESSION) {
            return null
        }

        val appContext = context?.applicationContext ?: return buildSessionCursor(
            snapshot = SharedAuthSessionSnapshot.DISCONNECTED,
            projection = projection
        )

        enforceSignaturePermissionIfCrossProcess(appContext)

        val snapshot = sessionResolverOverride?.invoke() ?: readLiveSessionSnapshot(appContext)
        return buildSessionCursor(snapshot = snapshot, projection = projection)
    }

    override fun getType(uri: Uri): String? = when (URI_MATCHER.match(uri)) {
        CODE_SESSION -> MIME_TYPE_SESSION
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throw UnsupportedOperationException("SharedAuthContentProvider is read-only.")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("SharedAuthContentProvider is read-only.")
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        throw UnsupportedOperationException("SharedAuthContentProvider is read-only.")
    }

    private fun enforceSignaturePermissionIfCrossProcess(appContext: Context) {
        if (Binder.getCallingUid() == Process.myUid()) return
        val status = appContext.checkCallingPermission(PERMISSION_SHARED_AUTH)
        if (status != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Caller lacks required signature permission: $PERMISSION_SHARED_AUTH")
        }
    }

    private fun readLiveSessionSnapshot(appContext: Context): SharedAuthSessionSnapshot {
        val codeveanApp = appContext as? CodeveanApplication
        val container = if (codeveanApp != null && codeveanApp.isContainerInitialized) {
            codeveanApp.appContainer
        } else {
            null
        }

        val secretVault = container?.secretVault ?: SecretVault(appContext)
        val token = runCatching {
            runBlocking(Dispatchers.IO) {
                secretVault.getGitHubToken()?.trim().orEmpty()
            }
        }.getOrDefault("")

        if (token.isEmpty()) {
            return SharedAuthSessionSnapshot.DISCONNECTED
        }

        val authState = container?.authRepository?.authState?.value
        val signedInMode = authState?.mode as? AuthMode.SignedIn
        val cachedProfile = SharedAuthProfileCache(appContext).read()

        val username = authState?.gitHubUsername?.trim()?.takeIf { it.isNotEmpty() }
            ?: cachedProfile.username
        val displayName = authState?.gitHubDisplayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: signedInMode?.displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: cachedProfile.displayName.takeIf { it.isNotEmpty() }
            ?: username
        val avatarUrl = authState?.gitHubAvatarUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: signedInMode?.avatarUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: cachedProfile.avatarUrl

        return SharedAuthSessionSnapshot(
            isConnected = true,
            githubUsername = username,
            githubDisplayName = displayName,
            githubAvatarUrl = avatarUrl,
            githubToken = token
        )
    }

    companion object {
        const val AUTHORITY = "com.sidvean.codevean.sharedauth"
        const val PATH_SESSION = "session"
        const val PERMISSION_SHARED_AUTH = "com.sidvean.permission.SHARED_AUTH"
        const val MIME_TYPE_SESSION = "vnd.android.cursor.item/vnd.com.sidvean.codevean.session"

        const val COL_IS_CONNECTED = "is_connected"
        const val COL_GITHUB_USERNAME = "github_username"
        const val COL_GITHUB_DISPLAY_NAME = "github_display_name"
        const val COL_GITHUB_AVATAR_URL = "github_avatar_url"
        const val COL_GITHUB_TOKEN = "github_token"

        val SESSION_COLUMNS: Array<String> = arrayOf(
            COL_IS_CONNECTED,
            COL_GITHUB_USERNAME,
            COL_GITHUB_DISPLAY_NAME,
            COL_GITHUB_AVATAR_URL,
            COL_GITHUB_TOKEN
        )

        private const val CODE_SESSION = 1

        private val URI_MATCHER = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(AUTHORITY, PATH_SESSION, CODE_SESSION)
        }

        internal fun buildSessionCursor(
            snapshot: SharedAuthSessionSnapshot,
            projection: Array<out String>? = null
        ): MatrixCursor {
            val effectiveConnected = snapshot.isConnected && snapshot.githubToken.isNotBlank()
            val columns = if (projection.isNullOrEmpty()) {
                SESSION_COLUMNS
            } else {
                projection.filter { it in SESSION_COLUMNS }.toTypedArray().ifEmpty { SESSION_COLUMNS }
            }

            val cursor = MatrixCursor(columns, 1)
            val row = Array<Any?>(columns.size) { idx ->
                when (columns[idx]) {
                    COL_IS_CONNECTED -> if (effectiveConnected) 1 else 0
                    COL_GITHUB_USERNAME -> if (effectiveConnected) snapshot.githubUsername else ""
                    COL_GITHUB_DISPLAY_NAME -> if (effectiveConnected) snapshot.githubDisplayName else ""
                    COL_GITHUB_AVATAR_URL -> if (effectiveConnected) snapshot.githubAvatarUrl else ""
                    COL_GITHUB_TOKEN -> if (effectiveConnected) snapshot.githubToken else ""
                    else -> ""
                }
            }
            cursor.addRow(row)
            return cursor
        }
    }
}
