package com.sidvean.codevean.feature.onboarding

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import com.sidvean.codevean.core.designsystem.LocalReducedMotion
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import kotlin.math.roundToInt

object SpotlightStepIds {
    const val RUN = "run"
    const val AI = "ai"
    const val STORIES = "stories"
    const val PROFILE_QR = "profile_qr"
}

data class SpotlightStep(
    val id: String,
    val title: String,
    val body: String,
    val targetBounds: Rect?
)

/**
 * Filters out steps whose target view is missing or has non-positive dimensions so the
 * spotlight gracefully skips unavailable targets without ever freezing or blocking taps.
 */
internal fun resolveValidSpotlightSteps(steps: List<SpotlightStep>): List<SpotlightStep> =
    steps.filter { step ->
        val bounds = step.targetBounds
        bounds != null && !bounds.isEmpty && bounds.width > 1f && bounds.height > 1f
    }

/**
 * Returns true when Android system animator scale is disabled (0f), signalling that
 * continuous pulsing loops should pause and transitions should snap immediately.
 */
internal fun shouldReduceSpotlightMotion(animatorDurationScale: Float): Boolean =
    animatorDurationScale <= 0f

/**
 * Computes the vertical Y offset (in root pixels) for the floating spotlight tooltip card:
 * places the card below [cutoutRect] when there is sufficient room below (or target is in
 * the upper half), otherwise places it above [cutoutRect], clamped inside system-bar insets.
 */
internal fun computeSpotlightTooltipTopPx(
    cutoutRect: Rect,
    tooltipHeightPx: Float,
    containerHeightPx: Float,
    topInsetPx: Float,
    bottomInsetPx: Float,
    gapPx: Float,
    marginPx: Float
): Float {
    val safeMinTop = topInsetPx + marginPx
    val safeMaxTop = (containerHeightPx - bottomInsetPx - tooltipHeightPx - marginPx)
        .coerceAtLeast(safeMinTop)
    val spaceBelow = (containerHeightPx - bottomInsetPx - marginPx) - (cutoutRect.bottom + gapPx)
    val spaceAbove = (cutoutRect.top - gapPx) - (topInsetPx + marginPx)
    val targetInUpperHalf = cutoutRect.center.y < (containerHeightPx * 0.52f)

    val preferredTop = when {
        spaceBelow >= tooltipHeightPx -> cutoutRect.bottom + gapPx
        spaceAbove >= tooltipHeightPx -> cutoutRect.top - gapPx - tooltipHeightPx
        targetInUpperHalf && spaceBelow >= spaceAbove -> cutoutRect.bottom + gapPx
        else -> cutoutRect.top - gapPx - tooltipHeightPx
    }
    return preferredTop.coerceIn(safeMinTop, safeMaxTop)
}

/**
 * Non-destructive, animated 1-time contextual feature spotlight overlay.
 * Renders a soft dark scrim with a smooth rounded-rect cutout over the active target,
 * a subtle breathing accent halo ring, and a theme-aware floating tooltip card with
 * a live 60fps Jetpack Compose micro-animation banner at the top.
 */
