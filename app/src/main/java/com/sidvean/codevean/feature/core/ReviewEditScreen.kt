package com.sidvean.codevean.feature.core

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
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

/**
 * Adaptive Diff Review screen (Screens 07 & 14).
 * - Portrait (< 600dp): Unified diff view with Accept, Reject, Edit, and Explain in Learn mode.
 * - Landscape / Expanded (>= 600dp): Full-screen 50/50 Side-by-Side Before/Proposed diff pane
 *   with a 44dp wide toolbar matching Screen 14.
 */
@Composable
fun ReviewEditScreen(
    writeApproval: WriteApprovalData?,
    sideBySideOverride: Boolean?,
    onToggleDiffLayout: (currentlySideBySide: Boolean) -> Unit,
    onNavigateBack: () -> Unit,
    onAccept: (editedLines: List<String>?) -> Unit,
    onReject: () -> Unit,
    onExplainInLearnMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    var isEditingProposed by rememberSaveable(writeApproval?.id) { mutableStateOf(false) }
    val initialProposedText = remember(writeApproval?.id) {
        writeApproval?.proposedContent?.ifEmpty {
            writeApproval.proposedLines.joinToString("\n")
        }.orEmpty()
    }
    var editableProposedText by rememberSaveable(writeApproval?.id) {
        mutableStateOf(initialProposedText)
    }
    val liveDiff = remember(
        writeApproval?.id,
        writeApproval?.originalContent,
        initialProposedText,
        editableProposedText
    ) {
        if (writeApproval == null || editableProposedText == initialProposedText) {
            null
        } else {
            UnifiedDiffEngine.generateDiff(writeApproval.originalContent, editableProposedText)
        }
    }
    val effectiveBeforeLines = liveDiff?.beforeLines ?: writeApproval?.beforeLines.orEmpty()
    val effectiveProposedLines = liveDiff?.proposedLines ?: writeApproval?.proposedLines.orEmpty()
    val effectiveUnifiedLines = liveDiff?.unifiedLines ?: writeApproval?.unifiedLines.orEmpty()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .navigationBarsPadding()
            .imePadding()
    ) {
        val isWideViewport = maxWidth >= 600.dp
        val showSideBySide = sideBySideOverride ?: isWideViewport

        Column(modifier = Modifier.fillMaxSize()) {
            // 44dp adaptive toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("review_edit_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.core_back_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Text(
                    text = stringResource(R.string.core_review_edit),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.weight(1f))

                if (writeApproval != null && isWideViewport) {
                    Text(
                        text = "${writeApproval.fileName}  ·  ${writeApproval.hunkLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.surface)
                        .border(1.dp, colors.hairline, CircleShape)
                        .clickable(role = Role.Button) { onToggleDiffLayout(showSideBySide) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("review_edit_layout_toggle")
                ) {
                    Text(
                        text = if (showSideBySide) {
                            stringResource(R.string.core_diff_side_by_side)
                        } else {
                            stringResource(R.string.core_diff_unified)
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))
            }

            if (writeApproval == null) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.core_review_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted
                    )
                }
            } else {
                if (!isWideViewport) {
                    Text(
                        text = "${writeApproval.filePath}  ·  ${writeApproval.hunkLabel}",
                        style = TextStyle(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 11.5.sp,
                            color = colors.textMuted
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                val isPending = writeApproval.status == WriteGateStatus.PENDING
                // Main Diff Container (#141414 with 1dp hairline border)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surface)
                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                ) {
                    if (isEditingProposed && isPending) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(14.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.core_diff_edit_proposed_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.codeBlue
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            HairlineDivider()
                            Spacer(modifier = Modifier.height(10.dp))
                            BasicTextField(
                                value = editableProposedText,
                                onValueChange = { editableProposedText = it },
                                textStyle = TextStyle(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 13.sp,
                                    lineHeight = 20.sp,
                                    color = colors.textPrimary
                                ),
                                cursorBrush = SolidColor(colors.redDot),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .testTag("review_edit_proposed_input")
                            )
                        }
                    } else if (showSideBySide) {
                        // 50/50 Side-by-Side BEFORE | PROPOSED pane with synchronized vertical scrolling (Screen 14)
                        val sideBySideVerticalScroll = rememberScrollState()
                        val hasAlignedKinds = effectiveUnifiedLines.size == effectiveBeforeLines.size &&
                            effectiveUnifiedLines.size == effectiveProposedLines.size
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            // BEFORE column
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(14.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.core_diff_before_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                HairlineDivider()
                                Spacer(modifier = Modifier.height(10.dp))
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(sideBySideVerticalScroll)
                                        .horizontalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    effectiveBeforeLines.forEachIndexed { idx, line ->
                                        val kind = if (hasAlignedKinds) effectiveUnifiedLines[idx].kind else null
                                        val prefix = if (kind == DiffLineKind.REMOVED) "- " else ""
                                        val lineColor = when (kind) {
                                            DiffLineKind.REMOVED -> colors.error
                                            else -> colors.textMuted
                                        }
                                        Text(
                                            text = if (line.isEmpty() && prefix.isEmpty()) " " else "$prefix$line",
                                            style = TextStyle(
                                                fontFamily = RobotoMonoFontFamily,
                                                fontSize = 12.5.sp,
                                                lineHeight = 20.sp,
                                                color = lineColor
                                            )
                                        )
                                    }
                                }
                            }

                            // Center 1dp vertical hairline
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width(1.dp)
                                    .background(colors.hairline)
                            )

                            // PROPOSED column (renders actual proposedLines, never removed - lines)
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(14.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.core_diff_proposed_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                HairlineDivider()
                                Spacer(modifier = Modifier.height(10.dp))
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(sideBySideVerticalScroll)
                                        .horizontalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    effectiveProposedLines.forEachIndexed { idx, line ->
                                        val kind = if (hasAlignedKinds) effectiveUnifiedLines[idx].kind else null
                                        val prefix = if (kind == DiffLineKind.ADDED) "+ " else ""
                                        val lineColor = when (kind) {
                                            DiffLineKind.ADDED -> colors.success
                                            else -> colors.textPrimary
                                        }
                                        Text(
                                            text = if (line.isEmpty() && prefix.isEmpty()) " " else "$prefix$line",
                                            style = TextStyle(
                                                fontFamily = RobotoMonoFontFamily,
                                                fontSize = 12.5.sp,
                                                lineHeight = 20.sp,
                                                color = lineColor
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        // Portrait Unified diff list
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(14.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.core_diff_unified).uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            HairlineDivider()
                            Spacer(modifier = Modifier.height(10.dp))
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState())
                                    .horizontalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                effectiveUnifiedLines.forEach { diffLine ->
                                    val lineNum = (diffLine.newLineNumber ?: diffLine.oldLineNumber)?.toString()?.padStart(2, ' ') ?: "  "
                                    val prefix = when (diffLine.kind) {
                                        DiffLineKind.ADDED -> "+"
                                        DiffLineKind.REMOVED -> "-"
                                        DiffLineKind.CONTEXT -> " "
                                    }
                                    val color = when (diffLine.kind) {
                                        DiffLineKind.ADDED -> colors.success
                                        DiffLineKind.REMOVED -> colors.error
                                        DiffLineKind.CONTEXT -> colors.textPrimary
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text(
                                            text = lineNum,
                                            style = TextStyle(
                                                fontFamily = RobotoMonoFontFamily,
                                                fontSize = 12.sp,
                                                lineHeight = 20.sp,
                                                color = colors.textDim
                                            )
                                        )
                                        Text(
                                            text = "$prefix ${diffLine.text}",
                                            style = TextStyle(
                                                fontFamily = RobotoMonoFontFamily,
                                                fontSize = 12.5.sp,
                                                lineHeight = 20.sp,
                                                color = color
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Bottom action bar inside diff panel (matching Screen 14)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isPending) {
                            Button(
                                onClick = {
                                    val edited = if (isEditingProposed || editableProposedText != initialProposedText) {
                                        editableProposedText.split("\n")
                                    } else {
                                        null
                                    }
                                    onAccept(edited)
                                },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.primaryButtonBg,
                                    contentColor = colors.primaryButtonContent
                                ),
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp),
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("review_edit_accept_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.core_action_accept),
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }

                            OutlinedButton(
                                onClick = onReject,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, colors.hairline),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colors.canvas,
                                    contentColor = colors.textPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("review_edit_reject_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.core_action_reject),
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }

                            OutlinedButton(
                                onClick = { isEditingProposed = !isEditingProposed },
                                shape = CircleShape,
                                border = BorderStroke(
                                    1.dp,
                                    if (isEditingProposed) colors.textPrimary else colors.hairline
                                ),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (isEditingProposed) colors.surfaceElevated else colors.canvas,
                                    contentColor = colors.textPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("review_edit_toggle_edit_button")
                            ) {
                                Text(
                                    text = if (isEditingProposed) {
                                        stringResource(R.string.core_action_preview)
                                    } else {
                                        stringResource(R.string.core_action_edit)
                                    },
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        } else {
                            val badgeLabel = when (writeApproval.status) {
                                WriteGateStatus.ACCEPTED -> if (writeApproval.id.startsWith("git_diff_")) {
                                    "Read-only diff preview"
                                } else {
                                    "Read-only · Accepted"
                                }
                                WriteGateStatus.REJECTED -> "Read-only · Rejected"
                                WriteGateStatus.CONFLICT -> "Read-only · Conflict"
                                WriteGateStatus.PENDING -> "Read-only"
                            }
                            val badgeColor = when (writeApproval.status) {
                                WriteGateStatus.ACCEPTED -> colors.success
                                WriteGateStatus.REJECTED, WriteGateStatus.CONFLICT -> colors.error
                                WriteGateStatus.PENDING -> colors.textMuted
                            }
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(colors.canvas)
                                    .border(1.dp, badgeColor.copy(alpha = 0.45f), CircleShape)
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                                    .testTag("review_edit_readonly_badge")
                            ) {
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = badgeColor
                                )
                            }
                        }

                        if (isWideViewport) {
                            Spacer(modifier = Modifier.weight(1f))
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button, onClick = onExplainInLearnMode)
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .testTag("review_edit_explain_button"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = CodeveanIcons.CoreSparkle,
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(R.string.core_explain_in_learn_mode),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.textPrimary
                                )
                            }
                        }
                    }
                }

                if (!isWideViewport) {
                    Row(
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClick = onExplainInLearnMode)
                            .padding(horizontal = 4.dp, vertical = 8.dp)
                            .testTag("review_edit_explain_button"),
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
                            text = stringResource(R.string.core_explain_in_learn_mode),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary
                        )
                    }
                }
            }
        }
    }
}
