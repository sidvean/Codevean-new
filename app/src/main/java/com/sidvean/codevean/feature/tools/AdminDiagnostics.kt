package com.sidvean.codevean.feature.tools

import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.net.URI
import kotlin.math.roundToInt

sealed interface AdminEndpointPingStatus {
    data object Idle : AdminEndpointPingStatus
    data object Pinging : AdminEndpointPingStatus
    data class Reachable(val httpCode: Int, val latencyMs: Long) : AdminEndpointPingStatus {
        val pillLabel: String get() = "$httpCode OK · ${latencyMs}ms"
    }
    data class HttpError(val httpCode: Int, val latencyMs: Long) : AdminEndpointPingStatus {
        val pillLabel: String get() = "HTTP $httpCode · ${latencyMs}ms"
    }
    data class Failed(val reason: String, val latencyMs: Long) : AdminEndpointPingStatus {
        val pillLabel: String get() = "Error · $reason"
    }
}

data class AdminRunnerTelemetrySnapshot(
    val status: String,
    val uptimeLabel: String? = null,
    val activeRuns: Int? = null,
    val maxConcurrentRuns: Int? = null,
    val memoryLabel: String? = null
) {
    val runsLabel: String?
        get() = when {
            activeRuns != null && maxConcurrentRuns != null -> "$activeRuns/$maxConcurrentRuns"
            activeRuns != null -> activeRuns.toString()
            else -> null
        }
}

sealed interface AdminRunnerTelemetryState {
    data object Idle : AdminRunnerTelemetryState
    data object Loading : AdminRunnerTelemetryState
    data class Loaded(
        val snapshot: AdminRunnerTelemetrySnapshot,
        val latencyMs: Long
    ) : AdminRunnerTelemetryState
    data class Unavailable(val reason: String) : AdminRunnerTelemetryState
    data class Failed(val reason: String) : AdminRunnerTelemetryState
}

data class AdminAzurePingState(
    val isPinging: Boolean = false,
    val copilotStatus: AdminEndpointPingStatus = AdminEndpointPingStatus.Idle,
    val runnerStatus: AdminEndpointPingStatus = AdminEndpointPingStatus.Idle,
    val runnerTelemetry: AdminRunnerTelemetryState = AdminRunnerTelemetryState.Idle
)

/**
 * Pure-Kotlin helpers for the local Admin Tools sheet:
 * resolves /health and Founder-only /admin/status endpoints for Copilot Bridge and Cloud Runner,
 * parses runner telemetry safely, and produces strictly sanitized diagnostic summaries excluding
 * all API keys and OAuth tokens.
 */
object AdminDiagnosticsHelper {

