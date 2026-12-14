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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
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
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.inputShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.core.designsystem.resolveCodeveanColors
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import com.sidvean.codevean.feature.weave.CodeveanEditorColorScheme

@Composable
internal fun CarbonSettingsSectionHeader(
    index: String,
    title: String,
    modifier: Modifier = Modifier,
    trailingSummary: String? = null
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            if (colors.isPaperTheme) {
                Text(
                    text = "$index //",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        letterSpacing = 1.2.sp
                    ),
                    color = colors.textSubtle
                )
            }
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
        if (!trailingSummary.isNullOrBlank()) {
            val badgeShape = colors.chipShape
            Box(
                modifier = Modifier
                    .clip(badgeShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, badgeShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = trailingSummary,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        letterSpacing = 0.3.sp
                    ),
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
internal fun CarbonSettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.cardShape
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
    val accent: Color
)

private fun previewTokensFor(
    family: ThemeFamily,
    surfaceMode: ThemeSurfaceMode
): ThemePreviewTokens {
    val palette = resolveCodeveanColors(family, surfaceMode)
    val syntax = CodeveanEditorColorScheme.resolveTokens(family, surfaceMode)
    return ThemePreviewTokens(
        canvas = palette.canvas,
        surface = palette.surface,
        hairline = palette.hairlineStrong,
        textPrimary = palette.textPrimary,
        textMuted = palette.textMuted,
        keyword = Color(syntax.keywordColor),
        stringLiteral = Color(syntax.stringColor),
        accent = palette.accent
    )
}

/**
 * Compact 3-line read-only Kotlin snippet rendered in JetBrains Mono that responds live
 * to Font Size (10–24 sp), Tab Width (2 / 4 spaces), and the 2x3 Theme Matrix.
 */
@Composable
internal fun LiveEditorPreviewCard(
    fontSizeSp: Int,
    tabWidth: Int,
    themeFamily: ThemeFamily,
    themeSurfaceMode: ThemeSurfaceMode,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val preview = remember(themeFamily, themeSurfaceMode) {
        previewTokensFor(themeFamily, themeSurfaceMode)
    }
    val indent = remember(tabWidth) { " ".repeat(tabWidth.coerceIn(2, 8)) }
    val codeSize = fontSizeSp.coerceIn(10, 24).sp
    val codeLineHeight = (fontSizeSp.coerceIn(10, 24) * 1.45f).sp
    val shape = colors.innerCardShape

    val line1 = remember(preview) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = preview.keyword, fontWeight = FontWeight.Medium)) { append("fun ") }
            withStyle(SpanStyle(color = preview.textPrimary)) { append("weave(tab: Int) {") }
        }
    }
    val line2 = remember(preview, indent, fontSizeSp) {
        buildAnnotatedString {
            append(indent)
            withStyle(SpanStyle(color = preview.keyword, fontWeight = FontWeight.Medium)) { append("val ") }
            withStyle(SpanStyle(color = preview.textPrimary)) { append("size = ") }
            withStyle(SpanStyle(color = preview.accent)) { append("$fontSizeSp") }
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
                        .background(preview.accent)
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
                text = "$fontSizeSp sp · $tabWidth spaces",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    letterSpacing = 0.3.sp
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
 * Two-tier Ryoku-style Theme Matrix picker:
 * - Row 1 ("Theme"): Segmented pill (`Default` | `Paper`)
 * - Row 2 ("Mode"): 3 compact swatch cards (`True Dark` | `Dark` | `White`) showing live previews
 *   for the selected [ThemeFamily].
 */
@Composable
internal fun ThemeMatrixPicker(
    selectedFamily: ThemeFamily,
    selectedSurfaceMode: ThemeSurfaceMode,
    onSelectFamily: (ThemeFamily) -> Unit,
    onSelectSurfaceMode: (ThemeSurfaceMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val surfaceSwatches = listOf(
        Triple(ThemeSurfaceMode.TRUE_DARK, "True Dark", "settings_surface_true_dark"),
        Triple(ThemeSurfaceMode.DARK, "Dark", "settings_surface_dark"),
        Triple(ThemeSurfaceMode.WHITE, "White", "settings_surface_white")
    )
    val trackShape = colors.chipShape

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Tier 1: Theme family segmented pill (Default | Paper)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Theme",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary
                )
                Box(
                    modifier = Modifier
                        .clip(trackShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, trackShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = if (selectedFamily == ThemeFamily.PAPER) "Paper" else "Carbon",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp
                        ),
                        color = colors.textSecondary,
                        maxLines = 1
                    )
                }
            }
            Row(
                modifier = Modifier
                    .clip(trackShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, trackShape)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ThemeFamilySegment(
                    label = "Default",
                    selected = selectedFamily == ThemeFamily.DEFAULT,
                    onClick = { onSelectFamily(ThemeFamily.DEFAULT) },
                    testTag = "settings_theme_family_default"
                )
                ThemeFamilySegment(
                    label = "Paper",
                    selected = selectedFamily == ThemeFamily.PAPER,
                    onClick = { onSelectFamily(ThemeFamily.PAPER) },
                    testTag = "settings_theme_family_paper"
                )
            }
        }

        HairlineDivider()

        // Tier 2: Surface mode 3-swatch strip (True Dark | Dark | White)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Mode",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                surfaceSwatches.forEach { (surfaceMode, label, tag) ->
                    ThemeSwatchCard(
                        family = selectedFamily,
                        surfaceMode = surfaceMode,
                        label = label,
                        selected = selectedSurfaceMode == surfaceMode,
                        onClick = { onSelectSurfaceMode(surfaceMode) },
                        testTag = tag,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeFamilySegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    val segmentShape = colors.chipShape
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 76.dp, minHeight = 36.dp)
            .clip(segmentShape)
            .background(if (selected) colors.accentSoft else Color.Transparent)
            .border(
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) colors.accent.copy(alpha = 0.45f) else Color.Transparent,
                shape = segmentShape
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) colors.accent else colors.textMuted,
            maxLines = 1
        )
    }
}

