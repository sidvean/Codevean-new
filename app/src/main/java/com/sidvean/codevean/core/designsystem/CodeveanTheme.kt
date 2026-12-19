package com.sidvean.codevean.core.designsystem

import android.provider.Settings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode

/**
 * Snappy Ryoku motion cadence constants (ms) used for switches, pill swaps, and layout shifts.
 */
object CodeveanMotion {
    const val SNAP_MS = 90
    const val MOVE_MS = 170
    const val SWAP_MS = 210
}

// Raw palette tokens for the 2x3 Theme Matrix (Default & Ryoku Paper x True Dark / Dark / White)
object CodeveanPalette {
    // Default · True Dark
    val CarbonBlack = Color(0xFF000000)
    val CarbonSurface = Color(0xFF0D0D0F)
    val CarbonSurfaceSubtle = Color(0xFF111115)
    val CarbonSurfaceMuted = Color(0xFF141418)
    val CarbonSurfaceElevated = Color(0xFF17171B)

    val CrispWhite = Color(0xFFF5F5F7)
    val CarbonInkOnBone = Color(0xFF09090B)
    val CarbonTextSecondary = Color(0xFFA1A1AA)
    val CarbonTextTertiary = Color(0xFF9A9AA4)
    val CarbonTextMuted = Color(0xFF8E8E98)
    val CarbonTextSubtle = Color(0xFF868690)
    val CarbonTextDim = Color(0xFF808088)
    val CarbonAccent = Color(0xFFFF453A)
    val CarbonAccentSoft = Color(0xFF2A1212)
    val CarbonRedDot = Color(0xFFFF453A)
    val CarbonErrorRed = Color(0xFFFF453A)

    val CarbonHairline = CrispWhite.copy(alpha = 0.10f)
    val CarbonHairlineStrong = CrispWhite.copy(alpha = 0.20f)

    // Ryoku Paper · True Dark
    val Paper = Color(0xFF050505)
    val PaperLift = Color(0xFF0D0D0C)
    val StoneRaised = Color(0xFF181715)

    val Ink = Color(0xFFD7CFC6)
    val InkDim = Color(0xFFB6AEA5)
    val InkMuted = Color(0xFF918A81)

    val Bone = Color(0xFFD7CFC6)
    val InkOnBone = Color(0xFF090807)

    val Sun = Color(0xFFE64A41)
    val SunSoft = Color(0xFF241412)
    val Alert = Color(0xFFDC554D)

    val PaperHairline = Ink.copy(alpha = 0.10f)
    val PaperHairlineStrong = Ink.copy(alpha = 0.20f)

    // Default semantic aliases (Default · True Dark)
    val Canvas = CarbonBlack
    val Surface = CarbonSurface
    val SurfaceSubtle = CarbonSurfaceSubtle
    val SurfaceMuted = CarbonSurfaceMuted
    val SurfaceElevated = CarbonSurfaceElevated
    val Hairline = CarbonHairline
    val HairlineStrong = CarbonHairlineStrong

    val TextPrimary = CrispWhite
    val TextSecondary = CarbonTextSecondary
    val TextTertiary = CarbonTextTertiary
    val TextMuted = CarbonTextMuted
    val TextSubtle = CarbonTextSubtle
    val TextDim = CarbonTextDim

    // Accents
    val RedDot = CarbonRedDot
    val CodeBlue = Color(0xFF7DB3FF)
    val GitModifiedBlue = Color(0xFF5B9BFF)
    val SuccessGreen = Color(0xFF30D158)
    val WarningAmber = Color(0xFFFFD60A)
    val ErrorRed = CarbonErrorRed
}

