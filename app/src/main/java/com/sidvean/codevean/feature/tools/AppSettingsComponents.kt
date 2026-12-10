package com.sidvean.codevean.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.EditorThemeMode
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.designsystem.CodeveanPalette
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle

@Composable
internal fun CarbonSettingsSectionHeader(
    index: String,
    title: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "$index /",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                letterSpacing = 1.2.sp
            ),
            color = colors.textSubtle
        )
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp,
                letterSpacing = 1.2.sp
            ),
            color = colors.textMuted
        )
    }
}

@Composable
internal fun CarbonSettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape),
        content = content
    )
}

@Immutable
private data class ThemePreviewTokens(
    val canvas: Color,
    val surface: Color,
    val hairline: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val keyword: Color,
    val stringLiteral: Color,
    val accentDot: Color
)

private fun previewTokensFor(mode: EditorThemeMode): ThemePreviewTokens = when (mode) {
    EditorThemeMode.OLED_BLACK -> ThemePreviewTokens(
        canvas = CodeveanPalette.CarbonBlack,
        surface = CodeveanPalette.CarbonSurface,
        hairline = CodeveanPalette.CarbonHairline,
        textPrimary = CodeveanPalette.CrispWhite,
        textMuted = CodeveanPalette.CarbonTextSubtle,
        keyword = CodeveanPalette.CodeBlue,
        stringLiteral = CodeveanPalette.SuccessGreen,
        accentDot = CodeveanPalette.CarbonRedDot
    )
    EditorThemeMode.DARK -> ThemePreviewTokens(
        canvas = Color(0xFF0E0E10),
        surface = Color(0xFF151518),
        hairline = Color(0xFF26262B),
        textPrimary = CodeveanPalette.CrispWhite,
        textMuted = CodeveanPalette.CarbonTextMuted,
        keyword = CodeveanPalette.CodeBlue,
        stringLiteral = CodeveanPalette.SuccessGreen,
        accentDot = CodeveanPalette.CarbonRedDot
    )
    EditorThemeMode.PAPER -> ThemePreviewTokens(
        canvas = CodeveanPalette.Paper,
        surface = CodeveanPalette.PaperLift,
        hairline = CodeveanPalette.PaperHairlineStrong,
        textPrimary = CodeveanPalette.Ink,
        textMuted = CodeveanPalette.InkMuted,
        keyword = CodeveanPalette.Bone,
        stringLiteral = CodeveanPalette.InkDim,
        accentDot = CodeveanPalette.Sun
    )
}

/**
 * Compact 3-line read-only Kotlin snippet rendered in JetBrains Mono that responds live
 * to Font Size (10–24sp), Tab Width (2 / 4), and Theme (OLED / Dark / Paper).
 */
