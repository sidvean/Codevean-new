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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily

/**
 * Screen 26 — Keyboard accessory bar customization.
 * Displays a live 45dp preview strip that immediately reflects the 6 crisp white (#FFFFFF)
 * DataStore toggles below, and directly drives Weave's KeyboardAccessoryBar.
 */
@Composable
fun KeyboardAccessorySettingsScreen(
    settings: CodeveanSettings,
    onNavigateBack: () -> Unit,
    onTogglePairedSymbols: (Boolean) -> Unit,
    onToggleQuickOperators: (Boolean) -> Unit,
    onToggleTabKey: (Boolean) -> Unit,
    onToggleUndoRedo: (Boolean) -> Unit,
    onToggleCursorControls: (Boolean) -> Unit,
    onToggleExtraSymbols: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current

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
            // 44dp header: < Keyboard accessory bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("keyboard_accessory_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.core_back_cd),
                        tint = colors.textPrimary
                    )
                }
                Text(
                    text = stringResource(R.string.tools_row_keyboard_bar_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary
                )
            }
            HairlineDivider()

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("keyboard_accessory_settings_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = LocalFloatingDockBottomPadding.current + 16.dp
                )
            ) {
                item {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.keyboard_accessory_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted
                    )
                    Spacer(modifier = Modifier.height(18.dp))

                    // Live 45dp ACCESSORY PREVIEW strip
                    CodeveanSectionLabel(text = stringResource(R.string.keyboard_accessory_preview_label))
                    Spacer(modifier = Modifier.height(8.dp))
                    LiveAccessoryPreviewStrip(settings = settings)

                    Spacer(modifier = Modifier.height(24.dp))
                    CodeveanSectionLabel(text = stringResource(R.string.keyboard_accessory_visible_controls))
                    Spacer(modifier = Modifier.height(8.dp))

                    AccessoryControlToggleRow(
                        title = stringResource(R.string.keyboard_control_paired_title),
                        subtitle = "{ }  ( )  [ ]",
                        checked = settings.accessoryPairedSymbols,
                        onCheckedChange = onTogglePairedSymbols,
                        testTag = "accessory_toggle_paired_symbols"
                    )
                    HairlineDivider()

                    AccessoryControlToggleRow(
                        title = stringResource(R.string.keyboard_control_operators_title),
                        subtitle = ";  ->  =",
                        checked = settings.accessoryQuickOperators,
                        onCheckedChange = onToggleQuickOperators,
                        testTag = "accessory_toggle_quick_operators"
                    )
                    HairlineDivider()

                    AccessoryControlToggleRow(
                        title = stringResource(R.string.keyboard_control_tab_title),
                        subtitle = "Tab (${settings.tabWidth} spaces)",
                        checked = settings.accessoryTabKey,
                        onCheckedChange = onToggleTabKey,
                        testTag = "accessory_toggle_tab_key"
                    )
                    HairlineDivider()

                    AccessoryControlToggleRow(
                        title = stringResource(R.string.keyboard_control_undo_redo_title),
                        subtitle = "Undo · Redo",
                        checked = settings.accessoryUndoRedo,
                        onCheckedChange = onToggleUndoRedo,
                        testTag = "accessory_toggle_undo_redo"
                    )
                    HairlineDivider()

                    AccessoryControlToggleRow(
                        title = stringResource(R.string.keyboard_control_cursor_title),
                        subtitle = "<  >",
                        checked = settings.accessoryCursorControls,
                        onCheckedChange = onToggleCursorControls,
                        testTag = "accessory_toggle_cursor_controls"
                    )
                    HairlineDivider()

                    AccessoryControlToggleRow(
                        title = stringResource(R.string.keyboard_control_extra_title),
                        subtitle = "|  \\  :  \"\"",
                        checked = settings.accessoryExtraSymbols,
                        onCheckedChange = onToggleExtraSymbols,
                        testTag = "accessory_toggle_extra_symbols"
                    )
                    HairlineDivider()

                    Spacer(modifier = Modifier.height(20.dp))

                    PrimaryPillButton(
                        text = stringResource(R.string.core_done_cta),
                        onClick = onNavigateBack,
                        minHeight = 46.dp,
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "keyboard_accessory_done_button"
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveAccessoryPreviewStrip(settings: CodeveanSettings) {
    val colors = LocalCodeveanColors.current
    val hasAnyControl = settings.accessoryUndoRedo ||
        settings.accessoryCursorControls ||
        settings.accessoryTabKey ||
        settings.accessoryPairedSymbols ||
        settings.accessoryQuickOperators ||
        settings.accessoryExtraSymbols

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surface)
            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("keyboard_accessory_preview_strip"),
        contentAlignment = Alignment.CenterStart
    ) {
        if (!hasAnyControl) {
            Text(
                text = stringResource(R.string.keyboard_accessory_preview_empty),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )
        } else {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (settings.accessoryUndoRedo) {
                    PreviewIconKey(icon = Icons.AutoMirrored.Rounded.Undo)
                    PreviewIconKey(icon = Icons.AutoMirrored.Rounded.Redo)
                }
                if (settings.accessoryCursorControls) {
                    PreviewIconKey(icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft)
                    PreviewIconKey(icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight)
                }
                if (settings.accessoryTabKey) {
                    PreviewTokenKey("Tab")
                }
                if (settings.accessoryPairedSymbols) {
                    listOf("{}", "()", "[]").forEach { PreviewTokenKey(it) }
                }
                if (settings.accessoryQuickOperators) {
                    listOf(";", "->", "=").forEach { PreviewTokenKey(it) }
                }
                if (settings.accessoryExtraSymbols) {
                    listOf("|", "\\", ":", "\"\"").forEach { PreviewTokenKey(it) }
                }
            }
        }
    }
}

@Composable
private fun PreviewTokenKey(text: String) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 34.dp, minHeight = 32.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(colors.canvas)
            .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 12.sp
            ),
            color = colors.redDot
        )
    }
}

@Composable
private fun PreviewIconKey(icon: ImageVector) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 34.dp, minHeight = 32.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(colors.canvas)
            .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.redDot,
            modifier = Modifier.size(15.dp)
        )
    }
}

@Composable
private fun AccessoryControlToggleRow(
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
            .defaultMinSize(minHeight = 56.dp)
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
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 12.sp
                ),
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