@Immutable
data class CodeveanColors(
    val isPaperTheme: Boolean = false,
    val isLightSurface: Boolean = false,
    val themeFamily: ThemeFamily = ThemeFamily.DEFAULT,
    val themeSurfaceMode: ThemeSurfaceMode = ThemeSurfaceMode.TRUE_DARK,
    val accent: Color = CodeveanPalette.CarbonAccent,
    val accentSoft: Color = CodeveanPalette.CarbonAccentSoft,
    val paper: Color = CodeveanPalette.CarbonBlack,
    val paperLift: Color = CodeveanPalette.CarbonSurface,
    val stoneRaised: Color = CodeveanPalette.CarbonSurfaceElevated,
    val ink: Color = CodeveanPalette.CrispWhite,
    val inkDim: Color = CodeveanPalette.CarbonTextSecondary,
    val inkMuted: Color = CodeveanPalette.CarbonTextMuted,
    val bone: Color = CodeveanPalette.CrispWhite,
    val inkOnBone: Color = CodeveanPalette.CarbonInkOnBone,
    val sun: Color = CodeveanPalette.CarbonAccent,
    val alert: Color = CodeveanPalette.CarbonErrorRed,
    val canvas: Color = CodeveanPalette.Canvas,
    val surface: Color = CodeveanPalette.Surface,
    val surfaceSubtle: Color = CodeveanPalette.SurfaceSubtle,
    val surfaceMuted: Color = CodeveanPalette.SurfaceMuted,
    val surfaceElevated: Color = CodeveanPalette.SurfaceElevated,
    val hairline: Color = CodeveanPalette.Hairline,
    val hairlineStrong: Color = CodeveanPalette.HairlineStrong,
    val textPrimary: Color = CodeveanPalette.TextPrimary,
    val textSecondary: Color = CodeveanPalette.TextSecondary,
    val textTertiary: Color = CodeveanPalette.TextTertiary,
    val textMuted: Color = CodeveanPalette.TextMuted,
    val textSubtle: Color = CodeveanPalette.TextSubtle,
    val textDim: Color = CodeveanPalette.TextDim,
    val redDot: Color = CodeveanPalette.RedDot,
    val codeBlue: Color = CodeveanPalette.CodeBlue,
    val gitModified: Color = CodeveanPalette.GitModifiedBlue,
    val success: Color = CodeveanPalette.SuccessGreen,
    val warning: Color = CodeveanPalette.WarningAmber,
    val error: Color = CodeveanPalette.ErrorRed,
    val primaryButtonBg: Color = CodeveanPalette.CrispWhite,
    val primaryButtonContent: Color = CodeveanPalette.CarbonInkOnBone,
    val secondaryButtonBg: Color = CodeveanPalette.CarbonSurface,
    val secondaryButtonBorder: Color = CodeveanPalette.CarbonHairlineStrong,
    val secondaryButtonContent: Color = CodeveanPalette.CrispWhite
)

val LocalCodeveanColors = staticCompositionLocalOf {
    resolveCodeveanColors(ThemeFamily.DEFAULT, ThemeSurfaceMode.TRUE_DARK)
}

val LocalReducedMotion = staticCompositionLocalOf { false }

val LocalFloatingDockBottomPadding = compositionLocalOf { 0.dp }

/**
 * Each bundled font in `res/font/` is a static weight-400 upright TTF. Mapping ONLY
 * [FontWeight.Normal] lets Android/Compose synthesize real bold weights and italic slants
 * cleanly across headings, buttons, tabs, and Markdown instead of flattening every style to 400.
 */
val NewsreaderFontFamily = FontFamily(
    Font(R.font.newsreader, FontWeight.Normal)
)

val InterFontFamily = FontFamily(
    Font(R.font.inter, FontWeight.Normal)
)

val JetBrainsMonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal)
)

// Compatibility alias so existing mono usages across the app seamlessly render in JetBrains Mono.
val RobotoMonoFontFamily: FontFamily = JetBrainsMonoFontFamily

val CodeveanTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = NewsreaderFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.02).em
    ),
    displayMedium = TextStyle(
        fontFamily = NewsreaderFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.02).em
    ),
    headlineLarge = TextStyle(
        fontFamily = NewsreaderFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.015).em
    ),
    headlineMedium = TextStyle(
        fontFamily = NewsreaderFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.01).em
    ),
    headlineSmall = TextStyle(
        fontFamily = NewsreaderFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.01).em
    ),
    titleLarge = TextStyle(
        fontFamily = NewsreaderFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.01).em
    ),
    titleMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.1).sp
    ),
    titleSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    bodySmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    ),
    labelLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp
    ),
    labelMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 1.1.sp
    )
)

