package com.sidvean.codevean.core.data.runtime

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.R
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Token-safe diagnostic & GitHub Issue bug-reporting helper + uncaught crash catcher.
 *
 * All error strings, stack traces, and titles are scrubbed for Bearer tokens, GitHub tokens,
 * provider API keys, and Authorization headers before writing to disk or encoding into
 * `https://github.com/sidvean/Codevean-new/issues/new`.
 */
object BugReportHelper {

    const val GITHUB_NEW_ISSUE_URL = "https://github.com/sidvean/Codevean-new/issues/new"
    const val LAST_CRASH_FILE_NAME = "last_crash.txt"
    const val MAX_ERROR_CHARS = 1_500
    private const val MAX_STACK_FRAMES = 14
    private const val MAX_CAUSE_STACK_FRAMES = 8
    private const val MAX_CRASH_FILE_BYTES = 16 * 1024

    @Volatile
    private var crashHandlerInstalled = false

    private val AUTHORIZATION_HEADER_REGEX = Regex(
        """(?i)(Authorization\s*:\s*(?:(?:Bearer|Basic|Token)\s+)?)([^\s"'`,;\r\n]+)"""
    )
    private val BEARER_TOKEN_REGEX = Regex(
        """(?i)(\bBearer\s+)([^\s"'`,;\r\n]+)"""
    )
    private val API_KEY_HEADER_REGEX = Regex(
        """(?i)((?:x-api-key|x-goog-api-key|x-auth-token)\s*:\s*)([^\s"'`,;\r\n]+)"""
    )
    private val KNOWN_SECRET_PREFIX_REGEX = Regex(
        """\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{4,}\b|\bgithub_pat_[A-Za-z0-9_]{4,}\b|\bcvb1[0-9A-Za-z._-]{4,}|\bsk-(?:proj-|ant-|or-v1-|or-)?[A-Za-z0-9_-]{4,}|\bAIza[0-9A-Za-z_-]{6,}|\bgsk_[A-Za-z0-9_-]{4,}"""
    )
    private val KEY_VALUE_SECRET_REGEX = Regex(
        """(?i)(\b(?:access_?token|refresh_?token|id_?token|auth_?token|session_?token|token|api_?key|secret|client_secret|private_?key|password)\b["']?\s*[:=]\s*["']?)([^\s&"',;\r\n}]+)"""
    )
    private val URL_USERINFO_SECRET_REGEX = Regex(
        """(https?://[^\s/:@]+:)([^\s/@]+)(@)"""
    )

    /**
     * Redacts tokens, API keys, URL userinfo credentials, and Authorization headers from arbitrary
     * diagnostic text, replacing matched secret values with `[REDACTED]`.
     */
    fun sanitizeForBugReport(
        raw: String?,
        explicitSecrets: List<String> = emptyList()
    ): String {
        var cleaned: String = raw ?: return ""
        if (cleaned.isBlank()) return ""
        explicitSecrets.forEach { secret ->
            val trimmed = secret.trim()
            if (trimmed.isNotEmpty()) {
                cleaned = cleaned.replace(trimmed, "[REDACTED]")
            }
        }
        return cleaned
            .replace(URL_USERINFO_SECRET_REGEX, "$1[REDACTED]$3")
            .replace(AUTHORIZATION_HEADER_REGEX, "$1[REDACTED]")
            .replace(BEARER_TOKEN_REGEX, "$1[REDACTED]")
            .replace(API_KEY_HEADER_REGEX, "$1[REDACTED]")
            .replace(KNOWN_SECRET_PREFIX_REGEX, "[REDACTED]")
            .replace(KEY_VALUE_SECRET_REGEX, "$1[REDACTED]")
    }

