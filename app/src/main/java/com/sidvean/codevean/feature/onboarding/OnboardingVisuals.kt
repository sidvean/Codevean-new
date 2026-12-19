package com.sidvean.codevean.feature.onboarding

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import com.sidvean.codevean.core.designsystem.LocalReducedMotion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.core.designsystem.CodeveanColors
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.feature.core.AnimatedCoreHexIndicator

internal val OnboardingRedDot = Color(0xFFFF2A3C)
internal val OnboardingCardShape = RoundedCornerShape(18.dp)

@Immutable
internal data class AnimatedOnboardingPalette(
    val canvas: Color,
    val surface: Color,
    val surfaceSubtle: Color,
    val surfaceElevated: Color,
    val hairline: Color,
    val hairlineStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val codeBlue: Color,
    val codeString: Color,
    val codeKeyword: Color,
    val success: Color,
    val primaryButtonBg: Color,
    val primaryButtonContent: Color
)

/**
 * Hardware-grade live color morph across Carbon OLED and Ryoku Paper palettes
 * using a 420ms [FastOutSlowInEasing] transition.
 */
@Composable
internal fun rememberAnimatedOnboardingPalette(
    target: CodeveanColors
): AnimatedOnboardingPalette {
    val spec = tween<Color>(durationMillis = 420, easing = FastOutSlowInEasing)
    val canvas by animateColorAsState(target.canvas, spec, label = "onb_canvas")
    val surface by animateColorAsState(target.surface, spec, label = "onb_surface")
    val surfaceSubtle by animateColorAsState(target.surfaceSubtle, spec, label = "onb_surface_subtle")
    val surfaceElevated by animateColorAsState(target.surfaceElevated, spec, label = "onb_surface_elevated")
    val hairline by animateColorAsState(target.hairline, spec, label = "onb_hairline")
    val hairlineStrong by animateColorAsState(target.hairlineStrong, spec, label = "onb_hairline_strong")
    val textPrimary by animateColorAsState(target.textPrimary, spec, label = "onb_text_primary")
    val textSecondary by animateColorAsState(target.textSecondary, spec, label = "onb_text_secondary")
    val textMuted by animateColorAsState(target.textMuted, spec, label = "onb_text_muted")
    val codeBlue by animateColorAsState(target.codeBlue, spec, label = "onb_code_blue")
    val codeStringTarget = if (target.isPaperTheme) Color(0xFFA7C97E) else Color(0xFF7CE38B)
    val codeKeywordTarget = if (target.isPaperTheme) Color(0xFFE59872) else OnboardingRedDot
    val codeString by animateColorAsState(codeStringTarget, spec, label = "onb_code_string")
    val codeKeyword by animateColorAsState(codeKeywordTarget, spec, label = "onb_code_keyword")
    val success by animateColorAsState(target.success, spec, label = "onb_success")
    val primaryButtonBg by animateColorAsState(target.primaryButtonBg, spec, label = "onb_btn_bg")
    val primaryButtonContent by animateColorAsState(target.primaryButtonContent, spec, label = "onb_btn_fg")

    return AnimatedOnboardingPalette(
        canvas = canvas,
        surface = surface,
        surfaceSubtle = surfaceSubtle,
        surfaceElevated = surfaceElevated,
        hairline = hairline,
        hairlineStrong = hairlineStrong,
        textPrimary = textPrimary,
        textSecondary = textSecondary,
        textMuted = textMuted,
        codeBlue = codeBlue,
        codeString = codeString,
        codeKeyword = codeKeyword,
        success = success,
        primaryButtonBg = primaryButtonBg,
        primaryButtonContent = primaryButtonContent
    )
}

/**
 * Step 1 Hero: Centered [AnimatedCoreHexIndicator] inside a slow-breathing
 * `#FF2A3C` concentric halo rendered on [Canvas].
 */
