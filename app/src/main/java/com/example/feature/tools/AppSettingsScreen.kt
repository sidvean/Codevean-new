package com.example.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.data.preferences.EditorThemeMode
import com.example.core.designsystem.CodeveanSectionLabel
import com.example.core.designsystem.HairlineDivider
import com.example.core.designsystem.LocalCodeveanColors
import com.example.core.designsystem.RobotoMonoFontFamily
import com.example.core.designsystem.SecondaryPillButton

/**
 * Screen 19 — App settings.
 * Flat hairline-separated rows live-wired to [SettingsRepository] so Weave's SoraEditorHost
 * updates immediately (Font size, Tab width, Word wrap, Auto-save, Theme) plus real cacheDir management.
 * Standard preference toggles strictly use Crisp White (#FFFFFF) thumbs via [CarbonWhiteSwitch].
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
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val settings = uiState.settings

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
            // 44dp header: < App settings
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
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
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary
                )
            }
            HairlineDivider()

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                    .testTag("app_settings_list")
            ) {
                // EDITOR section
                item {
                    Spacer(modifier = Modifier.height(18.dp))
                    CodeveanSectionLabel(text = stringResource(R.string.settings_section_editor))
                    Spacer(modifier = Modifier.height(8.dp))

                    // Font size stepper (10–24sp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 58.dp)
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_font_size_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary
                            )
                            Text(
                                text = stringResource(R.string.settings_font_size_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StepperIconButton(
                                icon = Icons.Rounded.Remove,
                                contentDescription = stringResource(R.string.settings_font_decrease_cd),
                                enabled = settings.editorFontSizeSp > 10,
                                onClick = { onFontSizeChanged(settings.editorFontSizeSp - 1) },
                                testTag = "settings_font_minus"
                            )
                            Text(
                                text = "${settings.editorFontSizeSp}sp",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontFamily = RobotoMonoFontFamily
                                ),
                                color = colors.textPrimary,
                                modifier = Modifier.testTag("settings_font_value")
                            )
                            StepperIconButton(
                                icon = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.settings_font_increase_cd),
                                enabled = settings.editorFontSizeSp < 24,
                                onClick = { onFontSizeChanged(settings.editorFontSizeSp + 1) },
                                testTag = "settings_font_plus"
                            )
                        }
                    }
                    HairlineDivider()

                    // Tab width (2 / 4)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 58.dp)
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_tab_width_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary
                            )
                            Text(
                                text = stringResource(R.string.settings_tab_width_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SettingsSegmentChip(
                                label = "2",
                                selected = settings.tabWidth == 2,
                                onClick = { onTabWidthChanged(2) },
                                testTag = "settings_tab_width_2"
                            )
                            SettingsSegmentChip(
                                label = "4",
                                selected = settings.tabWidth == 4,
                                onClick = { onTabWidthChanged(4) },
                                testTag = "settings_tab_width_4"
                            )
                        }
                    }
                    HairlineDivider()

                    // Word wrap (Crisp White toggle)
                    SettingsToggleRow(
                        title = stringResource(R.string.settings_word_wrap_title),
                        subtitle = stringResource(R.string.settings_word_wrap_subtitle),
                        checked = settings.wordWrap,
                        onCheckedChange = onWordWrapChanged,
                        testTag = "settings_word_wrap_toggle"
                    )
                    HairlineDivider()

                    // Auto-save (Crisp White toggle)
                    SettingsToggleRow(
                        title = stringResource(R.string.settings_auto_save_title),
                        subtitle = stringResource(R.string.settings_auto_save_subtitle),
                        checked = settings.autoSave,
                        onCheckedChange = onAutoSaveChanged,
                        testTag = "settings_auto_save_toggle"
                    )
                    HairlineDivider()

                    // Keyboard accessory bar link
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 58.dp)
                            .clickable(role = Role.Button, onClick = onOpenKeyboardAccessory)
                            .padding(vertical = 10.dp)
                            .testTag("settings_keyboard_accessory_row"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.tools_row_keyboard_bar_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary
                            )
                            Text(
                                text = stringResource(R.string.tools_row_keyboard_bar_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.textSubtle,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    HairlineDivider()
                }

                // APPEARANCE section
                item {
                    Spacer(modifier = Modifier.height(24.dp))
                    CodeveanSectionLabel(text = stringResource(R.string.settings_section_appearance))
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 58.dp)
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_theme_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary
                            )
                            Text(
                                text = stringResource(R.string.settings_theme_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SettingsSegmentChip(
                                label = stringResource(R.string.settings_theme_oled),
                                selected = settings.themeMode == EditorThemeMode.OLED_BLACK,
                                onClick = { onThemeModeChanged(EditorThemeMode.OLED_BLACK) },
                                testTag = "settings_theme_oled"
                            )
                            SettingsSegmentChip(
                                label = stringResource(R.string.settings_theme_dark),
                                selected = settings.themeMode == EditorThemeMode.DARK,
                                onClick = { onThemeModeChanged(EditorThemeMode.DARK) },
                                testTag = "settings_theme_dark"
                            )
                        }
                    }
                    HairlineDivider()
                }

                // STORAGE & OFFLINE ENGINE section
                item {
                    Spacer(modifier = Modifier.height(24.dp))
                    CodeveanSectionLabel(text = stringResource(R.string.settings_section_storage))
                    Spacer(modifier = Modifier.height(10.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.settings_cache_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(R.string.settings_cache_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = uiState.cacheSizeLabel,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontFamily = RobotoMonoFontFamily
                                ),
                                color = colors.textPrimary,
                                modifier = Modifier.testTag("settings_cache_size_value")
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        SecondaryPillButton(
                            text = if (uiState.isClearingCache) {
                                stringResource(R.string.settings_clearing_cache)
                            } else {
                                stringResource(R.string.settings_clear_cache_cta)
                            },
                            onClick = onClearOfflineCache,
                            enabled = !uiState.isClearingCache,
                            minHeight = 42.dp,
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "settings_clear_cache_button"
                        )
                    }
                    Spacer(modifier = Modifier.height(30.dp))
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 58.dp)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )
        }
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
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(testTag),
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
            .defaultMinSize(minHeight = 34.dp, minWidth = 40.dp)
            .clip(CircleShape)
            .background(if (selected) colors.textPrimary else colors.surface)
            .border(
                width = 1.dp,
                color = if (selected) colors.textPrimary else colors.hairline,
                shape = CircleShape
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 12.sp
            ),
            color = if (selected) colors.canvas else colors.textMuted
        )
    }
}
