package com.sidvean.codevean.core.data.remote

/**
 * Snapshot of a single GitHub Copilot quota bucket (e.g., `premium_interactions`,
 * `chat`, `completions`) returned by `GET /v1/copilot/usage`.
 */
data class CopilotQuotaSnapshot(
    val entitlement: Int = 0,
    val remaining: Int = 0,
    val percentRemaining: Double = 0.0,
    val unlimited: Boolean = false
) {
    val remainingFraction: Float
        get() = when {
            unlimited -> 1f
            percentRemaining > 0.0 -> (percentRemaining / 100.0).toFloat().coerceIn(0f, 1f)
            entitlement > 0 -> (remaining.toFloat() / entitlement.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

/**
 * Live GitHub Copilot plan & quota report returned by `GET /v1/copilot/usage`.
 */
data class CopilotUsageReport(
    val plan: String = "",
    val resetDate: String? = null,
    val snapshots: Map<String, CopilotQuotaSnapshot> = emptyMap()
) {
    val premiumInteractions: CopilotQuotaSnapshot?
        get() = snapshots["premium_interactions"]

    val chat: CopilotQuotaSnapshot?
        get() = snapshots["chat"]

    val completions: CopilotQuotaSnapshot?
        get() = snapshots["completions"]
}
