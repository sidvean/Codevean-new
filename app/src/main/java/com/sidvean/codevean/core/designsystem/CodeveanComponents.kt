package com.sidvean.codevean.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Standard hairline divider used across all Codevean surfaces and lists.
 */
@Composable
fun HairlineDivider(
    modifier: Modifier = Modifier,
    color: Color = LocalCodeveanColors.current.hairline,
    thickness: Dp = 0.5.dp
) {
    HorizontalDivider(
        modifier = modifier,
        thickness = thickness,
        color = color
    )
}

/**
 * Primary CTA button: solid Bone (#D7CFC6) fill with Ink-on-Bone (#090807) text and optional leading icon.
 * Zero elevation; red accents are strictly prohibited on primary CTA buttons.
 */
@Composable
fun PrimaryPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    minHeight: Dp = 48.dp,
    testTag: String? = null
) {
    val colors = LocalCodeveanColors.current
    val buttonShape = colors.pillShape
    val resolvedMinHeight = if (minHeight < 48.dp) 48.dp else minHeight
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = buttonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.primaryButtonBg,
            contentColor = colors.primaryButtonContent,
            disabledContainerColor = colors.stoneRaised,
            disabledContentColor = colors.inkMuted
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = resolvedMinHeight)
            .let { if (testTag != null) it.testTag(testTag) else it }
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Secondary button: classic pill shape in Carbon OLED/Dark mode, or 8dp rounded lithic frame in Paper mode.
 */
@Composable
fun SecondaryPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    minHeight: Dp = 48.dp,
    testTag: String? = null
) {
    val colors = LocalCodeveanColors.current
    val buttonShape = colors.pillShape
    val resolvedMinHeight = if (minHeight < 48.dp) 48.dp else minHeight
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = buttonShape,
        border = BorderStroke(1.dp, colors.secondaryButtonBorder),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colors.secondaryButtonBg,
            contentColor = colors.secondaryButtonContent,
            disabledContainerColor = colors.paper,
            disabledContentColor = colors.textMuted
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = resolvedMinHeight)
            .let { if (testTag != null) it.testTag(testTag) else it }
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Section header that renders clean classic Carbon typography by default (`isPaperTheme == false`)
 * and switches to the Ryoku numbered index header (`00 //`, `01 //`, ...) when Paper theme is selected.
 */
@Composable
fun CodeveanIndexHeader(
    index: String,
    title: String,
    modifier: Modifier = Modifier,
    isDisplay: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = LocalCodeveanColors.current
    if (!colors.isPaperTheme) {
        Row(
            modifier = modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (isDisplay) title else title.uppercase(),
                style = if (isDisplay) {
                    MaterialTheme.typography.headlineLarge
                } else {
                    MaterialTheme.typography.labelSmall
                },
                color = if (isDisplay) colors.textPrimary else colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (trailing != null) {
                Spacer(modifier = Modifier.width(8.dp))
                trailing()
            }
        }
        return
    }

    val formattedIndex = index.trim().let { raw ->
        if (raw.contains("//")) raw else "$raw //"
    }
    Column(modifier = modifier.fillMaxWidth()) {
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
                    text = formattedIndex,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        letterSpacing = 1.2.sp
                    ),
                    color = colors.inkMuted,
                    maxLines = 1,
                    modifier = if (isDisplay) Modifier.alignByBaseline() else Modifier
                )
                Text(
                    text = if (isDisplay) title else title.uppercase(),
                    style = if (isDisplay) {
                        MaterialTheme.typography.headlineLarge.copy(
                            fontSize = 28.sp
                        )
                    } else {
                        MaterialTheme.typography.labelMedium.copy(
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            letterSpacing = 0.8.sp
                        )
                    },
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (isDisplay) Modifier.alignByBaseline() else Modifier
                )
            }
            if (trailing != null) {
                Spacer(modifier = Modifier.width(8.dp))
                trailing()
            }
        }
        Spacer(modifier = Modifier.height(if (isDisplay) 10.dp else 8.dp))
        HairlineDivider(color = colors.hairlineStrong)
    }
}

/**
 * Dual-state geometric status glyphs paired with short text labels (never color-only dots).
 */
enum class CodeveanStatusGlyph(val glyph: String) {
    ACTIVE("▰"),
    IDLE("▱"),
    ATTENTION("◤")
}

/**
 * Compact status badge: renders a clean rounded pill in Classic Carbon OLED/Dark mode,
 * or the geometric glyph (`▰` / `▱` / `◤`) lithic badge when Paper theme is active.
 */
