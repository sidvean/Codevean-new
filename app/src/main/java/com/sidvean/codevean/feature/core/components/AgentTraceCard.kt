package com.sidvean.codevean.feature.core.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalReducedMotion
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.feature.core.AgentTraceStep
import com.sidvean.codevean.feature.core.CorePlanStep
import com.sidvean.codevean.feature.core.DIFF_REMOVED_ROW_BG
import com.sidvean.codevean.feature.core.NO_LIGATURES_FEATURE_SETTINGS
import com.sidvean.codevean.feature.core.PlanStepStatus
import com.sidvean.codevean.feature.core.WriteApprovalData
import com.sidvean.codevean.feature.core.WriteDiffLinesView
import com.sidvean.codevean.feature.core.WriteFooterActionChip
import com.sidvean.codevean.feature.core.corePlushCardShape
import kotlinx.coroutines.delay

internal fun formatThinkingSeconds(durationMs: Long): String {
    val secs = ((durationMs.coerceAtLeast(0L) + 500L) / 1000L).coerceAtLeast(1L)
    return "${secs}s"
}

internal fun formatWorkedDuration(durationMs: Long): String {
    val totalSecs = ((durationMs.coerceAtLeast(0L) + 500L) / 1000L).coerceAtLeast(1L)
    if (totalSecs < 60L) {
        return "${totalSecs}s"
    }
    val mins = totalSecs / 60L
    val remSecs = totalSecs % 60L
    return "${mins}m ${remSecs}s"
}

private fun extractLiveThoughtHeadline(thoughtText: String): String {
    val lastLine = thoughtText
        .lineSequence()
        .map { it.trim() }
        .lastOrNull { it.isNotEmpty() }
        ?: return ""
    return lastLine
        .replace(Regex("^[-*#>]+\\s*"), "")
        .replace("**", "")
        .replace("__", "")
        .replace("`", "")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(72)
}

/**
 * AI-Studio-inspired live Thinking & grouped Agent Activity Trace card.
 * - Soft rounded shape (`18.dp` in OLED, `8.dp` in Paper).
 * - Smooth collapsible Thinking accordion with live animated headline while streaming
 *   and auto-collapse when reasoning finishes.
 * - Cleanly separates Memory pills, Read/Run activity timeline (collapsible summary pill),
 *   Edited/Created files (smoothly animated inline diff preview + Open in Weave / Explain),
 *   and Deleted files (crimson trash icon + red-tinted filename badge).
 */
