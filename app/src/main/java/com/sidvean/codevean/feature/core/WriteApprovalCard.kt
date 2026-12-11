package com.sidvean.codevean.feature.core

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics

/**
 * Explicit Write approval gate card (completely separate from Execute approval).
 * Supports both the compact 91dp preview card (Screen 06) and the expanded inline Unified
 * diff approval card with Accept / Reject / Edit + "Explain this change" (Screen 07).
 */
@Composable
fun WriteApprovalCard(
    data: WriteApprovalData,
    onToggleInlineExpand: () -> Unit,
    onOpenFullReview: () -> Unit,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onExplainInLearnMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val cardShape = RoundedCornerShape(10.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = codeveanQuickSpring()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!data.isExpandedInline && data.status == WriteGateStatus.PENDING) {
            // Compact 91dp Write approval needed card (Screen 06)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 91.dp)
                    .clip(cardShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, cardShape)
                    .clickable(role = Role.Button, onClick = onToggleInlineExpand)
                    .padding(horizontal = 14.dp, vertical = 14.dp)
                    .testTag("write_approval_compact_${data.id}"),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.core_write_approval_needed),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${data.fileName} · ${data.shortSummary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.core_review_edit),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onToggleInlineExpand)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag("write_approval_review_btn_${data.id}")
                    )
                }
            }
        } else {
            // Expanded inline Unified diff approval card (Screen 07)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 191.dp)
                    .clip(cardShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, cardShape)
                    .padding(14.dp)
                    .testTag("write_approval_expanded_${data.id}")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.core_write_approval_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        when (data.status) {
                            WriteGateStatus.ACCEPTED -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = colors.success,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.core_gate_applied),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.success
                                    )
                                }
                            }
                            WriteGateStatus.REJECTED -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = null,
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.core_gate_rejected),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.textMuted
                                    )
                                }
                            }
                            WriteGateStatus.CONFLICT -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(colors.redDot)
                                    )
                                    Text(
                                        text = stringResource(R.string.core_gate_conflict),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.error
                                    )
                                }
                            }
                            WriteGateStatus.PENDING -> {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.core_diff_unified),
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textPrimary,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button, onClick = onOpenFullReview)
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                            .testTag("write_approval_unified_btn_${data.id}")
                                    )
                                    Text(
                                        text = "Collapse",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.textMuted,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button, onClick = onToggleInlineExpand)
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                            .testTag("write_approval_collapse_btn_${data.id}")
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "${data.fileName}  ·  ${data.hunkLabel}",
                    style = TextStyle(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 11.5.sp,
                        color = colors.textMuted
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(10.dp))
                HairlineDivider()
                Spacer(modifier = Modifier.height(10.dp))

                // Unified diff hunk preview (bounded height so large diffs don't blow out chat scroll)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    data.unifiedLines.forEach { diffLine ->
                        val prefix = when (diffLine.kind) {
                            DiffLineKind.ADDED -> "+ "
                            DiffLineKind.REMOVED -> "- "
                            DiffLineKind.CONTEXT -> "  "
                        }
                        val lineColor = when (diffLine.kind) {
                            DiffLineKind.ADDED -> colors.success
                            DiffLineKind.REMOVED -> colors.error
                            DiffLineKind.CONTEXT -> colors.textPrimary
                        }
                        Text(
                            text = "$prefix${diffLine.text}",
                            style = TextStyle(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = lineColor
                            )
                        )
                    }
                }

                if (data.status == WriteGateStatus.CONFLICT && !data.conflictMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    val conflictShape = RoundedCornerShape(8.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(conflictShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.error.copy(alpha = 0.45f), conflictShape)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("write_gate_conflict_notice_${data.id}"),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 5.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.redDot)
                        )
                        Text(
                            text = data.conflictMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary
                        )
                    }
                }

                if (data.status == WriteGateStatus.PENDING) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                haptics.gateApproved()
                                onAccept()
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primaryButtonBg,
                                contentColor = colors.primaryButtonContent
                            ),
                            elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1.15f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("write_gate_accept_${data.id}")
                        ) {
                            Text(
                                text = stringResource(R.string.core_action_accept),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                haptics.gateRejected()
                                onReject()
                            },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.hairline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = colors.canvas,
                                contentColor = colors.textPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("write_gate_reject_${data.id}")
                        ) {
                            Text(
                                text = stringResource(R.string.core_action_reject),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = onOpenFullReview,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.hairline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = colors.canvas,
                                contentColor = colors.textPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(0.95f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("write_gate_edit_${data.id}")
                        ) {
                            Text(
                                text = stringResource(R.string.core_action_edit),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // "Explain this change" link underneath expanded diff (Screen 07)
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onExplainInLearnMode)
                    .padding(horizontal = 6.dp, vertical = 8.dp)
                    .testTag("write_gate_explain_${data.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = CodeveanIcons.CoreSparkle,
                    contentDescription = null,
                    tint = colors.textPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.core_explain_this_change),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary
                )
            }
        }
    }
}
