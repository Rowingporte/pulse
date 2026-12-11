package com.pulse.app.playback

import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import com.pulse.app.core.Plog

/** Restarts the music after another app took the audio focus for good and then stopped. */
class FocusResumer(
    private val player: Player,
    private val audio: AudioManager,
    private val enabled: () -> Boolean,
    private val rule: ResumeRule = ResumeRule(),
) : Player.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private val check = Runnable { tick() }

    fun attach() = player.addListener(this)

    fun detach() {
        player.removeListener(this)
        handler.removeCallbacks(check)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        when {
            !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> {
                rule.pausedByAnotherApp(SystemClock.elapsedRealtime())
                handler.removeCallbacks(check)
                handler.postDelayed(check, INTERVAL_MS)
            }
            else -> {
                rule.cancel()
                handler.removeCallbacks(check)
            }
        }
    }

    private fun tick() {
        val inCall = audio.mode != AudioManager.MODE_NORMAL
        if (rule.shouldResume(SystemClock.elapsedRealtime(), audio.isMusicActive, inCall, enabled())) {
            Plog.d("audio focus is free again: resuming")
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        } else if (rule.waiting) {
            handler.postDelayed(check, INTERVAL_MS)
        }
    }

    private companion object {
        const val INTERVAL_MS = 2_000L
    }
}
