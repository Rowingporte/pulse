package com.pulse.app.playback

import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import com.pulse.app.core.Plog

/**
 * Restarts the music after another app took the audio focus for good and then stopped.
 * Event-driven: while the other app plays, nothing runs; playback changes on the device trigger a check.
 */
class FocusResumer(
    private val player: Player,
    private val audio: AudioManager,
    private val enabled: () -> Boolean,
    private val rule: ResumeRule = ResumeRule(),
) : Player.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private val check = Runnable { tick() }
    private val timeout = Runnable {
        Plog.d("focus resume window expired")
        rule.cancel()
        stopWaiting()
    }
    private var listening = false
    private var activeChecksLeft = 0
    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            if (!rule.waiting) return
            activeChecksLeft = MAX_ACTIVE_CHECKS
            scheduleCheck()
        }
    }

    fun attach() = player.addListener(this)

    fun detach() {
        player.removeListener(this)
        stopWaiting()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        when {
            !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> {
                rule.pausedByAnotherApp(SystemClock.elapsedRealtime())
                startWaiting()
            }
            else -> {
                rule.cancel()
                stopWaiting()
            }
        }
    }

    private fun startWaiting() {
        if (!listening) {
            audio.registerAudioPlaybackCallback(playbackCallback, handler)
            listening = true
        }
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, MAX_WAIT_MS)
        activeChecksLeft = 0
        scheduleCheck()
    }

    private fun stopWaiting() {
        activeChecksLeft = 0
        handler.removeCallbacks(check)
        handler.removeCallbacks(timeout)
        if (listening) {
            audio.unregisterAudioPlaybackCallback(playbackCallback)
            listening = false
        }
    }

    private fun scheduleCheck() {
        handler.removeCallbacks(check)
        handler.postDelayed(check, INTERVAL_MS)
    }

    private fun tick() {
        val inCall = audio.mode != AudioManager.MODE_NORMAL
        val anotherAppPlaying = audio.isMusicActive
        if (rule.shouldResume(SystemClock.elapsedRealtime(), anotherAppPlaying, inCall, enabled())) {
            Plog.d("audio focus is free again: resuming")
            stopWaiting()
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        } else if (!rule.waiting) {
            stopWaiting()
        } else if (!anotherAppPlaying) {
            scheduleCheck()
        } else if (activeChecksLeft > 1) {
            activeChecksLeft--
            scheduleCheck()
        } else {
            activeChecksLeft = 0
        }
    }

    private companion object {
        const val INTERVAL_MS = 2_000L
        const val MAX_WAIT_MS = 2 * 60 * 60 * 1000L
        const val MAX_ACTIVE_CHECKS = 5
    }
}