@Composable
internal fun LiveEditorPreviewCard(
    fontSizeSp: Int,
    tabWidth: Int,
    themeMode: EditorThemeMode,
    modifier: Modifier = Modifier
) {
    val preview = remember(themeMode) { previewTokensFor(themeMode) }
    val indent = remember(tabWidth) { " ".repeat(tabWidth.coerceIn(2, 8)) }
    val codeSize = fontSizeSp.coerceIn(10, 24).sp
    val codeLineHeight = (fontSizeSp.coerceIn(10, 24) * 1.45f).sp
    val shape = RoundedCornerShape(12.dp)

    val line1 = remember(preview) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = preview.keyword)) { append("fun ") }
            withStyle(SpanStyle(color = preview.textPrimary)) { append("weave(tab: Int) {") }
        }
    }
    val line2 = remember(preview, indent, fontSizeSp) {
        buildAnnotatedString {
            append(indent)
            withStyle(SpanStyle(color = preview.keyword)) { append("val ") }
            withStyle(SpanStyle(color = preview.textPrimary)) { append("size = ") }
            withStyle(SpanStyle(color = preview.accentDot)) { append("${fontSizeSp}") }
        }
    }
    val line3 = remember(preview, indent) {
        buildAnnotatedString {
            append(indent)
            withStyle(SpanStyle(color = preview.textPrimary)) { append("println(") }
            withStyle(SpanStyle(color = preview.stringLiteral)) { append("\"Ready\"") }
            withStyle(SpanStyle(color = preview.textPrimary)) { append(")") }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(preview.canvas)
            .border(1.dp, preview.hairline, shape)
            .testTag("settings_editor_preview_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(preview.surface)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(preview.accentDot)
                )
                Text(
                    text = stringResource(R.string.settings_preview_filename),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        letterSpacing = 0.4.sp
                    ),
                    color = preview.textPrimary
                )
            }
            Text(
                text = "${fontSizeSp}sp · ${tabWidth}sp",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    letterSpacing = 0.4.sp
                ),
                color = preview.textMuted
            )
        }
        HairlineDivider(color = preview.hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(horizontalAlignment = Alignment.End) {
                listOf("1", "2", "3").forEach { num ->
                    Text(
                        text = num,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = codeSize,
                            lineHeight = codeLineHeight
                        ),
                        color = preview.textMuted,
                        maxLines = 1
                    )
                }
            }
            Column {
                listOf(line1, line2, line3).forEach { codeLine ->
                    Text(
                        text = codeLine,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = codeSize,
                            lineHeight = codeLineHeight
                        ),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

/**
 * 3 side-by-side compact Visual Theme Swatch Cards (OLED, Dark, Paper)
 * showing miniature canvas/surface/text/red-dot previews with an active selection border.
 */
@Composable
internal fun ThemeSwatchRow(
    selectedMode: EditorThemeMode,
    onSelect: (EditorThemeMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val swatches = listOf(
        Triple(EditorThemeMode.OLED_BLACK, stringResource(R.string.settings_theme_oled_short), "settings_theme_oled"),
        Triple(EditorThemeMode.DARK, stringResource(R.string.settings_theme_dark), "settings_theme_dark"),
        Triple(EditorThemeMode.PAPER, stringResource(R.string.settings_theme_paper), "settings_theme_paper")
    )
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        swatches.forEach { (mode, label, tag) ->
            ThemeSwatchCard(
                mode = mode,
                label = label,
                selected = selectedMode == mode,
                onClick = { onSelect(mode) },
                testTag = tag,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ThemeSwatchCard(
    mode: EditorThemeMode,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val preview = remember(mode) { previewTokensFor(mode) }
    val shape = RoundedCornerShape(12.dp)
    val borderColor = if (selected) colors.redDot else colors.hairline
    val borderWidth = if (selected) 1.5.dp else 1.dp

    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 92.dp)
            .clip(shape)
            .background(colors.canvas)
            .border(borderWidth, borderColor, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(8.dp)
            .testTag(testTag),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Miniature UI preview window
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(preview.canvas)
                .border(1.dp, preview.hairline, RoundedCornerShape(8.dp))
                .padding(7.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .width(24.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(preview.textPrimary.copy(alpha = 0.85f))
                )
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(preview.accentDot)
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(preview.surface)
                    .padding(horizontal = 5.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(preview.keyword.copy(alpha = 0.85f))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.5f)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(preview.textMuted.copy(alpha = 0.7f))
                )
            }
        }

        // Theme name + active dot
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (selected) {
                RedDotIndicator(size = 5.dp)
                Spacer(modifier = Modifier.width(5.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) colors.textPrimary else colors.textMuted,
                maxLines = 1
            )
        }
    }
}

internal enum class CustomRunnerStatus {
    OFF,
    CONFIGURED,
    HEALTHY
}

internal fun resolveCustomRunnerStatus(uiState: ToolsUiState): CustomRunnerStatus = when {
    uiState.settings.customRunnerUrl.isBlank() -> CustomRunnerStatus.OFF
    uiState.isCustomRunnerHealthy -> CustomRunnerStatus.HEALTHY
    else -> CustomRunnerStatus.CONFIGURED
}

@Composable
internal fun RunnerStatusPill(
    status: CustomRunnerStatus,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val (label, dotColor, textColor) = when (status) {
        CustomRunnerStatus.OFF -> Triple(
            stringResource(R.string.settings_runner_status_off),
            colors.textDim,
            colors.textMuted
        )
        CustomRunnerStatus.CONFIGURED -> Triple(
            stringResource(R.string.settings_runner_status_configured),
            colors.redDot,
            colors.textPrimary
        )
        CustomRunnerStatus.HEALTHY -> Triple(
            stringResource(R.string.settings_runner_status_healthy),
            colors.success,
            colors.success
        )
    }

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(colors.canvas)
            .border(
                width = 1.dp,
                color = if (status == CustomRunnerStatus.HEALTHY) {
                    colors.success.copy(alpha = 0.45f)
                } else {
                    colors.hairline
                },
                shape = CircleShape
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.5.sp,
                letterSpacing = 0.3.sp,
                fontWeight = FontWeight.Medium
            ),
            color = textColor,
            maxLines = 1
        )
    }
}

/**
 * Modal bottom sheet housing Custom Runner URL, masked Bearer token,
 * scoped dirty-state validation, Test Health, Save, and Clear actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomRunnerModalSheet(
    uiState: ToolsUiState,
    onDismiss: () -> Unit,
    onCustomRunnerUrlChanged: (String) -> Unit,
    onCustomRunnerTokenChanged: (String) -> Unit,
    onSaveCustomRunner: () -> Unit,
    onClearCustomRunner: () -> Unit,
    onClearCustomRunnerToken: () -> Unit,
    onTestCustomRunnerHealth: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showRunnerToken by rememberSaveable { mutableStateOf(false) }

    val trimmedDraftUrl = uiState.customRunnerUrlInput.trim()
    val persistedUrl = uiState.settings.customRunnerUrl.trim()
    val isDirty = trimmedDraftUrl != persistedUrl || uiState.customRunnerTokenInput.isNotBlank()
    val urlValidationError = remember(trimmedDraftUrl) {
        if (trimmedDraftUrl.isEmpty()) {
            null
        } else {
            ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(trimmedDraftUrl)
                .exceptionOrNull()?.message
        }
    }
    val canSave = isDirty && urlValidationError == null
    val canClear = persistedUrl.isNotEmpty() ||
        trimmedDraftUrl.isNotEmpty() ||
        uiState.hasCustomRunnerToken ||
        uiState.customRunnerTokenInput.isNotBlank()
    val runnerStatus = resolveCustomRunnerStatus(uiState)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("settings_cloud_runner_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = stringResource(R.string.settings_custom_runner_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary
                    )
                    RunnerStatusPill(status = runnerStatus)
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("settings_cloud_runner_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (isDirty) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.testTag("settings_cloud_runner_dirty_indicator")
                ) {
                    RedDotIndicator(size = 5.dp)
                    Text(
                        text = stringResource(R.string.settings_cloud_runner_unsaved),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp
                        ),
                        color = colors.textMuted
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Runner URL input
            Text(
                text = stringResource(R.string.settings_cloud_runner_url_label).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted
            )
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.canvas)
                    .border(
                        width = 1.dp,
                        color = if (urlValidationError != null) colors.redDot else colors.hairline,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = uiState.customRunnerUrlInput,
                    onValueChange = onCustomRunnerUrlChanged,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        color = colors.textPrimary
                    ),
                    cursorBrush = SolidColor(colors.textPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_cloud_runner_url_input"),
                    decorationBox = { inner ->
                        if (uiState.customRunnerUrlInput.isEmpty()) {
                            Text(
                                text = stringResource(R.string.settings_cloud_runner_url_placeholder),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily
                                ),
                                color = colors.textDim
                            )
                        }
                        inner()
                    }
                )
            }
            if (urlValidationError != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = urlValidationError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.redDot,
                    modifier = Modifier.testTag("settings_cloud_runner_url_error")
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Masked Bearer Token input
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.settings_cloud_runner_token_label).uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted
                )
                if (uiState.hasCustomRunnerToken) {
                    Text(
                        text = stringResource(R.string.settings_cloud_runner_clear_token),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(role = Role.Button, onClick = onClearCustomRunnerToken)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag("settings_cloud_runner_clear_token_button")
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = uiState.customRunnerTokenInput,
                        onValueChange = onCustomRunnerTokenChanged,
                        singleLine = true,
                        visualTransformation = if (showRunnerToken) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.textPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_cloud_runner_token_input"),
                        decorationBox = { inner ->
                            if (uiState.customRunnerTokenInput.isEmpty()) {
                                Text(
                                    text = if (uiState.hasCustomRunnerToken) {
                                        stringResource(R.string.settings_cloud_runner_token_saved_placeholder)
                                    } else {
                                        stringResource(R.string.settings_cloud_runner_token_placeholder)
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily
                                    ),
                                    color = colors.textDim
                                )
                            }
                            inner()
                        }
                    )
                }
                IconButton(
                    onClick = { showRunnerToken = !showRunnerToken },
                    modifier = Modifier.testTag("settings_cloud_runner_token_visibility_button")
                ) {
                    Icon(
                        imageVector = if (showRunnerToken) {
                            Icons.Outlined.VisibilityOff
                        } else {
                            Icons.Outlined.Visibility
                        },
                        contentDescription = stringResource(R.string.settings_cloud_runner_toggle_token_cd),
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (uiState.isTestingCustomRunner || !uiState.customRunnerHealthMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("settings_cloud_runner_status_row"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when {
                        uiState.isTestingCustomRunner -> {
                            CircularProgressIndicator(
                                color = colors.textPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        uiState.isCustomRunnerHealthError -> {
                            RedDotIndicator(size = 7.dp)
                        }
                        else -> {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = colors.success,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = uiState.customRunnerHealthMessage
                            ?: stringResource(R.string.settings_cloud_runner_testing_cta),
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            uiState.isTestingCustomRunner -> colors.textMuted
                            uiState.isCustomRunnerHealthError -> colors.redDot
                            else -> colors.success
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SecondaryPillButton(
                    text = if (uiState.isTestingCustomRunner) {
                        stringResource(R.string.settings_cloud_runner_testing_cta)
                    } else {
                        stringResource(R.string.settings_cloud_runner_test_cta)
                    },
                    onClick = onTestCustomRunnerHealth,
                    enabled = !uiState.isTestingCustomRunner &&
                        urlValidationError == null &&
                        (trimmedDraftUrl.isNotEmpty() || persistedUrl.isNotEmpty()),
                    minHeight = 48.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "settings_cloud_runner_test_button"
                )
                PrimaryPillButton(
                    text = stringResource(R.string.settings_cloud_runner_save_cta),
                    onClick = onSaveCustomRunner,
                    enabled = canSave,
                    minHeight = 48.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "settings_cloud_runner_save_button"
                )
            }

            if (canClear) {
                Spacer(modifier = Modifier.height(10.dp))
                SecondaryPillButton(
                    text = stringResource(R.string.settings_cloud_runner_clear_cta),
                    onClick = onClearCustomRunner,
                    enabled = !uiState.isTestingCustomRunner,
                    minHeight = 44.dp,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "settings_cloud_runner_clear_button"
                )
            }
        }
    }
}
