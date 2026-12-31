package com.pulse.app.ui.theme

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Colours derived from a cover, as ARGB ints so that this file stays plain JVM code. */
data class CoverColorsArgb(val base: Int, val accent: Int, val bgTop: Int, val bgBottom: Int, val onAccent: Int)

/** Port of the desktop `qtui/theme.py`: dominant hue of a cover, then a readable dark palette around it. */
object CoverPalette {
    const val VIOLET = 0xFF8B5CF6.toInt()
    const val SAMPLE = 32
    const val HUE_BINS = 36
    const val MIN_SAT = 0.15f
    const val MIN_VAL = 0.12f
    const val MAX_VAL = 0.95f
    const val MIN_CONTRAST = 7.0
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()

    class Hsv(val h: Float, val s: Float, val v: Float)

    fun dominantColors(pixels: IntArray?, width: Int, height: Int): Pair<Int, Int> {
        if (pixels == null || width <= 0 || height <= 0 || pixels.size < width * height) return VIOLET to accentFor(VIOLET)
        val weights = DoubleArray(HUE_BINS)
        val sums = Array(HUE_BINS) { DoubleArray(3) }
        val total = DoubleArray(3)
        var count = 0
        for (ty in 0 until SAMPLE) {
            val y0 = ty * height / SAMPLE
            val y1 = max(y0 + 1, (ty + 1) * height / SAMPLE)
            for (tx in 0 until SAMPLE) {
                val x0 = tx * width / SAMPLE
                val x1 = max(x0 + 1, (tx + 1) * width / SAMPLE)
                val c = blockAverage(pixels, width, x0, x1, y0, y1)
                val r = red(c) / 255.0
                val g = green(c) / 255.0
                val b = blue(c) / 255.0
                total[0] += r; total[1] += g; total[2] += b
                count++
                val hsv = toHsv(c)
                if (hsv.h < 0f || hsv.s < MIN_SAT || hsv.v < MIN_VAL || hsv.v > MAX_VAL) continue
                val w = (hsv.s * hsv.v).toDouble()
                val k = min(HUE_BINS - 1, (hsv.h * HUE_BINS).toInt())
                weights[k] += w
                sums[k][0] += r * w; sums[k][1] += g * w; sums[k][2] += b * w
            }
        }
        var best = 0
        for (k in 1 until HUE_BINS) if (weights[k] > weights[best]) best = k
        val base = when {
            weights[best] > 0 -> rgbF(sums[best][0] / weights[best], sums[best][1] / weights[best], sums[best][2] / weights[best])
            count > 0 -> rgbF(total[0] / count, total[1] / count, total[2] / count)
            else -> VIOLET
        }
        return base to accentFor(base)
    }

    fun colorsOf(pixels: IntArray?, width: Int, height: Int): CoverColorsArgb {
        val (base, accent) = dominantColors(pixels, width, height)
        return derive(base, accent)
    }

    fun isAchromatic(c: Int): Boolean = toHsv(c).let { it.h < 0f || it.s < MIN_SAT }

    fun accentFor(base: Int): Int {
        if (isAchromatic(base)) return fromHsv(0f, 0f, 0.9f)
        val hsv = toHsv(base)
        return fromHsv(hsv.h, max(0.45f, hsv.s), max(0.88f, min(0.95f, hsv.v)))
    }

    fun derive(base: Int, accent: Int = accentFor(base)): CoverColorsArgb {
        val achromatic = isAchromatic(base)
        val hsv = toHsv(base)
        val hue = if (achromatic) 0f else hsv.h
        val sat = if (achromatic) 0f else min(0.55f, hsv.s)
        var value = 0.30f
        var top = fromHsv(hue, sat, value)
        while (contrast(WHITE, top) < MIN_CONTRAST && value > 0.05f) {
            value -= 0.01f
            top = fromHsv(hue, sat, value)
        }
        val bottom = rgbF(red(top) / 255.0 * 0.15, green(top) / 255.0 * 0.15, blue(top) / 255.0 * 0.15)
        val onAccent = if (contrast(BLACK, accent) >= contrast(WHITE, accent)) BLACK else WHITE
        return CoverColorsArgb(base, accent, top, bottom, onAccent)
    }

