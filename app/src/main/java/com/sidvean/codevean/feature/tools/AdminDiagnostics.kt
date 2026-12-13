package com.sidvean.codevean.feature.tools

import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import java.net.URI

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

data class AdminAzurePingState(
    val isPinging: Boolean = false,
    val copilotStatus: AdminEndpointPingStatus = AdminEndpointPingStatus.Idle,
    val runnerStatus: AdminEndpointPingStatus = AdminEndpointPingStatus.Idle
)

/**
 * Pure-Kotlin helpers for the local Admin Tools sheet:
 * resolves /health endpoints for Copilot Bridge and Cloud Runner, and produces
 * strictly sanitized diagnostic summaries excluding all API keys and OAuth tokens.
 */
object AdminDiagnosticsHelper {

    fun resolveCopilotBridgeHealthUrl(
        baseUrl: String = AiProvider.GITHUB_COPILOT.defaultBaseUrl
    ): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return "https://65-52-164-114.sslip.io/health"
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

    fun redactSensitiveTokens(raw: String): String = raw
        .replace(BEARER_REGEX, "$1[REDACTED]")
        .replace(KNOWN_KEY_PREFIX_REGEX, "[REDACTED]")
        .replace(QUERY_SECRET_REGEX, "$1=[REDACTED]")

    fun buildSanitizedDiagnosticsSummary(
        versionName: String,
        versionCode: Int,
        androidRelease: String,
        sdkInt: Int,
        deviceModel: String,
        activeRunnerUrl: String,
        themeLabel: String,
        projectsCount: Int
    ): String {
        val safeRunnerUrl = sanitizeDiagnosticsUrl(
            activeRunnerUrl.trim().ifEmpty { ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL }
        )
        val report = buildString {
            appendLine("Codevean Diagnostics")
            appendLine("Version: $versionName ($versionCode)")
            appendLine("Android: $androidRelease (API $sdkInt)")
            appendLine("Device: ${deviceModel.trim().ifEmpty { "Unknown" }}")
            appendLine("Theme: ${themeLabel.trim().ifEmpty { "Carbon" }}")
            appendLine("Projects: ${projectsCount.coerceAtLeast(0)}")
            append("Active Runner: $safeRunnerUrl")
        }
        return redactSensitiveTokens(report)
    }

    private val BEARER_REGEX = Regex("""(?i)(Bearer\s+|Authorization:\s*Bearer\s+)([^\s"'`,;]+)""")
    private val KNOWN_KEY_PREFIX_REGEX = Regex(
        """\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{8,}|github_pat_[A-Za-z0-9_]{8,}|cvb1[0-9A-Za-z._-]{8,}|sk-(?:proj-|ant-|or-v1-|or-)?[A-Za-z0-9_-]{8,}|AIza[0-9A-Za-z_-]{10,}|gsk_[A-Za-z0-9]{8,}\b"""
    )
    private val QUERY_SECRET_REGEX = Regex("""(?i)(token|api_?key|secret|auth|password)=([^\s&]+)""")
}
