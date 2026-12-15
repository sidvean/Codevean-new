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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import com.sidvean.codevean.core.data.social.AdminReportItem
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape
import java.util.Locale

private val ReportRedDot = Color(0xFFFF2A3C)

/**
 * Founder-only Reports Moderation Inbox tab inside [AdminToolsModalSheet].
 *
 * Displays user/story reports fetched from `GET /admin/reports?limit=50` with:
 * - Reporter, target, reason, optional `storyId`, status badge, and relative timestamp.
 * - 1-tap "Dismiss" (`POST /admin/reports/{id}/resolve`).
 * - When `storyId` is present, 1-tap "Delete Story & Resolve" (`DELETE /admin/stories/{storyId}`
 *   followed by `POST /admin/reports/{id}/resolve`).
 */
@Composable
internal fun FounderReportsPanel(
    state: AdminReportsUiState,
    onRefresh: () -> Unit,
    onDismissReport: (reportId: String) -> Unit,
    onDeleteStoryAndResolve: (reportId: String, storyId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val nowMs = remember(state.lastRefreshedEpochMs, state.reports.size) {
        System.currentTimeMillis()
    }
    val openCount = remember(state.reports) { state.reports.count { !it.isResolved } }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + Refresh
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (openCount > 0) {
                        RedDotIndicator(size = 6.dp)
                    }
                    Text(
                        text = stringResource(R.string.settings_admin_reports_eyebrow),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            letterSpacing = 1.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary
                    )
                    if (state.reports.isNotEmpty()) {
                        Text(
                            text = "· $openCount open",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp
                            ),
                            color = if (openCount > 0) ReportRedDot else colors.textMuted
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.settings_admin_reports_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(colors.pillShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.pillShape)
                    .clickable(
                        enabled = !state.isLoading,
                        role = Role.Button,
                        onClick = onRefresh
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("admin_reports_refresh_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (state.isLoading) {
                    CircularProgressIndicator(
                        color = colors.accent,
                        strokeWidth = 1.8.dp,
                        modifier = Modifier.size(14.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.settings_admin_live_logins_refresh_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.settings_admin_live_logins_refresh),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = colors.textPrimary
                )
            }
        }

        if (!state.statusMessage.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.innerCardShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairlineStrong, colors.innerCardShape)
                    .padding(horizontal = 12.dp, vertical = 9.dp)
                    .testTag("admin_reports_status_banner")
            ) {
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.success
                )
            }
        }

        if (!state.errorMessage.isNullOrBlank() && state.reports.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.innerCardShape)
                    .background(colors.accentSoft)
                    .border(1.dp, colors.accent.copy(alpha = 0.45f), colors.innerCardShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("admin_reports_inline_error"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        when {
            state.isLoading && state.reports.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.cardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.cardShape)
                        .padding(vertical = 32.dp, horizontal = 20.dp)
                        .testTag("admin_reports_loading"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        color = colors.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = stringResource(R.string.settings_admin_reports_loading),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp
                        ),
                        color = colors.textSecondary
                    )
                }
            }

            !state.errorMessage.isNullOrBlank() && state.reports.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.cardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.cardShape)
                        .padding(vertical = 24.dp, horizontal = 18.dp)
                        .testTag("admin_reports_error"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = stringResource(R.string.settings_admin_reports_error_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = state.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    SecondaryPillButton(
                        text = stringResource(R.string.settings_admin_live_logins_retry),
                        onClick = onRefresh,
                        modifier = Modifier.testTag("admin_reports_retry_button")
                    )
                }
            }

            state.reports.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.cardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.cardShape)
                        .padding(vertical = 28.dp, horizontal = 20.dp)
                        .testTag("admin_reports_empty"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = colors.success,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = stringResource(R.string.settings_admin_reports_empty_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = stringResource(R.string.settings_admin_reports_empty_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_reports_list"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    state.reports.forEach { report ->
                        FounderReportCard(
                            report = report,
                            isBusy = report.id in state.busyReportIds,
                            nowMs = nowMs,
                            onDismiss = { onDismissReport(report.id) },
                            onDeleteStoryAndResolve = { storyId ->
                                onDeleteStoryAndResolve(report.id, storyId)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FounderReportCard(
    report: AdminReportItem,
    isBusy: Boolean,
    nowMs: Long,
    onDismiss: () -> Unit,
    onDeleteStoryAndResolve: (storyId: String) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val reporterLabel = report.reporterHandle.trim().removePrefix("@").ifBlank { "unknown" }
    val targetLabel = report.targetHandle.trim().removePrefix("@").takeIf { it.isNotBlank() }
        ?.let { "@$it" }
        ?: report.targetId.ifBlank { "target" }
    val storyId = report.effectiveStoryId
    val relativeTime = remember(report.createdAtEpochMs, nowMs) {
        formatRelativeLoginTimestamp(report.createdAtEpochMs, nowMs)
    }
    val statusLabel = report.status.ifBlank { "open" }.uppercase(Locale.US)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(colors.cardShape)
            .background(colors.canvas)
            .border(
                width = 1.dp,
                color = if (!report.isResolved) ReportRedDot.copy(alpha = 0.35f) else colors.hairline,
                shape = colors.cardShape
            )
            .padding(14.dp)
            .testTag("admin_report_card_${report.id}"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (report.isResolved) colors.surface else ReportRedDot.copy(alpha = 0.14f)
                        )
                        .border(
                            width = 1.dp,
                            color = if (report.isResolved) colors.hairline else ReportRedDot.copy(alpha = 0.45f),
                            shape = CircleShape
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.4.sp
                        ),
                        color = if (report.isResolved) colors.textMuted else ReportRedDot
                    )
                }
                Text(
                    text = "${report.targetType.uppercase(Locale.US)} · $targetLabel",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = relativeTime,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.5.sp
                ),
                color = colors.textMuted
            )
        }

        Text(
            text = "Reported by @$reporterLabel",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp
            ),
            color = colors.textSecondary
        )

        if (report.reason.isNotBlank()) {
            Text(
                text = report.reason,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary
            )
        }

        if (storyId != null) {
            Box(
                modifier = Modifier
                    .clip(colors.innerCardShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, colors.innerCardShape)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "story_id: $storyId",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (!report.isResolved) {
            HairlineDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(colors.pillShape)
                        .background(colors.surface)
                        .border(1.dp, colors.hairlineStrong, colors.pillShape)
                        .clickable(enabled = !isBusy, role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("admin_report_dismiss_${report.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            color = colors.textPrimary,
                            strokeWidth = 1.8.dp,
                            modifier = Modifier.size(14.dp)
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.settings_admin_reports_dismiss_cta),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary
                        )
                    }
                }

                if (storyId != null) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(colors.pillShape)
                            .background(ReportRedDot)
                            .clickable(enabled = !isBusy, role = Role.Button) {
                                onDeleteStoryAndResolve(storyId)
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("admin_report_delete_resolve_${report.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.settings_admin_reports_delete_resolve_cta),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