@Composable
fun CodeveanStatusBadge(
    label: String,
    state: CodeveanStatusGlyph,
    modifier: Modifier = Modifier,
    accentColor: Color? = null
) {
    val colors = LocalCodeveanColors.current
    if (!colors.isPaperTheme) {
        val dotColor = accentColor ?: when (state) {
            CodeveanStatusGlyph.ACTIVE -> colors.accent
            CodeveanStatusGlyph.IDLE -> colors.textMuted
            CodeveanStatusGlyph.ATTENTION -> colors.error
        }
        val textColor = when (state) {
            CodeveanStatusGlyph.IDLE -> colors.textMuted
            else -> colors.textSecondary
        }
        Row(
            modifier = modifier
                .clip(CircleShape)
                .background(colors.surface)
                .border(1.dp, colors.hairline, CircleShape)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (state != CodeveanStatusGlyph.IDLE) {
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
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.sp,
                    letterSpacing = 0.3.sp
                ),
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        return
    }

    val shape = RoundedCornerShape(4.dp)
    val glyphColor = accentColor ?: when (state) {
        CodeveanStatusGlyph.ACTIVE -> colors.sun
        CodeveanStatusGlyph.IDLE -> colors.inkMuted
        CodeveanStatusGlyph.ATTENTION -> colors.alert
    }
    val textColor = when (state) {
        CodeveanStatusGlyph.ACTIVE -> colors.ink
        CodeveanStatusGlyph.IDLE -> colors.inkMuted
        CodeveanStatusGlyph.ATTENTION -> colors.ink
    }
    val borderColor = when (state) {
        CodeveanStatusGlyph.ATTENTION -> colors.alert.copy(alpha = 0.40f)
        CodeveanStatusGlyph.ACTIVE -> colors.hairlineStrong
        CodeveanStatusGlyph.IDLE -> colors.hairline
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(colors.paperLift)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Canvas(
            modifier = Modifier.size(7.dp)
        ) {
            when (state) {
                CodeveanStatusGlyph.ACTIVE -> {
                    drawRoundRect(
                        color = glyphColor,
                        cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                    )
                }
                CodeveanStatusGlyph.IDLE -> {
                    val strokePx = 1.25.dp.toPx()
                    drawRoundRect(
                        color = glyphColor,
                        cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
                        style = Stroke(width = strokePx)
                    )
                }
                CodeveanStatusGlyph.ATTENTION -> {
                    val path = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(size.width, 0f)
                        lineTo(0f, size.height)
                        close()
                    }
                    drawPath(path = path, color = glyphColor)
                }
            }
        }
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 10.sp,
                letterSpacing = 0.5.sp
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Monospace uppercase section header label (e.g. RECENT, ALL WORKSPACES, CONNECTIONS).
 */
@Composable
fun CodeveanSectionLabel(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = LocalCodeveanColors.current.textMuted,
        modifier = modifier
    )
}

/**
 * Surgical 4dp red dot indicator (#FF2A3C) used for active bottom nav tab and live status indicators.
 */
@Composable
fun RedDotIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 4.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(LocalCodeveanColors.current.redDot)
    )
}

/**
 * Compact dark status badge with 1dp ink-alpha hairline border.
 */
@Composable
fun CodeveanStatusPill(
    text: String,
    modifier: Modifier = Modifier,
    glyph: CodeveanStatusGlyph? = null
) {
    if (glyph != null) {
        CodeveanStatusBadge(
            label = text,
            state = glyph,
            modifier = modifier
        )
        return
    }
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.paperLift)
            .border(1.dp, colors.hairlineStrong, shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp,
                letterSpacing = 0.5.sp
            ),
            color = colors.inkMuted,
            maxLines = 1
        )
    }
}

/**
 * Minimal Carbon input container with uppercase JetBrains Mono field label and optional trailing icon.
 */
@Composable
fun CodeveanFieldCard(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    monospaceValue: Boolean = false,
    readOnly: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailingIcon: ImageVector? = null,
    trailingContentDescription: String? = null,
    testTag: String? = null
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.inputShape
    val valueStyle = if (monospaceValue) {
        TextStyle(
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 13.5.sp,
            lineHeight = 20.sp,
            color = colors.textPrimary
        )
    } else {
        MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.canvas)
            .border(1.dp, colors.hairlineStrong, shape)
            .let { base ->
                if (onClick != null) {
                    base.clickable(role = Role.Button, onClick = onClick)
                } else {
                    base
                }
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                color = colors.textMuted
            )
            Spacer(modifier = Modifier.height(5.dp))
            if (readOnly) {
                Text(
                    text = value.ifEmpty { placeholder },
                    style = valueStyle.copy(
                        color = if (value.isEmpty()) colors.textMuted else colors.textPrimary
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
                )
            } else {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = valueStyle,
                    cursorBrush = SolidColor(colors.textPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { if (testTag != null) it.testTag(testTag) else it },
                    decorationBox = { innerTextField ->
                        Box {
                            if (value.isEmpty()) {
                                Text(
                                    text = placeholder,
                                    style = valueStyle.copy(color = colors.textMuted),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            innerTextField()
                        }
                    }
                )
            }
        }
        if (trailingIcon != null) {
            Spacer(modifier = Modifier.width(12.dp))
            Icon(
                imageVector = trailingIcon,
                contentDescription = trailingContentDescription,
                tint = colors.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * Two-tab underline switcher used at the top of Create Project & Clone Repo modal sheets.
 */
@Composable
fun SheetTwoTabSwitcher(
    firstLabel: String,
    secondLabel: String,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf(firstLabel, secondLabel).forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable(
                            role = Role.Tab,
                            onClick = { onSelect(index) }
                        )
                        .testTag(if (index == 0) "sheet_tab_new_local" else "sheet_tab_clone_github"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (selected) colors.textPrimary else colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (selected) 2.dp else 1.dp)
                            .background(if (selected) colors.textPrimary else colors.hairline)
                    )
                }
            }
        }
    }
}
