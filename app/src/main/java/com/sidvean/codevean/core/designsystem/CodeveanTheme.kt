package com.sidvean.codevean.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R

// Classic Carbon OLED raw palette tokens + optional Ryoku ("Paper & Lithic") tokens
object CodeveanPalette {
    // Classic Carbon OLED tokens (Default)
    val CarbonBlack = Color(0xFF000000)
    val CarbonSurface = Color(0xFF0A0A0A)
    val CarbonSurfaceSubtle = Color(0xFF0F0F0F)
    val CarbonSurfaceMuted = Color(0xFF121212)
    val CarbonSurfaceElevated = Color(0xFF161616)
    val CarbonHairline = Color(0xFF1E1E1E)
    val CarbonHairlineStrong = Color(0xFF2A2A2A)

    val CrispWhite = Color(0xFFFFFFFF)
    val CarbonTextSecondary = Color(0xFFD4D4D8)
    val CarbonTextTertiary = Color(0xFFA1A1AA)
    val CarbonTextMuted = Color(0xFF8E8E93)
    val CarbonTextSubtle = Color(0xFF636366)
    val CarbonTextDim = Color(0xFF48484A)
    val CarbonRedDot = Color(0xFFFF2A3C)
    val CarbonErrorRed = Color(0xFFEF4444)

    // Ryoku ("Paper & Lithic") tokens (Optional Paper theme)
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

    val PaperHairline = Ink.copy(alpha = 0.10f)
    val PaperHairlineStrong = Ink.copy(alpha = 0.16f)

    // Default semantic tokens point to Classic Carbon OLED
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
    val CodeBlue = Color(0xFFA8C9FF)
    val GitModifiedBlue = Color(0xFF3B82F6)
    val SuccessGreen = Color(0xFF22C55E)
    val WarningAmber = Color(0xFFF59E0B)
    val ErrorRed = CarbonErrorRed
}

@Immutable
data class CodeveanColors(
    val isPaperTheme: Boolean = false,
    val paper: Color = CodeveanPalette.CarbonBlack,
    val paperLift: Color = CodeveanPalette.CarbonSurface,
    val stoneRaised: Color = CodeveanPalette.CarbonSurfaceElevated,
    val ink: Color = CodeveanPalette.CrispWhite,
    val inkDim: Color = CodeveanPalette.CarbonTextSecondary,
    val inkMuted: Color = CodeveanPalette.CarbonTextMuted,
    val bone: Color = CodeveanPalette.CrispWhite,
    val inkOnBone: Color = CodeveanPalette.CarbonBlack,
    val sun: Color = CodeveanPalette.CarbonRedDot,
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
    val primaryButtonContent: Color = CodeveanPalette.CarbonBlack,
    val secondaryButtonBg: Color = CodeveanPalette.CarbonSurface,
    val secondaryButtonBorder: Color = CodeveanPalette.CarbonHairlineStrong,
    val secondaryButtonContent: Color = CodeveanPalette.CrispWhite
)

val LocalCodeveanColors = staticCompositionLocalOf { CodeveanColors() }

val LocalFloatingDockBottomPadding = compositionLocalOf { 0.dp }

val NewsreaderFontFamily = FontFamily(
    Font(R.font.newsreader, FontWeight.Normal),
    Font(R.font.newsreader, FontWeight.Medium),
    Font(R.font.newsreader, FontWeight.SemiBold),
    Font(R.font.newsreader, FontWeight.Normal, FontStyle.Italic),
    Font(R.font.newsreader, FontWeight.Medium, FontStyle.Italic)
)

val InterFontFamily = FontFamily(
    Font(R.font.inter, FontWeight.Normal),
    Font(R.font.inter, FontWeight.Medium),
    Font(R.font.inter, FontWeight.SemiBold),
    Font(R.font.inter, FontWeight.Bold)
)

val JetBrainsMonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.SemiBold)
)

// Compatibility alias so existing mono usages across the app seamlessly render in JetBrains Mono.
val RobotoMonoFontFamily: FontFamily = JetBrainsMonoFontFamily