/**
 * Default Carbon shape scale: smooth, softly rounded geometry.
 */
val CodeveanDefaultShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(18.dp)
)

/**
 * Ryoku Paper architectural shape scale: crisp, squared lithic radii (2dp–4dp).
 */
val CodeveanPaperShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(3.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(4.dp),
    extraLarge = RoundedCornerShape(6.dp)
)

val CodeveanShapes: Shapes = CodeveanDefaultShapes

val CodeveanColors.cardShape: RoundedCornerShape
    get() = if (isPaperTheme) RoundedCornerShape(4.dp) else RoundedCornerShape(18.dp)

val CodeveanColors.innerCardShape: RoundedCornerShape
    get() = if (isPaperTheme) RoundedCornerShape(3.dp) else RoundedCornerShape(12.dp)

val CodeveanColors.pillShape: RoundedCornerShape
    get() = if (isPaperTheme) RoundedCornerShape(4.dp) else RoundedCornerShape(percent = 50)

val CodeveanColors.chipShape: RoundedCornerShape
    get() = if (isPaperTheme) RoundedCornerShape(3.dp) else RoundedCornerShape(percent = 50)

val CodeveanColors.inputShape: RoundedCornerShape
    get() = if (isPaperTheme) RoundedCornerShape(4.dp) else RoundedCornerShape(12.dp)

val CodeveanColors.badgeShape: RoundedCornerShape
    get() = if (isPaperTheme) RoundedCornerShape(2.dp) else RoundedCornerShape(6.dp)

val CodeveanColors.microShape: RoundedCornerShape
    get() = if (isPaperTheme) RoundedCornerShape(2.dp) else RoundedCornerShape(8.dp)

val CodeveanColors.dockShape: RoundedCornerShape
    get() = if (isPaperTheme) RoundedCornerShape(6.dp) else RoundedCornerShape(percent = 50)

val CodeveanColors.dockPillShape: RoundedCornerShape
    get() = if (isPaperTheme) RoundedCornerShape(4.dp) else RoundedCornerShape(percent = 50)

val CodeveanColors.sheetTopShape: RoundedCornerShape
    get() = if (isPaperTheme) {
        RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    }

val CodeveanColors.popoverShape: RoundedCornerShape
    get() = if (isPaperTheme) RoundedCornerShape(4.dp) else RoundedCornerShape(18.dp)

object CodeveanThemeDefaults {
    val colors: CodeveanColors
        @Composable get() = LocalCodeveanColors.current
}

/**
 * Resolves the exact [CodeveanColors] palette for any cell in the 2x3 Theme Matrix
 * (`Default` / `Paper` × `True Dark` / `Dark` / `White`) with alpha-of-ink hairlines.
 */
