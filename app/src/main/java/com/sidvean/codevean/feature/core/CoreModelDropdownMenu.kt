package com.sidvean.codevean.feature.core

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.pillShape

/**
 * Compact Gemini-style anchored Material 3 [DropdownMenu] attached directly beneath
 * `core_model_pill_button` in [CoreTopBar]. Keeps the live chat feed visible while letting
 * users switch models, opt-in providers, and permission mode in a single tap.
 */
@Composable
fun CoreModelDropdownMenu(
    expanded: Boolean,
    quickSwitcherProviders: List<AiProvider>,
    selectedProvider: AiProvider,
    hasLocalApiKey: Boolean,
    isFetchingModels: Boolean,
    availableModels: List<CoreModelOption>,
    selectedModelId: String,
    permissionMode: CorePermissionMode,
    onDismiss: () -> Unit,
    onSelectProvider: (AiProvider) -> Unit,
    onSelectModel: (CoreModelOption) -> Unit,
    onSelectPermissionMode: (CorePermissionMode) -> Unit,
    onSignInWithCopilot: () -> Unit,
    onOpenAiSettings: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = LocalHapticFeedback.current
    val menuShape = if (colors.isPaperTheme) RoundedCornerShape(10.dp) else RoundedCornerShape(16.dp)
    val providers = quickSwitcherProviders
    val showProviderRow = providers.size > 1
    val isCopilotDisconnected = selectedProvider == AiProvider.GITHUB_COPILOT && !hasLocalApiKey

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = DpOffset(x = 0.dp, y = 6.dp),
        containerColor = colors.surface,
        shape = menuShape,
        border = BorderStroke(1.dp, colors.hairline),
        modifier = Modifier
            .widthIn(min = 256.dp, max = 304.dp)
            .testTag("core_model_dropdown_menu")
    ) {
        if (showProviderRow) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .clip(colors.pillShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.pillShape)
                    .horizontalScroll(rememberScrollState())
                    .padding(3.dp)
                    .testTag("core_dropdown_provider_row"),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                providers.forEach { provider ->
                    val isSelected = provider == selectedProvider
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 32.dp)
                            .clip(colors.pillShape)
                            .background(if (isSelected) colors.primaryButtonBg else Color.Transparent)
                            .clickable(role = Role.Tab) {
                                if (!isSelected) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectProvider(provider)
                                }
                            }
                            .padding(horizontal = 11.dp, vertical = 5.dp)
                            .testTag("core_dropdown_provider_${provider.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = provider.shortLabel,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (isSelected) colors.primaryButtonContent else colors.textMuted,
                            maxLines = 1
                        )
                    }
                }
            }
            HairlineDivider()
        }

        if (isCopilotDisconnected) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .clickable(role = Role.Button) {
                        onDismiss()
                        onSignInWithCopilot()
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("core_dropdown_connect_copilot_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                RedDotIndicator(size = 6.dp)
                Text(
                    text = stringResource(R.string.core_dropdown_connect_copilot),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        } else if (isFetchingModels && availableModels.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = colors.textPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp)
            ) {
                availableModels.forEach { model ->
                    val isSelected = model.id == selectedModelId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 42.dp)
                            .clickable(role = Role.RadioButton) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectModel(model)
                                onDismiss()
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                            .testTag("model_option_${model.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                RedDotIndicator(size = 6.dp)
                            }
                        }
                        Text(
                            text = model.displayName,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 14.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (isSelected) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        HairlineDivider()

        // 2x2 Permission Mode grid (Ask, Auto / Read-only, Learn)
        val permissionRows = listOf(
            listOf(
                Triple(CorePermissionMode.DEFAULT, R.string.core_dropdown_perm_ask, "permission_mode_default"),
                Triple(CorePermissionMode.AUTO_EDIT, R.string.core_dropdown_perm_auto, "permission_mode_auto_edit")
            ),
            listOf(
                Triple(CorePermissionMode.PLAN_READ_ONLY, R.string.core_dropdown_perm_read_only, "permission_mode_read_only"),
                Triple(CorePermissionMode.LEARN, R.string.core_dropdown_perm_learn, "permission_mode_learn")
            )
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .testTag("core_dropdown_permission_row"),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            permissionRows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    rowItems.forEach { (mode, labelRes, tag) ->
                        val isSelected = permissionMode == mode
                        val accentColor = when {
                            isSelected && mode == CorePermissionMode.AUTO_EDIT -> colors.redDot
                            isSelected && mode == CorePermissionMode.LEARN -> colors.codeBlue
                            isSelected -> colors.textPrimary
                            else -> colors.hairline
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(colors.chipShape)
                                .background(
                                    if (isSelected && mode == CorePermissionMode.LEARN) {
                                        colors.codeBlue.copy(alpha = 0.12f)
                                    } else if (isSelected) {
                                        colors.canvas
                                    } else {
                                        colors.surface
                                    }
                                )
                                .border(
                                    width = 1.dp,
                                    color = accentColor,
                                    shape = colors.chipShape
                                )
                                .clickable(role = Role.RadioButton) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectPermissionMode(mode)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag(tag),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (isSelected) {
                                if (mode == CorePermissionMode.LEARN) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(colors.pillShape)
                                            .background(colors.codeBlue)
                                    )
                                } else {
                                    RedDotIndicator(size = 5.dp)
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (isSelected) colors.textPrimary else colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        HairlineDivider()

        // Compact AI Settings link -> ROUTE_TOOLS_AI_BRAIN
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 42.dp)
                .clickable(role = Role.Button) {
                    onDismiss()
                    onOpenAiSettings()
                }
                .padding(horizontal = 14.dp, vertical = 9.dp)
                .testTag("core_dropdown_ai_settings_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Tune,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.core_dropdown_ai_settings),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = colors.textSecondary,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textSubtle,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