    fun luminance(c: Int): Double {
        fun channel(v: Double) = if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * channel(red(c) / 255.0) + 0.7152 * channel(green(c) / 255.0) + 0.0722 * channel(blue(c) / 255.0)
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    fun toHsv(c: Int): Hsv {
        val r = red(c) / 255f
        val g = green(c) / 255f
        val b = blue(c) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val d = mx - mn
        if (mx <= 0f || d <= 0f) return Hsv(-1f, 0f, mx)
        val h = when (mx) {
            r -> ((g - b) / d).let { if (it < 0f) it + 6f else it }
            g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        } / 6f
        return Hsv(h.coerceIn(0f, 1f - 1e-6f), d / mx, mx)
    }

    fun fromHsv(h: Float, s: Float, v: Float): Int {
        val hh = h.coerceAtLeast(0f)
        val ss = s.coerceIn(0f, 1f)
        val vv = v.coerceIn(0f, 1f)
        if (ss <= 0f) return rgbF(vv.toDouble(), vv.toDouble(), vv.toDouble())
        val sector = (hh * 6f) % 6f
        val i = sector.toInt()
        val f = sector - i
        val p = vv * (1 - ss)
        val q = vv * (1 - ss * f)
        val t = vv * (1 - ss * (1 - f))
        val (r, g, b) = when (i) {
            0 -> Triple(vv, t, p)
            1 -> Triple(q, vv, p)
            2 -> Triple(p, vv, t)
            3 -> Triple(p, q, vv)
            4 -> Triple(t, p, vv)
            else -> Triple(vv, p, q)
        }
        return rgbF(r.toDouble(), g.toDouble(), b.toDouble())
    }

    fun red(c: Int) = (c shr 16) and 0xFF
    fun green(c: Int) = (c shr 8) and 0xFF
    fun blue(c: Int) = c and 0xFF

    fun rgbF(r: Double, g: Double, b: Double): Int {
        fun ch(v: Double) = (v.coerceIn(0.0, 1.0) * 255.0 + 0.5).toInt()
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    private fun blockAverage(pixels: IntArray, width: Int, x0: Int, x1: Int, y0: Int, y1: Int): Int {
        var r = 0L; var g = 0L; var b = 0L; var n = 0
        for (y in y0 until y1) for (x in x0 until x1) {
            val c = pixels[y * width + x]
            r += red(c); g += green(c); b += blue(c); n++
        }
        return (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }

    /** Two-pass box blur (horizontal then vertical, repeated) on a small ARGB image; used for the player backdrop. */
    fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int, passes: Int = 2): IntArray {
        if (radius <= 0 || width <= 0 || height <= 0) return pixels.copyOf()
        var src = pixels.copyOf()
        val tmp = IntArray(src.size)
        repeat(passes) {
            blurLine(src, tmp, width, height, radius, horizontal = true)
            blurLine(tmp, src, width, height, radius, horizontal = false)
        }
        return src
    }

    private fun blurLine(src: IntArray, dst: IntArray, width: Int, height: Int, radius: Int, horizontal: Boolean) {
        val lines = if (horizontal) height else width
        val length = if (horizontal) width else height
        for (line in 0 until lines) {
            for (i in 0 until length) {
                var r = 0; var g = 0; var b = 0; var n = 0
                for (k in max(0, i - radius)..min(length - 1, i + radius)) {
                    val c = if (horizontal) src[line * width + k] else src[k * width + line]
                    r += red(c); g += green(c); b += blue(c); n++
                }
                val out = (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
                if (horizontal) dst[line * width + i] = out else dst[i * width + line] = out
            }
        }
    }
}
