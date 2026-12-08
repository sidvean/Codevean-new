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

// Carbon + Red Dot raw palette tokens
object CodeveanPalette {
    val Canvas = Color(0xFF0A0A0A)
    val Surface = Color(0xFF141414)
    val SurfaceSubtle = Color(0xFF191919)
    val SurfaceMuted = Color(0xFF202020)
    val SurfaceElevated = Color(0xFF232323)
    val Hairline = Color(0xFF1E1E1E)

    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFBDBDBD)
    val TextTertiary = Color(0xFFB0B0B0)
    val TextMuted = Color(0xFF8E8E98)
    val TextSubtle = Color(0xFF777777)
    val TextDim = Color(0xFF595959)

    // Accents
    val RedDot = Color(0xFFFF2A3C)
    val CodeBlue = Color(0xFFA8C9FF)
    val GitModifiedBlue = Color(0xFF3B82F6)
    val SuccessGreen = Color(0xFF22C55E)
    val ErrorRed = Color(0xFFEF4444)
}

@Immutable
data class CodeveanColors(
    val canvas: Color = CodeveanPalette.Canvas,
    val surface: Color = CodeveanPalette.Surface,
    val surfaceSubtle: Color = CodeveanPalette.SurfaceSubtle,
    val surfaceMuted: Color = CodeveanPalette.SurfaceMuted,
    val surfaceElevated: Color = CodeveanPalette.SurfaceElevated,
    val hairline: Color = CodeveanPalette.Hairline,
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
    val primaryButtonBg: Color = CodeveanPalette.TextPrimary,
    val primaryButtonContent: Color = CodeveanPalette.Canvas,
    val secondaryButtonBg: Color = CodeveanPalette.Surface,
    val secondaryButtonBorder: Color = CodeveanPalette.Hairline,
    val secondaryButtonContent: Color = CodeveanPalette.TextPrimary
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
    primary = CodeveanPalette.TextPrimary,
    onPrimary = CodeveanPalette.Canvas,
    primaryContainer = CodeveanPalette.SurfaceElevated,
    onPrimaryContainer = CodeveanPalette.TextPrimary,
    secondary = CodeveanPalette.TextSecondary,
    onSecondary = CodeveanPalette.Canvas,
    secondaryContainer = CodeveanPalette.Surface,
    onSecondaryContainer = CodeveanPalette.TextPrimary,
    tertiary = CodeveanPalette.RedDot,
    onTertiary = CodeveanPalette.TextPrimary,
    background = CodeveanPalette.Canvas,
    onBackground = CodeveanPalette.TextPrimary,
    surface = CodeveanPalette.Surface,
    onSurface = CodeveanPalette.TextPrimary,
    surfaceVariant = CodeveanPalette.SurfaceElevated,
    onSurfaceVariant = CodeveanPalette.TextMuted,
    surfaceContainerLowest = CodeveanPalette.Canvas,
    surfaceContainerLow = CodeveanPalette.Surface,
    surfaceContainer = CodeveanPalette.Surface,
    surfaceContainerHigh = CodeveanPalette.SurfaceMuted,
    surfaceContainerHighest = CodeveanPalette.SurfaceElevated,
    outline = CodeveanPalette.Hairline,
    outlineVariant = CodeveanPalette.Hairline,
    error = CodeveanPalette.ErrorRed,
    onError = CodeveanPalette.TextPrimary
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
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

object CodeveanThemeDefaults {
    val colors: CodeveanColors
        @Composable get() = LocalCodeveanColors.current
}

/**
 * Codevean "Carbon + Red Dot" Material 3 theme.
 * Dynamic color is intentionally disabled to maintain strict Carbon OLED contrast and accent discipline.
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
            canvas = Color(0xFF111113),
            surface = Color(0xFF19191D),
            surfaceSubtle = Color(0xFF202025),
            surfaceMuted = Color(0xFF25252B),
            surfaceElevated = Color(0xFF2B2B32),
            hairline = Color(0xFF26262C)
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
            outline = codeveanColors.hairline,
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
