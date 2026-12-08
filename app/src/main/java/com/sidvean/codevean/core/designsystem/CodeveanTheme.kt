package com.sidvean.codevean.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R

// Ryoku ("Paper & Lithic") raw palette tokens — warm Obsidian, Bone Ink, and surgical Vermilion
object CodeveanPalette {
    // Primary Ryoku tokens
    val Paper = Color(0xFF050505)
    val PaperLift = Color(0xFF0D0D0C)
    val StoneRaised = Color(0xFF161614)

    val Ink = Color(0xFFD7CFC6)
    val InkDim = Color(0xFFB6AEA5)
    val InkMuted = Color(0xFF7A746D)

    val Bone = Color(0xFFD7CFC6)
    val InkOnBone = Color(0xFF090807)

    val Sun = Color(0xFFE2342A)
    val Alert = Color(0xFFD33B32)

    // Ink-alpha hairline borders & dividers (no drop shadows)
    val Hairline = Ink.copy(alpha = 0.10f)
    val HairlineStrong = Ink.copy(alpha = 0.16f)

    // Semantic aliases preserved for compatibility across Weave, Core, and Hub screens
    val Canvas = Paper
    val Surface = PaperLift
    val SurfaceSubtle = Color(0xFF10100E)
    val SurfaceMuted = Color(0xFF131311)
    val SurfaceElevated = StoneRaised

    val TextPrimary = Ink
    val TextSecondary = InkDim
    val TextTertiary = Color(0xFF9C948B)
    val TextMuted = InkMuted
    val TextSubtle = Color(0xFF635E58)
    val TextDim = Color(0xFF4A4642)

    // Accents
    val RedDot = Sun
    val CodeBlue = Color(0xFFA8C9FF)
    val GitModifiedBlue = Color(0xFF3B82F6)
    val SuccessGreen = Color(0xFF22C55E)
    val ErrorRed = Alert
}

@Immutable
data class CodeveanColors(
    val paper: Color = CodeveanPalette.Paper,
    val paperLift: Color = CodeveanPalette.PaperLift,
    val stoneRaised: Color = CodeveanPalette.StoneRaised,
    val ink: Color = CodeveanPalette.Ink,
    val inkDim: Color = CodeveanPalette.InkDim,
    val inkMuted: Color = CodeveanPalette.InkMuted,
    val bone: Color = CodeveanPalette.Bone,
    val inkOnBone: Color = CodeveanPalette.InkOnBone,
    val sun: Color = CodeveanPalette.Sun,
    val alert: Color = CodeveanPalette.Alert,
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
    val error: Color = CodeveanPalette.ErrorRed,
    val primaryButtonBg: Color = CodeveanPalette.Bone,
    val primaryButtonContent: Color = CodeveanPalette.InkOnBone,
    val secondaryButtonBg: Color = CodeveanPalette.PaperLift,
    val secondaryButtonBorder: Color = CodeveanPalette.HairlineStrong,
    val secondaryButtonContent: Color = CodeveanPalette.Ink
)

val LocalCodeveanColors = staticCompositionLocalOf { CodeveanColors() }

val InterFontFamily = FontFamily(
    Font(R.font.inter, FontWeight.Normal),
    Font(R.font.inter, FontWeight.Medium),
    Font(R.font.inter, FontWeight.SemiBold),
    Font(R.font.inter, FontWeight.Bold)
)

val RobotoMonoFontFamily = FontFamily(
    Font(R.font.roboto_mono, FontWeight.Normal),
    Font(R.font.roboto_mono, FontWeight.Medium),
    Font(R.font.roboto_mono, FontWeight.SemiBold)
)

