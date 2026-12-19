package com.sidvean.codevean.feature.core.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.feature.core.CoreModelDropdownMenu
import com.sidvean.codevean.feature.core.CoreModelOption

/**
 * Decluttered flagship Core header:
 * Left: Back (<) + History Drawer | Center/Fill: Model Pill | Right: New Chat (+) + Overflow (⋯)
 */
@Composable
internal fun CoreTopBar(
    modelPillLabel: String,
    isModelMenuExpanded: Boolean,
    quickSwitcherProviders: List<AiProvider>,
    selectedProvider: AiProvider,
    hasLocalApiKey: Boolean,
    isFetchingModels: Boolean,
    availableModels: List<CoreModelOption>,
    selectedModelId: String,
    permissionMode: CorePermissionMode,
    checkpointCount: Int,
    isDockHidden: Boolean,
    onNavigateToProjects: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenModelMenu: () -> Unit,
    onDismissModelMenu: () -> Unit,
    onSelectProvider: (AiProvider) -> Unit,
    onSelectModel: (CoreModelOption) -> Unit,
    onSelectPermissionMode: (CorePermissionMode) -> Unit,
    onSignInWithCopilot: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenCheckpointsSheet: () -> Unit,
    onOpenSplitView: () -> Unit,
    onToggleDockVisibility: () -> Unit,
    onNewChatClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    var isOverflowExpanded by remember { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (isModelMenuExpanded) 180f else 0f,
        animationSpec = tween(180),
        label = "core_model_pill_chevron_rotation"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onNavigateToProjects,
            modifier = Modifier.testTag("core_back_to_projects_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.workspace_back_to_projects_cd),
                tint = colors.textSecondary,
                modifier = Modifier.size(22.dp)
            )
        }

        IconButton(
            onClick = onOpenDrawer,
            modifier = Modifier.testTag("core_open_drawer_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Sort,
                contentDescription = stringResource(R.string.core_open_history_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(21.dp)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(colors.pillShape)
                        .clickable(role = Role.Button) {
                            if (isModelMenuExpanded) {
                                onDismissModelMenu()
                            } else {
                                onOpenModelMenu()
                            }
                        }
                        .testTag("core_model_pill_button")
                ) {
                    val isLearnMode = permissionMode == CorePermissionMode.LEARN
                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .widthIn(max = 260.dp)
                            .clip(colors.pillShape)
                            .background(colors.surface)
                            .border(
                                width = 1.dp,
                                color = if (isLearnMode) colors.codeBlue.copy(alpha = 0.55f) else colors.hairline,
                                shape = colors.pillShape
                            )
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isLearnMode) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(colors.pillShape)
                                    .background(colors.codeBlue)
                                    .testTag("core_model_pill_learn_dot")
                            )
                        }
                        Text(
                            text = modelPillLabel,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier
                                .size(16.dp)
                                .rotate(chevronRotation)
                        )
                    }
                }

                CoreModelDropdownMenu(
                    expanded = isModelMenuExpanded,
                    quickSwitcherProviders = quickSwitcherProviders,
                    selectedProvider = selectedProvider,
                    hasLocalApiKey = hasLocalApiKey,
                    isFetchingModels = isFetchingModels,
                    availableModels = availableModels,
                    selectedModelId = selectedModelId,
                    permissionMode = permissionMode,
                    onDismiss = onDismissModelMenu,
                    onSelectProvider = onSelectProvider,
                    onSelectModel = onSelectModel,
                    onSelectPermissionMode = onSelectPermissionMode,
                    onSignInWithCopilot = onSignInWithCopilot,
                    onOpenAiSettings = onOpenAiSettings
                )
            }
        }

        IconButton(
            onClick = onNewChatClick,
            modifier = Modifier.testTag("core_new_chat_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.core_new_chat_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(21.dp)
            )
        }

        Box {
            IconButton(
                onClick = { isOverflowExpanded = true },
                modifier = Modifier.testTag("core_overflow_menu_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.MoreHoriz,
                        contentDescription = stringResource(R.string.core_overflow_menu_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                    if (checkpointCount > 0 || isDockHidden) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.redDot)
                        )
                    }
                }
            }

            DropdownMenu(
                expanded = isOverflowExpanded,
                onDismissRequest = { isOverflowExpanded = false },
                containerColor = colors.surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, colors.hairline),
                modifier = Modifier.testTag("core_overflow_dropdown_menu")
            ) {
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.History,
                                    contentDescription = null,
                                    tint = if (checkpointCount > 0) colors.textPrimary else colors.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                if (checkpointCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(colors.redDot)
                                    )
                                }
                            }
                            Text(
                                text = stringResource(R.string.core_menu_checkpoints),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (checkpointCount > 0) {
                                Text(
                                    text = checkpointCount.toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = colors.redDot
                                )
                            }
                        }
                    },
                    onClick = {
                        isOverflowExpanded = false
                        onOpenCheckpointsSheet()
                    },
                    modifier = Modifier.testTag("core_checkpoints_button")
                )

                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Splitscreen,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.core_menu_split_view),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary
                            )
                        }
                    },
                    onClick = {
                        isOverflowExpanded = false
                        onOpenSplitView()
                    },
                    modifier = Modifier.testTag("core_split_view_button")
                )

                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (isDockHidden) {
                                    Icons.Rounded.FullscreenExit
                                } else {
                                    Icons.Rounded.Fullscreen
                                },
                                contentDescription = null,
                                tint = if (isDockHidden) colors.redDot else colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (isDockHidden) {
                                        R.string.core_menu_show_dock
                                    } else {
                                        R.string.core_menu_hide_dock
                                    }
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary
                            )
                        }
                    },
                    onClick = {
                        isOverflowExpanded = false
                        onToggleDockVisibility()
                    },
                    modifier = Modifier.testTag("core_fullscreen_button")
                )
            }
        }
    }
}
