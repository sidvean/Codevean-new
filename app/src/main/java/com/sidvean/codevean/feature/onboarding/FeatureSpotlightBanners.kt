package com.sidvean.codevean.feature.onboarding

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalReducedMotion
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private val BannerShape = RoundedCornerShape(12.dp)
private val MiniCardShape = RoundedCornerShape(7.dp)
private val MiniPillShape = RoundedCornerShape(999.dp)

/**
 * Renders the compact 72.dp GPU-friendly 60fps Jetpack Compose micro-animation banner
 * for each of the 4 contextual feature spotlight steps. Pauses cleanly on a representative
 * static frame whenever reduced motion is enabled.
 */
@Composable
internal fun FeatureSpotlightStepBanner(
    stepId: String,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    when (stepId) {
        SpotlightStepIds.RUN -> RunMicroAnimationBanner(
            reduceMotion = reduceMotion,
            modifier = modifier
        )
        SpotlightStepIds.AI -> AiMicroAnimationBanner(
            reduceMotion = reduceMotion,
            modifier = modifier
        )
        SpotlightStepIds.STORIES -> StoriesMicroAnimationBanner(
            reduceMotion = reduceMotion,
            modifier = modifier
        )
        SpotlightStepIds.PROFILE_QR -> ProfileQrMicroAnimationBanner(
            reduceMotion = reduceMotion,
            modifier = modifier
        )
        else -> Unit
    }
}

@Composable
private fun rememberLoopProgress(
    durationMillis: Int,
    reduceMotion: Boolean,
    staticProgress: Float,
    label: String
): Float {
    val systemReducedMotion = LocalReducedMotion.current
    if (reduceMotion || systemReducedMotion) return staticProgress
    val transition = rememberInfiniteTransition(label = label)
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "${label}_progress"
    )
    return progress
}

private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * Step 1 ("run"): Mini dark terminal strip where `gcc main.c && ./a.out` types out
 * character-by-character, followed by a subtle pulsing green/crimson dot and
 * `Hello, Codevean` sliding up cleanly.
 */
@Composable
private fun RunMicroAnimationBanner(
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val progress = rememberLoopProgress(
        durationMillis = 3600,
        reduceMotion = reduceMotion,
        staticProgress = 0.72f,
        label = "spotlight_run_banner"
    )

    val terminalBg = if (colors.isLightSurface) {
        if (colors.isPaperTheme) Color(0xFF171614) else Color(0xFF111216)
    } else {
        if (colors.isPaperTheme) Color(0xFF0A0A09) else Color(0xFF060608)
    }
    val terminalBorder = if (colors.isLightSurface) {
        colors.hairlineStrong
    } else {
        colors.hairline
    }

    val fullCommand = "gcc main.c && ./a.out"
    val fadeOutTail = 1f - smoothStep(0.90f, 1.0f, progress)
    val typingFraction = (progress / 0.44f).coerceIn(0f, 1f)
    val visibleChars = if (reduceMotion) {
        fullCommand.length
    } else {
        (typingFraction * fullCommand.length).toInt().coerceIn(0, fullCommand.length)
    }
    val typedCommand = fullCommand.substring(0, visibleChars)
    val cursorAlpha = if (reduceMotion) {
        0f
    } else if (progress < 0.48f) {
        if (((progress * 18f).toInt() % 2) == 0) 0.95f else 0.15f
    } else {
        0f
    }

    val outputEnter = smoothStep(0.48f, 0.62f, progress)
    val outputAlpha = outputEnter * fadeOutTail
    val outputShiftY = (1f - outputEnter) * 14f
    val dotPulse = if (reduceMotion) {
        1f
    } else {
        0.55f + 0.45f * sin(progress * 6f * PI.toFloat()).coerceIn(-1f, 1f)
    }
    val statusDotColor = if (progress < 0.50f && !reduceMotion) colors.redDot else colors.success

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(BannerShape)
            .background(terminalBg)
            .border(1.dp, terminalBorder, BannerShape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("spotlight_banner_run")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = fadeOutTail },
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top micro terminal chrome + prompt line
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .graphicsLayer {
                            alpha = dotPulse.coerceIn(0.45f, 1f)
                            val s = 0.92f + 0.16f * dotPulse
                            scaleX = s
                            scaleY = s
                        }
                        .clip(CircleShape)
                        .background(statusDotColor)
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = "$ ",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.redDot,
                    maxLines = 1
                )
                Text(
                    text = typedCommand,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    color = Color(0xFFF3F3F5),
                    maxLines = 1,
                    overflow = TextOverflow.Clip
                )
                if (cursorAlpha > 0.01f) {
                    Box(
                        modifier = Modifier
                            .padding(start = 2.dp)
                            .size(width = 6.dp, height = 12.dp)
                            .graphicsLayer { alpha = cursorAlpha }
                            .background(colors.redDot)
                    )
                }
            }

            // Sliding output line
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = outputShiftY
                        alpha = outputAlpha
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(colors.success)
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = "Hello, Codevean",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.success,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "0ms",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.5.sp,
                    color = Color(0xFF8E8E98),
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Step 2 ("ai"): Animated prompt pill sliding in from the left, crimson/gold shimmer sweep
 * across two mini diff code lines (removed red morphing into added green), and tiny
 * Copilot / BYOK badges alternating gently between active states.
 */
