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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.SecureFlagPolicy
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.ui.SecureWindowEffect

/**
 * Compact Gemini-style anchored Material 3 [DropdownMenu] attached directly beneath
 * `core_model_pill_button` in [CoreTopBar]. Keeps the live chat feed visible while letting
 * users switch models, opt-in providers, and permission mode in a single tap.
 */
@Composable
fun CoreModelDropdownMenu(
    expanded: Boolean,
    uiState: CoreUiState,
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
    val providers = uiState.quickSwitcherProviders
    val showProviderRow = providers.size > 1
    val isCopilotDisconnected = uiState.selectedProvider == AiProvider.GITHUB_COPILOT && !uiState.hasLocalApiKey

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
                    val isSelected = provider == uiState.selectedProvider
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
        } else if (uiState.isFetchingModels && uiState.availableModels.isEmpty()) {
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
                uiState.availableModels.forEach { model ->
                    val isSelected = model.id == uiState.selectedModel.id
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

        // Compact 3-chip Permission Mode row (Ask, Auto, Read-only)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .testTag("core_dropdown_permission_row"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val permissionItems = listOf(
                Triple(CorePermissionMode.DEFAULT, R.string.core_dropdown_perm_ask, "permission_mode_default"),
                Triple(CorePermissionMode.AUTO_EDIT, R.string.core_dropdown_perm_auto, "permission_mode_auto_edit"),
                Triple(CorePermissionMode.PLAN_READ_ONLY, R.string.core_dropdown_perm_read_only, "permission_mode_read_only")
            )
            permissionItems.forEach { (mode, labelRes, tag) ->
                val isSelected = uiState.permissionMode == mode
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 36.dp)
                        .clip(colors.chipShape)
                        .background(if (isSelected) colors.canvas else colors.surface)
                        .border(
                            width = 1.dp,
                            color = when {
                                isSelected && mode == CorePermissionMode.AUTO_EDIT -> colors.redDot
                                isSelected -> colors.textPrimary
                                else -> colors.hairline
                            },
                            shape = colors.chipShape
                        )
                        .clickable(role = Role.RadioButton) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectPermissionMode(mode)
                        }
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                        .testTag(tag),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (isSelected) {
                        RedDotIndicator(size = 5.dp)
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (isSelected) colors.textPrimary else colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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

/**
 * Screen 25: Legacy Model & permissions Material 3 ModalBottomSheet (retained for compatibility).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPermissionsSheet(
    uiState: CoreUiState,
    onDismiss: () -> Unit,
    onSelectProvider: (AiProvider) -> Unit,
    onSaveCustomBaseUrl: (String) -> Unit,
    onSelectModel: (CoreModelOption) -> Unit,
    onRefreshModels: () -> Unit,
    onSelectPermissionMode: (CorePermissionMode) -> Unit,
    onToggleShowThinking: (Boolean) -> Unit = {},
    onSaveLocalApiKey: (String) -> Unit,
    onClearLocalApiKey: () -> Unit,
    onConnectGitHub: () -> Unit = {},
    onSignInWithCopilot: () -> Unit = {}
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val activeProvider = uiState.selectedProvider
    val isCodeveanCloud = activeProvider == AiProvider.CODEVEAN_CLOUD
    val isGitHubCopilot = activeProvider == AiProvider.GITHUB_COPILOT
    var showKeyEditor by rememberSaveable(activeProvider.name) { mutableStateOf(false) }
    var apiKeyDraft by rememberSaveable(activeProvider.name) { mutableStateOf("") }
    var customBaseUrlDraft by rememberSaveable(activeProvider.name, uiState.customBaseUrl) {
        mutableStateOf(uiState.customBaseUrl)
    }

    SecureWindowEffect(enabled = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOn),
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(colors.textDim)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .imePadding()
                .testTag("model_permissions_sheet")
        ) {
            Text(
                text = stringResource(R.string.core_model_sheet_title),
                style = MaterialTheme.typography.headlineLarge.copy(fontSize = 28.sp),
                color = colors.textPrimary
            )

            Spacer(modifier = Modifier.height(14.dp))
            CodeveanSectionLabel(text = stringResource(R.string.core_provider_section_label))
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                uiState.quickSwitcherProviders.forEach { provider ->
                    val selected = provider == activeProvider
                    val configured = provider in uiState.configuredProviders
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 38.dp)
                            .clip(CircleShape)
                            .background(if (selected) colors.primaryButtonBg else colors.canvas)
                            .border(
                                width = 1.dp,
                                color = if (selected) colors.primaryButtonBg else colors.hairline,
                                shape = CircleShape
                            )
                            .clickable(role = Role.Tab) { onSelectProvider(provider) }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                            .testTag("sheet_provider_${provider.name.lowercase()}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (configured) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.success)
                            )
                        }
                        Text(
                            text = provider.shortLabel,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (selected) colors.primaryButtonContent else colors.textPrimary,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                CodeveanSectionLabel(
                    text = "${stringResource(R.string.core_model_section_label)} · ${activeProvider.shortLabel.uppercase()}"
                )
                if (!isCodeveanCloud) {
                    if (uiState.isFetchingModels) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.textMuted
                        )
                    } else if (uiState.hasLocalApiKey) {
                        IconButton(
                            onClick = onRefreshModels,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("model_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.core_refresh_models_cd),
                                tint = colors.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (!uiState.modelsLoadError.isNullOrBlank()) {
                Text(
                    text = uiState.modelsLoadError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            if (isGitHubCopilot && !uiState.hasLocalApiKey) {
                Text(
                    text = stringResource(R.string.tools_copilot_models_sign_in_prompt),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    modifier = Modifier
                        .padding(vertical = 8.dp)
                        .testTag("github_copilot_sheet_models_prompt")
                )
                HairlineDivider()
            } else {
                uiState.availableModels.forEach { model ->
                    val selected = model.id == uiState.selectedModel.id
                    CarbonRedDotRadioRow(
                        title = model.displayName,
                        subtitle = when {
                            isCodeveanCloud && model.description.isNotBlank() -> model.description
                            isGitHubCopilot && (
                                model.id.equals(AiProvider.COPILOT_AUTO_MODEL_ID, ignoreCase = true) ||
                                    model.id.equals(AiProvider.COPILOT_FUSION_MODEL_ID, ignoreCase = true)
                                ) && model.description.isNotBlank() -> model.description
                            selected -> stringResource(R.string.core_model_current)
                            else -> model.id
                        },
                        selected = selected,
                        onClick = { onSelectModel(model) },
                        testTag = "model_option_${model.id}"
                    )
                    HairlineDivider()
                }
            }

            if (isCodeveanCloud) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .then(
                            if (!uiState.hasLocalApiKey) {
                                Modifier.clickable(role = Role.Button) {
                                    onDismiss()
                                    onConnectGitHub()
                                }
                            } else {
                                Modifier
                            }
                        )
                        .padding(vertical = 12.dp)
                        .testTag("codevean_cloud_sheet_status_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (uiState.hasLocalApiKey) {
                            stringResource(R.string.tools_codevean_cloud_connected_generic)
                        } else {
                            stringResource(R.string.tools_codevean_cloud_sign_in_github)
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (uiState.hasLocalApiKey) colors.success else colors.textPrimary
                    )
                }
            } else if (isGitHubCopilot) {
                val isCopilotViaPrimaryGitHub = uiState.hasLocalApiKey && !uiState.hasDedicatedCopilotToken
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .then(
                            if (!uiState.hasLocalApiKey) {
                                Modifier.clickable(role = Role.Button) {
                                    onDismiss()
                                    onSignInWithCopilot()
                                }
                            } else {
                                Modifier
                            }
                        )
                        .padding(vertical = 12.dp)
                        .testTag("github_copilot_sheet_status_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when {
                            isCopilotViaPrimaryGitHub ->
                                stringResource(R.string.tools_copilot_connected_via_github)
                            uiState.hasLocalApiKey ->
                                stringResource(R.string.tools_copilot_connected_badge)
                            else ->
                                stringResource(R.string.tools_copilot_sign_in_cta)
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (uiState.hasLocalApiKey) colors.success else colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (isCopilotViaPrimaryGitHub) {
                        Text(
                            text = stringResource(R.string.tools_copilot_reauth_short),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = colors.textMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button) {
                                    onDismiss()
                                    onSignInWithCopilot()
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("github_copilot_sheet_reauth_button")
                        )
                    } else if (uiState.hasLocalApiKey) {
                        Text(
                            text = stringResource(R.string.tools_copilot_disconnect_cta),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.error,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button) { onClearLocalApiKey() }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("github_copilot_sheet_disconnect_button")
                        )
                    }
                }
            } else {
                // Manage local API keys (wired to SecretVault)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .clickable(role = Role.Button) { showKeyEditor = !showKeyEditor }
                        .padding(vertical = 12.dp)
                        .testTag("manage_local_api_keys_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${activeProvider.shortLabel} API key",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary
                    )
                    val keyStatusLabel = if (uiState.hasLocalApiKey) {
                        val suffix = uiState.maskedApiKeySuffix ?: "••••"
                        stringResource(R.string.core_key_stored_status, suffix)
                    } else {
                        stringResource(R.string.core_key_not_set_status)
                    }
                    Text(
                        text = keyStatusLabel,
                        style = TextStyle(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 11.5.sp,
                            color = if (uiState.hasLocalApiKey) colors.success else colors.textMuted
                        )
                    )
                }
            }

            if (!isCodeveanCloud && !isGitHubCopilot && showKeyEditor) {
                HairlineDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.core_byok_keystore_note, activeProvider.displayName),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                    if (activeProvider.requiresCustomBaseUrl) {
                        BasicTextField(
                            value = customBaseUrlDraft,
                            onValueChange = { customBaseUrlDraft = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 13.sp,
                                color = colors.textPrimary
                            ),
                            cursorBrush = SolidColor(colors.redDot),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.canvas)
                                .border(0.5.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("byok_custom_base_url_input"),
                            decorationBox = { innerField ->
                                Box {
                                    if (customBaseUrlDraft.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.tools_ai_base_url_placeholder),
                                            style = TextStyle(
                                                fontFamily = RobotoMonoFontFamily,
                                                fontSize = 13.sp,
                                                color = colors.textDim
                                            )
                                        )
                                    }
                                    innerField()
                                }
                            }
                        )
                    }
                    BasicTextField(
                        value = apiKeyDraft,
                        onValueChange = { apiKeyDraft = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        textStyle = TextStyle(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 13.sp,
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.redDot),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.canvas)
                            .border(0.5.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("byok_api_key_input"),
                        decorationBox = { innerField ->
                            Box {
                                if (apiKeyDraft.isEmpty()) {
                                    Text(
                                        text = activeProvider.keyPlaceholder,
                                        style = TextStyle(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontSize = 13.sp,
                                            color = colors.textDim
                                        )
                                    )
                                }
                                innerField()
                            }
                        }
                    )
                    val trimmedApiKey = apiKeyDraft.trim()
                    val trimmedBaseUrl = customBaseUrlDraft.trim()
                    val canSave = if (activeProvider.requiresCustomBaseUrl) {
                        (trimmedBaseUrl.isNotEmpty() && (trimmedApiKey.isEmpty() || trimmedApiKey.length >= 8)) ||
                            trimmedApiKey.length >= 8
                    } else {
                        trimmedApiKey.length >= 8
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrimaryPillButton(
                            text = stringResource(R.string.core_byok_save),
                            onClick = {
                                if (activeProvider.requiresCustomBaseUrl && trimmedBaseUrl.isNotEmpty()) {
                                    onSaveCustomBaseUrl(trimmedBaseUrl)
                                }
                                if (trimmedApiKey.length >= 8) {
                                    onSaveLocalApiKey(trimmedApiKey)
                                }
                                apiKeyDraft = ""
                                showKeyEditor = false
                            },
                            enabled = canSave,
                            minHeight = 44.dp,
                            modifier = Modifier.weight(1f),
                            testTag = "byok_save_key_button"
                        )
                        if (uiState.hasLocalApiKey) {
                            SecondaryPillButton(
                                text = stringResource(R.string.core_byok_clear),
                                onClick = {
                                    onClearLocalApiKey()
                                    showKeyEditor = false
                                },
                                minHeight = 44.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "byok_clear_key_button"
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            CodeveanSectionLabel(text = stringResource(R.string.core_permission_section_label))
            Spacer(modifier = Modifier.height(6.dp))

            CarbonRedDotRadioRow(
                title = stringResource(R.string.core_perm_default_title),
                selected = uiState.permissionMode == CorePermissionMode.DEFAULT,
                onClick = { onSelectPermissionMode(CorePermissionMode.DEFAULT) },
                testTag = "permission_mode_default"
            )
            HairlineDivider()

            CarbonRedDotRadioRow(
                title = stringResource(R.string.core_perm_auto_edit_title),
                selected = uiState.permissionMode == CorePermissionMode.AUTO_EDIT,
                onClick = { onSelectPermissionMode(CorePermissionMode.AUTO_EDIT) },
                testTag = "permission_mode_auto_edit"
            )
            HairlineDivider()

            CarbonRedDotRadioRow(
                title = stringResource(R.string.core_perm_read_only_title),
                selected = uiState.permissionMode == CorePermissionMode.PLAN_READ_ONLY,
                onClick = { onSelectPermissionMode(CorePermissionMode.PLAN_READ_ONLY) },
                testTag = "permission_mode_read_only"
            )
            HairlineDivider()

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 60.dp)
                    .clickable(role = Role.Switch) { onToggleShowThinking(!uiState.showThinking) }
                    .padding(vertical = 14.dp)
                    .testTag("show_thinking_toggle_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.core_show_thinking_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                }
                Switch(
                    checked = uiState.showThinking,
                    onCheckedChange = onToggleShowThinking,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.textPrimary,
                        checkedTrackColor = colors.redDot,
                        checkedBorderColor = colors.redDot,
                        uncheckedThumbColor = colors.textMuted,
                        uncheckedTrackColor = colors.canvas,
                        uncheckedBorderColor = colors.hairline
                    ),
                    modifier = Modifier.testTag("show_thinking_toggle")
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            PrimaryPillButton(
                text = stringResource(R.string.core_done_cta),
                onClick = onDismiss,
                minHeight = 48.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "model_permissions_done_button"
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/**
 * Carbon radio row matching Screen 25: circular outline with surgical #FF2A3C dot when active.
 */
@Composable
private fun CarbonRedDotRadioRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .border(
                    width = 1.5.dp,
                    color = if (selected) colors.textMuted else colors.textDim,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                RedDotIndicator(size = 9.dp)
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            }
        }
    }
}