@Composable
internal fun CoreHexBreathingHalo(
    palette: AnimatedOnboardingPalette,
    modifier: Modifier = Modifier
) {
    val reducedMotion = LocalReducedMotion.current
    val breath = if (reducedMotion) {
        0.5f
    } else {
        val infinite = rememberInfiniteTransition(label = "onboarding_hex_halo")
        val breath by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3_200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "onboarding_halo_breath"
        )
        breath
    }

    Box(
        modifier = modifier
            .size(136.dp)
            .testTag("onboarding_step1_hero"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension / 2f

            // Soft crimson radial aura
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        OnboardingRedDot.copy(alpha = 0.14f + 0.08f * breath),
                        OnboardingRedDot.copy(alpha = 0.04f + 0.03f * breath),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxRadius * (0.86f + 0.12f * breath)
                ),
                radius = maxRadius,
                center = center
            )

            // Outer concentric hairline halo
            drawCircle(
                color = OnboardingRedDot.copy(alpha = 0.14f + 0.10f * breath),
                radius = maxRadius * (0.76f + 0.06f * breath),
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )

            // Inner concentric halo
            drawCircle(
                color = OnboardingRedDot.copy(alpha = 0.24f + 0.14f * breath),
                radius = maxRadius * (0.54f + 0.04f * breath),
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )
        }

        Box(
            modifier = Modifier
                .size(66.dp)
                .clip(OnboardingCardShape)
                .background(palette.surface)
                .border(1.dp, palette.hairlineStrong, OnboardingCardShape),
            contentAlignment = Alignment.Center
        ) {
            AnimatedCoreHexIndicator(
                size = 38.dp,
                color = OnboardingRedDot
            )
        }
    }
}

/**
 * Step 1 Live Mini Editor Preview: 4-line syntax-highlighted C snippet (`hello.c`)
 * that morphs its surface, border, gutter, and syntax colors live when switching themes.
 */