@Composable
private fun AiMicroAnimationBanner(
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val progress = rememberLoopProgress(
        durationMillis = 3800,
        reduceMotion = reduceMotion,
        staticProgress = 0.68f,
        label = "spotlight_ai_banner"
    )

    val stageBg = if (colors.isLightSurface) colors.surfaceMuted else colors.canvas
    val promptSlide = smoothStep(0.04f, 0.22f, progress)
    val cycleFade = 1f - smoothStep(0.92f, 1.0f, progress)
    val shimmerX = ((progress - 0.18f) / 0.42f).coerceIn(-0.25f, 1.25f)
    val diffMorph = smoothStep(0.32f, 0.58f, progress)
    val copilotActive = if (reduceMotion) 1f else (0.5f + 0.5f * sin(progress * 2f * PI.toFloat()))
    val byokActive = 1f - copilotActive

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(BannerShape)
            .background(stageBg)
            .border(1.dp, colors.hairline, BannerShape)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("spotlight_banner_ai")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = cycleFade },
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top row: sliding prompt pill + Copilot / BYOK badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .graphicsLayer {
                            translationX = (1f - promptSlide) * -28f
                            alpha = promptSlide
                        }
                        .clip(MiniPillShape)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairlineStrong, MiniPillShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(colors.redDot)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Refactor loop",
                        fontFamily = InterFontFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary,
                        maxLines = 1
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    SpotlightProviderBadge(
                        label = "Copilot",
                        activeFraction = copilotActive
                    )
                    SpotlightProviderBadge(
                        label = "BYOK",
                        activeFraction = byokActive
                    )
                }
            }

            // Bottom strip: two mini diff lines with crimson/gold shimmer sweep
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(colors.surfaceSubtle)
                    .border(1.dp, colors.hairline, RoundedCornerShape(7.dp))
            ) {
                // Removed red line fading out into added green line
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp)
                        .graphicsLayer { alpha = 1f - diffMorph },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "- for (i=0; i<n; i++) sum += a[i];",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        color = colors.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.success.copy(alpha = 0.08f * diffMorph))
                        .padding(horizontal = 8.dp)
                        .graphicsLayer {
                            alpha = diffMorph
                            translationY = (1f - diffMorph) * 6f
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "+ val sum = items.sumOf { it.value }",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.success,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!reduceMotion && shimmerX in -0.2f..1.2f) {
                    val crimson = colors.redDot
                    val gold = colors.warning
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val bandW = size.width * 0.36f
                        val center = shimmerX * size.width
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    crimson.copy(alpha = 0.24f),
                                    gold.copy(alpha = 0.28f),
                                    Color.Transparent
                                ),
                                startX = center - bandW / 2f,
                                endX = center + bandW / 2f
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpotlightProviderBadge(
    label: String,
    activeFraction: Float
) {
    val colors = LocalCodeveanColors.current
    val alphaVal = 0.45f + 0.55f * activeFraction.coerceIn(0f, 1f)
    val borderColor = if (activeFraction > 0.55f) {
        colors.redDot.copy(alpha = 0.55f)
    } else {
        colors.hairline
    }
    val bgColor = if (activeFraction > 0.55f) {
        colors.accentSoft
    } else {
        colors.surfaceElevated
    }
    Box(
        modifier = Modifier
            .graphicsLayer { alpha = alphaVal }
            .clip(MiniPillShape)
            .background(bgColor)
            .border(1.dp, borderColor, MiniPillShape)
            .padding(horizontal = 7.dp, vertical = 2.5.dp)
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (activeFraction > 0.55f) colors.textPrimary else colors.textMuted,
            maxLines = 1
        )
    }
}