    /**
     * Caps [errorDetails] to [MAX_ERROR_CHARS] after secret scrubbing so the resulting
     * GitHub Issue URL remains safe across all Android browsers and Custom Tabs.
     */
    fun sanitizeAndCapError(
        errorDetails: String?,
        maxChars: Int = MAX_ERROR_CHARS,
        explicitSecrets: List<String> = emptyList()
    ): String {
        val scrubbed = sanitizeForBugReport(errorDetails, explicitSecrets).trim()
        if (scrubbed.isEmpty()) return "No error details captured."
        if (scrubbed.length <= maxChars) return scrubbed
        val suffix = "\n... [truncated]"
        val keepLength = (maxChars - suffix.length).coerceAtLeast(0)
        return scrubbed.take(keepLength).trimEnd() + suffix
    }

    fun formatDeviceSummary(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        model: String = Build.MODEL.orEmpty(),
        androidRelease: String = Build.VERSION.RELEASE.orEmpty(),
        sdkInt: Int = Build.VERSION.SDK_INT
    ): String {
        val mfg = manufacturer.trim()
        val mdl = model.trim()
        val deviceName = when {
            mfg.isEmpty() && mdl.isEmpty() -> "Unknown device"
            mfg.isEmpty() -> mdl
            mdl.isEmpty() -> mfg
            mdl.startsWith(mfg, ignoreCase = true) -> mdl
            else -> "$mfg $mdl"
        }
        val release = androidRelease.trim().ifEmpty { "Unknown" }
        return "$deviceName, Android $release (API $sdkInt)"
    }

    /**
     * Builds a URL-encoded GitHub Issue URL pre-populated with sanitized diagnostics
     * (App Version, Device, Area/Feature, and capped Error/Stack Trace).
     */
    fun buildIssueUrl(
        area: String,
        errorDetails: String?,
        summaryTitle: String? = null,
        versionName: String = BuildConfig.VERSION_NAME,
        versionCode: Int = BuildConfig.VERSION_CODE,
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        model: String = Build.MODEL.orEmpty(),
        androidRelease: String = Build.VERSION.RELEASE.orEmpty(),
        sdkInt: Int = Build.VERSION.SDK_INT,
        explicitSecrets: List<String> = emptyList()
    ): String {
        val safeArea = sanitizeForBugReport(area, explicitSecrets)
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { "General" }
            .take(60)
        val safeError = sanitizeAndCapError(
            errorDetails = errorDetails,
            maxChars = MAX_ERROR_CHARS,
            explicitSecrets = explicitSecrets
        )
        val rawHeadline = summaryTitle
            ?.let { sanitizeForBugReport(it, explicitSecrets) }
            ?.lineSequence()
            ?.firstOrNull { it.isNotBlank() }
            ?: safeError.lineSequence().firstOrNull { it.isNotBlank() }
            ?: "Unexpected error"
        val cleanHeadline = rawHeadline
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
        val title = "[$safeArea] $cleanHeadline"

        val deviceLine = formatDeviceSummary(
            manufacturer = manufacturer,
            model = model,
            androidRelease = androidRelease,
            sdkInt = sdkInt
        )
        val body = buildString {
            appendLine("**Describe what happened**")
            appendLine("<!-- Add any extra context or steps to reproduce if helpful. -->")
            appendLine()
            appendLine("**Environment**")
            appendLine("- **Area:** $safeArea")
            appendLine("- **App Version:** $versionName ($versionCode)")
            appendLine("- **Device:** $deviceLine")
            appendLine()
            appendLine("**Error / Stack Trace**")
            appendLine("```")
            appendLine(safeError)
            append("```")
        }

        val encodedTitle = encodeQueryComponent(title)
        val encodedBody = encodeQueryComponent(body)
        return "$GITHUB_NEW_ISSUE_URL?title=$encodedTitle&body=$encodedBody"
    }