private val CodeveanMaterialDarkColorScheme = darkColorScheme(
    primary = CodeveanPalette.CrispWhite,
    onPrimary = CodeveanPalette.CarbonBlack,
    primaryContainer = CodeveanPalette.CarbonSurfaceElevated,
    onPrimaryContainer = CodeveanPalette.CrispWhite,
    secondary = CodeveanPalette.CarbonTextSecondary,
    onSecondary = CodeveanPalette.CarbonBlack,
    secondaryContainer = CodeveanPalette.CarbonSurface,
    onSecondaryContainer = CodeveanPalette.CrispWhite,
    tertiary = CodeveanPalette.CarbonRedDot,
    onTertiary = CodeveanPalette.CrispWhite,
    background = CodeveanPalette.CarbonBlack,
    onBackground = CodeveanPalette.CrispWhite,
    surface = CodeveanPalette.CarbonSurface,
    onSurface = CodeveanPalette.CrispWhite,
    surfaceVariant = CodeveanPalette.CarbonSurfaceElevated,
    onSurfaceVariant = CodeveanPalette.CarbonTextMuted,
    surfaceContainerLowest = CodeveanPalette.CarbonBlack,
    surfaceContainerLow = CodeveanPalette.CarbonSurface,
    surfaceContainer = CodeveanPalette.CarbonSurface,
    surfaceContainerHigh = CodeveanPalette.CarbonSurfaceMuted,
    surfaceContainerHighest = CodeveanPalette.CarbonSurfaceElevated,
    outline = CodeveanPalette.CarbonHairlineStrong,
    outlineVariant = CodeveanPalette.CarbonHairline,
    error = CodeveanPalette.CarbonErrorRed,
    onError = CodeveanPalette.CrispWhite
)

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
        fontFamily = JetBrainsMonoFontFamily,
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
        com.sidvean.codevean.core.data.preferences.EditorThemeMode.OLED_BLACK -> CodeveanColors(
            isPaperTheme = false
        )
        com.sidvean.codevean.core.data.preferences.EditorThemeMode.DARK -> CodeveanColors(
            isPaperTheme = false,
            paper = Color(0xFF0E0E10),
            paperLift = Color(0xFF151518),
            stoneRaised = Color(0xFF1E1E22),
            canvas = Color(0xFF0E0E10),
            surface = Color(0xFF151518),
            surfaceSubtle = Color(0xFF19191D),
            surfaceMuted = Color(0xFF1C1C20),
            surfaceElevated = Color(0xFF1E1E22),
            hairline = Color(0xFF26262B),
            hairlineStrong = Color(0xFF323238),
            secondaryButtonBg = Color(0xFF151518),
            secondaryButtonBorder = Color(0xFF323238)
        )
        com.sidvean.codevean.core.data.preferences.EditorThemeMode.PAPER -> CodeveanColors(
            isPaperTheme = true,
            paper = CodeveanPalette.Paper,
            paperLift = CodeveanPalette.PaperLift,
            stoneRaised = CodeveanPalette.StoneRaised,
            ink = CodeveanPalette.Ink,
            inkDim = CodeveanPalette.InkDim,
            inkMuted = CodeveanPalette.InkMuted,
            bone = CodeveanPalette.Bone,
            inkOnBone = CodeveanPalette.InkOnBone,
            sun = CodeveanPalette.Sun,
            alert = CodeveanPalette.Alert,
            canvas = CodeveanPalette.Paper,
            surface = CodeveanPalette.PaperLift,
            surfaceSubtle = Color(0xFF10100E),
            surfaceMuted = Color(0xFF131311),
            surfaceElevated = CodeveanPalette.StoneRaised,
            hairline = CodeveanPalette.PaperHairline,
            hairlineStrong = CodeveanPalette.PaperHairlineStrong,
            textPrimary = CodeveanPalette.Ink,
            textSecondary = CodeveanPalette.InkDim,
            textTertiary = Color(0xFF9C948B),
            textMuted = CodeveanPalette.InkMuted,
            textSubtle = Color(0xFF635E58),
            textDim = Color(0xFF4A4642),
            redDot = CodeveanPalette.Sun,
            error = CodeveanPalette.Alert,
            primaryButtonBg = CodeveanPalette.Bone,
            primaryButtonContent = CodeveanPalette.InkOnBone,
            secondaryButtonBg = CodeveanPalette.PaperLift,
            secondaryButtonBorder = CodeveanPalette.PaperHairlineStrong,
            secondaryButtonContent = CodeveanPalette.Ink
        )
    }
    val materialScheme = if (themeMode == com.sidvean.codevean.core.data.preferences.EditorThemeMode.OLED_BLACK) {
        CodeveanMaterialDarkColorScheme
    } else {
        CodeveanMaterialDarkColorScheme.copy(
            primary = codeveanColors.primaryButtonBg,
            onPrimary = codeveanColors.primaryButtonContent,
            primaryContainer = codeveanColors.surfaceElevated,
            onPrimaryContainer = codeveanColors.textPrimary,
            secondary = codeveanColors.textSecondary,
            onSecondary = codeveanColors.primaryButtonContent,
            secondaryContainer = codeveanColors.surface,
            onSecondaryContainer = codeveanColors.textPrimary,
            tertiary = codeveanColors.redDot,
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
            onError = codeveanColors.textPrimary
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
