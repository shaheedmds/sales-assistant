package com.salesassistant.core.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape

/** Semantic colours beyond Material's roles. */
@Immutable
data class ExtendedColors(
    val critical: Color, val onCritical: Color,
    val high: Color, val medium: Color, val low: Color,
    val success: Color, val warning: Color,
    val muted: Color, val hairline: Color, val demo: Color,
)

private val Ink = Color(0xFF0F1A2B)
private val Paper = Color(0xFFF7F6F2)
private val Accent = Color(0xFF2F6B5E)
private val AccentDark = Color(0xFF7CC2AF)

private val LightColors = lightColorScheme(
    primary = Accent, onPrimary = Color.White,
    primaryContainer = Color(0xFFD7EAE3), onPrimaryContainer = Color(0xFF0B2B24),
    secondary = Color(0xFF4A5568), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6E8EC), onSecondaryContainer = Ink,
    tertiary = Color(0xFF8A5A2B), onTertiary = Color.White,
    background = Paper, onBackground = Ink,
    surface = Color.White, onSurface = Ink,
    surfaceVariant = Color(0xFFF0EEE8), onSurfaceVariant = Color(0xFF55606F),
    surfaceContainer = Color(0xFFFBFAF7), surfaceContainerHigh = Color(0xFFF3F1EC),
    outline = Color(0xFFD9D6CE), outlineVariant = Color(0xFFE8E5DE),
    error = Color(0xFFB3261E), onError = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = AccentDark, onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF1E4D43), onPrimaryContainer = Color(0xFFCDEDE3),
    secondary = Color(0xFFB8C1CF), onSecondary = Color(0xFF1C2430),
    secondaryContainer = Color(0xFF2A3342), onSecondaryContainer = Color(0xFFDDE3EC),
    tertiary = Color(0xFFE2B98C), onTertiary = Color(0xFF3B2410),
    background = Color(0xFF0C1420), onBackground = Color(0xFFE6E9EE),
    surface = Color(0xFF131C2A), onSurface = Color(0xFFE6E9EE),
    surfaceVariant = Color(0xFF1A2534), onSurfaceVariant = Color(0xFFA6B0BE),
    surfaceContainer = Color(0xFF162030), surfaceContainerHigh = Color(0xFF1C2738),
    outline = Color(0xFF2E3A4C), outlineVariant = Color(0xFF243042),
    error = Color(0xFFF2B8B5), onError = Color(0xFF601410),
)

private val LightExtended = ExtendedColors(
    critical = Color(0xFFB5452F), onCritical = Color.White, high = Color(0xFFC77D1A), medium = Accent, low = Color(0xFF7A8594),
    success = Color(0xFF2E7D4F), warning = Color(0xFFB7791F), muted = Color(0xFF7A8594), hairline = Color(0xFFE8E5DE), demo = Color(0xFF6B4FA3),
)
private val DarkExtended = ExtendedColors(
    critical = Color(0xFFF09A86), onCritical = Color(0xFF3D0D04), high = Color(0xFFF0B45E), medium = AccentDark, low = Color(0xFF8D97A5),
    success = Color(0xFF7FD3A0), warning = Color(0xFFF0C46E), muted = Color(0xFF8D97A5), hairline = Color(0xFF243042), demo = Color(0xFFB9A3E6),
)

val LocalExtendedColors = staticCompositionLocalOf { LightExtended }

private val AppTypography = Typography().let { t ->
    val f = FontFamily.Default
    t.copy(
        displaySmall = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.5).sp),
        headlineMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.3).sp),
        headlineSmall = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.2).sp),
        titleLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 25.sp),
        titleMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
        titleSmall = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        bodyLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
        bodySmall = TextStyle(fontFamily = f, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
        labelMedium = TextStyle(fontFamily = f, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.3.sp),
        labelSmall = TextStyle(fontFamily = f, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.6.sp),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp),
)

object Spacing {
    val xs = 4.dp; val sm = 8.dp; val md = 12.dp; val lg = 16.dp; val xl = 24.dp; val xxl = 32.dp
    val screen = 20.dp
}

@Composable
fun SalesAssistantTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors: ColorScheme = if (darkTheme) DarkColors else LightColors
    androidx.compose.runtime.CompositionLocalProvider(LocalExtendedColors provides if (darkTheme) DarkExtended else LightExtended) {
        MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
    }
}

object AppTheme {
    val ext: ExtendedColors @Composable get() = LocalExtendedColors.current
}
