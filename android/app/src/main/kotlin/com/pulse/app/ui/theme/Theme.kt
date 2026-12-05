package com.pulse.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class Palette(
    val key: String, val label: String,
    val background: Color, val surface: Color, val surfaceHigh: Color, val accent: Color, val secondary: Color, val heart: Color,
    val onSurface: Color, val muted: Color, val onAccent: Color, val glow: Color, val brand: List<Color>,
    val corner: Int, val cornerLarge: Int,
)

val Palettes = listOf(
    Palette(
        "violet", "Violet",
        Color(0xFF0B0B12), Color(0xFF14141F), Color(0xFF1E1E2D), Color(0xFF8B5CF6), Color(0xFF22D3EE), Color(0xFFFB7185),
        Color(0xFFF4F4F8), Color(0xFFA3A3B8), Color.White, Color(0xFF8B5CF6).copy(alpha = 0.35f), listOf(Color(0xFF8B5CF6), Color(0xFFFB7185)),
        12, 20,
    ),
    Palette(
        "mono", "Noir & blanc",
        Color(0xFF000000), Color(0xFF000000), Color(0xFF1F1F1F), Color(0xFFFFFFFF), Color(0xFFD9D9D9), Color(0xFFFFFFFF),
        Color(0xFFFFFFFF), Color(0xFF9A9A9A), Color.Black, Color(0xFFFFFFFF).copy(alpha = 0.10f), listOf(Color.White, Color(0xFFD9D9D9)),
        3, 6,
    ),
)

/** Single place to re-skin the app: every colour is read through here, so switching [apply] recomposes the whole UI. */
object PulseColors {
    private var palette by mutableStateOf(Palettes[0])
    val key get() = palette.key
    val corner get() = palette.corner
    val cornerLarge get() = palette.cornerLarge

    fun r(n: Int): Int = if (palette.key == "mono") maxOf(2, n / 4) else n

    fun apply(key: String) { palette = Palettes.firstOrNull { it.key == key } ?: Palettes[0] }

    val Background get() = palette.background
    val Surface get() = palette.surface
    val SurfaceHigh get() = palette.surfaceHigh
    val Violet get() = palette.accent
    val Cyan get() = palette.secondary
    val Coral get() = palette.heart
    val OnSurface get() = palette.onSurface
    val OnSurfaceMuted get() = palette.muted
    val OnAccent get() = palette.onAccent
    val Glow get() = palette.glow
    val Error = Color(0xFFFF6B6B)
    val BrandBrush get() = Brush.linearGradient(palette.brand)
}

private fun scheme() = darkColorScheme(
    primary = PulseColors.Violet,
    onPrimary = PulseColors.OnAccent,
    secondary = PulseColors.Cyan,
    tertiary = PulseColors.Coral,
    background = PulseColors.Background,
    onBackground = PulseColors.OnSurface,
    surface = PulseColors.Surface,
    onSurface = PulseColors.OnSurface,
    surfaceVariant = PulseColors.SurfaceHigh,
    onSurfaceVariant = PulseColors.OnSurfaceMuted,
    surfaceContainer = PulseColors.Surface,
    surfaceContainerHigh = PulseColors.SurfaceHigh,
    secondaryContainer = PulseColors.SurfaceHigh,
    onSecondaryContainer = PulseColors.OnSurface,
    error = PulseColors.Error,
)

private fun shapes() = Shapes(
    extraSmall = RoundedCornerShape(PulseColors.corner.dp),
    small = RoundedCornerShape(PulseColors.corner.dp),
    medium = RoundedCornerShape(PulseColors.corner.dp),
    large = RoundedCornerShape(PulseColors.cornerLarge.dp),
    extraLarge = RoundedCornerShape(PulseColors.cornerLarge.dp),
)

private val base = FontFamily.SansSerif
private val typography = Typography(
    headlineLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.Bold, fontSize = 24.sp),
    titleLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.Bold, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    bodyLarge = TextStyle(fontFamily = base, fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = base, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = base, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 12.sp),
)

/** The app is dark-only by design. */
@Composable
fun PulseTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_VARIABLE") val unused = isSystemInDarkTheme()
    MaterialTheme(colorScheme = scheme(), typography = typography, shapes = shapes(), content = content)
}
