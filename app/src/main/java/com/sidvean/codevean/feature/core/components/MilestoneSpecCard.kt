package com.sidvean.codevean.feature.core.components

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.feature.core.MilestoneItem
import com.sidvean.codevean.feature.core.MilestoneItemStatus
import com.sidvean.codevean.feature.core.MilestoneRunState
import com.sidvean.codevean.feature.core.MilestoneSpec
import com.sidvean.codevean.feature.core.corePlushCardShape

@Composable
internal fun MilestoneSpecCard(
    spec: MilestoneSpec,
    isStreaming: Boolean,
    onEditPlan: () -> Unit,
    onStartBuild: () -> Unit,
    onRunNextMilestone: () -> Unit,
    onRetryMilestone: () -> Unit,
    onSwitchModelAndResume: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = corePlushCardShape(colors)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairlineStrong, shape)
            .padding(14.dp)
            .testTag("core_milestone_spec_card_${spec.id}"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header badge + Title + scopeSummary
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(colors.chipShape)
                        .background(colors.accent.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = stringResource(R.string.core_milestone_spec_badge),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.4.sp
                            ),
                            color = colors.accent
                        )
                    }
                }
                Text(
                    text = "${spec.completedCount} / ${spec.milestones.size}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textMuted
                )
            }
            Text(
                text = spec.title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (spec.scopeSummary.isNotBlank()) {
                Text(
                    text = spec.scopeSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
        }

        HairlineDivider()

        // Numbered milestones list (2-4) with target file chips
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            spec.milestones.forEachIndexed { idx, item ->
                val isCurrentRunning = item.status == MilestoneItemStatus.IN_PROGRESS && isStreaming
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(colors.innerCardShape)
                        .background(
                            if (item.status == MilestoneItemStatus.IN_PROGRESS) {
                                colors.surfaceElevated
                            } else {
                                colors.canvas
                            }
                        )
                        .border(
                            width = 1.dp,
                            color = when (item.status) {
                                MilestoneItemStatus.IN_PROGRESS -> colors.accent.copy(alpha = 0.45f)
                                MilestoneItemStatus.COMPLETED -> colors.success.copy(alpha = 0.35f)
                                MilestoneItemStatus.PAUSED -> colors.hairlineStrong
                                MilestoneItemStatus.FAILED -> colors.error.copy(alpha = 0.45f)
                                MilestoneItemStatus.PENDING -> colors.hairline
                            },
                            shape = colors.innerCardShape
                        )
                        .clickable(
                            enabled = spec.runState != MilestoneRunState.RUNNING,
                            role = Role.Button,
                            onClick = onEditPlan
                        )
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                        .testTag("core_milestone_row_${spec.id}_${item.id}"),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(
                                when (item.status) {
                                    MilestoneItemStatus.COMPLETED -> colors.success.copy(alpha = 0.16f)
                                    MilestoneItemStatus.FAILED -> colors.error.copy(alpha = 0.16f)
                                    else -> colors.surfaceSubtle
                                }
                            )
                            .border(1.dp, colors.hairline, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            isCurrentRunning -> CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.6.dp,
                                color = colors.redDot,
                                trackColor = colors.redDot.copy(alpha = 0.22f)
                            )
                            item.status == MilestoneItemStatus.COMPLETED -> Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = stringResource(R.string.core_plan_step_completed_cd),
                                tint = colors.success,
                                modifier = Modifier.size(13.dp)
                            )
                            item.status == MilestoneItemStatus.PAUSED -> Icon(
                                imageVector = Icons.Rounded.Pause,
                                contentDescription = stringResource(R.string.core_plan_step_paused_cd),
                                tint = colors.textSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                            item.status == MilestoneItemStatus.FAILED -> Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.core_plan_step_failed_cd),
                                tint = colors.error,
                                modifier = Modifier.size(13.dp)
                            )
                            else -> Text(
                                text = "${idx + 1}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.sp
                                ),
                                color = colors.textSecondary
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Medium
                            ),
                            color = if (item.status == MilestoneItemStatus.COMPLETED) {
                                colors.textSecondary
                            } else {
                                colors.textPrimary
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (item.targetFiles.isNotEmpty()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                item.targetFiles.forEach { filePath ->
                                    Text(
                                        text = filePath,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontSize = 10.sp
                                        ),
                                        color = colors.codeBlue,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .clip(colors.chipShape)
                                            .background(colors.surfaceSubtle)
                                            .border(1.dp, colors.hairline, colors.chipShape)
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!spec.pauseMessage.isNullOrBlank() && spec.runState != MilestoneRunState.COMPLETED) {
            Text(
                text = spec.pauseMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (spec.runState == MilestoneRunState.PAUSED_ERROR) {
                    colors.textPrimary
                } else {
                    colors.textMuted
                }
            )
        }

        // Actions row based on runner state
        when (spec.runState) {
            MilestoneRunState.DRAFT -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SecondaryPillButton(
                        text = stringResource(R.string.core_milestone_edit_plan),
                        onClick = onEditPlan,
                        minHeight = 48.dp,
                        modifier = Modifier.weight(1f),
                        testTag = "core_milestone_edit_plan_button"
                    )
                    PrimaryPillButton(
                        text = stringResource(R.string.core_milestone_start_build),
                        onClick = onStartBuild,
                        enabled = !isStreaming && spec.milestones.isNotEmpty(),
                        minHeight = 48.dp,
                        modifier = Modifier.weight(1.2f),
                        testTag = "core_milestone_start_build_button"
                    )
                }
            }
            MilestoneRunState.RUNNING -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 2.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 1.8.dp,
                        color = colors.redDot,
                        trackColor = colors.redDot.copy(alpha = 0.22f)
                    )
                    Text(
                        text = stringResource(
                            R.string.core_milestone_running_label,
                            (spec.currentMilestoneIndex + 1).coerceAtMost(spec.milestones.size),
                            spec.milestones.size
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }
            }
            MilestoneRunState.PAUSED_NEXT_CLOUD -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SecondaryPillButton(
                        text = stringResource(R.string.core_milestone_edit_plan),
                        onClick = onEditPlan,
                        minHeight = 48.dp,
                        modifier = Modifier.weight(0.9f),
                        testTag = "core_milestone_edit_plan_button"
                    )
                    PrimaryPillButton(
                        text = stringResource(R.string.core_milestone_run_next),
                        onClick = onRunNextMilestone,
                        enabled = !isStreaming,
                        minHeight = 48.dp,
                        modifier = Modifier.weight(1.3f),
                        testTag = "core_milestone_run_next_button"
                    )
                }
            }
            MilestoneRunState.PAUSED_BY_USER -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SecondaryPillButton(
                        text = stringResource(R.string.core_milestone_edit_plan),
                        onClick = onEditPlan,
                        minHeight = 48.dp,
                        modifier = Modifier.weight(1f),
                        testTag = "core_milestone_edit_plan_button"
                    )
                    PrimaryPillButton(
                        text = stringResource(R.string.core_milestone_resume_build),
                        onClick = onRunNextMilestone,
                        enabled = !isStreaming,
                        minHeight = 48.dp,
                        modifier = Modifier.weight(1.2f),
                        testTag = "core_milestone_resume_button"
                    )
                }
            }
            MilestoneRunState.PAUSED_ERROR -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PrimaryPillButton(
                        text = stringResource(R.string.core_milestone_retry),
                        onClick = onRetryMilestone,
                        enabled = !isStreaming,
                        minHeight = 48.dp,
                        modifier = Modifier.weight(1f),
                        testTag = "core_milestone_retry_button"
                    )
                    SecondaryPillButton(
                        text = stringResource(R.string.core_milestone_switch_model),
                        onClick = onSwitchModelAndResume,
                        enabled = !isStreaming,
                        minHeight = 48.dp,
                        modifier = Modifier.weight(1.25f),
                        testTag = "core_milestone_switch_model_button"
                    )
                }
            }
            MilestoneRunState.COMPLETED -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = colors.success,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(
                            R.string.core_milestone_completed_label,
                            spec.milestones.size
                        ),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = colors.success
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MilestoneSpecEditorSheet(
    spec: MilestoneSpec,
    onSave: (updatedMilestones: List<MilestoneItem>) -> Unit,
    onDismissPlan: () -> Unit,
    onClose: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val editableItems = remember(spec.id) {
        mutableStateListOf<MilestoneItem>().apply { addAll(spec.milestones) }
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = colors.surfaceElevated,
        contentColor = colors.textPrimary,
        shape = colors.sheetTopShape
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .testTag("core_milestone_editor_sheet")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.core_milestone_editor_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Text(
                        text = spec.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("core_milestone_editor_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(editableItems, key = { idx, it -> "${it.id}_$idx" }) { index, item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(colors.innerCardShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.innerCardShape)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Milestone ${index + 1}",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = colors.textSecondary
                            )
                            if (editableItems.size > 1) {
                                IconButton(
                                    onClick = { editableItems.removeAt(index) },
                                    modifier = Modifier.testTag("core_milestone_remove_${item.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = stringResource(R.string.core_milestone_editor_remove_cd),
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = item.title,
                            onValueChange = { updatedTitle ->
                                editableItems[index] = item.copy(title = updatedTitle)
                            },
                            label = { Text(stringResource(R.string.core_milestone_editor_title_label)) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.accent,
                                unfocusedBorderColor = colors.hairlineStrong,
                                focusedTextColor = colors.textPrimary,
                                unfocusedTextColor = colors.textPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("core_milestone_title_input_${item.id}")
                        )
                        OutlinedTextField(
                            value = item.prompt,
                            onValueChange = { updatedPrompt ->
                                editableItems[index] = item.copy(prompt = updatedPrompt)
                            },
                            label = { Text(stringResource(R.string.core_milestone_editor_prompt_label)) },
                            minLines = 3,
                            maxLines = 6,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = colors.accent,
                                unfocusedBorderColor = colors.hairlineStrong,
                                focusedTextColor = colors.textPrimary,
                                unfocusedTextColor = colors.textPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("core_milestone_prompt_input_${item.id}")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = onDismissPlan,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("core_milestone_editor_dismiss_plan_button")
                ) {
                    Text(
                        text = stringResource(R.string.core_milestone_editor_dismiss_plan),
                        color = colors.error
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                PrimaryPillButton(
                    text = stringResource(R.string.core_milestone_editor_save),
                    onClick = {
                        val cleaned = editableItems.mapIndexed { idx, item ->
                            item.copy(
                                title = item.title.trim().ifEmpty { "Milestone ${idx + 1}" },
                                prompt = item.prompt.trim().ifEmpty { item.title.trim() }
                            )
                        }
                        onSave(cleaned)
                    },
                    enabled = editableItems.isNotEmpty(),
                    minHeight = 48.dp,
                    modifier = Modifier.width(136.dp),
                    testTag = "core_milestone_editor_save_button"
                )
            }
        }
    }
}
