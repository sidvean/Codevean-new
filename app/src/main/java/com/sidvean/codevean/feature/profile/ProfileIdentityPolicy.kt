package com.sidvean.codevean.feature.profile

import java.util.Locale

/**
 * Local handle reservation and Founder badge policy for Codevean profiles.
 * Pure UI/identity rules — never grants server-side privileges or embeds secrets.
 */
object ProfileIdentityPolicy {

    val RESERVED_HANDLES: Set<String> = setOf(
        "sidvean",
        "codevean",
        "veanter",
        "tervean",
        "core",
        "admin",
        "founder",
        "official",
        "support",
        "mod",
        "staff"
    )

    const val FOUNDER_GITHUB_USERNAME: String = "sidvean"

    fun normalizeHandle(rawHandle: String): String =
        rawHandle.trim().removePrefix("@").trim()

    fun isFounderAccount(signedInGitHubUsername: String?): Boolean {
        val clean = signedInGitHubUsername?.trim()?.removePrefix("@")?.trim()
        return !clean.isNullOrEmpty() && clean.equals(FOUNDER_GITHUB_USERNAME, ignoreCase = true)
    }

    fun isReservedHandleBlocked(
        handle: String,
        signedInGitHubUsername: String?
    ): Boolean {
        val normalized = normalizeHandle(handle).lowercase(Locale.US)
        if (normalized.isEmpty()) return false
        return normalized in RESERVED_HANDLES && !isFounderAccount(signedInGitHubUsername)
    }
}