fun resolveCodeveanColors(
    themeFamily: ThemeFamily,
    themeSurfaceMode: ThemeSurfaceMode
): CodeveanColors = when (themeFamily) {
    ThemeFamily.DEFAULT -> when (themeSurfaceMode) {
        ThemeSurfaceMode.TRUE_DARK -> {
            val ink = Color(0xFFF5F5F7)
            val inkDim = Color(0xFFA1A1AA)
            val hairline = ink.copy(alpha = 0.10f)
            val hairlineStrong = ink.copy(alpha = 0.20f)
            val bone = Color(0xFFF5F5F7)
            val inkOnBone = Color(0xFF09090B)
            val accent = Color(0xFFFF453A)
            val accentSoft = Color(0xFF2A1212)
            val error = Color(0xFFFF453A)
            CodeveanColors(
                isPaperTheme = false,
                isLightSurface = false,
                themeFamily = themeFamily,
                themeSurfaceMode = themeSurfaceMode,
                accent = accent,
                accentSoft = accentSoft,
                paper = Color(0xFF000000),
                paperLift = Color(0xFF0D0D0F),
                stoneRaised = Color(0xFF17171B),
                ink = ink,
                inkDim = inkDim,
                inkMuted = Color(0xFF90909A),
                bone = bone,
                inkOnBone = inkOnBone,
                sun = accent,
                alert = error,
                canvas = Color(0xFF000000),
                surface = Color(0xFF0D0D0F),
                surfaceSubtle = Color(0xFF111115),
                surfaceMuted = Color(0xFF141418),
                surfaceElevated = Color(0xFF17171B),
                hairline = hairline,
                hairlineStrong = hairlineStrong,
                textPrimary = ink,
                textSecondary = inkDim,
                textTertiary = Color(0xFF9696A0),
                textMuted = Color(0xFF8C8C96),
                textSubtle = Color(0xFF868690),
                textDim = Color(0xFF808088),
                redDot = error,
                codeBlue = Color(0xFF7DB3FF),
                gitModified = Color(0xFF5B9BFF),
                success = Color(0xFF30D158),
                warning = Color(0xFFFFD60A),
                error = error,
                primaryButtonBg = bone,
                primaryButtonContent = inkOnBone,
                secondaryButtonBg = Color(0xFF0D0D0F),
                secondaryButtonBorder = hairlineStrong,
                secondaryButtonContent = ink
            )
        }
        ThemeSurfaceMode.DARK -> {
            val ink = Color(0xFFF4F4F6)
            val inkDim = Color(0xFFA1A1AA)
            val hairline = ink.copy(alpha = 0.10f)
            val hairlineStrong = ink.copy(alpha = 0.20f)
            val bone = Color(0xFFF4F4F6)
            val inkOnBone = Color(0xFF111114)
            val accent = Color(0xFFFF4E42)
            val accentSoft = Color(0xFF301515)
            val error = Color(0xFFFF4E42)
            CodeveanColors(
                isPaperTheme = false,
                isLightSurface = false,
                themeFamily = themeFamily,
                themeSurfaceMode = themeSurfaceMode,
                accent = accent,
                accentSoft = accentSoft,
                paper = Color(0xFF111114),
                paperLift = Color(0xFF1A1A1F),
                stoneRaised = Color(0xFF24242B),
                ink = ink,
                inkDim = inkDim,
                inkMuted = Color(0xFF93939E),
                bone = bone,
                inkOnBone = inkOnBone,
                sun = accent,
                alert = error,
                canvas = Color(0xFF111114),
                surface = Color(0xFF1A1A1F),
                surfaceSubtle = Color(0xFF1E1E24),
                surfaceMuted = Color(0xFF212128),
                surfaceElevated = Color(0xFF24242B),
                hairline = hairline,
                hairlineStrong = hairlineStrong,
                textPrimary = ink,
                textSecondary = inkDim,
                textTertiary = Color(0xFF9B9BA6),
                textMuted = Color(0xFF93939E),
                textSubtle = Color(0xFF8F8F9A),
                textDim = Color(0xFF8B8B96),
                redDot = error,
                codeBlue = Color(0xFF87BAFF),
                gitModified = Color(0xFF63A0FF),
                success = Color(0xFF30D158),
                warning = Color(0xFFFFD60A),
                error = error,
                primaryButtonBg = bone,
                primaryButtonContent = inkOnBone,
                secondaryButtonBg = Color(0xFF1A1A1F),
                secondaryButtonBorder = hairlineStrong,
                secondaryButtonContent = ink
            )
        }
        ThemeSurfaceMode.WHITE -> {
            val ink = Color(0xFF0F1115)
            val inkDim = Color(0xFF525866)
            val hairline = ink.copy(alpha = 0.10f)
            val hairlineStrong = ink.copy(alpha = 0.20f)
            val bone = Color(0xFF14171F)
            val inkOnBone = Color(0xFFFFFFFF)
            val accent = Color(0xFFC81E1E)
            val accentSoft = Color(0xFFFCE8E6)
            val error = Color(0xFFC81E1E)
            CodeveanColors(
                isPaperTheme = false,
                isLightSurface = true,
                themeFamily = themeFamily,
                themeSurfaceMode = themeSurfaceMode,
                accent = accent,
                accentSoft = accentSoft,
                paper = Color(0xFFFFFFFF),
                paperLift = Color(0xFFF5F6F8),
                stoneRaised = Color(0xFFECEEF2),
                ink = ink,
                inkDim = inkDim,
                inkMuted = Color(0xFF5A6170),
                bone = bone,
                inkOnBone = inkOnBone,
                sun = accent,
                alert = error,
                canvas = Color(0xFFFFFFFF),
                surface = Color(0xFFF5F6F8),
                surfaceSubtle = Color(0xFFF1F3F6),
                surfaceMuted = Color(0xFFECEEF2),
                surfaceElevated = Color(0xFFECEEF2),
                hairline = hairline,
                hairlineStrong = hairlineStrong,
                textPrimary = ink,
                textSecondary = inkDim,
                textTertiary = Color(0xFF5A6170),
                textMuted = Color(0xFF5A6170),
                textSubtle = Color(0xFF606877),
                textDim = Color(0xFF636C7B),
                redDot = error,
                codeBlue = Color(0xFF1D4ED8),
                gitModified = Color(0xFF225DE0),
                success = Color(0xFF147B3B),
                warning = Color(0xFFA84C07),
                error = error,
                primaryButtonBg = bone,
                primaryButtonContent = inkOnBone,
                secondaryButtonBg = Color(0xFFF5F6F8),
                secondaryButtonBorder = hairlineStrong,
                secondaryButtonContent = ink
            )
        }
    }

    ThemeFamily.PAPER -> when (themeSurfaceMode) {
        ThemeSurfaceMode.TRUE_DARK -> {
            val ink = Color(0xFFD7CFC6)
            val inkDim = Color(0xFFB6AEA5)
            val hairline = ink.copy(alpha = 0.10f)
            val hairlineStrong = ink.copy(alpha = 0.20f)
            val bone = Color(0xFFD7CFC6)
            val inkOnBone = Color(0xFF090807)
            val accent = Color(0xFFE64A41)
            val accentSoft = Color(0xFF241412)
            val alert = Color(0xFFDC554D)
            CodeveanColors(
                isPaperTheme = true,
                isLightSurface = false,
                themeFamily = themeFamily,
                themeSurfaceMode = themeSurfaceMode,
                accent = accent,
                accentSoft = accentSoft,
                paper = Color(0xFF050505),
                paperLift = Color(0xFF0D0D0C),
                stoneRaised = Color(0xFF181715),
                ink = ink,
                inkDim = inkDim,
                inkMuted = Color(0xFF918A81),
                bone = bone,
                inkOnBone = inkOnBone,
                sun = accent,
                alert = alert,
                canvas = Color(0xFF050505),
                surface = Color(0xFF0D0D0C),
                surfaceSubtle = Color(0xFF11100E),
                surfaceMuted = Color(0xFF141311),
                surfaceElevated = Color(0xFF181715),
                hairline = hairline,
                hairlineStrong = hairlineStrong,
                textPrimary = ink,
                textSecondary = inkDim,
                textTertiary = Color(0xFFA29A91),
                textMuted = Color(0xFF918A81),
                textSubtle = Color(0xFF8A837B),
                textDim = Color(0xFF85807A),
                redDot = accent,
                codeBlue = Color(0xFF9BBCE8),
                gitModified = Color(0xFF60A5FA),
                success = Color(0xFF34C759),
                warning = Color(0xFFF59E0B),
                error = alert,
                primaryButtonBg = bone,
                primaryButtonContent = inkOnBone,
                secondaryButtonBg = Color(0xFF0D0D0C),
                secondaryButtonBorder = hairlineStrong,
                secondaryButtonContent = ink
            )
        }
        ThemeSurfaceMode.DARK -> {
            val ink = Color(0xFFE2DAD0)
            val inkDim = Color(0xFFB6AEA5)
            val hairline = ink.copy(alpha = 0.10f)
            val hairlineStrong = ink.copy(alpha = 0.20f)
            val bone = Color(0xFFD7CFC6)
            val inkOnBone = Color(0xFF090807)
            val accent = Color(0xFFE85B53)
            val accentSoft = Color(0xFF2A1715)
            val alert = Color(0xFFDE655D)
            CodeveanColors(
                isPaperTheme = true,
                isLightSurface = false,
                themeFamily = themeFamily,
                themeSurfaceMode = themeSurfaceMode,
                accent = accent,
                accentSoft = accentSoft,
                paper = Color(0xFF131210),
                paperLift = Color(0xFF1C1A17),
                stoneRaised = Color(0xFF25221E),
                ink = ink,
                inkDim = inkDim,
                inkMuted = Color(0xFF999188),
                bone = bone,
                inkOnBone = inkOnBone,
                sun = accent,
                alert = alert,
                canvas = Color(0xFF131210),
                surface = Color(0xFF1C1A17),
                surfaceSubtle = Color(0xFF201E1A),
                surfaceMuted = Color(0xFF22201C),
                surfaceElevated = Color(0xFF25221E),
                hairline = hairline,
                hairlineStrong = hairlineStrong,
                textPrimary = ink,
                textSecondary = inkDim,
                textTertiary = Color(0xFFA79F96),
                textMuted = Color(0xFF999188),
                textSubtle = Color(0xFF948D85),
                textDim = Color(0xFF8F8982),
                redDot = accent,
                codeBlue = Color(0xFF9BBCE8),
                gitModified = Color(0xFF60A5FA),
                success = Color(0xFF34C759),
                warning = Color(0xFFF59E0B),
                error = alert,
                primaryButtonBg = bone,
                primaryButtonContent = inkOnBone,
                secondaryButtonBg = Color(0xFF1C1A17),
                secondaryButtonBorder = hairlineStrong,
                secondaryButtonContent = ink
            )
        }
        ThemeSurfaceMode.WHITE -> {
            val ink = Color(0xFF211F1C)
            val inkDim = Color(0xFF403B35)
            val hairline = ink.copy(alpha = 0.10f)
            val hairlineStrong = ink.copy(alpha = 0.20f)
            val bone = Color(0xFF292620)
            val inkOnBone = Color(0xFFEEE8DE)
            val accent = Color(0xFFB02921)
            val accentSoft = Color(0xFFF6E4E1)
            val alert = Color(0xFFAB3029)
            CodeveanColors(
                isPaperTheme = true,
                isLightSurface = true,
                themeFamily = themeFamily,
                themeSurfaceMode = themeSurfaceMode,
                accent = accent,
                accentSoft = accentSoft,
                paper = Color(0xFFF2EDE4),
                paperLift = Color(0xFFE7E1D6),
                stoneRaised = Color(0xFFDDD6C9),
                ink = ink,
                inkDim = inkDim,
                inkMuted = Color(0xFF565048),
                bone = bone,
                inkOnBone = inkOnBone,
                sun = accent,
                alert = alert,
                canvas = Color(0xFFF2EDE4),
                surface = Color(0xFFE7E1D6),
                surfaceSubtle = Color(0xFFE2DCD0),
                surfaceMuted = Color(0xFFE0D9CC),
                surfaceElevated = Color(0xFFDDD6C9),
                hairline = hairline,
                hairlineStrong = hairlineStrong,
                textPrimary = ink,
                textSecondary = inkDim,
                textTertiary = Color(0xFF524C45),
                textMuted = Color(0xFF565048),
                textSubtle = Color(0xFF5F584F),
                textDim = Color(0xFF635B51),
                redDot = accent,
                codeBlue = Color(0xFF1D4ED8),
                gitModified = Color(0xFF1F54C8),
                success = Color(0xFF126B33),
                warning = Color(0xFF944307),
                error = alert,
                primaryButtonBg = bone,
                primaryButtonContent = inkOnBone,
                secondaryButtonBg = Color(0xFFE7E1D6),
                secondaryButtonBorder = hairlineStrong,
                secondaryButtonContent = ink
            )
        }
    }
}