private val CodeveanMaterialDarkColorScheme = darkColorScheme(
    primary = CodeveanPalette.Bone,
    onPrimary = CodeveanPalette.InkOnBone,
    primaryContainer = CodeveanPalette.StoneRaised,
    onPrimaryContainer = CodeveanPalette.Ink,
    secondary = CodeveanPalette.InkDim,
    onSecondary = CodeveanPalette.InkOnBone,
    secondaryContainer = CodeveanPalette.PaperLift,
    onSecondaryContainer = CodeveanPalette.Ink,
    tertiary = CodeveanPalette.Sun,
    onTertiary = CodeveanPalette.InkOnBone,
    background = CodeveanPalette.Paper,
    onBackground = CodeveanPalette.Ink,
    surface = CodeveanPalette.PaperLift,
    onSurface = CodeveanPalette.Ink,
    surfaceVariant = CodeveanPalette.StoneRaised,
    onSurfaceVariant = CodeveanPalette.InkMuted,
    surfaceContainerLowest = CodeveanPalette.Paper,
    surfaceContainerLow = CodeveanPalette.PaperLift,
    surfaceContainer = CodeveanPalette.PaperLift,
    surfaceContainerHigh = CodeveanPalette.SurfaceMuted,
    surfaceContainerHighest = CodeveanPalette.StoneRaised,
    outline = CodeveanPalette.HairlineStrong,
    outlineVariant = CodeveanPalette.Hairline,
    error = CodeveanPalette.Alert,
    onError = CodeveanPalette.Ink
)

val CodeveanTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.6).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp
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
        fontWeight = FontWeight.Medium,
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
        fontFamily = RobotoMonoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 1.1.sp
    )
)

val CodeveanShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(18.dp)
)

object CodeveanThemeDefaults {
    val colors: CodeveanColors
        @Composable get() = LocalCodeveanColors.current
}

/**
 * Codevean Ryoku ("Paper & Lithic") Material 3 theme.
 * Dynamic color is intentionally disabled to maintain strict warm Obsidian, Bone Ink, and surgical Vermilion contrast.
 */
@Composable
fun CodeveanTheme(
    themeMode: com.sidvean.codevean.core.data.preferences.EditorThemeMode =
        com.sidvean.codevean.core.data.preferences.EditorThemeMode.OLED_BLACK,
    content: @Composable () -> Unit
) {
    val codeveanColors = when (themeMode) {
        com.sidvean.codevean.core.data.preferences.EditorThemeMode.OLED_BLACK -> CodeveanColors()
        com.sidvean.codevean.core.data.preferences.EditorThemeMode.DARK -> CodeveanColors(
            paper = Color(0xFF0E0E0D),
            paperLift = Color(0xFF151513),
            stoneRaised = Color(0xFF1E1E1B),
            canvas = Color(0xFF0E0E0D),
            surface = Color(0xFF151513),
            surfaceSubtle = Color(0xFF191916),
            surfaceMuted = Color(0xFF1C1C19),
            surfaceElevated = Color(0xFF1E1E1B),
            hairline = CodeveanPalette.Ink.copy(alpha = 0.10f),
            hairlineStrong = CodeveanPalette.Ink.copy(alpha = 0.16f),
            secondaryButtonBg = Color(0xFF151513),
            secondaryButtonBorder = CodeveanPalette.Ink.copy(alpha = 0.16f)
        )
    }
    val materialScheme = if (themeMode == com.sidvean.codevean.core.data.preferences.EditorThemeMode.OLED_BLACK) {
        CodeveanMaterialDarkColorScheme
    } else {
        CodeveanMaterialDarkColorScheme.copy(
            background = codeveanColors.canvas,
            surface = codeveanColors.surface,
            surfaceVariant = codeveanColors.surfaceElevated,
            surfaceContainerLowest = codeveanColors.canvas,
            surfaceContainerLow = codeveanColors.surface,
            surfaceContainer = codeveanColors.surface,
            surfaceContainerHigh = codeveanColors.surfaceMuted,
            surfaceContainerHighest = codeveanColors.surfaceElevated,
            outline = codeveanColors.hairlineStrong,
            outlineVariant = codeveanColors.hairline
        )
    }
    CompositionLocalProvider(
        LocalCodeveanColors provides codeveanColors
    ) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = CodeveanTypography,
            shapes = CodeveanShapes,
            content = content
        )
    }
}