@Composable
internal fun AgentTraceCard(
    messageId: String,
    thoughtText: String,
    thinkingDurationMs: Long,
    isThinking: Boolean,
    isStreaming: Boolean = false,
    workedDurationMs: Long = 0L,
    turnStartedAtMs: Long = 0L,
    traceSteps: List<AgentTraceStep>,
    attachedWriteApproval: WriteApprovalData? = null,
    onOpenFileInWeave: (String) -> Unit = {},
    onExplainInLearnMode: (String) -> Unit = {},
    onExplainPath: (String) -> Unit = {}
) {
    val colors = LocalCodeveanColors.current
    val reducedMotion = LocalReducedMotion.current
    val shape = corePlushCardShape(colors)
    val hasThought = thoughtText.isNotBlank()
    var isExpanded by rememberSaveable(messageId) { mutableStateOf(false) }
    var wasThinking by rememberSaveable(messageId) { mutableStateOf(isThinking) }
    var isActivityExpanded by rememberSaveable("${messageId}_activity") { mutableStateOf(false) }

    var liveWorkedMs by remember(messageId, workedDurationMs, turnStartedAtMs) {
        mutableLongStateOf(
            if (isStreaming && turnStartedAtMs > 0L) {
                (System.currentTimeMillis() - turnStartedAtMs).coerceAtLeast(0L)
            } else {
                workedDurationMs
            }
        )
    }
    LaunchedEffect(isStreaming, turnStartedAtMs, workedDurationMs) {
        if (isStreaming) {
            val baseStart = if (turnStartedAtMs > 0L) turnStartedAtMs else System.currentTimeMillis()
            while (true) {
                liveWorkedMs = (System.currentTimeMillis() - baseStart).coerceAtLeast(0L)
                delay(500L)
            }
        } else {
            liveWorkedMs = workedDurationMs
        }
    }
    val workedLabel = when {
        isStreaming && liveWorkedMs >= 1_000L ->
            stringResource(R.string.core_working_live_label, formatWorkedDuration(liveWorkedMs))
        isStreaming && turnStartedAtMs > 0L ->
            stringResource(R.string.core_working_initial_label)
        workedDurationMs >= 1_000L ->
            stringResource(R.string.core_worked_for_label, formatWorkedDuration(workedDurationMs))
        else -> null
    }

    // Auto-collapse smoothly only when reasoning transitions from active -> finished
    LaunchedEffect(isThinking) {
        if (wasThinking && !isThinking) {
            isExpanded = false
        }
        wasThinking = isThinking
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "trace_chevron_rotation"
    )
    val activityChevronRotation by animateFloatAsState(
        targetValue = if (isActivityExpanded) 180f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "trace_activity_chevron_rotation"
    )

    val memorySteps = remember(traceSteps) {
        traceSteps.filterIsInstance<AgentTraceStep.MemoryUpdated>()
    }
    val deletedSteps = remember(traceSteps) {
        traceSteps.filterIsInstance<AgentTraceStep.FileOperation>().filter { isDeletedFileOperation(it) }
    }
    val editedFileSteps = remember(traceSteps) {
        traceSteps.filterIsInstance<AgentTraceStep.ProposedEdit>()
    }
    val createdOrRenamedOps = remember(traceSteps) {
        traceSteps.filterIsInstance<AgentTraceStep.FileOperation>().filter { isCreatedOrRenamedFileOperation(it) }
    }
    val activitySteps = remember(traceSteps) {
        traceSteps.filter { step ->
            when (step) {
                is AgentTraceStep.ReadFile,
                is AgentTraceStep.ListFiles,
                is AgentTraceStep.SearchedFiles,
                is AgentTraceStep.ExecutedCommand -> true
                is AgentTraceStep.FileOperation ->
                    !isDeletedFileOperation(step) && !isCreatedOrRenamedFileOperation(step)
                is AgentTraceStep.ProposedEdit,
                is AgentTraceStep.MemoryUpdated -> false
            }
        }
    }

    val hasAnyChangesSection = editedFileSteps.isNotEmpty() || createdOrRenamedOps.isNotEmpty()
    val hasDeletedSection = deletedSteps.isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .animateContentSize(animationSpec = if (reducedMotion) snap() else codeveanQuickSpring())
            .testTag("agent_trace_card_$messageId")
    ) {
        var needsTopDivider = false

        if (!hasThought && workedLabel != null) {
            needsTopDivider = true
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp)
                    .testTag("agent_trace_worked_header_$messageId"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (isStreaming) colors.redDot else colors.textMuted)
                )
                Text(
                    text = workedLabel,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (hasThought) {
            needsTopDivider = true
            val formattedDuration = formatThinkingSeconds(thinkingDurationMs)
            val liveHeadline = remember(thoughtText, isThinking) {
                if (isThinking) extractLiveThoughtHeadline(thoughtText) else ""
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(role = Role.Button) { isExpanded = !isExpanded }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("agent_trace_thought_header_$messageId"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isThinking && !reducedMotion) {
                    val pulseTransition = rememberInfiniteTransition(label = "thinking_dot_pulse")
                    val pulseAlpha by pulseTransition.animateFloat(
                        initialValue = 0.35f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "thinking_dot_alpha"
                    )
                    val pulseScale by pulseTransition.animateFloat(
                        initialValue = 0.85f,
                        targetValue = 1.45f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "thinking_halo_scale"
                    )
                    val pulseColor by pulseTransition.animateColor(
                        initialValue = colors.redDot,
                        targetValue = colors.codeBlue,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "thinking_dot_color"
                    )
                    Box(
                        modifier = Modifier.size(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size((10f * pulseScale).dp)
                                .alpha(pulseAlpha * 0.25f)
                                .clip(CircleShape)
                                .background(pulseColor)
                        )
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .alpha(pulseAlpha)
                                .clip(CircleShape)
                                .background(pulseColor)
                        )
                    }
                } else if (isThinking) {
                    Box(
                        modifier = Modifier.size(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(11.dp)
                                .alpha(0.22f)
                                .clip(CircleShape)
                                .background(colors.redDot)
                        )
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(colors.redDot)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier.size(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.textMuted)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    AnimatedContent(
                        targetState = isThinking,
                        transitionSpec = {
                            if (reducedMotion) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                fadeIn(tween(180)).togetherWith(fadeOut(tween(140)))
                            }
                        },
                        label = "thinking_header_state"
                    ) { thinkingNow ->
                        Text(
                            text = if (thinkingNow) {
                                stringResource(R.string.core_thinking_live_label, formattedDuration)
                            } else {
                                stringResource(R.string.core_thought_for_label, formattedDuration)
                            },
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = if (thinkingNow) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    AnimatedVisibility(
                        visible = isThinking && liveHeadline.isNotBlank(),
                        enter = if (reducedMotion) EnterTransition.None else expandVertically(tween(180)) + fadeIn(tween(160)),
                        exit = if (reducedMotion) ExitTransition.None else shrinkVertically(tween(160)) + fadeOut(tween(120))
                    ) {
                        AnimatedContent(
                            targetState = liveHeadline,
                            transitionSpec = {
                                if (reducedMotion) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    (slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180)))
                                        .togetherWith(slideOutVertically(tween(140)) { -it / 2 } + fadeOut(tween(120)))
                                }
                            },
                            label = "thinking_live_headline"
                        ) { headline ->
                            Text(
                                text = headline,
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Normal
                                ),
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (workedLabel != null) {
                    Text(
                        text = workedLabel,
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Normal
                        ),
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("agent_trace_worked_header_$messageId")
                    )
                }

                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.core_trace_expand_cd),
                    tint = colors.textMuted,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(chevronRotation)
                )
            }

            val livePreview = remember(thoughtText, isThinking) {
                if (!isThinking) {
                    ""
                } else {
                    thoughtText
                        .trim()
                        .lines()
                        .filter { it.isNotBlank() }
                        .takeLast(2)
                        .joinToString("\n")
                }
            }

            AnimatedVisibility(
                visible = isThinking && !isExpanded && livePreview.isNotBlank(),
                enter = if (reducedMotion) EnterTransition.None else expandVertically(tween(200)) + fadeIn(tween(180)),
                exit = if (reducedMotion) ExitTransition.None else shrinkVertically(tween(180)) + fadeOut(tween(140))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(start = 18.dp, end = 14.dp, bottom = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(colors.redDot.copy(alpha = 0.45f))
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = livePreview,
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                        ),
                        color = colors.textMuted.copy(alpha = 0.82f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = if (reducedMotion) EnterTransition.None else expandVertically(tween(220)) + fadeIn(tween(200)),
                exit = if (reducedMotion) ExitTransition.None else shrinkVertically(tween(180)) + fadeOut(tween(150))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(start = 18.dp, end = 14.dp, bottom = 12.dp)
                        .testTag("agent_trace_thought_body_$messageId")
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(colors.hairlineStrong)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = thoughtText.trim(),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        ),
                        color = colors.textMuted,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Group 1: Memory update pills (subtle, low-profile)
        if (memorySteps.isNotEmpty()) {
            if (needsTopDivider) HairlineDivider()
            needsTopDivider = true
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                memorySteps.forEach { step ->
                    AgentTraceStepRow(step = step)
                }
            }
        }

        // Group 2: Read / Run activity collapsible summary pill + animated timeline
        if (activitySteps.isNotEmpty()) {
            if (needsTopDivider) HairlineDivider()
            needsTopDivider = true
            val summaryText = remember(activitySteps) { buildActivitySummaryLabel(activitySteps) }
            val allActivitySucceeded = remember(activitySteps) {
                activitySteps.all { step ->
                    when (step) {
                        is AgentTraceStep.ExecutedCommand -> step.success
                        is AgentTraceStep.FileOperation -> step.success
                        else -> true
                    }
                }
            }
            val summaryStatusTint by animateColorAsState(
                targetValue = if (allActivitySucceeded) colors.success else colors.error,
                animationSpec = if (reducedMotion) snap() else tween(durationMillis = 200),
                label = "trace_activity_status_tint"
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agent_trace_steps_$messageId")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(role = Role.Button) {
                            isActivityExpanded = !isActivityExpanded
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                        .testTag("agent_trace_activity_summary_$messageId"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(summaryStatusTint.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (allActivitySucceeded) Icons.Rounded.Check else Icons.Outlined.Close,
                            contentDescription = null,
                            tint = summaryStatusTint,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    AnimatedContent(
                        targetState = summaryText,
                        transitionSpec = {
                            if (reducedMotion) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                fadeIn(tween(160)).togetherWith(fadeOut(tween(120)))
                            }
                        },
                        modifier = Modifier.weight(1f),
                        label = "trace_activity_summary_text"
                    ) { label ->
                        Text(
                            text = label,
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(colors.chipShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.chipShape)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "${activitySteps.size}",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textMuted,
                            maxLines = 1
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.core_trace_expand_cd),
                        tint = colors.textMuted,
                        modifier = Modifier
                            .size(17.dp)
                            .rotate(activityChevronRotation)
                    )
                }

                AnimatedVisibility(
                    visible = isActivityExpanded,
                    enter = if (reducedMotion) EnterTransition.None else expandVertically(tween(220)) + fadeIn(tween(180)),
                    exit = if (reducedMotion) ExitTransition.None else shrinkVertically(tween(180)) + fadeOut(tween(140))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 14.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        activitySteps.forEach { step ->
                            AgentTraceStepRow(step = step)
                        }
                    }
                }
            }
        }

        // Group 3: Edited / Created files (tappable inline diff preview + Open in Weave / Explain)
        if (hasAnyChangesSection) {
            if (needsTopDivider) HairlineDivider()
            needsTopDivider = true
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agent_trace_edits_$messageId")
            ) {
                editedFileSteps.forEachIndexed { idx, editStep ->
                    if (idx > 0) {
                        HairlineDivider(modifier = Modifier.padding(horizontal = 14.dp))
                    }
                    val matchingApproval = attachedWriteApproval?.takeIf { gate ->
                        (editStep.writeGateId != null && gate.id == editStep.writeGateId) ||
                            gate.filePath.equals(editStep.path, ignoreCase = true) ||
                            gate.fileName.equals(editStep.path.substringAfterLast('/'), ignoreCase = true)
                    }
                    TraceEditedFileRow(
                        messageId = messageId,
                        index = idx,
                        step = editStep,
                        fallbackWriteApproval = matchingApproval,
                        onOpenFileInWeave = onOpenFileInWeave,
                        onExplainInLearnMode = onExplainInLearnMode,
                        onExplainPath = onExplainPath
                    )
                }
                createdOrRenamedOps.forEachIndexed { idx, op ->
                    if (editedFileSteps.isNotEmpty() || idx > 0) {
                        HairlineDivider(modifier = Modifier.padding(horizontal = 14.dp))
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 42.dp)
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = if (op.success) colors.success else colors.error,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = op.actionLabel,
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textSecondary,
                            maxLines = 1
                        )
                        Text(
                            text = op.path,
                            style = TextStyle(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 12.5.sp,
                                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                            ),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Group 4: Deleted files (distinct crimson trash icon + red-tinted filename badge)
        if (hasDeletedSection) {
            if (needsTopDivider) HairlineDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agent_trace_deletions_$messageId")
            ) {
                deletedSteps.forEachIndexed { idx, deletedOp ->
                    if (idx > 0) {
                        HairlineDivider(modifier = Modifier.padding(horizontal = 14.dp))
                    }
                    TraceDeletedFileRow(step = deletedOp)
                }
            }
        }
    }
}