@Composable
internal fun OnboardingLiveCodePreviewCard(
    palette: AnimatedOnboardingPalette,
    modifier: Modifier = Modifier
) {
    val lineStyle = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 12.5.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = "liga 0, calt 0"
    )
    val gutterStyle = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 11.sp,
        lineHeight = 20.sp,
        color = palette.textMuted.copy(alpha = 0.65f)
    )

    val line1 = buildAnnotatedString {
        withStyle(SpanStyle(color = palette.codeKeyword, fontWeight = FontWeight.Medium)) { append("#include ") }
        withStyle(SpanStyle(color = palette.codeString)) { append("<stdio.h>") }
    }
    val line2 = buildAnnotatedString {
        withStyle(SpanStyle(color = palette.codeKeyword, fontWeight = FontWeight.Medium)) { append("int ") }
        withStyle(SpanStyle(color = palette.codeBlue, fontWeight = FontWeight.Medium)) { append("main") }
        withStyle(SpanStyle(color = palette.textPrimary)) { append("() {") }
    }
    val line3 = buildAnnotatedString {
        withStyle(SpanStyle(color = palette.textPrimary)) { append("    ") }
        withStyle(SpanStyle(color = palette.codeBlue)) { append("printf") }
        withStyle(SpanStyle(color = palette.textPrimary)) { append("(") }
        withStyle(SpanStyle(color = palette.codeString)) { append("\"Hello, Codevean\\n\"") }
        withStyle(SpanStyle(color = palette.textPrimary)) { append(");") }
    }
    val line4 = buildAnnotatedString {
        withStyle(SpanStyle(color = palette.textPrimary)) { append("}") }
    }

    val lines = listOf(line1, line2, line3, line4)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(OnboardingCardShape)
            .background(palette.surface)
            .border(1.dp, palette.hairlineStrong, OnboardingCardShape)
            .testTag("onboarding_live_code_preview")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surfaceElevated)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(OnboardingRedDot)
                )
                Text(
                    text = "hello.c",
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = palette.textSecondary
                )
            }
            Text(
                text = "C17",
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.sp,
                    letterSpacing = 0.8.sp
                ),
                color = palette.textMuted
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.hairline)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surfaceSubtle)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            lines.forEachIndexed { idx, annotatedLine ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${idx + 1}",
                        style = gutterStyle,
                        modifier = Modifier.width(18.dp)
                    )
                    Text(
                        text = annotatedLine,
                        style = lineStyle,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Step 2 Hero: Custom [Canvas] connection bridge linking the Core Hex mark and
 * GitHub Invertocat mark with a hairline rail and a glowing `#FF2A3C` signal pulse.
 */
@Composable
internal fun GitHubSignalBridgeHero(
    palette: AnimatedOnboardingPalette,
    isConnected: Boolean,
    modifier: Modifier = Modifier
) {
    val reducedMotion = LocalReducedMotion.current
    val progress = if (reducedMotion) {
        0f
    } else {
        val infinite = rememberInfiniteTransition(label = "onboarding_github_signal")
        val progress by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "onboarding_signal_progress"
        )
        progress
    }
    val pulseColor by animateColorAsState(
        targetValue = if (isConnected) palette.success else OnboardingRedDot,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "onboarding_signal_color"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .testTag("onboarding_step2_hero"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        // Core Hex Emblem
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(OnboardingCardShape)
                .background(palette.surface)
                .border(1.dp, palette.hairlineStrong, OnboardingCardShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = CodeveanIcons.CoreHex,
                contentDescription = null,
                tint = OnboardingRedDot,
                modifier = Modifier.size(30.dp)
            )
        }

        // Hairline rail with continuous gliding glowing signal pulse
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
        ) {
            val cy = size.height / 2f
            val startX = 12.dp.toPx()
            val endX = (size.width - 12.dp.toPx()).coerceAtLeast(startX + 1f)
            val span = endX - startX

            // Base hairline rail
            drawLine(
                color = palette.hairlineStrong,
                start = Offset(startX, cy),
                end = Offset(endX, cy),
                strokeWidth = 1.dp.toPx()
            )

            // Endpoint terminals
            drawCircle(
                color = palette.textMuted.copy(alpha = 0.55f),
                radius = 2.5.dp.toPx(),
                center = Offset(startX, cy)
            )
            drawCircle(
                color = palette.textMuted.copy(alpha = 0.55f),
                radius = 2.5.dp.toPx(),
                center = Offset(endX, cy)
            )

            // Smooth eased gliding pulse
            val eased = FastOutSlowInEasing.transform(progress)
            val pulseX = startX + span * eased
            val trailWidth = (span * 0.36f).coerceAtLeast(18.dp.toPx())
            val trailStart = (pulseX - trailWidth).coerceAtLeast(startX)

            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, pulseColor.copy(alpha = 0.85f)),
                    startX = trailStart,
                    endX = pulseX
                ),
                start = Offset(trailStart, cy),
                end = Offset(pulseX, cy),
                strokeWidth = 2.dp.toPx()
            )

            // Radial glow around signal head
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        pulseColor.copy(alpha = 0.45f),
                        pulseColor.copy(alpha = 0.12f),
                        Color.Transparent
                    ),
                    center = Offset(pulseX, cy),
                    radius = 16.dp.toPx()
                ),
                radius = 16.dp.toPx(),
                center = Offset(pulseX, cy)
            )

            // Crisp signal core dot
            drawCircle(
                color = pulseColor,
                radius = 3.5.dp.toPx(),
                center = Offset(pulseX, cy)
            )
        }

        // GitHub Emblem
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(OnboardingCardShape)
                .background(palette.surface)
                .border(
                    width = 1.dp,
                    color = if (isConnected) palette.success.copy(alpha = 0.65f) else palette.hairlineStrong,
                    shape = OnboardingCardShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = CodeveanIcons.GitHubMark,
                contentDescription = null,
                tint = if (isConnected) palette.success else palette.textPrimary,
                modifier = Modifier.size(30.dp)
            )
        }
    }
}

/**
 * Animated Red Dot page indicator: active dot smoothly expands from `6.dp` to `24.dp`
 * in `#FF2A3C` via [animateDpAsState].
 */
@Composable
internal fun OnboardingRedDotPageIndicator(
    pageCount: Int,
    currentPage: Int,
    inactiveColor: Color,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.testTag("onboarding_page_indicator"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        repeat(pageCount) { index ->
            val isSelected = index == currentPage
            val width by animateDpAsState(
                targetValue = if (isSelected) 24.dp else 6.dp,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "onboarding_dot_width_$index"
            )
            val color by animateColorAsState(
                targetValue = if (isSelected) OnboardingRedDot else inactiveColor,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
                label = "onboarding_dot_color_$index"
            )

            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 28.dp, minHeight = 48.dp)
                    .clickable(
                        role = Role.Tab,
                        onClick = { onSelectPage(index) }
                    )
                    .testTag("onboarding_dot_$index"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(width)
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(color)
                )
            }
        }
    }
}
