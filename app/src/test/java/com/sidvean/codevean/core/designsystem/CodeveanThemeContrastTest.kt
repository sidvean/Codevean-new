package com.sidvean.codevean.core.designsystem

import androidx.compose.ui.graphics.Color
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class CodeveanThemeContrastTest {

    private fun linearize(channel: Float): Double {
        val c = channel.toDouble()
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun relativeLuminance(color: Color): Double =
        0.2126 * linearize(color.red) +
            0.7152 * linearize(color.green) +
            0.0722 * linearize(color.blue)

    private fun contrastRatio(foreground: Color, background: Color): Double {
        val l1 = relativeLuminance(foreground)
        val l2 = relativeLuminance(background)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    @Test
    fun allSixThemes_meetWcagAaContrastOnAllSurfacesAndButtons() {
        val failures = mutableListOf<String>()

        for (family in ThemeFamily.entries) {
            for (surfaceMode in ThemeSurfaceMode.entries) {
                val colors = resolveCodeveanColors(family, surfaceMode)

                val surfaces = listOf(
                    "canvas" to colors.canvas,
                    "surface" to colors.surface,
                    "surfaceSubtle" to colors.surfaceSubtle,
                    "surfaceMuted" to colors.surfaceMuted,
                    "surfaceElevated" to colors.surfaceElevated
                )
                val foregrounds = listOf(
                    "textPrimary" to colors.textPrimary,
                    "textSecondary" to colors.textSecondary,
                    "textTertiary" to colors.textTertiary,
                    "textMuted" to colors.textMuted,
                    "textSubtle" to colors.textSubtle,
                    "textDim" to colors.textDim,
                    "ink" to colors.ink,
                    "inkDim" to colors.inkDim,
                    "inkMuted" to colors.inkMuted,
                    "accent" to colors.accent,
                    "redDot" to colors.redDot,
                    "success" to colors.success,
                    "warning" to colors.warning,
                    "error" to colors.error,
                    "codeBlue" to colors.codeBlue,
                    "gitModified" to colors.gitModified
                )

                for ((fgName, fgColor) in foregrounds) {
                    for ((bgName, bgColor) in surfaces) {
                        val ratio = contrastRatio(fgColor, bgColor)
                        if (ratio < 4.5) {
                            failures += "${family.name}/${surfaceMode.name}: $fgName on $bgName = %.2f:1".format(ratio)
                        }
                    }
                }

                val primaryRatio = contrastRatio(colors.primaryButtonContent, colors.primaryButtonBg)
                if (primaryRatio < 4.5) {
                    failures += "${family.name}/${surfaceMode.name}: primaryButtonContent on primaryButtonBg = %.2f:1".format(primaryRatio)
                }

                val secondaryRatio = contrastRatio(colors.secondaryButtonContent, colors.secondaryButtonBg)
                if (secondaryRatio < 4.5) {
                    failures += "${family.name}/${surfaceMode.name}: secondaryButtonContent on secondaryButtonBg = %.2f:1".format(secondaryRatio)
                }
            }
        }

        assertTrue(
            "WCAG 2.1 AA (< 4.5:1) contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty()
        )
    }

    @Test
    fun allSixThemes_preserveThemeMatrixMetadataAndPaperGeometry() {
        for (family in ThemeFamily.entries) {
            for (surfaceMode in ThemeSurfaceMode.entries) {
                val colors = resolveCodeveanColors(family, surfaceMode)
                assertEquals(family == ThemeFamily.PAPER, colors.isPaperTheme)
                assertEquals(surfaceMode == ThemeSurfaceMode.WHITE, colors.isLightSurface)
                assertEquals(family, colors.themeFamily)
                assertEquals(surfaceMode, colors.themeSurfaceMode)
            }
        }

        val carbon = resolveCodeveanColors(ThemeFamily.DEFAULT, ThemeSurfaceMode.TRUE_DARK)
        val paper = resolveCodeveanColors(ThemeFamily.PAPER, ThemeSurfaceMode.TRUE_DARK)
        assertTrue(carbon.cardShape != paper.cardShape)
        assertTrue(carbon.pillShape != paper.pillShape)
        assertTrue(carbon.chipShape != paper.chipShape)
    }
}