private fun isDeletedFileOperation(op: AgentTraceStep.FileOperation): Boolean {
    val label = op.actionLabel.trim()
    return label.equals("Deleted", ignoreCase = true) ||
        (label.startsWith("Deleted ", ignoreCase = true) && !label.contains("issue", ignoreCase = true))
}

private fun isCreatedOrRenamedFileOperation(op: AgentTraceStep.FileOperation): Boolean {
    val label = op.actionLabel.trim()
    return label.equals("Created folder", ignoreCase = true) ||
        label.equals("Renamed", ignoreCase = true) ||
        label.equals("Workspace replace", ignoreCase = true)
}

internal fun buildActivitySummaryLabel(steps: List<AgentTraceStep>): String {
    val inspectedPaths = linkedSetOf<String>()
    var listCount = 0
    var searchCount = 0
    var cmdCount = 0
    var otherCount = 0

    fun normalizePathKey(raw: String): String =
        raw.trim().replace('\\', '/').removePrefix("./").trimStart('/').lowercase()

    steps.forEach { step ->
        when (step) {
            is AgentTraceStep.ReadFile -> {
                val key = normalizePathKey(step.path)
                if (key.isNotEmpty()) inspectedPaths += key
            }
            is AgentTraceStep.ListFiles -> listCount++
            is AgentTraceStep.SearchedFiles -> {
                searchCount++
                step.matchedPaths.forEach { matchPath ->
                    val key = normalizePathKey(matchPath)
                    if (key.isNotEmpty()) inspectedPaths += key
                }
            }
            is AgentTraceStep.ExecutedCommand -> cmdCount++
            is AgentTraceStep.FileOperation -> otherCount++
            else -> Unit
        }
    }

    val parts = mutableListOf<String>()
    when {
        inspectedPaths.isNotEmpty() -> {
            val fileUnit = if (inspectedPaths.size == 1) "file" else "files"
            parts += "Inspected ${inspectedPaths.size} $fileUnit"
        }
        searchCount > 0 -> {
            parts += "Searched workspace ($searchCount)"
        }
        listCount > 0 -> {
            parts += "Explored project tree"
        }
    }
    if (cmdCount > 0) {
        val cmdUnit = if (cmdCount == 1) "command" else "commands"
        parts += "Ran $cmdCount $cmdUnit"
    }
    if (otherCount > 0 && parts.isEmpty()) {
        val stepUnit = if (otherCount == 1) "check" else "checks"
        parts += "Ran $otherCount $stepUnit"
    } else if (otherCount > 0) {
        val checkUnit = if (otherCount == 1) "check" else "checks"
        parts += "$otherCount $checkUnit"
    }
    return parts.joinToString(" · ").ifBlank { "Activity (${steps.size})" }
}

