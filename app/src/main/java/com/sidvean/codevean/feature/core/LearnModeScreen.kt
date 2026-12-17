package com.sidvean.codevean.feature.core

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton

/**
 * Screen 09: Core Mentor / Learn mode.
 * 55dp header, 60dp Learn mode red-dot toggle + progress bar, stacked walkthrough step cards
 * with explanations, proposed code hunks, interactive Quiz checkpoint, and 44dp bottom actions.
 */
@Composable
fun LearnModeScreen(
    learnState: LearnWalkthroughState,
    onTogglePause: (Boolean) -> Unit,
    onSelectStep: (Int) -> Unit,
    onPreviousStep: () -> Unit,
    onNextStep: () -> Unit,
    onApplyAndFinish: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val hasSteps = learnState.steps.isNotEmpty()
    val totalSteps = learnState.steps.size.coerceAtLeast(1)
    val clampedStep = if (hasSteps) learnState.currentStepIndex.coerceIn(0, learnState.steps.lastIndex) else 0
    val progressFraction = if (hasSteps) (clampedStep + 1).toFloat() / totalSteps.toFloat() else 0f
    val isLastStep = hasSteps && clampedStep >= learnState.steps.lastIndex
    val listState = rememberLazyListState()

    LaunchedEffect(clampedStep, hasSteps) {
        if (hasSteps) {
            listState.animateScrollToItem(clampedStep)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .navigationBarsPadding()
    ) {
        // 55dp+ Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 55.dp)
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.core_learn_overline),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.core_learn_title),
                    style = MaterialTheme.typography.displayLarge.copy(fontSize = 30.sp, lineHeight = 36.sp),
                    color = colors.textPrimary
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("learn_mode_close_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.sheet_close_cd),
                    tint = colors.textPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // 56dp Learn mode red-dot toggle row (Screen 09)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .toggleable(
                    value = learnState.isPauseEnabled,
                    role = Role.Switch,
                    onValueChange = onTogglePause
                )
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .testTag("learn_mode_pause_toggle"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = CodeveanIcons.CoreHex,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = stringResource(R.string.core_learn_pause_subtitle),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            CarbonRedDotSwitch(checked = learnState.isPauseEnabled)
        }

        HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

        // Step progress header + thin bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.core_learn_walkthrough_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted
                )
                Text(
                    text = if (hasSteps) {
                        stringResource(R.string.core_learn_step_counter, clampedStep + 1, totalSteps)
                    } else {
                        "0 / 0"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(colors.hairline)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progressFraction)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(colors.textPrimary)
                )
            }
        }

        // Stacked walkthrough steps (auto-scrolls smoothly to active step)
        if (!hasSteps) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No walkthrough steps available for this change.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(
                    items = learnState.steps,
                    key = { idx, step -> "${step.index}_$idx" }
                ) { idx, step ->
                    val isCurrent = idx == clampedStep
                    LearnStepCard(
                        step = step,
                        isActive = isCurrent,
                        onClick = { onSelectStep(idx) }
                    )
                    HairlineDivider()
                }
                item(key = "learn_steps_bottom_spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }

        // 44dp+ bottom walkthrough actions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SecondaryPillButton(
                text = stringResource(R.string.core_learn_back),
                onClick = {
                    if (!hasSteps || clampedStep == 0) onClose() else onPreviousStep()
                },
                minHeight = 46.dp,
                modifier = Modifier.weight(1f),
                testTag = "learn_mode_back_button"
            )
            PrimaryPillButton(
                text = when {
                    !hasSteps -> stringResource(R.string.core_done_cta)
                    isLastStep -> stringResource(R.string.core_learn_apply_edit)
                    else -> stringResource(R.string.core_learn_next_step)
                },
                onClick = {
                    when {
                        !hasSteps -> onClose()
                        isLastStep -> onApplyAndFinish()
                        else -> onNextStep()
                    }
                },
                minHeight = 46.dp,
                modifier = Modifier.weight(1f),
                testTag = "learn_mode_next_button"
            )
        }
    }
}

@Composable
private fun LearnStepCard(
    step: LearnStep,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isActive) colors.surface.copy(alpha = 0.6f) else colors.canvas)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = if (isActive) 12.dp else 0.dp, vertical = 14.dp)
            .testTag("learn_step_${step.index}"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = step.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isActive) colors.textSecondary else colors.textMuted
        )
        Text(
            text = step.title,
            style = MaterialTheme.typography.titleLarge,
            color = if (isActive) colors.textPrimary else colors.textSecondary
        )
        Text(
            text = step.explanation,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textMuted
        )

        if (step.diffLines.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    step.diffLines.forEach { diffLine ->
                        val prefix = when (diffLine.kind) {
                            DiffLineKind.ADDED -> "+ "
                            DiffLineKind.REMOVED -> "- "
                            DiffLineKind.CONTEXT -> "  "
                        }
                        val color = when (diffLine.kind) {
                            DiffLineKind.ADDED -> colors.success
                            DiffLineKind.REMOVED -> colors.error
                            DiffLineKind.CONTEXT -> colors.textPrimary
                        }
                        Text(
                            text = "$prefix${diffLine.text}",
                            style = TextStyle(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                color = color
                            )
                        )
                    }
                }
            }
        }

        if (isActive && step.checkpointQuiz != null) {
            Spacer(modifier = Modifier.height(4.dp))
            QuizBlockCard(spec = step.checkpointQuiz)
        }
    }
}

/**
 * Custom Carbon toggle matching Screen 09: dark pill track with surgical #FF2A3C active dot thumb.
 */
@Composable
private fun CarbonRedDotSwitch(checked: Boolean) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .width(46.dp)
            .height(26.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineStrong, CircleShape)
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(if (checked) colors.accent else colors.textMuted)
        )
    }
}
