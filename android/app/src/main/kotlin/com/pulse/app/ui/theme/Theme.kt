package com.pulse.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Static neutrals of the dark UI. The accent that follows the cover lives in [LocalCoverColors]. */
object PulseColors {
    const val corner = 12
    const val cornerLarge = 20

    fun r(n: Int): Int = n

    val Background = Color(0xFF0A0A0B)
    val Surface = Color(0xFF141416)
    val SurfaceHigh = Color(0xFF1F1F23)
    val Violet = Color(0xFF8B5CF6)
    val Cyan = Color(0xFF22D3EE)
    val Coral = Color(0xFFFB7185)
    val OnSurface = Color(0xFFF4F4F8)
    val OnSurfaceMuted = Color(0xFFA3A3B8)
    val OnAccent = Color.White
    val Glow = Violet.copy(alpha = 0.35f)
    val Error = Color(0xFFFF6B6B)
    val BrandBrush = Brush.linearGradient(listOf(Violet, Coral))
}

/** Palette of the current cover: accent for progress, selection and active pills; bgTop/bgBottom for tinted surfaces. */
@Immutable
data class CoverColors(val base: Color, val accent: Color, val bgTop: Color, val bgBottom: Color, val onAccent: Color) {
    companion object {
        val Default: CoverColors = from(CoverPalette.derive(CoverPalette.VIOLET))

        fun from(c: CoverColorsArgb) = CoverColors(Color(c.base), Color(c.accent), Color(c.bgTop), Color(c.bgBottom), Color(c.onAccent))
    }
}

val LocalCoverColors = compositionLocalOf { CoverColors.Default }

private val scheme = darkColorScheme(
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

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(PulseColors.corner.dp),
    small = RoundedCornerShape(PulseColors.corner.dp),
    medium = RoundedCornerShape(PulseColors.corner.dp),
    large = RoundedCornerShape(PulseColors.cornerLarge.dp),
    extraLarge = RoundedCornerShape(PulseColors.cornerLarge.dp),
)

private val base = FontFamily.SansSerif
private val typography = Typography(
    displaySmall = TextStyle(fontFamily = base, fontWeight = FontWeight.ExtraBold, fontSize = 34.sp, letterSpacing = (-0.6).sp),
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

/** Dark-only theme. [cover] is the palette of the playing cover; colours glide to a new one over 600 ms, only when it changes. */
@Composable
fun PulseTheme(cover: CoverColors = CoverColors.Default, content: @Composable () -> Unit) {
    val spec = remember { tween<Color>(600) }
    val baseC by animateColorAsState(cover.base, spec, label = "base")
    val accent by animateColorAsState(cover.accent, spec, label = "accent")
    val top by animateColorAsState(cover.bgTop, spec, label = "bgTop")
    val bottom by animateColorAsState(cover.bgBottom, spec, label = "bgBottom")
    val onAccent by animateColorAsState(cover.onAccent, spec, label = "onAccent")
    val animated = remember(baseC, accent, top, bottom, onAccent) { CoverColors(baseC, accent, top, bottom, onAccent) }
    MaterialTheme(colorScheme = scheme, typography = typography, shapes = shapes) {
        CompositionLocalProvider(LocalCoverColors provides animated, LocalContentColor provides PulseColors.OnSurface, content = content)
    }
}