/**
 * Codevean Material 3 theme supporting the full 2x3 Theme Matrix (`Default` / `Paper` ×
 * `True Dark` / `Dark` / `White`) with WCAG AA contrast and alpha-of-ink hairlines.
 */
@Composable
fun CodeveanTheme(
    themeFamily: ThemeFamily = ThemeFamily.DEFAULT,
    themeSurfaceMode: ThemeSurfaceMode = ThemeSurfaceMode.TRUE_DARK,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
        scale == 0f
    }
    val codeveanColors = remember(themeFamily, themeSurfaceMode) {
        resolveCodeveanColors(themeFamily, themeSurfaceMode)
    }
    val materialScheme = remember(codeveanColors) {
        if (codeveanColors.isLightSurface) {
            lightColorScheme(
                primary = codeveanColors.primaryButtonBg,
                onPrimary = codeveanColors.primaryButtonContent,
                primaryContainer = codeveanColors.accentSoft,
                onPrimaryContainer = codeveanColors.textPrimary,
                secondary = codeveanColors.textSecondary,
                onSecondary = codeveanColors.primaryButtonContent,
                secondaryContainer = codeveanColors.surface,
                onSecondaryContainer = codeveanColors.textPrimary,
                tertiary = codeveanColors.accent,
                onTertiary = Color.White,
                background = codeveanColors.canvas,
                onBackground = codeveanColors.textPrimary,
                surface = codeveanColors.surface,
                onSurface = codeveanColors.textPrimary,
                surfaceVariant = codeveanColors.surfaceElevated,
                onSurfaceVariant = codeveanColors.textMuted,
                surfaceContainerLowest = codeveanColors.canvas,
                surfaceContainerLow = codeveanColors.surface,
                surfaceContainer = codeveanColors.surface,
                surfaceContainerHigh = codeveanColors.surfaceMuted,
                surfaceContainerHighest = codeveanColors.surfaceElevated,
                outline = codeveanColors.hairlineStrong,
                outlineVariant = codeveanColors.hairline,
                error = codeveanColors.error,
                onError = Color.White
            )
        } else {
            darkColorScheme(
                primary = codeveanColors.primaryButtonBg,
                onPrimary = codeveanColors.primaryButtonContent,
                primaryContainer = codeveanColors.accentSoft,
                onPrimaryContainer = codeveanColors.textPrimary,
                secondary = codeveanColors.textSecondary,
                onSecondary = codeveanColors.primaryButtonContent,
                secondaryContainer = codeveanColors.surface,
                onSecondaryContainer = codeveanColors.textPrimary,
                tertiary = codeveanColors.accent,
                onTertiary = codeveanColors.primaryButtonContent,
                background = codeveanColors.canvas,
                onBackground = codeveanColors.textPrimary,
                surface = codeveanColors.surface,
                onSurface = codeveanColors.textPrimary,
                surfaceVariant = codeveanColors.surfaceElevated,
                onSurfaceVariant = codeveanColors.textMuted,
                surfaceContainerLowest = codeveanColors.canvas,
                surfaceContainerLow = codeveanColors.surface,
                surfaceContainer = codeveanColors.surface,
                surfaceContainerHigh = codeveanColors.surfaceMuted,
                surfaceContainerHighest = codeveanColors.surfaceElevated,
                outline = codeveanColors.hairlineStrong,
                outlineVariant = codeveanColors.hairline,
                error = codeveanColors.error,
                onError = codeveanColors.primaryButtonContent
            )
        }
    }
    val resolvedShapes = if (codeveanColors.isPaperTheme) {
        CodeveanPaperShapes
    } else {
        CodeveanDefaultShapes
    }
    CompositionLocalProvider(
        LocalCodeveanColors provides codeveanColors,
        LocalReducedMotion provides reducedMotion
    ) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = CodeveanTypography,
            shapes = resolvedShapes,
            content = content
        )
    }
}
