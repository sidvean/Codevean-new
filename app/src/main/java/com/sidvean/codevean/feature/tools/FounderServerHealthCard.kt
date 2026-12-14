package com.sidvean.codevean.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.runtime.ServerHealthAlertEvaluator
import com.sidvean.codevean.core.data.social.ServiceHealthProbeResult
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.core.designsystem.cardShape

/**
 * Founder-only live Server Health & Capacity card rendered strictly inside [AdminToolsModalSheet].
 */
@Composable
internal fun FounderServerHealthCard(
    state: FounderServerHealthUiState,
    alertsEnabled: Boolean,
    onRefresh: () -> Unit,
    onAlertsEnabledChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val report = state.report

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(colors.cardShape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, colors.cardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + Refresh button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = stringResource(R.string.settings_admin_server_health_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .clip(colors.pillShape)
                        .background(colors.surface)
                        .border(1.dp, colors.hairline, colors.pillShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(colors.redDot)
                        )
                        Text(
                            text = stringResource(R.string.settings_admin_runner_telemetry_founder_pill),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp
                            ),
                            color = colors.textSecondary,
                            maxLines = 1
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(colors.pillShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, colors.pillShape)
                    .clickable(
                        enabled = !state.isLoading,
                        role = Role.Button,
                        onClick = {
                            haptics.navTick()
                            onRefresh()
                        }
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("admin_server_health_refresh_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (state.isLoading) {
                    CircularProgressIndicator(
                        color = colors.textPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(13.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.settings_admin_server_health_refresh),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = stringResource(
                        if (state.isLoading) R.string.settings_admin_server_health_refreshing
                        else R.string.settings_admin_server_health_refresh
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textPrimary,
                    maxLines = 1
                )
            }
        }

        // 3 Service status pills: Bridge (with active/max sessions), Social, Runner
        if (report == null && !state.isLoading && state.errorMessage == null) {
            Text(
                text = stringResource(R.string.settings_admin_server_health_idle),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )
        } else {
            val probes = report?.serviceProbes ?: listOf(
                ServiceHealthProbeResult(name = "Bridge", url = "", isHealthy = false, statusLabel = "Checking…"),
                ServiceHealthProbeResult(name = "Social", url = "", isHealthy = false, statusLabel = "Checking…"),
                ServiceHealthProbeResult(name = "Runner", url = "", isHealthy = false, statusLabel = "Checking…")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                probes.forEach { probe ->
                    ServerServiceStatusPill(
                        probe = probe,
                        isPendingPlaceholder = report == null,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("admin_server_health_pill_${probe.name.lowercase()}")
                    )
                }
            }
        }

        // System metrics: RAM Available, Swap Used, Disk %, Uptime
        val systemHealth = report?.systemHealth
        if (systemHealth != null) {
            val ramColor = when {
                systemHealth.ramAvailableMb < ServerHealthAlertEvaluator.LOW_RAM_ALERT_THRESHOLD_MB ->
                    colors.error
                systemHealth.ramAvailableMb < ServerHealthAlertEvaluator.LOW_RAM_WARN_THRESHOLD_MB ->
                    colors.warning
                else -> colors.textPrimary
            }
            val diskColor = when {
                systemHealth.diskUsedPct > 92 -> colors.error
                systemHealth.diskUsedPct > ServerHealthAlertEvaluator.HIGH_DISK_ALERT_THRESHOLD_PCT ->
                    colors.warning
                else -> colors.textPrimary
            }
            val ramValue = if (systemHealth.ramTotalMb > 0) {
                "${systemHealth.ramAvailableMb}/${systemHealth.ramTotalMb} MiB"
            } else {
                "${systemHealth.ramAvailableMb} MiB"
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ServerCapacityMetricTile(
                        label = stringResource(R.string.settings_admin_server_health_ram_label),
                        value = ramValue,
                        valueColor = ramColor,
                        borderColor = if (ramColor != colors.textPrimary) ramColor.copy(alpha = 0.45f) else colors.hairline,
                        modifier = Modifier
                            .weight(1.25f)
                            .testTag("admin_server_health_ram_metric")
                    )
                    ServerCapacityMetricTile(
                        label = stringResource(R.string.settings_admin_server_health_swap_label),
                        value = "${systemHealth.swapUsedMb} MiB",
                        valueColor = colors.textPrimary,
                        borderColor = colors.hairline,
                        modifier = Modifier
                            .weight(0.95f)
                            .testTag("admin_server_health_swap_metric")
                    )
                    ServerCapacityMetricTile(
                        label = stringResource(R.string.settings_admin_server_health_disk_label),
                        value = "${systemHealth.diskUsedPct}%",
                        valueColor = diskColor,
                        borderColor = if (diskColor != colors.textPrimary) diskColor.copy(alpha = 0.45f) else colors.hairline,
                        modifier = Modifier
                            .weight(0.8f)
                            .testTag("admin_server_health_disk_metric")
                    )
                }
                if (systemHealth.uptimeSec > 0L) {
                    Text(
                        text = "${stringResource(R.string.settings_admin_server_health_uptime_label)}: ${
                            AdminDiagnosticsHelper.formatUptimeSeconds(systemHealth.uptimeSec)
                        }",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp
                        ),
                        color = colors.textMuted,
                        maxLines = 1
                    )
                }
            }
        } else if (!state.errorMessage.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.innerCardShape)
                    .background(colors.surface)
                    .border(1.dp, colors.error.copy(alpha = 0.4f), colors.innerCardShape)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        HairlineDivider()

        // Background Server Alerts (15m) Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .clickable(
                    role = Role.Switch,
                    onClick = {
                        haptics.navTick()
                        onAlertsEnabledChanged(!alertsEnabled)
                    }
                )
                .testTag("admin_server_health_alerts_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_admin_server_health_alerts_toggle),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(
                        if (alertsEnabled) R.string.settings_admin_server_health_alerts_on
                        else R.string.settings_admin_server_health_alerts_off
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp
                    ),
                    color = if (alertsEnabled) colors.success else colors.textMuted,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            CarbonWhiteSwitch(
                checked = alertsEnabled,
                onCheckedChange = { checked ->
                    haptics.navTick()
                    onAlertsEnabledChanged(checked)
                },
                modifier = Modifier.testTag("admin_server_health_alerts_switch")
            )
        }
    }
}

