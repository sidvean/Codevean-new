package com.sidvean.codevean.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.runtime.BugReportHelper
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics

/**
 * Calm, minimal secondary "Report Bug" button matching Carbon OLED and Ryoku Paper styling.
 * Opens a token-scrubbed pre-filled GitHub Issue on `sidvean/Codevean-new`.
 */
@Composable
fun ReportBugButton(
    area: String,
    errorDetails: String?,
    modifier: Modifier = Modifier,
    summaryTitle: String? = null,
    minHeight: Dp = 40.dp,
    testTag: String = "report_bug_button"
) {
    val context = LocalContext.current
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()

    OutlinedButton(
        onClick = {
            haptics.navTick()
            BugReportHelper.openBugReport(
                context = context,
                area = area,
                errorDetails = errorDetails,
                summaryTitle = summaryTitle
            )
        },
        shape = colors.pillShape,
        border = BorderStroke(1.dp, colors.hairlineStrong),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colors.canvas,
            contentColor = colors.textSecondary
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = minHeight)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = Icons.Outlined.BugReport,
            contentDescription = null,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.bug_report_cta),
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = FontWeight.Medium
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Calm, dismissible next-launch crash recovery banner rendered when `filesDir/last_crash.txt`
 * is detected at startup. Carbon OLED & Ryoku Paper themed without loud red alert styling.
 */
@Composable
fun LastCrashRecoveryBanner(
    onReportBug: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(colors.cardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairlineStrong, colors.cardShape)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 12.dp)
            .testTag("last_crash_recovery_banner"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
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
                RedDotIndicator(size = 6.dp)
                Text(
                    text = stringResource(R.string.crash_banner_eyebrow),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.5.sp,
                        letterSpacing = 1.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = {
                    haptics.navTick()
                    onDismiss()
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("crash_banner_close_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.crash_banner_dismiss),
                    tint = colors.textMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.crash_banner_title),
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                modifier = Modifier.testTag("crash_banner_title")
            )
            Text(
                text = stringResource(R.string.crash_banner_body),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 8.dp, top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SecondaryPillButton(
                text = stringResource(R.string.bug_report_cta),
                onClick = {
                    haptics.navTick()
                    onReportBug()
                },
                leadingIcon = Icons.Outlined.BugReport,
                minHeight = 44.dp,
                modifier = Modifier.weight(1f),
                testTag = "crash_banner_report_bug_button"
            )
            SecondaryPillButton(
                text = stringResource(R.string.crash_banner_dismiss),
                onClick = {
                    haptics.navTick()
                    onDismiss()
                },
                minHeight = 44.dp,
                modifier = Modifier.weight(1f),
                testTag = "crash_banner_dismiss_button"
            )
        }
    }
}
