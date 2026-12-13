package com.sidvean.codevean.core.data.auth

import android.content.Context

/**
 * Lightweight, non-sensitive public GitHub profile metadata cached locally so
 * [SharedAuthContentProvider] can respond accurately even on cold-start cross-app queries
 * before an Activity opens. Never stores tokens or secrets.
 */
internal data class CachedGitHubProfile(
    val username: String = "",
    val displayName: String = "",
    val avatarUrl: String = ""
)

internal class SharedAuthProfileCache(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    fun read(): CachedGitHubProfile = CachedGitHubProfile(
        username = prefs.getString(KEY_USERNAME, "").orEmpty().trim(),
        displayName = prefs.getString(KEY_DISPLAY_NAME, "").orEmpty().trim(),
        avatarUrl = prefs.getString(KEY_AVATAR_URL, "").orEmpty().trim()
    )

    fun save(
        username: String?,
        displayName: String?,
        avatarUrl: String?
    ) {
        val current = read()
        val resolvedUsername = username?.trim()?.takeIf { it.isNotEmpty() } ?: current.username
        val resolvedDisplayName = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: current.displayName
        val resolvedAvatarUrl = avatarUrl?.trim()?.takeIf { it.isNotEmpty() } ?: current.avatarUrl
        prefs.edit()
            .putString(KEY_USERNAME, resolvedUsername)
            .putString(KEY_DISPLAY_NAME, resolvedDisplayName)
            .putString(KEY_AVATAR_URL, resolvedAvatarUrl)
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS_NAME = "codevean_shared_auth_profile"
        private const val KEY_USERNAME = "github_username"
        private const val KEY_DISPLAY_NAME = "github_display_name"
        private const val KEY_AVATAR_URL = "github_avatar_url"
    }
}