@Composable
private fun TraceEditedFileRow(
    messageId: String,
    index: Int,
    step: AgentTraceStep.ProposedEdit,
    fallbackWriteApproval: WriteApprovalData?,
    onOpenFileInWeave: (String) -> Unit,
    onExplainInLearnMode: (String) -> Unit,
    onExplainPath: (String) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val reducedMotion = LocalReducedMotion.current
    val fileName = remember(step.path) { step.path.substringAfterLast('/') }
    val resolvedDiffLines = remember(step.unifiedLines, fallbackWriteApproval) {
        step.unifiedLines.ifEmpty { fallbackWriteApproval?.unifiedLines.orEmpty() }
    }
    val resolvedGateId = step.writeGateId ?: fallbackWriteApproval?.id
    var isExpanded by rememberSaveable("${messageId}_edit_${index}_${step.path}") {
        mutableStateOf(false)
    }
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "trace_edit_chevron_rotation"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = if (reducedMotion) snap() else codeveanQuickSpring())
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clickable(role = Role.Button) { isExpanded = !isExpanded }
                .padding(horizontal = 14.dp, vertical = 9.dp)
                .testTag("agent_trace_edit_row_${messageId}_$index"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Description,
                    contentDescription = null,
                    tint = if (step.applied) colors.textSecondary else colors.error,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = fileName,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (step.isCreated) {
                    val badgeShape = colors.chipShape
                    Text(
                        text = "Created",
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.success,
                        modifier = Modifier
                            .clip(badgeShape)
                            .background(colors.success.copy(alpha = 0.13f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (step.added > 0) {
                        Text(
                            text = "+${step.added}",
                            style = TextStyle(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                            ),
                            color = colors.success,
                            maxLines = 1
                        )
                    }
                    if (step.removed > 0) {
                        Text(
                            text = "-${step.removed}",
                            style = TextStyle(
                                fontFamily = RobotoMonoFontFamily,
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
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(
                    if (isExpanded) R.string.core_diff_collapse_cd else R.string.core_diff_expand_cd
                ),
                tint = colors.textMuted,
                modifier = Modifier
                    .size(17.dp)
                    .rotate(chevronRotation)
            )
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = if (reducedMotion) EnterTransition.None else expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = if (reducedMotion) ExitTransition.None else shrinkVertically(tween(180)) + fadeOut(tween(140))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HairlineDivider()
                if (resolvedDiffLines.isNotEmpty()) {
                    WriteDiffLinesView(
                        unifiedLines = resolvedDiffLines,
                        fileName = fileName,
                        maxHeight = 220.dp
                    )
                } else {
                    Text(
                        text = "Open in Weave to inspect ${step.path}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.canvas.copy(alpha = 0.5f))
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
                HairlineDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    WriteFooterActionChip(
                        label = stringResource(R.string.core_action_explain_short),
                        leadingIcon = {
                            Icon(
                                imageVector = CodeveanIcons.CoreHex,
                                contentDescription = null,
                                tint = colors.redDot,
                                modifier = Modifier.size(13.dp)
                            )
                        },
                        onClick = {
                            if (resolvedGateId != null) {
                                onExplainInLearnMode(resolvedGateId)
                            } else {
                                onExplainPath(step.path)
                            }
                        },
                        testTag = "agent_trace_edit_explain_${messageId}_$index"
                    )
                    WriteFooterActionChip(
                        label = stringResource(R.string.core_action_open_in_weave),
                        onClick = { onOpenFileInWeave(step.path) },
                        testTag = "agent_trace_edit_open_${messageId}_$index"
                    )
                }
            }
        }
    }
}

@Composable
private fun TraceDeletedFileRow(step: AgentTraceStep.FileOperation) {
    val colors = LocalCodeveanColors.current
    val badgeShape = colors.chipShape
    val fileName = remember(step.path) { step.path.substringAfterLast('/') }
    val mutedCrimson = colors.error.copy(alpha = 0.88f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 42.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("agent_trace_deleted_${fileName}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.DeleteOutline,
            contentDescription = null,
            tint = mutedCrimson,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = "Deleted",
            style = TextStyle(
                fontFamily = InterFontFamily,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            ),
            color = mutedCrimson,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .clip(badgeShape)
                .background(DIFF_REMOVED_ROW_BG)
                .border(1.dp, colors.error.copy(alpha = 0.28f), badgeShape)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = fileName,
                style = TextStyle(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                ),
                color = mutedCrimson,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AgentTraceStepRow(step: AgentTraceStep) {
    val colors = LocalCodeveanColors.current
    if (step is AgentTraceStep.MemoryUpdated) {
        val pillShape = colors.pillShape
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("agent_trace_memory_pill"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, pillShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (step.success) colors.redDot else colors.textDim)
                )
                Text(
                    text = step.actionLabel,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textSecondary,
                    maxLines = 1
                )
            }
            if (step.summary.isNotBlank()) {
                Text(
                    text = step.summary,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        return
    }

    val verb: String
    val detail: String
    val succeeded: Boolean

    when (step) {
        is AgentTraceStep.ReadFile -> {
            verb = "Read"
            detail = "${step.path} (${step.lineCount}L)"
            succeeded = true
        }
        is AgentTraceStep.ListFiles -> {
            verb = "Listed"
            detail = "${step.path} (${step.count})"
            succeeded = true
        }
        is AgentTraceStep.ProposedEdit -> {
            verb = "Edited"
            detail = "${step.path} (+${step.added} / -${step.removed})"
            succeeded = step.applied
        }
        is AgentTraceStep.ExecutedCommand -> {
            verb = "Ran"
            detail = step.cmd
            succeeded = step.success
        }
        is AgentTraceStep.SearchedFiles -> {
            verb = "Searched"
            detail = "\"${step.query}\" (${step.matchCount} matches)"
            succeeded = true
        }
        is AgentTraceStep.FileOperation -> {
            verb = step.actionLabel
            detail = step.path
            succeeded = step.success
        }
        is AgentTraceStep.MemoryUpdated -> {
            verb = step.actionLabel
            detail = step.summary
            succeeded = step.success
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background((if (succeeded) colors.success else colors.error).copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (succeeded) Icons.Rounded.Check else Icons.Outlined.Close,
                contentDescription = null,
                tint = if (succeeded) colors.success else colors.error,
                modifier = Modifier.size(11.dp)
            )
        }
        Text(
            text = verb,
            style = TextStyle(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
            ),
            color = colors.textPrimary,
            maxLines = 1
        )
        Text(
            text = detail,
            style = TextStyle(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 12.sp,
                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
            ),
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
internal fun CoreActivePlanCard(
    steps: List<CorePlanStep>,
    isStreaming: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val reducedMotion = LocalReducedMotion.current
    val shape = corePlushCardShape(colors)
    val completedCount = steps.count { it.status == PlanStepStatus.COMPLETED }
    val allCompleted = steps.isNotEmpty() && completedCount == steps.size
    val hasInProgress = steps.any { it.status == PlanStepStatus.IN_PROGRESS }
    val hasFailed = steps.any { it.status == PlanStepStatus.FAILED }
    val activeStep = steps.firstOrNull { it.status == PlanStepStatus.IN_PROGRESS }
        ?: steps.firstOrNull { it.status == PlanStepStatus.FAILED }
        ?: steps.firstOrNull { it.status == PlanStepStatus.PENDING }
        ?: steps.last()

    var isExpanded by rememberSaveable { mutableStateOf(false) }
    var previousAllCompleted by remember { mutableStateOf(allCompleted) }
    LaunchedEffect(allCompleted) {
        if (allCompleted && !previousAllCompleted) {
            isExpanded = false
        }
        previousAllCompleted = allCompleted
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "core_plan_chevron"
    )
    val targetProgress = (completedCount.toFloat() / steps.size.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.85f, stiffness = 360f),
        label = "core_plan_progress_bar"
    )
    val progressAccentColor by animateColorAsState(
        targetValue = when {
            allCompleted -> colors.success
            hasFailed -> colors.error
            hasInProgress && isStreaming -> colors.redDot
            else -> colors.textMuted
        },
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 220),
        label = "core_plan_progress_color"
    )
    val completedCd = stringResource(R.string.core_plan_step_completed_cd)
    val inProgressCd = stringResource(R.string.core_plan_step_in_progress_cd)
    val pendingCd = stringResource(R.string.core_plan_step_pending_cd)
    val pausedCd = stringResource(R.string.core_plan_step_paused_cd)
    val failedCd = stringResource(R.string.core_plan_step_failed_cd)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .animateContentSize(animationSpec = if (reducedMotion) snap() else codeveanQuickSpring())
            .testTag("core_active_plan_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clickable(role = Role.Button) { isExpanded = !isExpanded }
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("core_plan_header"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AnimatedContent(
                targetState = when {
                    allCompleted -> 2
                    hasFailed -> 4
                    hasInProgress && isStreaming -> 1
                    hasInProgress -> 3
                    else -> 0
                },
                transitionSpec = {
                    if (reducedMotion) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.85f))
                            .togetherWith(fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.85f))
                    }
                },
                label = "core_plan_header_status"
            ) { stateCode ->
                Box(
                    modifier = Modifier.size(18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when (stateCode) {
                        2 -> {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = completedCd,
                                tint = colors.success,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        4 -> {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = failedCd,
                                tint = colors.error,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        1 -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.8.dp,
                                color = colors.redDot,
                                trackColor = colors.redDot.copy(alpha = 0.22f)
                            )
                        }
                        3 -> {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .border(1.5.dp, colors.textMuted, CircleShape)
                                    .semantics { contentDescription = inProgressCd }
                            )
                        }
                        else -> {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .border(1.5.dp, colors.textMuted, CircleShape)
                                    .semantics { contentDescription = pendingCd }
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(colors.chipShape)
                    .background(
                        if (allCompleted) colors.success.copy(alpha = 0.12f) else colors.surfaceElevated
                    )
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = stringResource(
                        R.string.core_plan_progress_format,
                        completedCount,
                        steps.size
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (allCompleted) colors.success else colors.textSecondary,
                    maxLines = 1
                )
            }

            AnimatedContent(
                targetState = activeStep.label,
                transitionSpec = {
                    if (reducedMotion) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        (slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180)))
                            .togetherWith(slideOutVertically(tween(140)) { -it / 2 } + fadeOut(tween(120)))
                    }
                },
                modifier = Modifier.weight(1f),
                label = "core_plan_active_step_label"
            ) { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (allCompleted) FontWeight.Normal else FontWeight.Medium
                    ),
                    color = if (allCompleted) colors.textSecondary else colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.core_plan_toggle_cd),
                tint = colors.textSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(chevronRotation)
            )
        }

        // Slim animated checkpoint progress bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 8.dp)
                .height(3.dp)
                .clip(CircleShape)
                .background(colors.hairline)
        ) {
            if (animatedProgress > 0f || (hasInProgress && isStreaming)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(
                            if (animatedProgress > 0f) animatedProgress.coerceIn(0.04f, 1f) else 0.08f
                        )
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(progressAccentColor)
                )
            }
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = if (reducedMotion) EnterTransition.None else expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = if (reducedMotion) ExitTransition.None else shrinkVertically(tween(180)) + fadeOut(tween(140))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HairlineDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 196.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    steps.forEach { step ->
                        val rowBg by animateColorAsState(
                            targetValue = if (step.status == PlanStepStatus.IN_PROGRESS) {
                                colors.surfaceElevated.copy(alpha = 0.72f)
                            } else {
                                Color.Transparent
                            },
                            animationSpec = if (reducedMotion) snap() else tween(durationMillis = 200),
                            label = "core_plan_step_bg_${step.id}"
                        )
                        val rowTextColor by animateColorAsState(
                            targetValue = when (step.status) {
                                PlanStepStatus.IN_PROGRESS -> colors.textPrimary
                                PlanStepStatus.COMPLETED -> colors.textSecondary
                                PlanStepStatus.PAUSED -> colors.textSecondary
                                PlanStepStatus.FAILED -> colors.error
                                PlanStepStatus.PENDING -> colors.textMuted
                            },
                            animationSpec = if (reducedMotion) snap() else tween(durationMillis = 200),
                            label = "core_plan_step_text_${step.id}"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.innerCardShape)
                                .background(rowBg)
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .testTag("core_plan_step_${step.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AnimatedContent(
                                targetState = step.status,
                                transitionSpec = {
                                    if (reducedMotion) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else {
                                        (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.8f))
                                            .togetherWith(fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.8f))
                                    }
                                },
                                label = "core_plan_step_icon_${step.id}"
                            ) { status ->
                                Box(
                                    modifier = Modifier.size(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    when (status) {
                                        PlanStepStatus.COMPLETED -> {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = completedCd,
                                                tint = colors.success,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                        PlanStepStatus.IN_PROGRESS -> {
                                            if (isStreaming) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(12.dp),
                                                    strokeWidth = 1.6.dp,
                                                    color = colors.redDot,
                                                    trackColor = colors.redDot.copy(alpha = 0.22f)
                                                )
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .size(10.dp)
                                                        .border(1.5.dp, colors.textMuted, CircleShape)
                                                        .semantics { contentDescription = inProgressCd }
                                                )
                                            }
                                        }
                                        PlanStepStatus.FAILED -> {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = failedCd,
                                                tint = colors.error,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                        PlanStepStatus.PAUSED -> {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(colors.textMuted.copy(alpha = 0.55f))
                                                    .semantics { contentDescription = pausedCd }
                                            )
                                        }
                                        PlanStepStatus.PENDING -> {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .border(1.5.dp, colors.textMuted, CircleShape)
                                                    .semantics { contentDescription = pendingCd }
                                            )
                                        }
                                    }
                                }
                            }

                            Text(
                                text = step.label,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = if (step.status == PlanStepStatus.IN_PROGRESS) {
                                        FontWeight.Medium
                                    } else {
                                        FontWeight.Normal
                                    }
                                ),
                                color = rowTextColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