@Composable
private fun ServerServiceStatusPill(
    probe: ServiceHealthProbeResult,
    isPendingPlaceholder: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val dotColor: Color
    val statusTextColor: Color
    if (isPendingPlaceholder) {
        dotColor = colors.textDim
        statusTextColor = colors.textMuted
    } else if (probe.isHealthy) {
        dotColor = colors.success
        statusTextColor = colors.success
    } else {
        dotColor = colors.error
        statusTextColor = colors.error
    }

    val statusText = when {
        isPendingPlaceholder -> "Checking…"
        probe.isHealthy && probe.sessionsSummary != null ->
            "${probe.sessionsSummary} sess"
        probe.isHealthy -> "${probe.httpCode} OK"
        else -> probe.statusLabel.ifEmpty { "Down" }
    }

    Column(
        modifier = modifier
            .clip(colors.innerCardShape)
            .background(colors.surface)
            .border(
                width = 1.dp,
                color = if (!isPendingPlaceholder && !probe.isHealthy) {
                    colors.error.copy(alpha = 0.4f)
                } else {
                    colors.hairline
                },
                shape = colors.innerCardShape
            )
            .padding(horizontal = 9.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = probe.name,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp
            ),
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = statusTextColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!isPendingPlaceholder && probe.latencyMs > 0L) {
            Text(
                text = "${probe.latencyMs}ms",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.5.sp
                ),
                color = colors.textSubtle,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ServerCapacityMetricTile(
    label: String,
    value: String,
    valueColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier
            .clip(colors.chipShape)
            .background(colors.surface)
            .border(1.dp, borderColor, colors.chipShape)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 9.5.sp
            ),
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp
            ),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
