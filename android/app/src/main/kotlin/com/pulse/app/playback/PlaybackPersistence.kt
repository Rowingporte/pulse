package com.pulse.app.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.pulse.app.core.Plog
import com.pulse.app.data.db.PulseDatabase
import com.pulse.app.data.prefs.SettingsStore
import com.pulse.app.data.repo.LibraryRepository
import com.pulse.app.domain.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Implicit feedback events (how a play ended) for the infinite radio. */
interface ListenListener {
    fun onSkipped(track: Track) {}
    fun onCompleted(track: Track) {}
}

/**
 * Keeps the playback queue / position / modes in Room + DataStore, records listening history with the
 * real listening time (implicit feedback), and reports skips/completions. Lives inside the service so it
 * works even when the UI process state is gone.
 */
class PlaybackPersistence(
    private val player: Player,
    private val db: PulseDatabase,
    private val settings: SettingsStore,
    private val library: LibraryRepository,
    private val scope: CoroutineScope,
) : Player.Listener {

    var listenListener: ListenListener? = null
    private var queueJob: Job? = null
    private var tickerJob: Job? = null
    private var lastRecordedId: String? = null
    private var currentHistory: Deferred<Long>? = null
    private var maxPosMs = 0L

    fun attach() { player.addListener(this) }

    fun detach() {
        player.removeListener(this)
        tickerJob?.cancel()
    }

    /** Restores the last queue (paused, not prepared: no network until the user hits play). */
    suspend fun restore() {
        val tracks = db.queue().tracks()
        val resume = settings.readResume()
        // Checked after every suspension: a queue the user just started must win over the saved one.
        if (tracks.isEmpty() || player.mediaItemCount > 0) return
        val index = resume.index.coerceIn(0, tracks.lastIndex)
        val auto = db.queue().autoIds().toSet()
        player.setMediaItems(tracks.map { it.toTrack().let { t -> t.toMediaItem(auto = t.id in auto) } }, index, resume.positionMs)
        player.shuffleModeEnabled = resume.shuffle
        player.repeatMode = resume.repeatMode
        Plog.d("restored queue of ${tracks.size} at index $index")
    }

    /** Flush on shutdown. Snapshot first: the writes outlive the player. */
    fun saveNow() {
        val ids = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val auto = autoIds()
        val index = player.currentMediaItemIndex
        val position = player.currentPosition.coerceAtLeast(0)
        finalize(player.currentMediaItem, position, completed = false)
        scope.launch {
            if (ids.isNotEmpty()) {
                db.queue().replace(ids, auto)
                settings.saveResume(index, position)
            }
        }
    }

    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
        if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
        queueJob?.cancel()
        val ids = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val auto = autoIds()
        queueJob = scope.launch {
            delay(300) // debounce bursts (move / remove)
            db.queue().replace(ids, auto)
        }
    }

    /** Leaving an item (skip, seek to another item, natural end): close its history row with the real listening time. */
    override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
        if (old.mediaItem != null && old.mediaItem?.mediaId != new.mediaItem?.mediaId || reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
            finalize(old.mediaItem, old.positionMs, completed = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        }
    }

    override fun onPlaybackStateChanged(state: Int) {
        if (state == Player.STATE_ENDED) finalize(player.currentMediaItem, player.duration.coerceAtLeast(0), completed = true)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // A new item (or a repeat-one loop) started while playing counts as one listen.
        if (mediaItem != null && player.isPlaying) record(mediaItem.mediaId) else lastRecordedId = null
        scope.launch { savePosition() }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        tickerJob?.cancel()
        if (isPlaying) {
            player.currentMediaItem?.mediaId?.takeIf { it != lastRecordedId }?.let(::record)
            tickerJob = scope.launch {
                while (true) {
                    delay(2_000)
                    maxPosMs = maxOf(maxPosMs, player.currentPosition)
                    savePosition()
                }
            }
        } else {
            maxPosMs = maxOf(maxPosMs, player.currentPosition)
            scope.launch { savePosition() }
        }
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        scope.launch { settings.saveModes(shuffleModeEnabled, player.repeatMode) }
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        scope.launch { settings.saveModes(player.shuffleModeEnabled, repeatMode) }
    }

    private fun autoIds(): Set<String> =
        (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }.filter { it.isAuto() }.map { it.mediaId }.toSet()

    private fun record(id: String) {
        lastRecordedId = id
        maxPosMs = 0L
        currentHistory = scope.async { library.recordPlay(id) }
    }

    /** Store listened time / completion for the play that just ended and notify the radio. */
    private fun finalize(item: MediaItem?, positionMs: Long, completed: Boolean) {
        val history = currentHistory ?: return
        currentHistory = null
        val track = item?.toTrack()
        val duration = track?.durationMs ?: 0L
        val listened = maxOf(maxPosMs, positionMs)
        val done = completed || (duration > 0 && listened >= 0.85 * duration)
        maxPosMs = 0L
        scope.launch { library.finishPlay(history.await(), listened, done) }
        if (track != null) {
            if (done) listenListener?.onCompleted(track)
            else if (listened < 30_000 && duration > 60_000) listenListener?.onSkipped(track)
        }
    }

    private suspend fun savePosition() {
        if (player.mediaItemCount == 0) return
        settings.saveResume(player.currentMediaItemIndex, player.currentPosition.coerceAtLeast(0))
    }
}