/**
 * Step 3 ("stories"): Two tiny floating story cards (mini syntax-colored code card and
 * rounded photo frame) subtly floating/tilting alongside a pulsing crimson story ring
 * and an outline Star morphing into a filled Star with a soft scale pop.
 */
@Composable
private fun StoriesMicroAnimationBanner(
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val progress = rememberLoopProgress(
        durationMillis = 3400,
        reduceMotion = reduceMotion,
        staticProgress = 0.68f,
        label = "spotlight_stories_banner"
    )

    val stageBg = if (colors.isLightSurface) colors.surfaceMuted else colors.canvas
    val floatWave = if (reduceMotion) 0f else sin(progress * 2f * PI.toFloat())
    val ringPulse = if (reduceMotion) 0.4f else (0.5f + 0.5f * sin(progress * 4f * PI.toFloat()))
    val isStarFilled = reduceMotion || (progress in 0.42f..0.88f)
    val popPhase = ((progress - 0.42f) / 0.16f).coerceIn(0f, 1f)
    val starScale = if (reduceMotion) {
        1f
    } else if (progress in 0.42f..0.58f) {
        1f + 0.28f * sin(popPhase * PI.toFloat())
    } else {
        1f
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(BannerShape)
            .background(stageBg)
            .border(1.dp, colors.hairline, BannerShape)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("spotlight_banner_stories")
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Two floating mini story cards (code card + photo frame)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Mini syntax-colored code card
                Box(
                    modifier = Modifier
                        .size(width = 62.dp, height = 46.dp)
                        .graphicsLayer {
                            translationY = floatWave * -2.8f
                            rotationZ = -4f + floatWave * 1.6f
                        }
                        .clip(MiniCardShape)
                        .background(if (colors.isLightSurface) Color(0xFF161618) else colors.surfaceElevated)
                        .border(1.dp, colors.hairlineStrong, MiniCardShape)
                        .padding(7.dp)
                ) {
                    val cBlue = colors.codeBlue
                    val cAccent = colors.redDot
                    val cGreen = colors.success
                    val cGold = colors.warning
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val h = 3.dp.toPx()
                        val r = CornerRadius(h / 2f, h / 2f)
                        drawRoundRect(cAccent, Offset(0f, 2.dp.toPx()), Size(size.width * 0.42f, h), r)
                        drawRoundRect(cBlue, Offset(size.width * 0.48f, 2.dp.toPx()), Size(size.width * 0.36f, h), r)
                        drawRoundRect(cGreen, Offset(4.dp.toPx(), 11.dp.toPx()), Size(size.width * 0.68f, h), r)
                        drawRoundRect(cGold, Offset(4.dp.toPx(), 20.dp.toPx()), Size(size.width * 0.50f, h), r)
                        drawRoundRect(cBlue.copy(alpha = 0.7f), Offset(0f, 29.dp.toPx()), Size(size.width * 0.32f, h), r)
                    }
                }

                // Mini rounded photo frame
                Box(
                    modifier = Modifier
                        .size(width = 56.dp, height = 46.dp)
                        .graphicsLayer {
                            translationY = floatWave * 2.8f
                            rotationZ = 4f - floatWave * 1.6f
                        }
                        .clip(MiniCardShape)
                        .border(1.dp, colors.hairlineStrong, MiniCardShape)
                ) {
                    val skyTop = if (colors.isPaperTheme) Color(0xFF2B221E) else Color(0xFF1A1E2B)
                    val skyBottom = if (colors.isPaperTheme) Color(0xFF472B24) else Color(0xFF332028)
                    val sunColor = colors.warning
                    val hillBack = Color(0xFF1C1C22)
                    val hillFront = colors.redDot.copy(alpha = 0.72f)
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(Brush.verticalGradient(listOf(skyTop, skyBottom)))
                        drawCircle(
                            color = sunColor.copy(alpha = 0.9f),
                            radius = 5.5.dp.toPx(),
                            center = Offset(size.width * 0.72f, size.height * 0.30f)
                        )
                        val backPeak = Path().apply {
                            moveTo(0f, size.height)
                            lineTo(size.width * 0.32f, size.height * 0.44f)
                            lineTo(size.width * 0.68f, size.height)
                            close()
                        }
                        drawPath(backPeak, hillBack)
                        val frontPeak = Path().apply {
                            moveTo(size.width * 0.34f, size.height)
                            lineTo(size.width * 0.70f, size.height * 0.54f)
                            lineTo(size.width, size.height)
                            close()
                        }
                        drawPath(frontPeak, hillFront)
                    }
                }
            }

            // Right cluster: pulsing crimson story ring + outline->filled Star morph
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Pulsing crimson story ring
                Box(
                    modifier = Modifier.size(34.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val ringColor = colors.redDot
                    val innerFill = colors.surfaceElevated
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val baseRadius = size.minDimension * 0.36f
                        val haloRadius = baseRadius + (3.dp.toPx() * ringPulse)
                        drawCircle(
                            color = ringColor.copy(alpha = 0.28f * (1f - ringPulse * 0.6f)),
                            radius = haloRadius,
                            style = Stroke(width = 2.dp.toPx())
                        )
                        drawCircle(
                            color = innerFill,
                            radius = baseRadius - 2.dp.toPx()
                        )
                        drawCircle(
                            color = ringColor,
                            radius = baseRadius,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                    Text(
                        text = "24h",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                }

                // Outline star morphing into filled Star with scale pop
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(
                            if (isStarFilled) colors.warning.copy(alpha = 0.16f)
                            else colors.surfaceElevated
                        )
                        .border(
                            width = 1.dp,
                            color = if (isStarFilled) colors.warning.copy(alpha = 0.55f) else colors.hairline,
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isStarFilled) Icons.Rounded.Star else Icons.Outlined.StarOutline,
                        contentDescription = null,
                        tint = if (isStarFilled) colors.warning else colors.textMuted,
                        modifier = Modifier
                            .size(16.dp)
                            .graphicsLayer {
                                scaleX = starScale
                                scaleY = starScale
                            }
                    )
                }
            }
        }
    }
}

