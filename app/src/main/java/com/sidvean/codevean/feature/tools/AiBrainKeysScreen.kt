package com.sidvean.codevean.feature.tools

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.ui.SecureWindowEffect
import com.sidvean.codevean.core.designsystem.CodeveanFieldCard
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.inputShape
import com.sidvean.codevean.feature.core.CoreModelOption

/**
 * Screen 15 — AI Brain & API keys.
 * Multi-provider BYOK picker supporting Google Gemini, OpenRouter, Anthropic Claude,
 * OpenAI, and Custom OpenAI-compatible endpoints (DeepSeek, Groq, Mistral, Ollama, etc.),
 * backed by Android Keystore AES-256-GCM encryption and live model discovery.
 */
@Composable
fun AiBrainKeysScreen(
    uiState: ToolsUiState,
    onNavigateBack: () -> Unit,
    onSelectProvider: (AiProvider) -> Unit,
    onSelectEffortLevel: (AiEffortLevel) -> Unit = {},
    onToggleShowThinking: (Boolean) -> Unit = {},
    onToggleProviderInCore: (AiProvider, Boolean) -> Unit = { _, _ -> },
    onCustomBaseUrlChanged: (String) -> Unit,
    onSaveCustomBaseUrl: () -> Unit = {},
    onModelSearchQueryChanged: (String) -> Unit,
    onRefreshModels: () -> Unit,
    onSelectModelId: (String) -> Unit,
    onCustomModelIdChanged: (String) -> Unit,
    onSaveModelSelection: () -> Unit,
    onOpenApiKeyEditor: () -> Unit,
    onCloseApiKeyEditor: () -> Unit,
    onApiKeyDraftChanged: (String) -> Unit,
    onSaveApiKey: () -> Unit,
    onRemoveApiKey: () -> Unit,
    onTestConnection: () -> Unit,
    onSignInWithGitHub: () -> Unit = {},
    onSignInWithCopilot: () -> Unit = {},
    onDisconnectCopilot: () -> Unit = onRemoveApiKey,
    onRefreshCopilotUsage: () -> Unit = {},
    onOpenCoreMemory: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    SecureWindowEffect(enabled = true)
    val activeProvider = uiState.selectedAiProvider
    val activeModelId = uiState.settings.selectedModelId
    val activeEffortLevel = uiState.settings.aiEffortLevel
    val isCodeveanCloud = activeProvider == AiProvider.CODEVEAN_CLOUD
    val isGitHubCopilot = activeProvider == AiProvider.GITHUB_COPILOT
    val isCopilotConnected = uiState.hasEffectiveCopilotCredential
    val isCopilotViaPrimaryGitHub = uiState.isCopilotUsingPrimaryGitHubToken
    val isCopilotDisconnected = isGitHubCopilot && !isCopilotConnected

    LaunchedEffect(isGitHubCopilot, isCopilotConnected) {
        if (isGitHubCopilot && isCopilotConnected) {
            onRefreshCopilotUsage()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            // Top bar with back button & 14dp eyebrow
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("ai_brain_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.core_back_cd),
                        tint = colors.textPrimary
                    )
                }
                Text(
                    text = stringResource(R.string.tools_ai_brain_eyebrow),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        letterSpacing = 1.2.sp
                    ),
                    color = colors.textMuted
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("ai_brain_scroll_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = LocalFloatingDockBottomPadding.current + 16.dp
                )
            ) {
                // Editorial Newsreader title + live provider/model pill
                item {
                    Text(
                        text = stringResource(R.string.tools_row_ai_brain_title),
                        style = MaterialTheme.typography.displayMedium,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (uiState.hasGeminiApiKey) colors.success else colors.textDim)
                        )
                        Text(
                            text = "${uiState.settings.selectedAiProvider.shortLabel} · $activeModelId",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.5.sp
                            ),
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                }

                // AI PROVIDER selector (GitHub Copilot first, then Codevean Cloud, Gemini, OpenRouter, Claude, OpenAI, Custom)
                item(key = "provider_selector") {
                    CodeveanSectionLabel(text = stringResource(R.string.tools_ai_provider_label))
                    Spacer(modifier = Modifier.height(10.dp))
                    val orderedProviders = buildList {
                        add(AiProvider.GITHUB_COPILOT)
                        AiProvider.entries.forEach { if (it != AiProvider.GITHUB_COPILOT) add(it) }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        orderedProviders.forEach { provider ->
                            val isSelected = provider == activeProvider
                            val hasSavedKey = provider in uiState.configuredAiProviders
                            Row(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) colors.primaryButtonBg else colors.surface)
                                    .border(
                                        width = 1.dp,
                                        color = if (isSelected) colors.primaryButtonBg else colors.hairline,
                                        shape = CircleShape
                                    )
                                    .clickable(role = Role.Tab) { onSelectProvider(provider) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("ai_brain_provider_${provider.name.lowercase()}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (hasSavedKey) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(colors.success)
                                    )
                                }
                                Text(
                                    text = provider.shortLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isSelected) colors.primaryButtonContent else colors.textPrimary,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    // Explicit opt-in toggle to surface non-Copilot providers in Core's model dropdown
                    if (!isGitHubCopilot) {
                        val isShownInCore = activeProvider in uiState.settings.coreEnabledExtraProviders
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(0.5.dp, colors.hairline, colors.cardShape)
                                .toggleable(
                                    value = isShownInCore,
                                    role = Role.Switch,
                                    onValueChange = { checked ->
                                        onToggleProviderInCore(activeProvider, checked)
                                    }
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .testTag("ai_brain_show_in_core_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.tools_ai_show_in_core_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp)
                            )
                            CarbonWhiteSwitch(
                                checked = isShownInCore,
                                onCheckedChange = null,
                                modifier = Modifier.testTag("ai_brain_show_in_core_toggle")
                            )
                        }
                    }

                    if (activeProvider.requiresCustomBaseUrl) {
                        Spacer(modifier = Modifier.height(14.dp))
                        CodeveanFieldCard(
                            label = stringResource(R.string.tools_ai_base_url_label),
                            value = uiState.customBaseUrlInput,
                            onValueChange = onCustomBaseUrlChanged,
                            placeholder = stringResource(R.string.tools_ai_base_url_placeholder),
                            monospaceValue = true,
                            testTag = "ai_brain_custom_base_url_input"
                        )
                        if (uiState.customBaseUrlError != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.testTag("ai_brain_base_url_error")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = colors.error,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = uiState.customBaseUrlError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.error
                                )
                            }
                        }
                        val isBaseUrlDirty = uiState.customBaseUrlInput.trim().trimEnd('/') !=
                            uiState.settings.customProviderBaseUrl.trim().trimEnd('/')
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            if (isBaseUrlDirty) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.testTag("ai_brain_base_url_dirty_indicator")
                                ) {
                                    RedDotIndicator(size = 6.dp)
                                    Text(
                                        text = stringResource(R.string.tools_ai_base_url_unsaved),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.width(1.dp))
                            }
                            if (isBaseUrlDirty) {
                                PrimaryPillButton(
                                    text = stringResource(R.string.tools_ai_save_base_url),
                                    onClick = onSaveCustomBaseUrl,
                                    minHeight = 40.dp,
                                    testTag = "ai_brain_save_base_url_button"
                                )
                            } else {
                                SecondaryPillButton(
                                    text = stringResource(R.string.tools_ai_save_base_url),
                                    onClick = onSaveCustomBaseUrl,
                                    minHeight = 40.dp,
                                    testTag = "ai_brain_save_base_url_button"
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(22.dp))
                }

                // Universal EFFORT & THINKING selector (Standard / High / Max)
                item(key = "effort_selector") {
                    CodeveanSectionLabel(text = stringResource(R.string.ai_effort_section_label))
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, CircleShape)
                            .padding(4.dp)
                            .testTag("ai_brain_effort_selector"),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AiEffortLevel.entries.forEach { level ->
                            val isSelected = level == activeEffortLevel
                            val showCrimsonAccent = isSelected && level != AiEffortLevel.STANDARD
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isSelected -> colors.canvas
                                            else -> colors.surface
                                        }
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = when {
                                            showCrimsonAccent -> colors.redDot
                                            isSelected -> colors.textPrimary
                                            else -> colors.surface
                                        },
                                        shape = CircleShape
                                    )
                                    .clickable(role = Role.RadioButton) { onSelectEffortLevel(level) }
                                    .padding(horizontal = 10.dp, vertical = 10.dp)
                                    .testTag("ai_brain_effort_${level.name.lowercase()}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                if (isSelected) {
                                    RedDotIndicator(size = 6.dp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                Text(
                                    text = level.label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (isSelected) colors.textPrimary else colors.textMuted,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .clip(colors.cardShape)
                            .background(colors.surface)
                            .border(0.5.dp, colors.hairline, colors.cardShape)
                            .toggleable(
                                value = uiState.settings.showThinking,
                                role = Role.Switch,
                                onValueChange = onToggleShowThinking
                            )
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("ai_brain_show_thinking_row"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.settings_show_thinking_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        CarbonWhiteSwitch(
                            checked = uiState.settings.showThinking,
                            onCheckedChange = null,
                            modifier = Modifier.testTag("ai_brain_show_thinking_toggle")
                        )
                    }
                    Spacer(modifier = Modifier.height(22.dp))
                }

                // MODEL section header + live refresh button
                item(key = "model_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        CodeveanSectionLabel(
                            text = "${stringResource(R.string.core_model_section_label)} · ${activeProvider.shortLabel.uppercase()}"
                        )
                        if (!isCodeveanCloud && !isCopilotDisconnected) {
                            IconButton(
                                onClick = onRefreshModels,
                                enabled = !uiState.isFetchingModels,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("ai_brain_refresh_models_button")
                            ) {
                                if (uiState.isFetchingModels) {
                                    CircularProgressIndicator(
                                        color = colors.textPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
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
                    if (!isCopilotDisconnected && uiState.modelsError != null) {
                        Text(
                            text = uiState.modelsError,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    if (!isCopilotDisconnected && uiState.availableModels.size > 10) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.inputShape)
                                .background(colors.surface)
                                .border(1.dp, colors.hairline, colors.inputShape)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            BasicTextField(
                                value = uiState.modelSearchQuery,
                                onValueChange = onModelSearchQueryChanged,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = colors.textPrimary
                                ),
                                cursorBrush = SolidColor(colors.textPrimary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_brain_model_search_input"),
                                decorationBox = { inner ->
                                    if (uiState.modelSearchQuery.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.tools_ai_search_models_placeholder),
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily
                                            ),
                                            color = colors.textMuted
                                        )
                                    }
                                    inner()
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                // Dynamic radio list of provider models (or sign-in prompt when Copilot is disconnected)
                if (isCopilotDisconnected) {
                    item(key = "copilot_disconnected_models_prompt") {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(0.5.dp, colors.hairline, colors.cardShape)
                                .padding(14.dp)
                                .testTag("ai_brain_copilot_models_sign_in_prompt"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(colors.textDim)
                            )
                            Text(
                                text = stringResource(R.string.tools_copilot_offline_pill),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp
                                ),
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.height(22.dp))
                    }
                } else {
                    items(
                        items = uiState.filteredAvailableModels,
                        key = { "${activeProvider.name}_${it.id}" }
                    ) { model ->
                        val isSelected = (isCodeveanCloud ||
                            uiState.customModelIdInput.isBlank() ||
                            uiState.customModelIdInput.trim() == model.id) &&
                            uiState.draftSelectedModelId == model.id
                        ModelRadioRow(
                            model = model,
                            selected = isSelected,
                            onClick = { onSelectModelId(model.id) }
                        )
                        HairlineDivider()
                    }

                    // Custom model ID override input (hidden for Codevean Cloud fixed modes)
                    if (!isCodeveanCloud) {
                        item(key = "custom_model_input") {
                            Spacer(modifier = Modifier.height(14.dp))
                            CodeveanFieldCard(
                                label = stringResource(R.string.tools_ai_custom_model_label),
                                value = uiState.customModelIdInput,
                                onValueChange = onCustomModelIdChanged,
                                placeholder = activeProvider.customModelPlaceholder,
                                monospaceValue = true,
                                testTag = "ai_brain_custom_model_input"
                            )
                            Spacer(modifier = Modifier.height(26.dp))
                        }
                    } else {
                        item(key = "codevean_cloud_spacer") {
                            Spacer(modifier = Modifier.height(22.dp))
                        }
                    }
                }

                // Credentials section: Codevean Cloud GitHub status card vs BYOK key editor
                item {
                    if (isCodeveanCloud) {
                        CodeveanSectionLabel(
                            text = stringResource(R.string.tools_codevean_cloud_section_label)
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(0.5.dp, colors.hairline, colors.cardShape)
                                .padding(16.dp)
                                .testTag("ai_brain_codevean_cloud_card")
                        ) {
                            if (uiState.hasGitHubOAuthToken) {
                                val handle = uiState.github.gitHubUserLogin?.trim().orEmpty()
                                val statusText = if (handle.isNotEmpty()) {
                                    stringResource(R.string.tools_codevean_cloud_connected_handle, handle)
                                } else {
                                    stringResource(R.string.tools_codevean_cloud_connected_generic)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = CodeveanIcons.GitHubMark,
                                        contentDescription = null,
                                        tint = colors.textPrimary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(colors.success)
                                    )
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Medium
                                        ),
                                        color = colors.textPrimary,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("ai_brain_codevean_cloud_status_text")
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.testTag("ai_brain_codevean_cloud_not_connected_text"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(colors.textDim)
                                    )
                                    Text(
                                        text = stringResource(R.string.tools_github_offline_pill),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 11.5.sp
                                        ),
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                                PrimaryPillButton(
                                    text = stringResource(R.string.tools_codevean_cloud_sign_in_github),
                                    onClick = onSignInWithGitHub,
                                    leadingIcon = CodeveanIcons.GitHubMark,
                                    minHeight = 48.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                    testTag = "ai_brain_sign_in_github_button"
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(24.dp))
                    } else if (isGitHubCopilot) {
                        CodeveanSectionLabel(
                            text = stringResource(R.string.tools_copilot_section_label)
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(0.5.dp, colors.hairline, colors.cardShape)
                                .padding(16.dp)
                                .testTag("ai_brain_copilot_card")
                        ) {
                            if (isCopilotConnected) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = CodeveanIcons.GitHubMark,
                                        contentDescription = null,
                                        tint = colors.textPrimary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(colors.success)
                                    )
                                    Text(
                                        text = if (isCopilotViaPrimaryGitHub) {
                                            stringResource(R.string.tools_copilot_connected_via_github)
                                        } else {
                                            stringResource(R.string.tools_copilot_connected_badge)
                                        },
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Medium
                                        ),
                                        color = colors.textPrimary,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("ai_brain_copilot_connected_badge")
                                    )
                                }

                                if (!uiState.maskedGeminiKeyDisplay.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(12.dp))
                                    HairlineDivider()
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = uiState.maskedGeminiKeyDisplay,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily
                                            ),
                                            color = colors.textMuted,
                                            modifier = Modifier.testTag("ai_brain_copilot_masked_token")
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Outlined.Lock,
                                                contentDescription = null,
                                                tint = colors.textSubtle,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "AES-256",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontSize = 10.sp
                                                ),
                                                color = colors.textSubtle
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(14.dp))
                                if (isCopilotViaPrimaryGitHub) {
                                    SecondaryPillButton(
                                        text = if (uiState.apiKeyTestState is ApiKeyTestState.Testing) {
                                            stringResource(R.string.tools_byok_testing)
                                        } else {
                                            stringResource(R.string.tools_byok_test_connection)
                                        },
                                        onClick = onTestConnection,
                                        enabled = uiState.apiKeyTestState !is ApiKeyTestState.Testing,
                                        minHeight = 48.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                        testTag = "ai_brain_test_connection_button"
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clip(colors.innerCardShape)
                                            .clickable(role = Role.Button, onClick = onSignInWithCopilot)
                                            .padding(horizontal = 8.dp, vertical = 10.dp)
                                            .testTag("ai_brain_copilot_reauth_button"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = stringResource(R.string.tools_copilot_reauth_cta),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.Medium
                                            ),
                                            color = colors.textMuted
                                        )
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        SecondaryPillButton(
                                            text = stringResource(R.string.tools_copilot_disconnect_cta),
                                            onClick = onDisconnectCopilot,
                                            minHeight = 48.dp,
                                            modifier = Modifier.weight(1f),
                                            testTag = "ai_brain_copilot_disconnect_button"
                                        )
                                        SecondaryPillButton(
                                            text = if (uiState.apiKeyTestState is ApiKeyTestState.Testing) {
                                                stringResource(R.string.tools_byok_testing)
                                            } else {
                                                stringResource(R.string.tools_byok_test_connection)
                                            },
                                            onClick = onTestConnection,
                                            enabled = uiState.apiKeyTestState !is ApiKeyTestState.Testing,
                                            minHeight = 48.dp,
                                            modifier = Modifier.weight(1f),
                                            testTag = "ai_brain_test_connection_button"
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clip(colors.innerCardShape)
                                            .clickable(role = Role.Button, onClick = onSignInWithCopilot)
                                            .padding(horizontal = 8.dp, vertical = 10.dp)
                                            .testTag("ai_brain_copilot_reauth_button"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = stringResource(R.string.tools_copilot_reauth_cta),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.Medium
                                            ),
                                            color = colors.textMuted
                                        )
                                    }
                                }

                                when (val test = uiState.apiKeyTestState) {
                                    ApiKeyTestState.Idle -> Unit
                                    ApiKeyTestState.Testing -> {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            CircularProgressIndicator(
                                                color = colors.textPrimary,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = stringResource(
                                                    R.string.tools_byok_testing_hint,
                                                    activeProvider.shortLabel
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textMuted
                                            )
                                        }
                                    }
                                    is ApiKeyTestState.Success -> {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = colors.success,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(
                                                    R.string.tools_byok_test_success,
                                                    test.modelsCount,
                                                    activeProvider.shortLabel
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.success
                                            )
                                        }
                                    }
                                    is ApiKeyTestState.Failure -> {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Rounded.ErrorOutline,
                                                contentDescription = null,
                                                tint = colors.error,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = test.message,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.error
                                            )
                                        }
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.testTag("ai_brain_copilot_not_connected_text"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(colors.textDim)
                                    )
                                    Text(
                                        text = stringResource(R.string.tools_copilot_offline_pill),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 11.5.sp
                                        ),
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                                PrimaryPillButton(
                                    text = stringResource(R.string.tools_copilot_sign_in_cta),
                                    onClick = onSignInWithCopilot,
                                    leadingIcon = CodeveanIcons.GitHubMark,
                                    minHeight = 48.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                    testTag = "ai_brain_sign_in_copilot_button"
                                )
                            }
                        }

                        if (isCopilotConnected) {
                            Spacer(modifier = Modifier.height(18.dp))
                            CopilotLiveQuotaSection(
                                usage = uiState.copilotUsage,
                                isLoading = uiState.isLoadingCopilotUsage,
                                errorMessage = uiState.copilotUsageError,
                                onRefresh = onRefreshCopilotUsage
                            )
                        }

                        Spacer(modifier = Modifier.height(24.dp))
                    } else {
                        CodeveanSectionLabel(text = stringResource(R.string.tools_byok_section_label))
                        Spacer(modifier = Modifier.height(10.dp))

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(0.5.dp, colors.hairline, colors.cardShape)
                                .padding(16.dp)
                                .testTag("ai_brain_byok_card")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Key,
                                        contentDescription = null,
                                        tint = colors.textPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = activeProvider.keyTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = colors.textPrimary,
                                        maxLines = 2
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(if (uiState.hasGeminiApiKey) colors.success else colors.textDim)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (uiState.hasGeminiApiKey) "Saved" else "Not set",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (uiState.hasGeminiApiKey) colors.success else colors.textMuted
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            HairlineDivider()
                            Spacer(modifier = Modifier.height(12.dp))

                            // Strictly masked saved key row (NEVER raw plaintext)
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.tools_byok_saved_key_label),
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = colors.textMuted
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Outlined.Lock,
                                            contentDescription = null,
                                            tint = colors.textSubtle,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "AES-256",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontSize = 10.sp
                                            ),
                                            color = colors.textSubtle
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = uiState.maskedGeminiKeyDisplay
                                        ?: stringResource(R.string.tools_byok_no_key_placeholder),
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily
                                    ),
                                    color = if (uiState.hasGeminiApiKey) colors.textPrimary else colors.textDim,
                                    modifier = Modifier.testTag("ai_brain_masked_key_text")
                                )
                            }

                            // Inline masked key entry editor when adding or replacing
                            if (uiState.apiKeyEditorVisible) {
                                Spacer(modifier = Modifier.height(14.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(colors.inputShape)
                                        .background(colors.canvas)
                                        .border(1.dp, colors.textMuted.copy(alpha = 0.45f), colors.inputShape)
                                        .padding(horizontal = 12.dp, vertical = 12.dp)
                                ) {
                                    BasicTextField(
                                        value = uiState.apiKeyDraftInput,
                                        onValueChange = onApiKeyDraftChanged,
                                        singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            color = colors.textPrimary
                                        ),
                                        cursorBrush = SolidColor(colors.textPrimary),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("ai_brain_key_input"),
                                        decorationBox = { inner ->
                                            if (uiState.apiKeyDraftInput.isEmpty()) {
                                                Text(
                                                    text = activeProvider.keyPlaceholder,
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        fontFamily = JetBrainsMonoFontFamily
                                                    ),
                                                    color = colors.textMuted
                                                )
                                            }
                                            inner()
                                        }
                                    )
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    SecondaryPillButton(
                                        text = stringResource(R.string.workspace_delete_cancel),
                                        onClick = onCloseApiKeyEditor,
                                        minHeight = 42.dp,
                                        modifier = Modifier.weight(1f),
                                        testTag = "ai_brain_cancel_key_button"
                                    )
                                    PrimaryPillButton(
                                        text = stringResource(R.string.core_byok_save),
                                        onClick = onSaveApiKey,
                                        minHeight = 42.dp,
                                        modifier = Modifier.weight(1f),
                                        testTag = "ai_brain_save_key_button"
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.height(14.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (uiState.hasGeminiApiKey) {
                                        SecondaryPillButton(
                                            text = stringResource(R.string.tools_byok_remove_key),
                                            onClick = onRemoveApiKey,
                                            minHeight = 42.dp,
                                            modifier = Modifier.weight(1f),
                                            testTag = "ai_brain_remove_key_button"
                                        )
                                    }
                                    SecondaryPillButton(
                                        text = if (uiState.hasGeminiApiKey) {
                                            stringResource(R.string.tools_byok_replace_key)
                                        } else {
                                            stringResource(R.string.tools_byok_add_key)
                                        },
                                        onClick = onOpenApiKeyEditor,
                                        minHeight = 42.dp,
                                        modifier = Modifier.weight(1f),
                                        testTag = "ai_brain_edit_key_button"
                                    )
                                }
                            }

                            // Live Test Connection button + honest inline status
                            Spacer(modifier = Modifier.height(10.dp))
                            SecondaryPillButton(
                                text = if (uiState.apiKeyTestState is ApiKeyTestState.Testing) {
                                    stringResource(R.string.tools_byok_testing)
                                } else {
                                    stringResource(R.string.tools_byok_test_connection)
                                },
                                onClick = onTestConnection,
                                enabled = (uiState.hasGeminiApiKey || activeProvider == AiProvider.CUSTOM_OPENAI) &&
                                    uiState.apiKeyTestState !is ApiKeyTestState.Testing,
                                minHeight = 42.dp,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "ai_brain_test_connection_button"
                            )

                            when (val test = uiState.apiKeyTestState) {
                                ApiKeyTestState.Idle -> Unit
                                ApiKeyTestState.Testing -> {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(
                                            color = colors.textPrimary,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(
                                                R.string.tools_byok_testing_hint,
                                                activeProvider.shortLabel
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textMuted
                                        )
                                    }
                                }
                                is ApiKeyTestState.Success -> {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = colors.success,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(
                                                R.string.tools_byok_test_success,
                                                test.modelsCount,
                                                activeProvider.shortLabel
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.success
                                        )
                                    }
                                }
                                is ApiKeyTestState.Failure -> {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = colors.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = test.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.error
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        // Core Memory shortcut section
                        HairlineDivider()
                        Spacer(modifier = Modifier.height(14.dp))
                        CodeveanSectionLabel(text = stringResource(R.string.core_memory_title).uppercase())
                        Spacer(modifier = Modifier.height(8.dp))
                        val memoryProfile = uiState.userMemory
                        val memoryCount = memoryProfile.memories.size
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(0.5.dp, colors.hairline, colors.cardShape)
                                .clickable(role = Role.Button, onClick = onOpenCoreMemory)
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .testTag("ai_brain_core_memory_row")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.core_memory_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(5.dp)
                                                .clip(CircleShape)
                                                .background(if (memoryProfile.enabled) colors.success else colors.textDim)
                                        )
                                        Text(
                                            text = if (memoryProfile.enabled) {
                                                if (memoryCount > 0) "On · $memoryCount" else "On"
                                            } else {
                                                "Off"
                                            },
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontSize = 11.sp
                                            ),
                                            color = if (memoryProfile.enabled) colors.success else colors.textMuted
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = colors.textSubtle,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
            }

            // Bottom sticky primary CTA (44dp+ height)
            HairlineDivider()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.canvas)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                PrimaryPillButton(
                    text = stringResource(R.string.tools_ai_save_selection),
                    onClick = onSaveModelSelection,
                    minHeight = 46.dp,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "ai_brain_save_selection_button"
                )
            }
        }
    }
}

@Composable
private fun ModelRadioRow(
    model: CoreModelOption,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 14.dp)
            .testTag("ai_brain_model_${model.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = model.displayName,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!model.id.equals(model.displayName, ignoreCase = true)) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = model.id,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        // Accent radio indicator
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .border(
                    width = 1.5.dp,
                    color = if (selected) colors.accent else colors.hairlineStrong,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                )
            }
        }
    }
}
