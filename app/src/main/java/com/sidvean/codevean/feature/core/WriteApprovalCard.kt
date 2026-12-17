package com.sidvean.codevean.feature.core

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanColors
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics

internal val DIFF_ADDED_ROW_BG = Color(0x1822C55E)
internal val DIFF_REMOVED_ROW_BG = Color(0x1CEF4444)
internal const val NO_LIGATURES_FEATURE_SETTINGS = "liga 0, calt 0"
private const val MAX_INLINE_DIFF_LINES = 80

internal fun corePlushCardShape(colors: CodeveanColors): RoundedCornerShape =
    if (colors.isPaperTheme) RoundedCornerShape(8.dp) else RoundedCornerShape(18.dp)

/**
 * Flagship Write approval & applied diff card inspired by Cursor / Claude Code / GitHub Mobile.
 * - Soft rounded shape (`18.dp` in OLED, `8.dp` in Paper).
 * - Stays attached cleanly once applied, defaulting to a compact collapsed card that expands on tap.
 * - Preserves Accept / Reject / Review / Open in Weave / Learn Mode callbacks across themes.
 */
@Composable
fun WriteApprovalCard(
    data: WriteApprovalData,
    onToggleInlineExpand: () -> Unit,
    onOpenFullReview: () -> Unit,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onExplainInLearnMode: () -> Unit,
    onOpenInWeave: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val cardShape = corePlushCardShape(colors)

    val addedCount = remember(data.unifiedLines) {
        data.unifiedLines.count { it.kind == DiffLineKind.ADDED }
    }
    val removedCount = remember(data.unifiedLines) {
        data.unifiedLines.count { it.kind == DiffLineKind.REMOVED }
    }

    // Applied / rejected cards default to compact collapsed pill and expand smoothly on tap;
    // conflicts default expanded so the user immediately sees why an edit conflicted.
    var isResolvedDiffExpanded by rememberSaveable(data.id, data.status) {
        mutableStateOf(data.status == WriteGateStatus.CONFLICT)
    }

    val isPending = data.status == WriteGateStatus.PENDING
    val isDiffVisible = if (isPending) data.isExpandedInline else isResolvedDiffExpanded
    val chevronRotation by animateFloatAsState(
        targetValue = if (isDiffVisible) 180f else 0f,
        label = "write_card_chevron_rotation"
    )

    val handleHeaderToggle: () -> Unit = {
        haptics.navTick()
        if (isPending) {
            onToggleInlineExpand()
        } else {
            isResolvedDiffExpanded = !isResolvedDiffExpanded
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = codeveanQuickSpring())
            .clip(cardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, cardShape)
            .testTag(
                if (!data.isExpandedInline && isPending) {
                    "write_approval_compact_${data.id}"
                } else {
                    "write_approval_expanded_${data.id}"
                }
            )
    ) {
        // 1. Flagship Header Row: file icon + bold filename + +N/-N badges | status pill + chevron
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clickable(role = Role.Button, onClick = handleHeaderToggle)
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .testTag("write_approval_header_${data.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Description,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = data.fileName,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (addedCount > 0 || removedCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (addedCount > 0) {
                            Text(
                                text = "+$addedCount",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                                ),
                                color = colors.success,
                                maxLines = 1
                            )
                        }
                        if (removedCount > 0) {
                            Text(
                                text = "-$removedCount",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                                ),
                                color = colors.error,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WriteStatusPill(status = data.status)
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(
                        if (isDiffVisible) R.string.core_diff_collapse_cd else R.string.core_diff_expand_cd
                    ),
                    tint = colors.textMuted,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(chevronRotation)
                        .testTag("write_approval_collapse_btn_${data.id}")
                )
            }
        }

        // Compact 1-line summary when Pending & folded
        if (isPending && !isDiffVisible && data.shortSummary.isNotBlank()) {
            Text(
                text = data.shortSummary,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 10.dp)
            )
        }

        // 2. Flagship Diff Body (syntax-highlighted, no ligatures, tinted +/- rows, slim gutter)
        if (isDiffVisible && data.unifiedLines.isNotEmpty()) {
            HairlineDivider()
            WriteDiffLinesView(
                unifiedLines = data.unifiedLines,
                fileName = data.fileName,
                maxHeight = 264.dp,
                onOpenFullReview = onOpenFullReview
            )
        }

        // 3. Conflict Notice (if applicable)
        if (data.status == WriteGateStatus.CONFLICT && !data.conflictMessage.isNullOrBlank()) {
            HairlineDivider()
            val conflictShape = RoundedCornerShape(10.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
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

        // 4. Explicit Accept / Reject gate buttons when Pending & expanded
        if (isPending && isDiffVisible) {
            HairlineDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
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
                        .defaultMinSize(minHeight = 44.dp)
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
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("write_gate_reject_${data.id}")
                ) {
                    Text(
                        text = stringResource(R.string.core_action_reject),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 5. Unified Card Footer: shown when pending OR when expanded (keeps applied collapsed pill ultra-compact)
        if (isPending || isDiffVisible) {
            HairlineDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                WriteFooterActionChip(
                    label = stringResource(R.string.core_explain_this_change),
                    leadingIcon = {
                        Icon(
                            imageVector = CodeveanIcons.CoreHex,
                            contentDescription = null,
                            tint = colors.redDot,
                            modifier = Modifier.size(14.dp)
                        )
                    },
                    onClick = onExplainInLearnMode,
                    testTag = "write_gate_explain_${data.id}"
                )

                val isApplied = data.status == WriteGateStatus.ACCEPTED
                WriteFooterActionChip(
                    label = stringResource(
                        when {
                            isApplied && onOpenInWeave != null -> R.string.core_action_open_in_weave
                            isApplied -> R.string.core_action_open_file
                            else -> R.string.core_action_review_diff
                        }
                    ),
                    onClick = when {
                        isPending && !isDiffVisible -> onToggleInlineExpand
                        isApplied && onOpenInWeave != null -> onOpenInWeave
                        else -> onOpenFullReview
                    },
                    testTag = if (isPending && !isDiffVisible) {
                        "write_approval_review_btn_${data.id}"
                    } else {
                        "write_gate_edit_${data.id}"
                    }
                )
            }
        }
    }
}

/**
 * Shared flagship diff code renderer used by both [WriteApprovalCard] and tappable
 * [AgentTraceStep.ProposedEdit] rows inside `AgentTraceCard`.
 */
@Composable
internal fun WriteDiffLinesView(
    unifiedLines: List<DiffLine>,
    fileName: String,
    maxHeight: Dp = 240.dp,
    onOpenFullReview: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val fileLanguage = remember(fileName) {
        fileName.substringAfterLast('.', "").lowercase()
    }
    val isTruncated = unifiedLines.size > MAX_INLINE_DIFF_LINES
    val visibleLines = remember(unifiedLines) {
        if (unifiedLines.size > MAX_INLINE_DIFF_LINES) {
            unifiedLines.take(MAX_INLINE_DIFF_LINES)
        } else {
            unifiedLines
        }
    }
    val maxLineChars = remember(visibleLines) {
        visibleLines.maxOfOrNull { it.text.length } ?: 0
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas.copy(alpha = 0.55f))
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val minDiffWidth = maxWidth
            val precomputedContentWidth = remember(minDiffWidth, maxLineChars) {
                val estimatedWidth = 80.dp + (maxLineChars * 7.8f).dp
                maxOf(minDiffWidth, estimatedWidth)
            }
            val resolvedHeight = remember(visibleLines.size, maxHeight) {
                val estimatedHeight = (visibleLines.size * 24 + 12).dp
                minOf(maxHeight, estimatedHeight).coerceAtLeast(36.dp)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(resolvedHeight)
                    .horizontalScroll(rememberScrollState())
            ) {
                LazyColumn(
                    modifier = Modifier
                        .width(precomputedContentWidth)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(vertical = 6.dp)
                ) {
                    itemsIndexed(
                        items = visibleLines,
                        key = { index, line ->
                            "${index}_${line.kind.name}_${line.oldLineNumber ?: -1}_${line.newLineNumber ?: -1}"
                        }
                    ) { index, diffLine ->
                        DiffCodeRow(
                            diffLine = diffLine,
                            fallbackLineNumber = index + 1,
                            fileLanguage = fileLanguage
                        )
                    }
                }
            }
        }

        if (isTruncated) {
            HairlineDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .let { base ->
                        if (onOpenFullReview != null) {
                            base
                                .defaultMinSize(minHeight = 42.dp)
                                .clickable(role = Role.Button, onClick = onOpenFullReview)
                                .testTag("write_diff_view_all_button")
                        } else {
                            base
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = if (onOpenFullReview != null) {
                        "View all ${unifiedLines.size} lines in Review"
                    } else {
                        "Showing first $MAX_INLINE_DIFF_LINES of ${unifiedLines.size} lines"
                    },
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = if (onOpenFullReview != null) colors.accent else colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun WriteStatusPill(status: WriteGateStatus) {
    val colors = LocalCodeveanColors.current
    val pillShape = RoundedCornerShape(999.dp)

    val containerColor: Color
    val borderColor: Color
    val contentColor: Color
    val label: String

    when (status) {
        WriteGateStatus.ACCEPTED -> {
            containerColor = colors.success.copy(alpha = 0.13f)
            borderColor = colors.success.copy(alpha = 0.28f)
            contentColor = colors.success
            label = stringResource(R.string.core_gate_applied)
        }
        WriteGateStatus.PENDING -> {
            containerColor = colors.accent.copy(alpha = 0.12f)
            borderColor = colors.accent.copy(alpha = 0.28f)
            contentColor = colors.accent
            label = stringResource(R.string.core_gate_pending)
        }
        WriteGateStatus.REJECTED -> {
            containerColor = colors.canvas
            borderColor = colors.hairline
            contentColor = colors.textMuted
            label = stringResource(R.string.core_gate_rejected)
        }
        WriteGateStatus.CONFLICT -> {
            containerColor = colors.error.copy(alpha = 0.13f)
            borderColor = colors.error.copy(alpha = 0.30f)
            contentColor = colors.error
            label = stringResource(R.string.core_gate_conflict)
        }
    }

    Row(
        modifier = Modifier
            .clip(pillShape)
            .background(containerColor)
            .border(1.dp, borderColor, pillShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        when (status) {
            WriteGateStatus.ACCEPTED -> Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(12.dp)
            )
            WriteGateStatus.REJECTED -> Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(12.dp)
            )
            WriteGateStatus.CONFLICT, WriteGateStatus.PENDING -> Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(contentColor)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            ),
            color = contentColor,
            maxLines = 1
        )
    }
}

@Composable
private fun DiffCodeRow(
    diffLine: DiffLine,
    fallbackLineNumber: Int,
    fileLanguage: String
) {
    val colors = LocalCodeveanColors.current
    val rowBg = when (diffLine.kind) {
        DiffLineKind.ADDED -> DIFF_ADDED_ROW_BG
        DiffLineKind.REMOVED -> DIFF_REMOVED_ROW_BG
        DiffLineKind.CONTEXT -> Color.Transparent
    }
    val signChar = when (diffLine.kind) {
        DiffLineKind.ADDED -> "+"
        DiffLineKind.REMOVED -> "-"
        DiffLineKind.CONTEXT -> " "
    }
    val signColor = when (diffLine.kind) {
        DiffLineKind.ADDED -> colors.success
        DiffLineKind.REMOVED -> colors.error
        DiffLineKind.CONTEXT -> colors.textDim
    }
    val lineNum = when (diffLine.kind) {
        DiffLineKind.REMOVED -> diffLine.oldLineNumber ?: diffLine.newLineNumber ?: fallbackLineNumber
        DiffLineKind.ADDED, DiffLineKind.CONTEXT -> diffLine.newLineNumber ?: diffLine.oldLineNumber ?: fallbackLineNumber
    }
    val highlightedText = remember(diffLine.text, colors, fileLanguage) {
        highlightCodeSnippet(
            code = diffLine.text,
            colors = colors,
            language = fileLanguage
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .padding(start = 6.dp, end = 12.dp, top = 1.5.dp, bottom = 1.5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = lineNum.toString(),
            style = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.End,
                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
            ),
            color = colors.textMuted.copy(alpha = 0.65f),
            maxLines = 1,
            modifier = Modifier.width(30.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = signChar,
            style = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.5.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
            ),
            color = signColor,
            maxLines = 1,
            modifier = Modifier.width(12.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = highlightedText,
            style = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                color = colors.textPrimary,
                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
            ),
            maxLines = 1,
            softWrap = false,
            modifier = if (diffLine.kind == DiffLineKind.REMOVED) {
                Modifier.alpha(0.84f)
            } else {
                Modifier
            }
        )
    }
}

@Composable
internal fun WriteFooterActionChip(
    label: String,
    onClick: () -> Unit,
    testTag: String,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val colors = LocalCodeveanColors.current
    val chipShape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .defaultMinSize(minHeight = 38.dp)
            .clip(chipShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (leadingIcon != null) {
            leadingIcon()
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            ),
            color = colors.textSecondary,
            maxLines = 1
        )
    }
}
