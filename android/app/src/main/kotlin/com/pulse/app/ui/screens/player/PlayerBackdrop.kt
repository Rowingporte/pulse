package com.pulse.app.ui.screens.player

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.theme.CoverBackdrop
import com.pulse.app.ui.theme.rememberMotionAllowed
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos

object Drift {
    const val STEP_MS = 100L
    const val PERIOD_MS = 45_000f

    fun level(phaseMs: Float): Float = (1f - cos(2f * PI.toFloat() * phaseMs / PERIOD_MS)) / 2f
}

@Composable
fun rememberDriftPhase(active: Boolean): FloatState {
    val phase = remember { mutableFloatStateOf(0f) }
    val allowed = rememberMotionAllowed(active)
    LaunchedEffect(allowed) {
        if (!allowed) return@LaunchedEffect
        while (true) {
            delay(Drift.STEP_MS)
            phase.floatValue = (phase.floatValue + Drift.STEP_MS) % Drift.PERIOD_MS
        }
    }
    return phase
}

@Composable
fun PlayerBackdrop(url: String?, drifting: Boolean, dimmed: Boolean, modifier: Modifier = Modifier) {
    val phase = rememberDriftPhase(drifting)
    val layer: GraphicsLayerScope.() -> Unit = remember(phase) {
        {
            val level = Drift.level(phase.floatValue)
            val zoom = 1.12f + 0.08f * level
            scaleX = zoom
            scaleY = zoom
            translationX = (level - 0.5f) * size.width * 0.05f
            translationY = (0.5f - level) * size.height * 0.03f
        }
    }
    Box(modifier.fillMaxSize()) {
        CoverBackdrop(url, Modifier.fillMaxSize(), showCover = false, backdropLayer = layer)
        if (dimmed) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
    }
}

@Composable
fun MeltedCover(url: String?, side: Dp, playing: Boolean, modifier: Modifier = Modifier) {
    val scale = animateFloatAsState(if (playing) 1f else 0.9f, spring(dampingRatio = 0.7f, stiffness = 200f), label = "cover")
    Crossfade(url, modifier.requiredSize(side), animationSpec = tween(300), label = "cover") { shown ->
        Artwork(
            shown, side,
            Modifier
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                }
                .drawWithCache {
                    val sides = Brush.horizontalGradient(
                        0f to Color.Transparent, 0.10f to Color.Black.copy(alpha = 0.35f), 0.22f to Color.Black,
                        0.78f to Color.Black, 0.90f to Color.Black.copy(alpha = 0.35f), 1f to Color.Transparent,
                    )
                    val ends = Brush.verticalGradient(
                        0f to Color.Transparent, 0.10f to Color.Black,
                        0.72f to Color.Black, 0.88f to Color.Black.copy(alpha = 0.35f), 1f to Color.Transparent,
                    )
                    val bounds = Rect(Offset.Zero, size)
                    val layerPaint = Paint()
                    onDrawWithContent {
                        drawIntoCanvas { canvas ->
                            canvas.saveLayer(bounds, layerPaint)
                            drawContent()
                            drawRect(sides, blendMode = BlendMode.DstIn)
                            drawRect(ends, blendMode = BlendMode.DstIn)
                            canvas.restore()
                        }
                    }
                },
            shape = RectangleShape,
        )
    }
}