    /**
     * Opens the pre-filled GitHub Issue form in the user's browser.
     * Returns `true` if the activity launched successfully, `false` otherwise.
     */
    fun openBugReport(
        context: Context,
        area: String,
        errorDetails: String?,
        summaryTitle: String? = null
    ): Boolean {
        val issueUrl = buildIssueUrl(
            area = area,
            errorDetails = errorDetails,
            summaryTitle = summaryTitle
        )
        val launched = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(issueUrl)).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
        }.isSuccess
        if (!launched) {
            runCatching {
                Toast.makeText(
                    context,
                    context.getString(R.string.bug_report_open_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        return launched
    }

    /**
     * Installs an uncaught exception handler that writes a scrubbed crash summary + top
     * stack frames to `filesDir/last_crash.txt` before chaining to the previous handler.
     */
    @Synchronized
    fun installUncaughtExceptionHandler(filesDir: File) {
        if (crashHandlerInstalled) return
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        if (previousHandler is CodeveanUncaughtExceptionHandler) {
            crashHandlerInstalled = true
            return
        }
        Thread.setDefaultUncaughtExceptionHandler(
            CodeveanUncaughtExceptionHandler(
                filesDir = filesDir,
                previousHandler = previousHandler
            )
        )
        crashHandlerInstalled = true
    }

    internal fun formatCrashSummary(
        threadName: String,
        throwable: Throwable
    ): String {
        val raw = buildString {
            val safeMsg = throwable.message.orEmpty()
            appendLine("Thread: ${threadName.ifBlank { "unknown" }}")
            append(throwable::class.java.name)
            if (safeMsg.isNotBlank()) {
                append(": ")
                append(safeMsg)
            }
            appendLine()
            throwable.stackTrace.take(MAX_STACK_FRAMES).forEach { frame ->
                append("  at ")
                appendLine(frame.toString())
            }
            val cause = throwable.cause
            if (cause != null && cause !== throwable) {
                append("Caused by: ")
                append(cause::class.java.name)
                val causeMsg = cause.message.orEmpty()
                if (causeMsg.isNotBlank()) {
                    append(": ")
                    append(causeMsg)
                }
                appendLine()
                cause.stackTrace.take(MAX_CAUSE_STACK_FRAMES).forEach { frame ->
                    append("  at ")
                    appendLine(frame.toString())
                }
            }
        }
        return sanitizeAndCapError(raw, maxChars = MAX_ERROR_CHARS)
    }

    internal fun writeCrashReport(
        filesDir: File,
        threadName: String,
        throwable: Throwable
    ) {
        runCatching {
            if (!filesDir.exists()) {
                filesDir.mkdirs()
            }
            val summary = formatCrashSummary(threadName = threadName, throwable = throwable)
            File(filesDir, LAST_CRASH_FILE_NAME).writeText(summary, StandardCharsets.UTF_8)
        }
    }

    fun readLastCrashReport(filesDir: File): String? = runCatching {
        val file = File(filesDir, LAST_CRASH_FILE_NAME)
        if (!file.exists() || !file.isFile) return null
        val bytes = file.length()
        if (bytes <= 0L) return null
        val raw = if (bytes > MAX_CRASH_FILE_BYTES) {
            file.inputStream().use { input ->
                val buffer = ByteArray(MAX_CRASH_FILE_BYTES)
                val read = input.read(buffer)
                if (read > 0) String(buffer, 0, read, StandardCharsets.UTF_8) else ""
            }
        } else {
            file.readText(StandardCharsets.UTF_8)
        }
        sanitizeAndCapError(raw).takeIf { raw.isNotBlank() }
    }.getOrNull()

    fun clearLastCrashReport(filesDir: File) {
        runCatching {
            val file = File(filesDir, LAST_CRASH_FILE_NAME)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun encodeQueryComponent(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private class CodeveanUncaughtExceptionHandler(
        private val filesDir: File,
        private val previousHandler: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            try {
                writeCrashReport(
                    filesDir = filesDir,
                    threadName = thread.name,
                    throwable = throwable
                )
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }
}