@Composable
fun FeatureSpotlightOverlay(
    steps: List<SpotlightStep>,
    onComplete: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier
) {
    val validSteps = remember(steps) { resolveValidSpotlightSteps(steps) }
    var isDismissed by remember { mutableStateOf(false) }

    if (validSteps.isEmpty()) {
        LaunchedEffect(Unit) {
            if (!isDismissed) {
                isDismissed = true
                onSkip()
            }
        }
        return
    }
    if (isDismissed) return

    val context = LocalContext.current
    val colors = LocalCodeveanColors.current
    val density = LocalDensity.current
    val haptics = rememberCodeveanHaptics()

    val reduceMotion = remember(context) {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
        shouldReduceSpotlightMotion(scale)
    }

    var currentIndex by remember(validSteps.map { it.id }) { mutableIntStateOf(0) }
    val safeIndex = currentIndex.coerceIn(0, validSteps.lastIndex)
    val activeStep = validSteps[safeIndex]
    val isLastStep = safeIndex >= validSteps.lastIndex

    val dismissWithSkip: () -> Unit = {
        if (!isDismissed) {
            isDismissed = true
            haptics.navTick()
            onSkip()
        }
    }

    val advanceOrComplete: () -> Unit = {
        if (!isDismissed) {
            haptics.navTick()
            if (isLastStep) {
                isDismissed = true
                onComplete()
            } else {
                currentIndex = (safeIndex + 1).coerceAtMost(validSteps.lastIndex)
            }
        }
    }

    BackHandler(enabled = !isDismissed) {
        dismissWithSkip()
    }

    val cutoutPaddingPx = with(density) { 8.dp.toPx() }
    val cutoutRadiusPx = with(density) { 14.dp.toPx() }
    val rawBounds = activeStep.targetBounds ?: Rect.Zero
    val paddedTargetRect = Rect(
        left = (rawBounds.left - cutoutPaddingPx).coerceAtLeast(0f),
        top = (rawBounds.top - cutoutPaddingPx).coerceAtLeast(0f),
        right = rawBounds.right + cutoutPaddingPx,
        bottom = rawBounds.bottom + cutoutPaddingPx
    )

    val animatedCutoutRect by animateRectAsState(
        targetValue = paddedTargetRect,
        animationSpec = if (reduceMotion) {
            snap()
        } else {
            spring(stiffness = Spring.StiffnessLow)
        },
        label = "spotlight_cutout_rect"
    )

    val systemReducedMotion = LocalReducedMotion.current
    val haloPulse = if (reduceMotion || systemReducedMotion) {
        0.5f
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "spotlight_halo_pulse")
        val value by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "spotlight_halo_pulse_value"
        )
        value
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(validSteps, safeIndex, paddedTargetRect) {
                detectTapGestures { tapOffset ->
                    if (paddedTargetRect.contains(tapOffset)) {
                        advanceOrComplete()
                    }
                }
            }
            .testTag("feature_spotlight_overlay")
    ) {
        val containerWidthPx = with(density) { maxWidth.toPx() }
        val containerHeightPx = with(density) { maxHeight.toPx() }
        val topInsetPx = WindowInsets.systemBars.getTop(density).toFloat()
        val bottomInsetPx = WindowInsets.systemBars.getBottom(density).toFloat()
        val horizontalMarginPx = with(density) { 16.dp.toPx() }
        val verticalMarginPx = with(density) { 14.dp.toPx() }
        val gapPx = with(density) { 16.dp.toPx() }

        var tooltipWidthPx by remember { mutableIntStateOf(0) }
        var tooltipHeightPx by remember { mutableIntStateOf(with(density) { 260.dp.roundToPx() }) }

        // Soft dark scrim + smooth rounded-rect cutout + breathing accent halo ring
        val accentRingColor = colors.redDot
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        ) {
            drawRect(color = Color.Black.copy(alpha = 0.72f))

            val rectTopLeft = Offset(animatedCutoutRect.left, animatedCutoutRect.top)
            val rectSize = Size(
                width = animatedCutoutRect.width.coerceAtLeast(1f),
                height = animatedCutoutRect.height.coerceAtLeast(1f)
            )
            val cornerRadius = CornerRadius(cutoutRadiusPx, cutoutRadiusPx)

            drawRoundRect(
                color = Color.Transparent,
                topLeft = rectTopLeft,
                size = rectSize,
                cornerRadius = cornerRadius,
                blendMode = BlendMode.Clear
            )

            // Breathing outer halo ring (static crisp ring if reduced motion is enabled)
            if (!reduceMotion) {
                val expandPx = 2.5.dp.toPx() + 4.5.dp.toPx() * haloPulse
                drawRoundRect(
                    color = accentRingColor.copy(alpha = 0.34f * (1f - haloPulse * 0.55f)),
                    topLeft = Offset(rectTopLeft.x - expandPx, rectTopLeft.y - expandPx),
                    size = Size(rectSize.width + expandPx * 2f, rectSize.height + expandPx * 2f),
                    cornerRadius = CornerRadius(cutoutRadiusPx + expandPx, cutoutRadiusPx + expandPx),
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            drawRoundRect(
                color = accentRingColor.copy(alpha = if (reduceMotion) 0.90f else (0.62f + 0.32f * haloPulse)),
                topLeft = rectTopLeft,
                size = rectSize,
                cornerRadius = cornerRadius,
                style = Stroke(width = 1.75.dp.toPx())
            )
        }

        // Compute clamped tooltip placement
        val clampedTooltipTopPx = computeSpotlightTooltipTopPx(
            cutoutRect = animatedCutoutRect,
            tooltipHeightPx = tooltipHeightPx.toFloat(),
            containerHeightPx = containerHeightPx,
            topInsetPx = topInsetPx,
            bottomInsetPx = bottomInsetPx,
            gapPx = gapPx,
            marginPx = verticalMarginPx
        )
        val tooltipMaxWidthDp = (maxWidth - 32.dp).coerceIn(220.dp, 360.dp)
        val effectiveWidthPx = if (tooltipWidthPx > 0) {
            tooltipWidthPx.toFloat()
        } else {
            with(density) { tooltipMaxWidthDp.toPx() }
        }
        val maxLeftPx = (containerWidthPx - effectiveWidthPx - horizontalMarginPx)
            .coerceAtLeast(horizontalMarginPx)
        val clampedTooltipLeftPx = (animatedCutoutRect.center.x - effectiveWidthPx / 2f)
            .coerceIn(horizontalMarginPx, maxLeftPx)

        // Floating tooltip card
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = clampedTooltipLeftPx.roundToInt(),
                        y = clampedTooltipTopPx.roundToInt()
                    )
                }
                .widthIn(max = tooltipMaxWidthDp)
                .fillMaxWidth()
                .onSizeChanged { size ->
                    tooltipWidthPx = size.width
                    tooltipHeightPx = size.height
                }
                .shadow(
                    elevation = if (colors.isLightSurface) 14.dp else 22.dp,
                    shape = colors.cardShape,
                    clip = false,
                    ambientColor = colors.ink.copy(alpha = if (colors.isLightSurface) 0.14f else 0.18f),
                    spotColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.22f else 0.80f)
                )
                .clip(colors.cardShape)
                .background(colors.surface)
                .border(1.dp, colors.hairlineStrong, colors.cardShape)
                .padding(14.dp)
                .testTag("spotlight_tooltip_card")
        ) {
            AnimatedContent(
                targetState = safeIndex,
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    } else {
                        val direction = if (targetState >= initialState) 1 else -1
                        (fadeIn(
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                        ) + slideInHorizontally(
                            animationSpec = spring(
                                dampingRatio = 0.86f,
                                stiffness = Spring.StiffnessMediumLow
                            ),
                            initialOffsetX = { fullWidth -> direction * (fullWidth / 5) }
                        )) togetherWith (fadeOut(
                            animationSpec = spring(stiffness = Spring.StiffnessMedium)
                        ) + slideOutHorizontally(
                            animationSpec = spring(
                                dampingRatio = 0.90f,
                                stiffness = Spring.StiffnessMedium
                            ),
                            targetOffsetX = { fullWidth -> -direction * (fullWidth / 6) }
                        ))
                    }
                },
                label = "spotlight_step_content"
            ) { stepIdx ->
                val step = validSteps[stepIdx.coerceIn(0, validSteps.lastIndex)]
                val isFinal = stepIdx >= validSteps.lastIndex
                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Compact live 60fps micro-animation banner (72.dp, rounded 12.dp)
                    FeatureSpotlightStepBanner(
                        stepId = step.id,
                        reduceMotion = reduceMotion
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Step pill ("1 of 2")
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.accentSoft)
                            .border(1.dp, colors.redDot.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                            .testTag("spotlight_step_pill"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(colors.redDot)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                R.string.spotlight_step_counter,
                                stepIdx + 1,
                                validSteps.size
                            ),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Title
                    Text(
                        text = step.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = NewsreaderFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            lineHeight = 22.sp
                        ),
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("spotlight_step_title")
                    )

                    Spacer(modifier = Modifier.height(5.dp))

                    // Concise 2-line body
                    Text(
                        text = step.body,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = InterFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        ),
                        color = colors.textSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("spotlight_step_body")
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Bottom actions: muted Skip + primary Next / Got it (48.dp touch targets)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(
                            onClick = dismissWithSkip,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("spotlight_skip_button")
                        ) {
                            Text(
                                text = stringResource(R.string.spotlight_skip),
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = colors.textMuted
                            )
                        }

                        PrimaryPillButton(
                            text = stringResource(
                                if (isFinal) R.string.spotlight_got_it else R.string.spotlight_next
                            ),
                            onClick = advanceOrComplete,
                            minHeight = 48.dp,
                            testTag = "spotlight_next_button"
                        )
                    }
                }
            }
        }
    }
}
