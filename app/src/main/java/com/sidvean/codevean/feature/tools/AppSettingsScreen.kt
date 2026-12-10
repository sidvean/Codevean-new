package com.sidvean.codevean.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.EditorThemeMode
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import java.net.URI

/**
 * Screen 19 — App settings.
 * Grouped Carbon Surface Cards live-wired to [SettingsRepository] with immediate persistence,
 * tactile haptic confirmation, a live JetBrains Mono editor preview, visual theme swatches,
 * and a dedicated ModalBottomSheet for Custom Runner configuration.
 */
@Composable
fun AppSettingsScreen(
    uiState: ToolsUiState,
    onNavigateBack: () -> Unit,
    onFontSizeChanged: (Int) -> Unit,
    onTabWidthChanged: (Int) -> Unit,
    onWordWrapChanged: (Boolean) -> Unit,
    onAutoSaveChanged: (Boolean) -> Unit,
    onThemeModeChanged: (EditorThemeMode) -> Unit,
    onOpenKeyboardAccessory: () -> Unit,
    onClearOfflineCache: () -> Unit,
    onCustomRunnerUrlChanged: (String) -> Unit,
    onCustomRunnerTokenChanged: (String) -> Unit,
    onSaveCustomRunner: () -> Unit,
    onClearCustomRunnerToken: () -> Unit,
    onTestCustomRunnerHealth: () -> Unit,
    onClearCustomRunner: () -> Unit = {
        onCustomRunnerUrlChanged("")
        onClearCustomRunnerToken()
        onSaveCustomRunner()
    },
    onResetCustomRunnerDraft: () -> Unit = {},
    updateUiState: UpdateUiState = UpdateUiState.Idle,
    onCheckForUpdates: () -> Unit = {},
    onOpenUpdatePrompt: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val settings = uiState.settings
    var showCustomRunnerSheet by rememberSaveable { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            // Top bar: < App settings (Newsreader display title)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("app_settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.core_back_cd),
                        tint = colors.textPrimary
                    )
                }
                Text(
                    text = stringResource(R.string.account_app_settings),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary
                )
            }
            HairlineDivider()

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("app_settings_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 18.dp,
                    bottom = LocalFloatingDockBottomPadding.current + 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                // 01 / EDITOR
                item(key = "section_editor") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CarbonSettingsSectionHeader(
                            index = "01",
                            title = stringResource(R.string.settings_section_editor)
                        )
                        CarbonSettingsCard {
                            // Live 3-line JetBrains Mono Kotlin preview
                            LiveEditorPreviewCard(
                                fontSizeSp = settings.editorFontSizeSp,
                                tabWidth = settings.tabWidth,
                                themeMode = settings.themeMode,
                                modifier = Modifier.padding(14.dp)
                            )
                            HairlineDivider()

                            // Font size stepper (10–24sp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_font_size_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    StepperIconButton(
                                        icon = Icons.Rounded.Remove,
                                        contentDescription = stringResource(R.string.settings_font_decrease_cd),
                                        enabled = settings.editorFontSizeSp > 10,
                                        onClick = {
                                            haptics.navTick()
                                            onFontSizeChanged(settings.editorFontSizeSp - 1)
                                        },
                                        testTag = "settings_font_minus"
                                    )
                                    Text(
                                        text = "${settings.editorFontSizeSp}sp",
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily
                                        ),
                                        color = colors.textPrimary,
                                        modifier = Modifier.testTag("settings_font_value")
                                    )
                                    StepperIconButton(
                                        icon = Icons.Rounded.Add,
                                        contentDescription = stringResource(R.string.settings_font_increase_cd),
                                        enabled = settings.editorFontSizeSp < 24,
                                        onClick = {
                                            haptics.navTick()
                                            onFontSizeChanged(settings.editorFontSizeSp + 1)
                                        },
                                        testTag = "settings_font_plus"
                                    )
                                }
                            }
                            HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                            // Tab width segmented pill (2 / 4)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_tab_width_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SettingsSegmentChip(
                                        label = "2",
                                        selected = settings.tabWidth == 2,
                                        onClick = {
                                            haptics.navTick()
                                            onTabWidthChanged(2)
                                        },
                                        testTag = "settings_tab_width_2"
                                    )
                                    SettingsSegmentChip(
                                        label = "4",
                                        selected = settings.tabWidth == 4,
                                        onClick = {
                                            haptics.navTick()
                                            onTabWidthChanged(4)
                                        },
                                        testTag = "settings_tab_width_4"
                                    )
                                }
                            }
                            HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                            // Word wrap toggle
                            SettingsToggleRow(
                                title = stringResource(R.string.settings_word_wrap_title),
                                checked = settings.wordWrap,
                                onCheckedChange = { enabled ->
                                    haptics.navTick()
                                    onWordWrapChanged(enabled)
                                },
                                testTag = "settings_word_wrap_toggle"
                            )
                            HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                            // Auto-save toggle
                            SettingsToggleRow(
                                title = stringResource(R.string.settings_auto_save_title),
                                checked = settings.autoSave,
                                onCheckedChange = { enabled ->
                                    haptics.navTick()
                                    onAutoSaveChanged(enabled)
                                },
                                testTag = "settings_auto_save_toggle"
                            )
                            HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                            // Keyboard accessory bar >
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .clickable(role = Role.Button, onClick = onOpenKeyboardAccessory)
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .testTag("settings_keyboard_accessory_row"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.tools_row_keyboard_bar_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.textSubtle,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                // 02 / APPEARANCE
                item(key = "section_appearance") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CarbonSettingsSectionHeader(
                            index = "02",
                            title = stringResource(R.string.settings_section_appearance)
                        )
                        CarbonSettingsCard {
                            ThemeSwatchRow(
                                selectedMode = settings.themeMode,
                                onSelect = { mode ->
                                    if (mode != settings.themeMode) {
                                        haptics.navTick()
                                        onThemeModeChanged(mode)
                                    }
                                },
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                }

                // 03 / EXECUTION & RUNNER
                item(key = "section_runner") {
                    val runnerStatus = resolveCustomRunnerStatus(uiState)
                    val runnerHost = settings.customRunnerUrl.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                        runCatching { URI(raw).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: raw
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CarbonSettingsSectionHeader(
                            index = "03",
                            title = stringResource(R.string.settings_section_execution_runner)
                        )
                        CarbonSettingsCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 60.dp)
                                    .clickable(role = Role.Button) { showCustomRunnerSheet = true }
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                                    .testTag("settings_cloud_runner_card"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_custom_runner_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    if (runnerHost != null) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = runnerHost,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily
                                            ),
                                            color = colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    RunnerStatusPill(
                                        status = runnerStatus,
                                        modifier = Modifier.testTag("settings_cloud_runner_status_pill")
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = colors.textSubtle,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 04 / STORAGE & UPDATES
                item(key = "section_storage_updates") {
                    val isBusy = updateUiState is UpdateUiState.Checking ||
                        updateUiState is UpdateUiState.Downloading
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CarbonSettingsSectionHeader(
                            index = "04",
                            title = stringResource(R.string.settings_section_storage_updates)
                        )
                        CarbonSettingsCard {
                            // Clear offline cache row with live cache size badge
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 60.dp)
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.settings_clear_offline_cache_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = uiState.cacheSizeLabel,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily
                                        ),
                                        color = colors.textMuted,
                                        modifier = Modifier.testTag("settings_cache_size_value")
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                SettingsCompactActionPill(
                                    label = if (uiState.isClearingCache) {
                                        stringResource(R.string.settings_clearing_cache)
                                    } else {
                                        stringResource(R.string.settings_clear_cta_short)
                                    },
                                    enabled = !uiState.isClearingCache,
                                    onClick = onClearOfflineCache,
                                    testTag = "settings_clear_cache_button"
                                )
                            }
                            HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                            // App updates row with live version + status + Check/Update/Install pill
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 64.dp)
                                    .clickable(
                                        enabled = !isBusy,
                                        role = Role.Button,
                                        onClick = {
                                            when (updateUiState) {
                                                is UpdateUiState.UpdateAvailable,
                                                is UpdateUiState.ReadyToInstall -> onOpenUpdatePrompt()
                                                else -> onCheckForUpdates()
                                            }
                                        }
                                    )
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .testTag("settings_check_updates_row"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.settings_app_updates_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = "v${BuildConfig.VERSION_NAME}",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontSize = 10.5.sp,
                                                letterSpacing = 0.2.sp
                                            ),
                                            color = colors.textMuted,
                                            modifier = Modifier.testTag("settings_installed_version_value")
                                        )
                                    }
                                    val statusText = when (updateUiState) {
                                        UpdateUiState.Idle -> null
                                        UpdateUiState.Checking -> stringResource(R.string.settings_updates_checking)
                                        is UpdateUiState.UpToDate -> stringResource(R.string.settings_updates_up_to_date)
                                        is UpdateUiState.UpdateAvailable -> stringResource(
                                            R.string.settings_updates_available,
                                            updateUiState.info.remoteVersionName
                                        )
                                        is UpdateUiState.Downloading -> {
                                            val pct = if (updateUiState.progress >= 0f) {
                                                (updateUiState.progress * 100f).toInt().coerceIn(0, 100)
                                            } else {
                                                0
                                            }
                                            stringResource(R.string.settings_updates_downloading, pct)
                                        }
                                        is UpdateUiState.ReadyToInstall -> stringResource(R.string.settings_updates_ready)
                                        is UpdateUiState.Error -> updateUiState.message
                                    }
                                    if (statusText != null) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        val statusColor = when (updateUiState) {
                                            is UpdateUiState.UpToDate -> colors.success
                                            is UpdateUiState.UpdateAvailable,
                                            is UpdateUiState.ReadyToInstall,
                                            is UpdateUiState.Error -> colors.redDot
                                            else -> colors.textMuted
                                        }
                                        Text(
                                            text = statusText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = statusColor,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("settings_check_updates_status")
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                when (updateUiState) {
                                    UpdateUiState.Checking,
                                    is UpdateUiState.Downloading -> {
                                        CircularProgressIndicator(
                                            color = colors.textPrimary,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    is UpdateUiState.UpToDate -> {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = colors.success,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    is UpdateUiState.UpdateAvailable -> {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            RedDotIndicator(size = 6.dp)
                                            SettingsCompactActionPill(
                                                label = stringResource(R.string.settings_updates_update_cta),
                                                enabled = true,
                                                onClick = onOpenUpdatePrompt,
                                                emphasize = true
                                            )
                                        }
                                    }
                                    is UpdateUiState.ReadyToInstall -> {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            RedDotIndicator(size = 6.dp)
                                            SettingsCompactActionPill(
                                                label = stringResource(R.string.settings_updates_install_cta),
                                                enabled = true,
                                                onClick = onOpenUpdatePrompt,
                                                emphasize = true
                                            )
                                        }
                                    }
                                    else -> {
                                        SettingsCompactActionPill(
                                            label = stringResource(R.string.settings_updates_check_cta),
                                            enabled = true,
                                            onClick = onCheckForUpdates
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCustomRunnerSheet) {
        CustomRunnerModalSheet(
            uiState = uiState,
            onDismiss = {
                showCustomRunnerSheet = false
                onResetCustomRunnerDraft()
            },
            onCustomRunnerUrlChanged = onCustomRunnerUrlChanged,
            onCustomRunnerTokenChanged = onCustomRunnerTokenChanged,
            onSaveCustomRunner = {
                haptics.navTick()
                onSaveCustomRunner()
            },
            onClearCustomRunner = {
                haptics.navTick()
                onClearCustomRunner()
            },
            onClearCustomRunnerToken = {
                haptics.navTick()
                onClearCustomRunnerToken()
            },
            onTestCustomRunnerHealth = onTestCustomRunnerHealth
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(12.dp))
        CarbonWhiteSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun StepperIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(colors.canvas)
                .border(1.dp, colors.hairline, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) colors.textPrimary else colors.textDim,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun SettingsSegmentChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 34.dp, minWidth = 44.dp)
                .clip(CircleShape)
                .background(if (selected) colors.textPrimary else colors.canvas)
                .border(
                    width = 1.dp,
                    color = if (selected) colors.textPrimary else colors.hairline,
                    shape = CircleShape
                )
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) colors.canvas else colors.textSecondary
            )
        }
    }
}

@Composable
private fun SettingsCompactActionPill(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    emphasize: Boolean = false,
    testTag: String? = null
) {
    val colors = LocalCodeveanColors.current
    val bgColor = when {
        !enabled -> colors.canvas
        emphasize -> colors.primaryButtonBg
        else -> colors.canvas
    }
    val borderColor = when {
        !enabled -> colors.hairline
        emphasize -> colors.primaryButtonBg
        else -> colors.hairlineStrong
    }
    val textColor = when {
        !enabled -> colors.textDim
        emphasize -> colors.primaryButtonContent
        else -> colors.textPrimary
    }

    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp, minWidth = 64.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .let { if (testTag != null) it.testTag(testTag) else it },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 36.dp, minWidth = 64.dp)
                .clip(CircleShape)
                .background(bgColor)
                .border(1.dp, borderColor, CircleShape)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = textColor,
                maxLines = 1
            )
        }
    }
}
