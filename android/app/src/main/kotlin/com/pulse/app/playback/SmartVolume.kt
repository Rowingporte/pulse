package com.pulse.app.playback

import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import com.pulse.app.core.Plog
import com.pulse.app.data.prefs.SettingsStore
import kotlin.math.pow

/**
 * Volume layers on top of the system's audio focus handling (calls / other apps already pause or duck us):
 *  - ReplayGain normalisation from the file's tags (no analysis on-device),
 *  - fade-out near the end of a track and fade-in at the start of the next.
 */
class SmartVolume(private val player: ExoPlayer, private val smart: () -> SettingsStore.Smart) : Player.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private var enhancer: LoudnessEnhancer? = null
    private var norm = 1f
    private var fade = 1f
    private var fadeGoal = 1f
    private var fadeStep = 0f
    private var fadingOutItem: String? = null
    private var running = false

    fun attach() {
        player.addListener(this)
        enhancer = runCatching { LoudnessEnhancer(player.audioSessionId).apply { enabled = true } }.getOrNull()
        if (player.isPlaying) startTicker()
    }

    fun detach() {
        player.removeListener(this)
        handler.removeCallbacksAndMessages(null)
        runCatching { enhancer?.release() }
        enhancer = null
    }

    private fun apply() {
        player.volume = (norm * fade).coerceIn(0f, 1f)
    }

    private fun fadeTo(goal: Float, secs: Float) {
        fadeGoal = goal
        fadeStep = if (secs <= 0.05f) 1f else kotlin.math.abs(goal - fade) / (secs * 1000f / STEP_MS)
        if (!running) { running = true; handler.post(stepper) }
    }

    private val stepper = object : Runnable {
        override fun run() {
            fade = if (fade < fadeGoal) minOf(fadeGoal, fade + fadeStep) else maxOf(fadeGoal, fade - fadeStep)
            apply()
            if (fade != fadeGoal) handler.postDelayed(this, STEP_MS.toLong()) else running = false
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun startTicker() {
        handler.removeCallbacks(ticker)
        ticker.run()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) startTicker() else handler.removeCallbacks(ticker)
    }

    /** Position watcher: starts the fade-out when the track is about to end and something follows. */
    private fun tick() {
        val f = smart().fadeSecs
        val item = player.currentMediaItem
        val dur = player.duration
        if (f > 0 && player.isPlaying && item != null && dur > f * 3000L && fadingOutItem != item.mediaId) {
            val remaining = dur - player.currentPosition
            if (remaining <= f * 1000L && player.hasNextMediaItem()) {
                fadingOutItem = item.mediaId
                fadeTo(0f, (remaining / 1000f - 0.2f).coerceAtLeast(0.3f))
            }
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        norm = 1f
        enhancer?.setTargetGain(0)
        fadingOutItem = null
        val f = smart().fadeSecs
        if (f > 0 && mediaItem != null && reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
            fade = 0f
            apply()
            fadeTo(1f, f.toFloat())
        } else {
            fade = 1f
            fadeGoal = 1f
            apply()
        }
    }

    override fun onMetadata(metadata: Metadata) {
        if (!smart().normalize) return
        for (i in 0 until metadata.length()) {
            val gainDb = when (val e = metadata[i]) {
                is TextInformationFrame ->
                    if (e.id == "TXXX" && e.description.equals("REPLAYGAIN_TRACK_GAIN", true)) parse(e.values.firstOrNull()) else null
                is VorbisComment -> if (e.key.equals("REPLAYGAIN_TRACK_GAIN", true)) parse(e.value) else null
                else -> null
            } ?: continue
            setGain(gainDb)
            return
        }
    }

    /** "-6.50 dB" -> -6.5, clamped like the desktop client (-12..+6 dB). */
    private fun parse(raw: String?): Float? =
        raw?.lowercase()?.replace("db", "")?.trim()?.toFloatOrNull()?.coerceIn(-12f, 6f)

    private fun setGain(db: Float) {
        Plog.d("replaygain $db dB")
        if (db <= 0f) {
            norm = 10f.pow(db / 20f)
            enhancer?.setTargetGain(0)
        } else {
            norm = 1f
            enhancer?.setTargetGain((db * 100).toInt())  // millibels; LoudnessEnhancer can only boost
        }
        apply()
    }

    companion object {
        private const val STEP_MS = 40
        private const val TICK_MS = 250L
    }
}