@Composable
private fun ThemeSwatchCard(
    family: ThemeFamily,
    surfaceMode: ThemeSurfaceMode,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val preview = remember(family, surfaceMode) { previewTokensFor(family, surfaceMode) }
    val isPaperPreview = family == ThemeFamily.PAPER
    val shape = if (isPaperPreview) RoundedCornerShape(4.dp) else RoundedCornerShape(14.dp)
    val windowShape = if (isPaperPreview) RoundedCornerShape(2.dp) else RoundedCornerShape(9.dp)
    val innerBlockShape = if (isPaperPreview) RoundedCornerShape(2.dp) else RoundedCornerShape(4.dp)
    val borderColor = if (selected) colors.accent else colors.hairline
    val borderWidth = if (selected) 1.5.dp else 1.dp

    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 92.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.canvas)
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
                .clip(windowShape)
                .background(preview.canvas)
                .border(1.dp, preview.hairline, windowShape)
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
                        .clip(if (isPaperPreview) RoundedCornerShape(1.dp) else CircleShape)
                        .background(preview.textPrimary.copy(alpha = 0.85f))
                )
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(if (isPaperPreview) RoundedCornerShape(1.dp) else CircleShape)
                        .background(preview.accent)
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(innerBlockShape)
                    .background(preview.surface)
                    .padding(horizontal = 5.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .height(3.dp)
                        .clip(if (isPaperPreview) RoundedCornerShape(1.dp) else CircleShape)
                        .background(preview.keyword.copy(alpha = 0.85f))
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.5f)
                        .height(3.dp)
                        .clip(if (isPaperPreview) RoundedCornerShape(1.dp) else CircleShape)
                        .background(preview.textMuted.copy(alpha = 0.7f))
                )
            }
        }

        // Mode name + active accent dot
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                )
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
    val shape = colors.chipShape

    Row(
        modifier = modifier
            .clip(shape)
            .background(colors.canvas)
            .border(
                width = 1.dp,
                color = if (status == CustomRunnerStatus.HEALTHY) {
                    colors.success.copy(alpha = 0.45f)
                } else {
                    colors.hairline
                },
                shape = shape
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
    val isBuiltInRunner = ExecutionRuntimeManager.isDefaultCloudRunnerUrl(persistedUrl)
    val expectedDraftUrl = if (isBuiltInRunner) "" else persistedUrl
    val isDirty = trimmedDraftUrl != expectedDraftUrl || uiState.customRunnerTokenInput.isNotBlank()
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
    val inputShape = colors.inputShape

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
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

            if (isBuiltInRunner) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(inputShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, inputShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("settings_cloud_runner_builtin_banner"),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 5.dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(colors.success)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_cloud_runner_builtin_banner_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.settings_cloud_runner_builtin_banner_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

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
                    .clip(inputShape)
                    .background(colors.canvas)
                    .border(
                        width = 1.dp,
                        color = if (urlValidationError != null) colors.redDot else colors.hairline,
                        shape = inputShape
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
                                text = if (isBuiltInRunner) {
                                    stringResource(R.string.settings_cloud_runner_override_placeholder)
                                } else {
                                    stringResource(R.string.settings_cloud_runner_url_placeholder)
                                },
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = if (isBuiltInRunner) {
                                        MaterialTheme.typography.bodySmall.fontFamily
                                    } else {
                                        JetBrainsMonoFontFamily
                                    }
                                ),
                                color = colors.textMuted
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
                    .clip(inputShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, inputShape)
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
                                    color = colors.textMuted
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
                        .clip(inputShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, inputShape)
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

/**
 * Expandable modal bottom sheet housing Termux & Local fallback details
 * so the main Settings screen remains free of multi-line explanatory blocks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TermuxRunnerModalSheet(
    isTermuxInstalled: Boolean,
    hasTermuxPermission: Boolean,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val badgeLabel = when {
        isTermuxInstalled && hasTermuxPermission -> "READY"
        isTermuxInstalled -> "SETUP"
        else -> "LOCAL"
    }
    val detailText = when {
        isTermuxInstalled && hasTermuxPermission ->
            "Termux RUN_COMMAND bridge is connected for local C, Python, and shell commands."
        isTermuxInstalled ->
            ExecutionRuntimeManager.TERMUX_SETUP_TIP
        else ->
            "Optional: install Termux from F-Droid or GitHub to run native C, Python, and shell commands on device."
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("settings_termux_runner_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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
                        text = stringResource(R.string.settings_termux_runner_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary
                    )
                    Box(
                        modifier = Modifier
                            .clip(colors.chipShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.chipShape)
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.5.sp
                            ),
                            color = if (isTermuxInstalled && hasTermuxPermission) colors.success else colors.textSecondary
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("settings_termux_runner_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.cardShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.cardShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = stringResource(R.string.tools_runtime_termux_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary
                )
                Text(
                    text = detailText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            }

            SecondaryPillButton(
                text = stringResource(R.string.core_done_cta),
                onClick = onDismiss,
                minHeight = 46.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "settings_termux_runner_done_button"
            )
        }
    }
}

/**
 * Hidden 7-tap local Admin Tools sheet (UI/diagnostics only; no hardcoded secrets or server bypasses).
 * Houses Replay Onboarding, live Azure /health latency checks, Force OTA Update Check, and Copy Diagnostics.
 */
private enum class AdminToolsTab {
    TOOLS,
    LIVE_LOGINS,
    REPORTS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AdminToolsModalSheet(
    uiState: ToolsUiState,
    updateUiState: UpdateUiState,
    projectsCount: Int,
    activeThemeSummary: String,
    isFounderAccount: Boolean = false,
    onDismiss: () -> Unit,
    onReplayOnboarding: () -> Unit,
    onPingAzureServices: () -> Unit,
    onForceOtaCheck: () -> Unit,
    onOpenUpdatePrompt: () -> Unit,
    onReceiveNightlyCiBuildsChanged: (Boolean) -> Unit = {},
    onFounderOtaVersionTagChanged: (String) -> Unit = {},
    onFounderOtaWhatsNewChanged: (String) -> Unit = {},
    onFounderOtaWhatsFixedChanged: (String) -> Unit = {},
    onDraftFounderOtaWithCopilot: () -> Unit = {},
    onRequestPublishFounderOta: () -> Unit = {},
    onConfirmPublishFounderOta: () -> Unit = {},
    onDismissConfirmPublishFounderOta: () -> Unit = {},
    onRefreshAdminLiveLogins: () -> Unit = {},
    onRefreshAdminReports: () -> Unit = {},
    onDismissAdminReport: (String) -> Unit = {},
    onDeleteStoryAndResolveReport: (reportId: String, storyId: String) -> Unit = { _, _ -> },
    onAdminAnnouncementTitleChanged: (String) -> Unit = {},
    onAdminAnnouncementMessageChanged: (String) -> Unit = {},
    onAdminAnnouncementCtaLabelChanged: (String) -> Unit = {},
    onAdminAnnouncementCtaUrlChanged: (String) -> Unit = {},
    onSendAdminAnnouncement: () -> Unit = {},
    onClearAdminAnnouncement: () -> Unit = {},
    onRefreshFounderServerHealth: () -> Unit = {},
    onFounderServerAlertsEnabledChanged: (Boolean) -> Unit = {}
) {
    val colors = LocalCodeveanColors.current
    val context = LocalContext.current
    val haptics = rememberCodeveanHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var diagnosticsCopied by rememberSaveable { mutableStateOf(false) }
    var selectedTab by rememberSaveable { mutableStateOf(AdminToolsTab.TOOLS) }
    val activeTab = if (isFounderAccount) selectedTab else AdminToolsTab.TOOLS

    LaunchedEffect(activeTab, isFounderAccount) {
        if (isFounderAccount && activeTab == AdminToolsTab.TOOLS &&
            !uiState.founderServerHealth.hasLoadedOnce &&
            !uiState.founderServerHealth.isLoading
        ) {
            onRefreshFounderServerHealth()
        }
        if (isFounderAccount && activeTab == AdminToolsTab.LIVE_LOGINS &&
            !uiState.adminLiveLogins.hasLoadedOnce &&
            !uiState.adminLiveLogins.isLoading
        ) {
            onRefreshAdminLiveLogins()
        }
        if (isFounderAccount && activeTab == AdminToolsTab.REPORTS &&
            !uiState.adminReports.hasLoadedOnce &&
            !uiState.adminReports.isLoading
        ) {
            onRefreshAdminReports()
        }
    }

    val pingState = uiState.adminAzurePing
    val otaStatus: Pair<String, Color> = when (updateUiState) {
        UpdateUiState.Idle -> "Idle" to colors.textMuted
        UpdateUiState.Checking -> "Checking…" to colors.textMuted
        is UpdateUiState.UpToDate -> "Up to date · v${BuildConfig.VERSION_NAME}" to colors.success
        is UpdateUiState.UpdateAvailable -> "v${updateUiState.info.remoteVersionName}" to colors.accent
        is UpdateUiState.Downloading -> {
            val pct = if (updateUiState.progress >= 0f) {
                "${(updateUiState.progress * 100f).toInt().coerceIn(0, 100)}%"
            } else {
                "Downloading"
            }
            pct to colors.textMuted
        }
        is UpdateUiState.ReadyToInstall -> "Ready · v${updateUiState.info.remoteVersionName}" to colors.accent
        is UpdateUiState.Error -> "Error" to colors.error
    }
    val otaChangelogSnippet = when (updateUiState) {
        is UpdateUiState.UpdateAvailable -> updateUiState.info.changelog.trim().takeIf { it.isNotEmpty() }
        is UpdateUiState.ReadyToInstall -> updateUiState.info.changelog.trim().takeIf { it.isNotEmpty() }
        is UpdateUiState.Error -> updateUiState.message.trim().takeIf { it.isNotEmpty() }
        else -> null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("settings_admin_tools_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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
                        text = stringResource(R.string.settings_admin_tools_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    AdminPillBadge(
                        label = stringResource(R.string.settings_admin_tools_pill),
                        dotColor = colors.redDot,
                        textColor = colors.textSecondary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("settings_admin_tools_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (isFounderAccount) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.pillShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.pillShape)
                        .padding(4.dp)
                        .testTag("admin_tools_tab_bar"),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val toolsSelected = activeTab == AdminToolsTab.TOOLS
                    val loginsSelected = activeTab == AdminToolsTab.LIVE_LOGINS
                    val reportsSelected = activeTab == AdminToolsTab.REPORTS
                    val openReportsCount = uiState.adminReports.reports.count { !it.isResolved }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 40.dp)
                            .clip(colors.pillShape)
                            .background(if (toolsSelected) colors.surface else Color.Transparent)
                            .border(
                                width = if (toolsSelected) 1.dp else 0.dp,
                                color = if (toolsSelected) colors.hairlineStrong else Color.Transparent,
                                shape = colors.pillShape
                            )
                            .clickable(role = Role.Tab) {
                                haptics.navTick()
                                selectedTab = AdminToolsTab.TOOLS
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .testTag("admin_tools_tab_general"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.settings_admin_tab_tools),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (toolsSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (toolsSelected) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 40.dp)
                            .clip(colors.pillShape)
                            .background(if (loginsSelected) colors.surface else Color.Transparent)
                            .border(
                                width = if (loginsSelected) 1.dp else 0.dp,
                                color = if (loginsSelected) colors.hairlineStrong else Color.Transparent,
                                shape = colors.pillShape
                            )
                            .clickable(role = Role.Tab) {
                                haptics.navTick()
                                selectedTab = AdminToolsTab.LIVE_LOGINS
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .testTag("admin_tools_tab_live_logins"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
                    ) {
                        RedDotIndicator(size = 5.dp)
                        Text(
                            text = stringResource(R.string.settings_admin_tab_live_logins),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (loginsSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (loginsSelected) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 40.dp)
                            .clip(colors.pillShape)
                            .background(if (reportsSelected) colors.surface else Color.Transparent)
                            .border(
                                width = if (reportsSelected) 1.dp else 0.dp,
                                color = if (reportsSelected) colors.hairlineStrong else Color.Transparent,
                                shape = colors.pillShape
                            )
                            .clickable(role = Role.Tab) {
                                haptics.navTick()
                                selectedTab = AdminToolsTab.REPORTS
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                            .testTag("admin_tools_tab_reports"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
                    ) {
                        if (openReportsCount > 0) {
                            RedDotIndicator(size = 5.dp)
                        }
                        Text(
                            text = if (openReportsCount > 0) {
                                "${stringResource(R.string.settings_admin_tab_reports)} ($openReportsCount)"
                            } else {
                                stringResource(R.string.settings_admin_tab_reports)
                            },
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (reportsSelected) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (reportsSelected) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (isFounderAccount && activeTab == AdminToolsTab.LIVE_LOGINS) {
                FounderLiveLoginsPanel(
                    state = uiState.adminLiveLogins,
                    onRefresh = {
                        haptics.navTick()
                        onRefreshAdminLiveLogins()
                    },
                    modifier = Modifier.testTag("admin_live_logins_panel")
                )
            } else if (isFounderAccount && activeTab == AdminToolsTab.REPORTS) {
                FounderReportsPanel(
                    state = uiState.adminReports,
                    onRefresh = {
                        haptics.navTick()
                        onRefreshAdminReports()
                    },
                    onDismissReport = { reportId ->
                        haptics.navTick()
                        onDismissAdminReport(reportId)
                    },
                    onDeleteStoryAndResolve = { reportId, storyId ->
                        haptics.navTick()
                        onDeleteStoryAndResolveReport(reportId, storyId)
                    },
                    modifier = Modifier.testTag("admin_reports_panel")
                )
            } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.cardShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.cardShape)
            ) {
                // 1. Replay Onboarding
                AdminActionRow(
                    title = stringResource(R.string.settings_admin_replay_onboarding_title),
                    pillLabel = stringResource(R.string.settings_admin_replay_onboarding_pill),
                    pillDotColor = colors.redDot,
                    pillTextColor = colors.textPrimary,
                    showArrow = true,
                    onClick = {
                        haptics.navTick()
                        onReplayOnboarding()
                    },
                    testTag = "admin_replay_onboarding_row"
                )

                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                // 2. Ping Azure Services
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            enabled = !pingState.isPinging,
                            role = Role.Button,
                            onClick = {
                                haptics.navTick()
                                onPingAzureServices()
                            }
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("admin_ping_azure_row"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 32.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.settings_admin_ping_azure_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        if (pingState.isPinging) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = colors.textPrimary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(14.dp)
                                )
                                AdminPillBadge(
                                    label = stringResource(R.string.settings_admin_pinging_cta),
                                    dotColor = null,
                                    textColor = colors.textMuted
                                )
                            }
                        } else {
                            AdminPillBadge(
                                label = stringResource(R.string.settings_admin_ping_cta),
                                dotColor = colors.redDot,
                                textColor = colors.textPrimary
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AdminEndpointStatusCard(
                            name = stringResource(R.string.settings_admin_ping_copilot_label),
                            status = pingState.copilotStatus,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_ping_copilot_pill")
                        )
                        AdminEndpointStatusCard(
                            name = stringResource(R.string.settings_admin_ping_runner_label),
                            status = pingState.runnerStatus,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("admin_ping_runner_pill")
                        )
                    }

                    if (isFounderAccount) {
                        AdminRunnerTelemetryCard(
                            telemetryState = pingState.runnerTelemetry,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_runner_telemetry_card")
                        )
                    }
                }

                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                // 3. Force OTA Update Check
                val isOtaBusy = updateUiState is UpdateUiState.Checking ||
                    updateUiState is UpdateUiState.Downloading
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            enabled = !isOtaBusy,
                            role = Role.Button,
                            onClick = {
                                haptics.navTick()
                                onForceOtaCheck()
                            }
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("admin_force_ota_row"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 32.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.settings_admin_force_ota_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (updateUiState is UpdateUiState.Checking) {
                                CircularProgressIndicator(
                                    color = colors.textPrimary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            AdminPillBadge(
                                label = otaStatus.first,
                                dotColor = otaStatus.second,
                                textColor = otaStatus.second,
                                modifier = Modifier.testTag("admin_force_ota_pill")
                            )
                        }
                    }

                    if (otaChangelogSnippet != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.innerCardShape)
                                .background(colors.surface)
                                .border(1.dp, colors.hairline, colors.innerCardShape)
                                .let { base ->
                                    if (updateUiState is UpdateUiState.UpdateAvailable ||
                                        updateUiState is UpdateUiState.ReadyToInstall
                                    ) {
                                        base.clickable(role = Role.Button, onClick = onOpenUpdatePrompt)
                                    } else {
                                        base
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("admin_force_ota_changelog"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = otaChangelogSnippet,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp
                                ),
                                color = colors.textSecondary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (updateUiState is UpdateUiState.UpdateAvailable ||
                                updateUiState is UpdateUiState.ReadyToInstall
                            ) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                // 3b. Receive Nightly CI Builds Toggle (Admin Tools)
                val nightlyEnabled = uiState.settings.receiveNightlyCiBuilds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .clickable(
                            role = Role.Switch,
                            onClick = {
                                haptics.navTick()
                                onReceiveNightlyCiBuildsChanged(!nightlyEnabled)
                            }
                        )
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("admin_nightly_ci_builds_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_admin_nightly_ci_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        AdminPillBadge(
                            label = stringResource(
                                if (nightlyEnabled) R.string.settings_admin_nightly_ci_pill_on
                                else R.string.settings_admin_nightly_ci_pill_off
                            ),
                            dotColor = if (nightlyEnabled) colors.redDot else colors.textDim,
                            textColor = if (nightlyEnabled) colors.textPrimary else colors.textMuted,
                            modifier = Modifier.testTag("admin_nightly_ci_builds_pill")
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    CarbonWhiteSwitch(
                        checked = nightlyEnabled,
                        onCheckedChange = { checked ->
                            haptics.navTick()
                            onReceiveNightlyCiBuildsChanged(checked)
                        },
                        modifier = Modifier.testTag("admin_nightly_ci_builds_toggle")
                    )
                }

                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                // 4. Copy Diagnostics
                AdminActionRow(
                    title = stringResource(R.string.settings_admin_copy_diagnostics_title),
                    pillLabel = stringResource(
                        if (diagnosticsCopied) R.string.settings_admin_copied_cta
                        else R.string.settings_admin_copy_cta
                    ),
                    pillDotColor = if (diagnosticsCopied) colors.success else null,
                    pillTextColor = if (diagnosticsCopied) colors.success else colors.textPrimary,
                    showArrow = false,
                    pillTestTag = "admin_copy_diagnostics_pill",
                    onClick = {
                        haptics.navTick()
                        val summary = AdminDiagnosticsHelper.buildSanitizedDiagnosticsSummary(
                            versionName = BuildConfig.VERSION_NAME,
                            versionCode = BuildConfig.VERSION_CODE,
                            androidRelease = Build.VERSION.RELEASE,
                            sdkInt = Build.VERSION.SDK_INT,
                            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                            activeRunnerUrl = uiState.settings.customRunnerUrl,
                            themeLabel = activeThemeSummary,
                            projectsCount = projectsCount
                        )
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Codevean Diagnostics", summary))
                        diagnosticsCopied = true
                    },
                    testTag = "admin_copy_diagnostics_row"
                )
            }

            if (isFounderAccount) {
                FounderServerHealthCard(
                    state = uiState.founderServerHealth,
                    alertsEnabled = uiState.settings.founderServerAlertsEnabled,
                    onRefresh = onRefreshFounderServerHealth,
                    onAlertsEnabledChanged = onFounderServerAlertsEnabledChanged,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_server_health_card")
                )

                FounderBroadcastAnnouncementCard(
                    state = uiState.adminAnnouncement,
                    onTitleChanged = onAdminAnnouncementTitleChanged,
                    onMessageChanged = onAdminAnnouncementMessageChanged,
                    onCtaLabelChanged = onAdminAnnouncementCtaLabelChanged,
                    onCtaUrlChanged = onAdminAnnouncementCtaUrlChanged,
                    onSendAnnouncement = {
                        haptics.navTick()
                        onSendAdminAnnouncement()
                    },
                    onClearAnnouncement = {
                        haptics.navTick()
                        onClearAdminAnnouncement()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_broadcast_announcement_card")
                )

                FounderSendOtaCard(
                    state = uiState.founderOta,
                    onVersionTagChanged = onFounderOtaVersionTagChanged,
                    onWhatsNewChanged = onFounderOtaWhatsNewChanged,
                    onWhatsFixedChanged = onFounderOtaWhatsFixedChanged,
                    onDraftWithCopilot = {
                        haptics.navTick()
                        onDraftFounderOtaWithCopilot()
                    },
                    onRequestPublish = {
                        haptics.navTick()
                        onRequestPublishFounderOta()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_send_ota_card")
                )
            }
            }
        }
    }

    if (isFounderAccount && uiState.founderOta.isPublishConfirmVisible) {
        val targetTag = FounderOtaPublisherState.normalizeVersionTag(
            rawTag = uiState.founderOta.versionTag,
            fallbackVersionName = BuildConfig.VERSION_NAME
        )
        AlertDialog(
            onDismissRequest = onDismissConfirmPublishFounderOta,
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    text = stringResource(R.string.settings_admin_ota_confirm_title),
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.settings_admin_ota_confirm_body, targetTag),
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirmPublishFounderOta,
                    modifier = Modifier.testTag("admin_ota_confirm_publish_button")
                ) {
                    Text(
                        text = stringResource(R.string.settings_admin_ota_confirm_send),
                        color = colors.accent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissConfirmPublishFounderOta) {
                    Text(
                        text = stringResource(R.string.settings_admin_ota_confirm_cancel),
                        color = colors.textSecondary
                    )
                }
            },
            modifier = Modifier.testTag("admin_ota_confirm_dialog")
        )
    }
}

@Composable
private fun FounderSendOtaCard(
    state: FounderOtaPublisherState,
    onVersionTagChanged: (String) -> Unit,
    onWhatsNewChanged: (String) -> Unit,
    onWhatsFixedChanged: (String) -> Unit,
    onDraftWithCopilot: () -> Unit,
    onRequestPublish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val isBusy = state.isDraftingWithCopilot || state.isPublishing

    Column(
        modifier = modifier
            .clip(colors.cardShape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, colors.cardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = stringResource(R.string.settings_admin_ota_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                AdminPillBadge(
                    label = stringResource(R.string.settings_admin_runner_telemetry_founder_pill),
                    dotColor = colors.redDot,
                    textColor = colors.textPrimary
                )
            }
        }

        // Version Tag + Draft with Copilot button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_admin_ota_version_label),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp
                    ),
                    color = colors.textMuted
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(colors.inputShape)
                        .background(colors.surface)
                        .border(1.dp, colors.hairline, colors.inputShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (state.versionTag.isEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_admin_ota_version_placeholder),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = colors.textDim
                        )
                    }
                    BasicTextField(
                        value = state.versionTag,
                        onValueChange = onVersionTagChanged,
                        enabled = !isBusy,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = colors.textPrimary,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Medium
                        ),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_ota_version_tag_input")
                    )
                }
            }

            SecondaryPillButton(
                text = stringResource(
                    if (state.isDraftingWithCopilot) {
                        R.string.settings_admin_ota_drafting_cta
                    } else {
                        R.string.settings_admin_ota_draft_copilot_cta
                    }
                ),
                onClick = onDraftWithCopilot,
                enabled = !isBusy,
                minHeight = 44.dp,
                testTag = "admin_ota_draft_copilot_button"
            )
        }

        FounderOtaNotesField(
            label = stringResource(R.string.settings_admin_ota_whats_new_label),
            placeholder = stringResource(R.string.settings_admin_ota_whats_new_placeholder),
            value = state.whatsNewText,
            onValueChange = onWhatsNewChanged,
            enabled = !isBusy,
            testTag = "admin_ota_whats_new_input"
        )

        FounderOtaNotesField(
            label = stringResource(R.string.settings_admin_ota_whats_fixed_label),
            placeholder = stringResource(R.string.settings_admin_ota_whats_fixed_placeholder),
            value = state.whatsFixedText,
            onValueChange = onWhatsFixedChanged,
            enabled = !isBusy,
            testTag = "admin_ota_whats_fixed_input"
        )

        if (!state.statusMessage.isNullOrBlank()) {
            val statusColor = if (state.isError) colors.error else colors.success
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.innerCardShape)
                    .background(colors.surface)
                    .border(1.dp, statusColor.copy(alpha = 0.45f), colors.innerCardShape)
                    .padding(horizontal = 12.dp, vertical = 9.dp)
                    .testTag("admin_ota_status_message")
            ) {
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor
                )
            }
        }

        PrimaryPillButton(
            text = stringResource(
                if (state.isPublishing) {
                    R.string.settings_admin_ota_publishing_cta
                } else {
                    R.string.settings_admin_ota_publish_cta
                }
            ),
            onClick = onRequestPublish,
            enabled = !isBusy,
            minHeight = 48.dp,
            modifier = Modifier.fillMaxWidth(),
            testTag = "admin_ota_publish_button"
        )
    }
}

@Composable
private fun FounderOtaNotesField(
    label: String,
    placeholder: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.5.sp
            ),
            color = colors.textMuted
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 76.dp)
                .clip(colors.inputShape)
                .background(colors.surface)
                .border(1.dp, colors.hairline, colors.inputShape)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textDim
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                minLines = 3,
                maxLines = 6,
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    color = colors.textPrimary,
                    lineHeight = 19.sp
                ),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(testTag)
            )
        }
    }
}

