package com.pulse.app.playback

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.pulse.app.core.Plog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bluetooth / wired headset buttons.
 *  - play/pause key (or headset hook): 1 press = play/pause, 2 = next, 3 = previous. The multi-press window is
 *    wider than the platform default because many earbuds send their two "taps" slowly.
 *  - NEXT key (what most earbuds send for a double tap): next track — even when nothing is queued after the
 *    current one, the infinite radio is asked for a track first, so the button is never dead.
 *  - PREVIOUS, FAST_FORWARD, REWIND handled explicitly.
 * Every received key is logged (Réglages → Casque) to diagnose headsets that send something unexpected.
 */
class HeadsetButtons(
    private val player: Player,
    private val scope: CoroutineScope,
    private val ensureNext: suspend () -> Boolean,
    private val log: MutableStateFlow<List<String>>,
    private val clickWindowMs: Long = CLICK_WINDOW_MS,
    private val onDownload: () -> Unit = {},
) : MediaSession.Callback {
    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
        MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(DOWNLOAD).build())
            .build()

    override fun onCustomCommand(
        session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: android.os.Bundle,
    ): ListenableFuture<SessionResult> {
        if (customCommand == DOWNLOAD) onDownload()
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    private val handler = Handler(Looper.getMainLooper())
    private var clicks = 0
    private val resolve = Runnable { val n = clicks; clicks = 0; onClicks(n) }

    override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
        @Suppress("DEPRECATION")
        val ev = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
        return handle(ev)
    }

    /** Separate from the intent parsing so it can be driven directly in tests. */
    fun handle(ev: KeyEvent): Boolean {
        val handled = ev.keyCode in HANDLED
        if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) record(ev)
        if (!handled) return false                       // PLAY / PAUSE / STOP and the rest: the default behaviour is right
        if (ev.action != KeyEvent.ACTION_DOWN || ev.repeatCount > 0) return true  // swallow key-up / auto-repeat of our keys
        when (ev.keyCode) {
            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                clicks++
                handler.removeCallbacks(resolve)
                handler.postDelayed(resolve, clickWindowMs)
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> next()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> player.seekToPrevious()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> player.seekTo((player.currentPosition + SEEK_MS).coerceAtMost(player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
            KeyEvent.KEYCODE_MEDIA_REWIND -> player.seekTo((player.currentPosition - SEEK_MS).coerceAtLeast(0))
        }
        return true
    }

    private fun onClicks(n: Int) {
        when {
            n <= 1 -> if (player.isPlaying || player.playWhenReady) player.pause() else { if (player.playbackState == Player.STATE_IDLE) player.prepare(); player.play() }
            n == 2 -> next()
            else -> player.seekToPrevious()
        }
    }

    private fun next() {
        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
        else scope.launch { if (ensureNext()) player.seekToNextMediaItem() }
    }

    private fun record(ev: KeyEvent) {
        val dev = runCatching { InputDevice.getDevice(ev.deviceId)?.name }.getOrNull().orEmpty()
        val line = "${SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())} ${KeyEvent.keyCodeToString(ev.keyCode).removePrefix("KEYCODE_")}" + if (dev.isNotEmpty()) " ($dev)" else ""
        Plog.d("media key $line")
        log.value = (listOf(line) + log.value).take(8)
    }

    companion object {
        const val CLICK_WINDOW_MS = 450L
        val DOWNLOAD = SessionCommand("com.pulse.app.DOWNLOAD", android.os.Bundle.EMPTY)
        const val SEEK_MS = 15_000L
        private val HANDLED = setOf(
            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND,
        )
    }
}