/**
 * Step 4 ("profile_qr"): Crisp mini QR grid drawn on Compose Canvas with a smooth glowing
 * horizontal crimson scan line gliding up and down, paired with two mini avatar circles
 * sliding closer as a "Mutual" pill fades in.
 */
@Composable
private fun ProfileQrMicroAnimationBanner(
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val progress = rememberLoopProgress(
        durationMillis = 3200,
        reduceMotion = reduceMotion,
        staticProgress = 0.50f,
        label = "spotlight_qr_banner"
    )

    val stageBg = if (colors.isLightSurface) colors.surfaceMuted else colors.canvas
    // Smooth triangle-sine wave 0..1..0 for the horizontal scan line
    val scanYFraction = if (reduceMotion) {
        0.50f
    } else {
        0.5f - 0.5f * sin((progress * 2f * PI.toFloat()) - (PI.toFloat() / 2f))
    }
    // Avatars draw slightly closer & Mutual pill fades in smoothly
    val mutualProgress = if (reduceMotion) {
        1f
    } else {
        val wave = 1f - abs(progress * 2f - 1f)
        smoothStep(0.18f, 0.72f, wave)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(72.dp)
            .clip(BannerShape)
            .background(stageBg)
            .border(1.dp, colors.hairline, BannerShape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("spotlight_banner_profile_qr")
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Left: crisp Canvas mini QR grid + glowing crimson scan line
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (colors.isLightSurface) colors.surface else Color(0xFF0E0E12))
                    .border(1.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
                    .padding(5.dp)
            ) {
                val moduleColor = colors.textPrimary
                val scanColor = colors.redDot
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val grid = 9
                    val cell = size.minDimension / grid
                    val inset = cell * 0.14f
                    val dotSize = cell - inset * 2f
                    val cornerR = CornerRadius(cell * 0.22f, cell * 0.22f)

                    // Draw 3 crisp 3x3 finder squares
                    fun drawFinder(col: Int, row: Int) {
                        val left = col * cell
                        val top = row * cell
                        drawRoundRect(
                            color = moduleColor,
                            topLeft = Offset(left, top),
                            size = Size(cell * 3f, cell * 3f),
                            cornerRadius = CornerRadius(cell * 0.45f, cell * 0.45f),
                            style = Stroke(width = cell * 0.42f)
                        )
                        drawRoundRect(
                            color = moduleColor,
                            topLeft = Offset(left + cell * 0.92f, top + cell * 0.92f),
                            size = Size(cell * 1.16f, cell * 1.16f),
                            cornerRadius = cornerR
                        )
                    }
                    drawFinder(0, 0)
                    drawFinder(6, 0)
                    drawFinder(0, 6)

                    // Deterministic compact data modules
                    val modules = listOf(
                        4 to 1, 4 to 3, 5 to 4, 3 to 4, 1 to 4, 2 to 5,
                        4 to 5, 6 to 4, 7 to 5, 8 to 4, 5 to 6, 4 to 7,
                        6 to 6, 7 to 7, 8 to 6, 5 to 8, 7 to 8, 8 to 8
                    )
                    modules.forEach { (c, r) ->
                        drawRoundRect(
                            color = moduleColor.copy(alpha = 0.88f),
                            topLeft = Offset(c * cell + inset, r * cell + inset),
                            size = Size(dotSize, dotSize),
                            cornerRadius = cornerR
                        )
                    }

                    // Glowing horizontal crimson scan line
                    val scanY = size.height * (0.10f + 0.80f * scanYFraction)
                    val glowHalf = 6.dp.toPx()
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                scanColor.copy(alpha = 0.34f),
                                Color.Transparent
                            ),
                            startY = (scanY - glowHalf).coerceAtLeast(0f),
                            endY = (scanY + glowHalf).coerceAtMost(size.height)
                        )
                    )
                    drawLine(
                        color = scanColor,
                        start = Offset(0f, scanY),
                        end = Offset(size.width, scanY),
                        strokeWidth = 1.6.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            // Right: two mini avatar circles drawing closer + "Mutual" pill fading in
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(start = 14.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    val shiftPx = (1f - mutualProgress) * 8f
                    MiniAvatarDot(
                        initial = "S",
                        ringColor = colors.redDot,
                        modifier = Modifier.graphicsLayer { translationX = -shiftPx }
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    MiniAvatarDot(
                        initial = "A",
                        ringColor = colors.codeBlue,
                        modifier = Modifier.graphicsLayer { translationX = shiftPx }
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier
                        .graphicsLayer {
                            alpha = 0.25f + 0.75f * mutualProgress
                            val s = 0.92f + 0.08f * mutualProgress
                            scaleX = s
                            scaleY = s
                        }
                        .clip(MiniPillShape)
                        .background(colors.accentSoft)
                        .border(1.dp, colors.redDot.copy(alpha = 0.50f), MiniPillShape)
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(colors.redDot)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Mutual",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniAvatarDot(
    initial: String,
    ringColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(1.5.dp, ringColor, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary
        )
    }
}
