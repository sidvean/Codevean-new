package com.sidvean.codevean.core.data.social

import com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
import java.net.URI

sealed interface SecretGuardResult {
    data object Safe : SecretGuardResult
    data class Blocked(val warningMessage: String) : SecretGuardResult
}

/**
 * Mandatory pre-upload secret leak guard for 24h Code & Project Stories.
 * Runs [AdminDiagnosticsHelper.redactSensitiveTokens] plus additional private-key / raw token
 * detectors before any story snippet or caption leaves the device.
 */
object StorySecretGuard {

    const val WARNING_MESSAGE = "Possible API key or token detected—remove it before posting"
    const val SECRET_LEAK_WARNING = WARNING_MESSAGE

    private val EXTRA_SECRET_PATTERNS: List<Regex> = listOf(
        Regex("""-----BEGIN\s+(?:RSA\s+|EC\s+|OPENSSH\s+|DSA\s+)?PRIVATE\s+KEY-----"""),
        Regex("""\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{6,}\b"""),
        Regex("""\bgithub_pat_[A-Za-z0-9_]{6,}\b"""),
        Regex("""\bsk-(?:proj-|ant-|or-v1-|or-)?[A-Za-z0-9_-]{6,}\b"""),
        Regex("""\bAIza[0-9A-Za-z_-]{8,}\b"""),
        Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]{8,}"""),
        Regex("""\bAKIA[0-9A-Z]{16}\b""")
    )

    fun inspect(code: String, caption: String = ""): SecretGuardResult {
        if (containsSensitiveSecret(code) || containsSensitiveSecret(caption)) {
            return SecretGuardResult.Blocked(WARNING_MESSAGE)
        }
        return SecretGuardResult.Safe
    }

    fun containsSensitiveSecret(raw: String): Boolean {
        if (raw.isBlank()) return false
        val redacted = AdminDiagnosticsHelper.redactSensitiveTokens(raw)
        if (redacted != raw) return true
        return EXTRA_SECRET_PATTERNS.any { it.containsMatchIn(raw) }
    }
}

data class BioSegment(
    val text: String,
    val clickableUrl: String? = null
)

/**
 * Sanitizes clickable URLs inside developer bios so ONLY HTTPS github.com links are ever
 * clickable on PublicProfileScreen (mitigating phishing & arbitrary scheme attacks).
 */
object BioLinkSanitizer {

    private val URL_CANDIDATE_REGEX = Regex("""https?://[^\s<>()"']+""")
    private val ANY_URL_OR_SCHEME_REGEX = Regex("""(?i)(?:https?://|ftp://|javascript:|www\.)[^\s<>()"']+""")

    fun isAllowedGitHubUrl(rawUrl: String): Boolean = isAllowedGitHubBioUrl(rawUrl)

    fun isAllowedGitHubBioUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase() ?: return false
        val host = parsed.host?.lowercase() ?: return false
        if (scheme != "https") return false
        return host == "github.com" || host == "www.github.com"
    }

    fun findDisallowedUrls(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return ANY_URL_OR_SCHEME_REGEX.findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ')', ']', '!', '?') }
            .filterNot { isAllowedGitHubBioUrl(it) }
            .distinct()
            .toList()
    }

    fun extractAllowedGitHubLinks(bio: String): List<String> {
        if (bio.isBlank()) return emptyList()
        return URL_CANDIDATE_REGEX.findAll(bio)
            .map { it.value.trimEnd('.', ',', ';', ')', ']', '!', '?') }
            .filter { isAllowedGitHubBioUrl(it) }
            .distinct()
            .toList()
    }

    fun parseBioSegments(bio: String): List<BioSegment> {
        if (bio.isEmpty()) return emptyList()
        val segments = mutableListOf<BioSegment>()
        var cursor = 0
        URL_CANDIDATE_REGEX.findAll(bio).forEach { match ->
            val start = match.range.first
            val end = match.range.last + 1
            if (start > cursor) {
                segments += BioSegment(text = bio.substring(cursor, start))
            }
            val rawCandidate = match.value
            val cleanCandidate = rawCandidate.trimEnd('.', ',', ';', ')', ']', '!', '?')
            val trailingPunct = rawCandidate.substring(cleanCandidate.length)
            if (isAllowedGitHubBioUrl(cleanCandidate)) {
                segments += BioSegment(text = cleanCandidate, clickableUrl = cleanCandidate)
            } else {
                segments += BioSegment(text = cleanCandidate, clickableUrl = null)
            }
            if (trailingPunct.isNotEmpty()) {
                segments += BioSegment(text = trailingPunct)
            }
            cursor = end
        }
        if (cursor < bio.length) {
            segments += BioSegment(text = bio.substring(cursor))
        }
        return segments
    }
}

/**
 * Pre-upload guardrail for Photo Story captions:
 * 1. Blocks any API key / token detected via [AdminDiagnosticsHelper.redactSensitiveTokens]
 *    and [StorySecretGuard].
 * 2. Enforces the `https://github.com`-only URL policy.
 * 3. Enforces the 180-character caption limit.
 */
object StoryCaptionGuard {

    const val MAX_PHOTO_CAPTION_LENGTH = 180
    const val DISALLOWED_URL_WARNING = "Only https://github.com links are allowed in story captions."
    const val CAPTION_TOO_LONG_WARNING = "Caption must be 180 characters or fewer."

    fun inspect(caption: String): SecretGuardResult {
        val trimmed = caption.trim()
        if (trimmed.isEmpty()) return SecretGuardResult.Safe
        if (trimmed.length > MAX_PHOTO_CAPTION_LENGTH) {
            return SecretGuardResult.Blocked(CAPTION_TOO_LONG_WARNING)
        }
        if (StorySecretGuard.containsSensitiveSecret(trimmed)) {
            return SecretGuardResult.Blocked(StorySecretGuard.WARNING_MESSAGE)
        }
        if (BioLinkSanitizer.findDisallowedUrls(trimmed).isNotEmpty()) {
            return SecretGuardResult.Blocked(DISALLOWED_URL_WARNING)
        }
        return SecretGuardResult.Safe
    }
}
