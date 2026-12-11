package com.sidvean.codevean.feature.core

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics

/**
 * Explicit Execute approval gate card for shell/build commands (Screen 08).
 * Strictly isolated from Write approval gates; shows monospace command preview,
 * local workspace safety scope, and Deny / Allow for session / Run once actions.
 */
@Composable
fun ExecuteApprovalCard(
    data: ExecuteApprovalData,
    onDeny: () -> Unit,
    onAllowForSession: () -> Unit,
    onRunOnce: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val cardShape = RoundedCornerShape(10.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 167.dp)
            .clip(cardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, cardShape)
            .animateContentSize(animationSpec = codeveanQuickSpring())
            .padding(14.dp)
            .testTag("execute_approval_card_${data.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.core_execute_approval_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary
            )

            when (data.status) {
                ExecuteGateStatus.PENDING -> Unit
                ExecuteGateStatus.RUNNING -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = colors.textPrimary
                    )
                }
                ExecuteGateStatus.RAN_ONCE, ExecuteGateStatus.ALLOWED_FOR_SESSION -> {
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
                            text = if (data.status == ExecuteGateStatus.ALLOWED_FOR_SESSION) {
                                stringResource(R.string.core_exec_status_session)
                            } else {
                                stringResource(R.string.core_exec_status_done)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.success
                        )
                    }
                }
                ExecuteGateStatus.DENIED -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = stringResource(R.string.core_exec_status_denied),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.error
                        )
                    }
                }
                ExecuteGateStatus.FAILED -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = stringResource(R.string.core_exec_status_failed),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.error
                        )
                    }
                }
                ExecuteGateStatus.PERMISSION_REQUIRED -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = colors.redDot,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = stringResource(R.string.core_exec_status_permission_required),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.redDot
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Monospace shell command preview (full command visible & scrollable before execution)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 180.dp)
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
        ) {
            Text(
                text = data.command,
                style = TextStyle(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = colors.textPrimary
                )
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = data.safetyNote,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted
        )

        if (data.status == ExecuteGateStatus.PENDING) {
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        haptics.gateRejected()
                        onDeny()
                    },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, colors.hairline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.canvas,
                        contentColor = colors.textPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(0.85f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("execute_gate_deny_${data.id}")
                ) {
                    Text(
                        text = stringResource(R.string.core_action_deny),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = {
                        haptics.gateApproved()
                        onAllowForSession()
                    },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, colors.hairline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.canvas,
                        contentColor = colors.textPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("execute_gate_allow_session_${data.id}")
                ) {
                    Text(
                        text = stringResource(R.string.core_action_allow_session),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = {
                        haptics.gateApproved()
                        onRunOnce()
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primaryButtonBg,
                        contentColor = colors.primaryButtonContent
                    ),
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1.0f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("execute_gate_run_once_${data.id}")
                ) {
                    Text(
                        text = stringResource(R.string.core_action_run_once),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else if (!data.commandOutput.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            HairlineDivider()
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.canvas)
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp)
            ) {
                Text(
                    text = data.commandOutput,
                    style = TextStyle(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        color = when (data.status) {
                            ExecuteGateStatus.DENIED -> colors.textMuted
                            ExecuteGateStatus.FAILED -> colors.error
                            ExecuteGateStatus.PERMISSION_REQUIRED -> colors.redDot
                            else -> colors.textSecondary
                        }
                    )
                )
            }
        }
    }
}