@Composable
private fun AdminRunnerTelemetryCard(
    telemetryState: AdminRunnerTelemetryState,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier
            .clip(colors.innerCardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, colors.innerCardShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.settings_admin_runner_telemetry_title),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            when (telemetryState) {
                AdminRunnerTelemetryState.Idle -> AdminPillBadge(
                    label = stringResource(R.string.settings_admin_runner_telemetry_founder_pill),
                    dotColor = colors.redDot,
                    textColor = colors.textSecondary
                )
                AdminRunnerTelemetryState.Loading -> AdminPillBadge(
                    label = stringResource(R.string.settings_admin_pinging_cta),
                    dotColor = colors.redDot,
                    textColor = colors.textMuted
                )
                is AdminRunnerTelemetryState.Loaded -> AdminPillBadge(
                    label = "${telemetryState.snapshot.status} · ${telemetryState.latencyMs}ms",
                    dotColor = colors.success,
                    textColor = colors.success
                )
                is AdminRunnerTelemetryState.Unavailable -> AdminPillBadge(
                    label = telemetryState.reason,
                    dotColor = colors.textDim,
                    textColor = colors.textMuted
                )
                is AdminRunnerTelemetryState.Failed -> AdminPillBadge(
                    label = telemetryState.reason,
                    dotColor = colors.error,
                    textColor = colors.error
                )
            }
        }

        when (telemetryState) {
            AdminRunnerTelemetryState.Idle -> {
                Text(
                    text = stringResource(R.string.settings_admin_runner_telemetry_idle),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            AdminRunnerTelemetryState.Loading -> {
                Text(
                    text = stringResource(R.string.settings_admin_runner_telemetry_loading),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            is AdminRunnerTelemetryState.Loaded -> {
                val snap = telemetryState.snapshot
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AdminTelemetryMetricPill(
                        label = stringResource(R.string.settings_admin_runner_telemetry_uptime),
                        value = snap.uptimeLabel ?: "—",
                        modifier = Modifier.weight(1f)
                    )
                    AdminTelemetryMetricPill(
                        label = stringResource(R.string.settings_admin_runner_telemetry_runs),
                        value = snap.runsLabel ?: "—",
                        modifier = Modifier.weight(1f)
                    )
                    AdminTelemetryMetricPill(
                        label = stringResource(R.string.settings_admin_runner_telemetry_memory),
                        value = snap.memoryLabel ?: "—",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            is AdminRunnerTelemetryState.Unavailable,
            is AdminRunnerTelemetryState.Failed -> Unit
        }
    }
}

@Composable
private fun AdminTelemetryMetricPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier
            .clip(colors.chipShape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, colors.chipShape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp
            ),
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp
            ),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AdminActionRow(
    title: String,
    pillLabel: String,
    pillDotColor: Color?,
    pillTextColor: Color,
    showArrow: Boolean,
    onClick: () -> Unit,
    testTag: String,
    pillTestTag: String? = null
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AdminPillBadge(
                label = pillLabel,
                dotColor = pillDotColor,
                textColor = pillTextColor,
                modifier = if (pillTestTag != null) Modifier.testTag(pillTestTag) else Modifier
            )
            if (showArrow) {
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

@Composable
private fun AdminEndpointStatusCard(
    name: String,
    status: AdminEndpointPingStatus,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val (label, dotColor, textColor) = when (status) {
        AdminEndpointPingStatus.Idle -> Triple("Idle", colors.textDim, colors.textMuted)
        AdminEndpointPingStatus.Pinging -> Triple("Checking…", colors.textMuted, colors.textMuted)
        is AdminEndpointPingStatus.Reachable -> Triple(status.pillLabel, colors.success, colors.success)
        is AdminEndpointPingStatus.HttpError -> Triple(status.pillLabel, colors.error, colors.error)
        is AdminEndpointPingStatus.Failed -> Triple(status.pillLabel, colors.error, colors.error)
    }

    Column(
        modifier = modifier
            .clip(colors.innerCardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, colors.innerCardShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp,
                letterSpacing = 0.2.sp
            ),
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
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
                    fontWeight = FontWeight.Medium
                ),
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AdminPillBadge(
    label: String,
    dotColor: Color?,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val pillShape = colors.pillShape
    Row(
        modifier = modifier
            .clip(pillShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, pillShape)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (dotColor != null) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.5.sp,
                letterSpacing = 0.2.sp
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
