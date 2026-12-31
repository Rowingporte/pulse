package com.pulse.app.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.pulse.app.core.Plog
import com.pulse.app.ui.components.Artwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/** What a cover gives the UI: its palette and a tiny blurred copy for backdrops (null without art). */
@Immutable
class CoverLook(val colors: CoverColors, val blurred: ImageBitmap?) {
    companion object {
        val Default = CoverLook(CoverColors.Default, null)
    }
}

/**
 * One small Coil decode per cover URL, turned into colours + blur off the main thread and kept in an LRU.
 * Concurrent callers for the same URL share one job; a failed URL answers the default look for [FAILURE_TTL_MS]
 * before it is tried again.
 */
object CoverLooks {
    const val SIZE = 48
    private const val BLUR_RADIUS = 4
    const val FAILURE_TTL_MS = 5 * 60_000L
    private val cache = LruCache<String, CoverLook>(64)
    private val failures = LruCache<String, Long>(64)
    private val inFlight = HashMap<String, Deferred<CoverLook>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal var clock: () -> Long = SystemClock::elapsedRealtime

    fun cached(url: String?): CoverLook? = if (url == null) CoverLook.Default else cache.get(url)

    fun put(url: String, look: CoverLook) { cache.put(url, look) }

    suspend fun load(context: Context, url: String?): CoverLook {
        if (url == null) return CoverLook.Default
        return load(url) { decode(context, url) }
    }

    internal suspend fun load(url: String, decode: suspend () -> Bitmap?): CoverLook {
        cache.get(url)?.let { return it }
        val job = synchronized(inFlight) {
            failures.get(url)?.let { at ->
                if (clock() - at < FAILURE_TTL_MS) return CoverLook.Default
                failures.remove(url)
            }
            inFlight.getOrPut(url) {
                scope.async {
                    try {
                        compute(url, decode)
                    } finally {
                        synchronized(inFlight) { inFlight.remove(url) }
                    }
                }
            }
        }
        return job.await()
    }

    private suspend fun compute(url: String, decode: suspend () -> Bitmap?): CoverLook {
        val bitmap = try {
            decode()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Plog.w("cover colours: $url", e)
            null
        }
        if (bitmap == null) {
            synchronized(inFlight) { failures.put(url, clock()) }
            return CoverLook.Default
        }
        val look = lookOf(bitmap)
        cache.put(url, look)
        return look
    }

    private suspend fun decode(context: Context, url: String): Bitmap? {
        val request = ImageRequest.Builder(context).data(url).size(SIZE).allowHardware(false).build()
        return ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
    }

    internal fun clearForTest() {
        cache.evictAll()
        synchronized(inFlight) { failures.evictAll() }
    }

    fun lookOf(bitmap: Bitmap): CoverLook {
        val small = if (bitmap.width > SIZE || bitmap.height > SIZE) Bitmap.createScaledBitmap(bitmap, SIZE, SIZE, true) else bitmap
        val w = small.width
        val h = small.height
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        val colors = CoverColors.from(CoverPalette.colorsOf(pixels, w, h))
        val blurred = CoverPalette.boxBlur(pixels, w, h, BLUR_RADIUS)
        return CoverLook(colors, Bitmap.createBitmap(blurred, w, h, Bitmap.Config.ARGB_8888).asImageBitmap())
    }
}

/** Look of [url]; keeps the previous look until the new one is ready (no flash on fast skips). */
@Composable
fun rememberCoverLook(url: String?): CoverLook {
    val context = LocalContext.current.applicationContext
    var look by remember { mutableStateOf(CoverLooks.cached(url) ?: CoverLook.Default) }
    LaunchedEffect(url) { look = CoverLooks.cached(url) ?: CoverLooks.load(context, url) }
    return look
}

/**
 * Player background (§3.3): the cached blurred 48 px cover stretched with bilinear filtering, a vertical scrim, and
 * the sharp cover centred at a bounded size. [backdropLayer] lets the player move the blurred layer (drift) in the
 * draw phase only. Crossfades for 300 ms when the cover changes.
 */
@Composable
fun CoverBackdrop(
    url: String?,
    modifier: Modifier = Modifier,
    showCover: Boolean = true,
    coverAlignment: Alignment = BiasAlignment(0f, -0.3f),
    backdropLayer: GraphicsLayerScope.() -> Unit = {},
) {
    val look = rememberCoverLook(url)
    BoxWithConstraints(modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(look, animationSpec = tween(300), label = "backdrop") { l ->
            val image = l.blurred
            if (image != null) {
                Canvas(Modifier.fillMaxSize().graphicsLayer(backdropLayer)) {
                    drawImage(
                        image,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(image.width, image.height),
                        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                        filterQuality = FilterQuality.Low,
                    )
                }
            } else {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(l.colors.bgTop, l.colors.bgBottom))))
            }
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.30f), 0.25f to Color.Black.copy(alpha = 0.10f),
                    0.6f to Color.Black.copy(alpha = 0.45f), 1f to Color.Black.copy(alpha = 0.85f),
                ),
            ),
        )
        if (showCover) {
            val side = min(maxWidth - 48.dp, 360.dp)
            Artwork(url, side, Modifier.align(coverAlignment), shape = RoundedCornerShape(12.dp))
        }
    }
}