    private val telemetryJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun resolveCopilotBridgeHealthUrl(
        baseUrl: String = AiProvider.GITHUB_COPILOT.defaultBaseUrl
    ): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return "${BuildConfig.DEFAULT_COPILOT_BRIDGE_URL.trimEnd('/')}/health"
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.takeIf { it.isNotBlank() } ?: "https"
            val host = uri.host?.takeIf { it.isNotBlank() }
                ?: return@runCatching "${trimmed.removeSuffix("/v1")}/health"
            val portPart = if (uri.port != -1) ":${uri.port}" else ""
            "$scheme://$host$portPart/health"
        }.getOrElse {
            "${trimmed.removeSuffix("/v1")}/health"
        }
    }

    fun resolveCloudRunnerHealthUrl(
        configuredRunnerUrl: String,
        defaultRunnerUrl: String = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
    ): String {
        val candidate = configuredRunnerUrl.trim().ifEmpty { defaultRunnerUrl.trim() }
        val normalized = ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(candidate)
            .getOrNull()
            ?.healthUrl
            ?.toString()
        if (!normalized.isNullOrBlank()) return normalized
        val fallbackBase = defaultRunnerUrl.trim().trimEnd('/')
        return if (fallbackBase.endsWith("/health", ignoreCase = true)) {
            fallbackBase
        } else {
            "$fallbackBase/health"
        }
    }

    /**
     * Resolves the Founder-only `<runnerBaseUrl>/admin/status` endpoint strictly when
     * [runnerBaseUrl] matches [defaultRunnerUrl]. Returns null for any third-party runner host so
     * a GitHub OAuth token is never sent outside the official Codevean Cloud Runner.
     */
    fun resolveCloudRunnerAdminStatusUrl(
        runnerBaseUrl: String,
        defaultRunnerUrl: String = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
    ): String? {
        val candidate = runnerBaseUrl.trim().ifEmpty { defaultRunnerUrl.trim() }
        if (!ExecutionRuntimeManager.isDefaultCloudRunnerUrl(candidate, defaultRunnerUrl)) {
            return null
        }
        val normalizedBase = ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(candidate)
            .getOrNull()
            ?.normalizedBaseString
            ?: candidate.trimEnd('/').removeSuffix("/health").removeSuffix("/run")
        if (normalizedBase.isBlank()) return null
        return "$normalizedBase/admin/status"
    }

    /**
     * Tolerantly parses JSON returned by `GET /admin/status` on the Azure Cloud Runner.
     * Unknown keys are ignored and common field naming variations are normalized cleanly.
     */
    fun parseRunnerAdminStatusJson(bodyText: String): AdminRunnerTelemetrySnapshot? {
        val trimmed = bodyText.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val root = telemetryJson.parseToJsonElement(trimmed).jsonObject
            val status = root.stringValue("status", "state", "health")
                ?.replaceFirstChar { it.uppercase() }
                ?: if (root.booleanValue("ok", "healthy") == false) "Degraded" else "Healthy"

            val uptimeLabel = root.stringValue("uptimeFormatted", "uptime_formatted", "uptimeHuman", "uptime_human")
                ?: root.stringValue("uptime")?.takeIf { it.any(Char::isLetter) }
                ?: root.longValue("uptimeSeconds", "uptime_seconds", "uptimeSec", "uptime_sec", "uptime")
                    ?.let(::formatUptimeSeconds)
                ?: root.longValue("uptimeMs", "uptime_ms")
                    ?.let { formatUptimeSeconds(it / 1000L) }

            val runsObj = root["runs"] as? JsonObject ?: root["concurrency"] as? JsonObject
            val activeRuns = root.intValue("activeRuns", "active_runs", "activeJobs", "active_jobs", "running", "inFlight", "in_flight")
                ?: runsObj?.intValue("active", "current", "running", "inFlight", "in_flight")
            val maxConcurrentRuns = root.intValue(
                "maxConcurrentRuns",
                "max_concurrent_runs",
                "maxConcurrency",
                "max_concurrency",
                "maxRuns",
                "max_runs",
                "concurrencyLimit",
                "concurrency_limit"
            ) ?: runsObj?.intValue("max", "limit", "maxConcurrent", "max_concurrent")

            val memoryLabel = extractMemoryLabel(root)

            AdminRunnerTelemetrySnapshot(
                status = status.take(32),
                uptimeLabel = uptimeLabel?.take(32),
                activeRuns = activeRuns?.coerceAtLeast(0),
                maxConcurrentRuns = maxConcurrentRuns?.coerceAtLeast(0),
                memoryLabel = memoryLabel?.take(32)
            )
        }.getOrNull()
    }

    private fun extractMemoryLabel(root: JsonObject): String? {
        root.stringValue("memoryFormatted", "memory_formatted")?.let { return it }
        root.doubleValue("memoryMb", "memory_mb", "memoryRssMb", "memory_rss_mb", "rssMb", "rss_mb", "memMb", "mem_mb")
            ?.let { return "${it.roundToInt()} MB" }
        root.longValue("memoryBytes", "memory_bytes", "rssBytes", "rss_bytes", "rss")
            ?.let { bytes ->
                if (bytes >= 1024L * 1024L) {
                    return "${(bytes / (1024.0 * 1024.0)).roundToInt()} MB"
                }
            }
        val memElement: JsonElement? = root["memory"] ?: root["mem"]
        return when (memElement) {
            is JsonPrimitive -> {
                val asDouble = memElement.doubleOrNull
                when {
                    asDouble != null && asDouble > 10_000.0 -> "${(asDouble / (1024.0 * 1024.0)).roundToInt()} MB"
                    asDouble != null -> "${asDouble.roundToInt()} MB"
                    else -> memElement.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                }
            }
            is JsonObject -> {
                val rssMb = memElement.doubleValue("rssMb", "rss_mb", "usedMb", "used_mb", "heapUsedMb", "heap_used_mb")
                val totalMb = memElement.doubleValue("totalMb", "total_mb", "limitMb", "limit_mb")
                when {
                    rssMb != null && totalMb != null -> "${rssMb.roundToInt()}/${totalMb.roundToInt()} MB"
                    rssMb != null -> "${rssMb.roundToInt()} MB"
                    else -> {
                        val rssBytes = memElement.longValue("rss", "rssBytes", "rss_bytes", "used", "heapUsed", "heap_used")
                        val totalBytes = memElement.longValue("total", "limit", "heapTotal", "heap_total")
                        when {
                            rssBytes != null && totalBytes != null && totalBytes > 0L ->
                                "${(rssBytes / (1024.0 * 1024.0)).roundToInt()}/${(totalBytes / (1024.0 * 1024.0)).roundToInt()} MB"
                            rssBytes != null && rssBytes >= 1024L * 1024L ->
                                "${(rssBytes / (1024.0 * 1024.0)).roundToInt()} MB"
                            else -> memElement.stringValue("label", "usedFormatted", "summary")
                        }
                    }
                }
            }
            else -> null
        }
    }

    internal fun formatUptimeSeconds(totalSeconds: Long): String {
        val safeSeconds = totalSeconds.coerceAtLeast(0L)
        val days = safeSeconds / 86_400L
        val hours = (safeSeconds % 86_400L) / 3_600L
        val minutes = (safeSeconds % 3_600L) / 60L
        val seconds = safeSeconds % 60L
        return when {
            days > 0L -> "${days}d ${hours}h"
            hours > 0L -> "${hours}h ${minutes}m"
            minutes > 0L -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    private fun JsonObject.stringValue(vararg keys: String): String? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            if (!primitive.isString) continue
            val value = primitive.contentOrNull?.trim()
            if (!value.isNullOrEmpty()) return value
        }
        return null
    }

    private fun JsonObject.intValue(vararg keys: String): Int? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            primitive.intOrNull?.let { return it }
            primitive.doubleOrNull?.let { return it.roundToInt() }
        }
        return null
    }

    private fun JsonObject.longValue(vararg keys: String): Long? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            primitive.longOrNull?.let { return it }
            primitive.doubleOrNull?.let { return it.toLong() }
        }
        return null
    }

    private fun JsonObject.doubleValue(vararg keys: String): Double? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            primitive.doubleOrNull?.let { return it }
        }
        return null
    }

    private fun JsonObject.booleanValue(vararg keys: String): Boolean? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            val text = primitive.contentOrNull?.trim()?.lowercase()
            if (text == "true") return true
            if (text == "false") return false
        }
        return null
    }

    fun sanitizeDiagnosticsUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return "Not configured"
        val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return redactSensitiveTokens(trimmed)
        val scheme = parsed.scheme ?: return redactSensitiveTokens(trimmed)
        val host = parsed.host ?: return redactSensitiveTokens(trimmed)
        val portPart = if (parsed.port != -1) ":${parsed.port}" else ""
        val cleanPath = parsed.rawPath?.takeIf { it.isNotBlank() && it != "/" }.orEmpty()
        return redactSensitiveTokens("$scheme://$host$portPart$cleanPath")
    }

    fun redactSensitiveTokens(
        raw: String,
        explicitSecret: String? = null
    ): String {
        var sanitized = raw
        val secret = explicitSecret?.trim().orEmpty()
        if (secret.isNotEmpty()) {
            sanitized = sanitized.replace(secret, "[REDACTED]")
        }
        return sanitized
            .replace(URL_USERINFO_SECRET_REGEX, "$1[REDACTED]$3")
            .replace(AUTH_HEADER_REGEX, "$1[REDACTED]")
            .replace(BEARER_REGEX, "$1[REDACTED]")
            .replace(API_KEY_HEADER_REGEX, "$1[REDACTED]")
            .replace(KNOWN_KEY_PREFIX_REGEX, "[REDACTED]")
            .replace(KEY_VALUE_SECRET_REGEX, "$1[REDACTED]")
    }

    fun buildSanitizedDiagnosticsSummary(
        versionName: String,
        versionCode: Int,
        androidRelease: String,
        sdkInt: Int,
        deviceModel: String,
        activeRunnerUrl: String,
        themeLabel: String,
        projectsCount: Int,
        explicitSecrets: List<String> = emptyList()
    ): String {
        val safeRunnerUrl = sanitizeDiagnosticsUrl(
            activeRunnerUrl.trim().ifEmpty { ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL }
        )
        var report = buildString {
            appendLine("Codevean Diagnostics")
            appendLine("Version: $versionName ($versionCode)")
            appendLine("Android: $androidRelease (API $sdkInt)")
            appendLine("Device: ${deviceModel.trim().ifEmpty { "Unknown" }}")
            appendLine("Theme: ${themeLabel.trim().ifEmpty { "Carbon" }}")
            appendLine("Projects: ${projectsCount.coerceAtLeast(0)}")
            append("Active Runner: $safeRunnerUrl")
        }
        explicitSecrets.forEach { secret ->
            report = redactSensitiveTokens(report, explicitSecret = secret)
        }
        return redactSensitiveTokens(report)
    }

    private val URL_USERINFO_SECRET_REGEX = Regex("""(https?://[^\s/:@]+:)([^\s/@]+)(@)""")
    private val AUTH_HEADER_REGEX = Regex("""(?i)(Authorization\s*:\s*(?:(?:Bearer|Basic|Token)\s+)?)([^\s"'`,;\r\n]+)""")
    private val BEARER_REGEX = Regex("""(?i)(\bBearer\s+)([^\s"'`,;\r\n]+)""")
    private val API_KEY_HEADER_REGEX = Regex("""(?i)((?:x-api-key|x-goog-api-key|x-auth-token)\s*:\s*)([^\s"'`,;\r\n]+)""")
    private val KNOWN_KEY_PREFIX_REGEX = Regex(
        """\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{4,}\b|\bgithub_pat_[A-Za-z0-9_]{4,}\b|\bcvb1[0-9A-Za-z._-]{4,}|\bsk-(?:proj-|ant-|or-v1-|or-)?[A-Za-z0-9_-]{4,}|\bAIza[0-9A-Za-z_-]{6,}|\bgsk_[A-Za-z0-9_-]{4,}"""
    )
    private val KEY_VALUE_SECRET_REGEX = Regex(
        """(?i)(\b(?:access_?token|refresh_?token|id_?token|auth_?token|session_?token|token|api_?key|secret|client_secret|private_?key|auth|password)\b["']?\s*[:=]\s*["']?)([^\s&"',;\r\n}]+)"""
    )
}
