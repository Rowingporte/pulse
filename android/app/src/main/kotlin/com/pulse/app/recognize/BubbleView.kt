package com.pulse.app.recognize

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * The floating button: the Pulse heartbeat logo on a dark disc. While listening it beats, a coloured ring turns around it,
 * a light runs along the line and soft waves spread outward. The view is larger than the disc so the waves have room.
 */
class BubbleView(context: Context, private val core: Float) : View(context) {
    private val density = resources.displayMetrics.density
    private val violet = 0xFF8B5CF6.toInt()
    private val coral = 0xFFFB7185.toInt()
    private val cyan = 0xFF22D3EE.toInt()
    private val evaluator = ArgbEvaluator()

    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wave = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * density }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = 0xFFFFFFFF.toInt() }

    private val logo = Path().apply {
        moveTo(23.91f, 57.56f); lineTo(38.15f, 57.56f); lineTo(46.56f, 41.71f); lineTo(56.91f, 75.03f)
        lineTo(66.94f, 32.97f); lineTo(74.71f, 57.56f); lineTo(84.09f, 57.56f)
    }
    private val measure = PathMeasure(logo, false)
    private val piece = Path()
    private val box = RectF()
    private var phase = 0f

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2200; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    var listening = false
        set(value) {
            field = value
            if (value) animator.start() else { animator.cancel(); phase = 0f; invalidate() }
        }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = core / 2f
        val beat = if (listening) sin(2 * PI * phase).toFloat().coerceAtLeast(0f).pow(3) else 0f
        val reach = width / 2f - 2f * density

        // halo
        val haloRadius = r * (if (listening) 1.5f + 0.25f * beat else 1.25f)
        halo.shader = RadialGradient(cx, cy, haloRadius, intArrayOf((if (listening) 0x70 else 0x30) shl 24 or (violet and 0xFFFFFF), (0x00 shl 24) or (coral and 0xFFFFFF)), floatArrayOf(0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, haloRadius, halo)

        // waves
        if (listening) for (k in 0 until 3) {
            val p = (phase + k / 3f) % 1f
            wave.color = evaluator.evaluate(p, violet, coral) as Int
            wave.alpha = ((1f - p) * 150).toInt()
            canvas.drawCircle(cx, cy, r + p * (reach - r), wave)
        }

        // disc
        disc.shader = LinearGradient(cx, cy - r, cx, cy + r, 0xFF1D1A33.toInt(), 0xFF0B0B12.toInt(), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, disc)

        // ring
        ring.strokeWidth = (if (listening) 3f else 2f) * density
        box.set(cx - r + ring.strokeWidth / 2, cy - r + ring.strokeWidth / 2, cx + r - ring.strokeWidth / 2, cy + r - ring.strokeWidth / 2)
        canvas.save()
        canvas.rotate(phase * 360f * (if (listening) 1.5f else 0f), cx, cy)
        ring.shader = SweepGradient(cx, cy, intArrayOf(violet, coral, cyan, violet), null)
        ring.alpha = if (listening) 255 else 200
        canvas.drawArc(box, 0f, 360f, false, ring)
        canvas.restore()

        // heartbeat logo (the viewBox of the app icon is 108, the line spans x 24..84)
        val scale = (core * 0.62f / 60f) * (1f + 0.12f * beat)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(scale, scale)
        canvas.translate(-54f, -54f)
        line.strokeWidth = 5.8f
        line.shader = LinearGradient(23.91f, 54f, 84.09f, 54f, violet, coral, Shader.TileMode.CLAMP)
        canvas.drawPath(logo, line)
        if (listening) {
            val length = measure.length
            val head = phase * 1.6f % 1f * length
            piece.reset()
            measure.getSegment(max(0f, head - length * 0.28f), head, piece, true)
            light.strokeWidth = 4.2f
            light.alpha = 235
            canvas.drawPath(piece, light)
        }
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }
}
