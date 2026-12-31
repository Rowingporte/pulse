package com.pulse.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.data.prefs.SettingsStore
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import com.pulse.app.playback.OfflineStore
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.nav.PulseNavigator

enum class DownloadState { LOCAL, NONE, PENDING, SAVED }

data class MenuAction(val label: String, val onClick: () -> Unit)

/** Extra row-menu entries, wrapped so that rows keep stable parameters. Remember it at the call site. */
@Immutable
class MenuItems(val items: List<MenuAction>) {
    constructor(vararg actions: MenuAction) : this(actions.toList())

    companion object {
        val None = MenuItems(emptyList())
    }
}

/**
 * Everything a track row or a track menu can do. Rows read it from [LocalTrackActions] instead of receiving the
 * MainViewModel, so they keep stable parameters and tests can pass a fake. Properties are snapshot-backed.
 */
@Stable
interface TrackActions {
    val onPc: Boolean
    val paired: Boolean
    fun feedbackOf(track: Track): Int
    fun downloadState(track: Track): DownloadState
    fun playNext(track: Track)
    fun addToQueue(track: Track)
    fun toggleFavorite(track: Track)
    fun addToPlaylist(track: Track)
    fun playOnPc(track: Track)
    fun pcEnqueue(track: Track, next: Boolean)
    fun download(tracks: List<Track>)
    fun freeSpace(tracks: List<Track>)
    fun dislike(track: Track)
    fun clearFeedback(track: Track)
    fun openArtist(name: String)

    /** No-op actions: the default outside the app shell (previews, isolated tests). */
    object None : TrackActions {
        override val onPc = false
        override val paired = false
        override fun feedbackOf(track: Track) = 0
        override fun downloadState(track: Track) = if (track.source == SourceType.LOCAL) DownloadState.LOCAL else DownloadState.NONE
        override fun playNext(track: Track) = Unit
        override fun addToQueue(track: Track) = Unit
        override fun toggleFavorite(track: Track) = Unit
        override fun addToPlaylist(track: Track) = Unit
        override fun playOnPc(track: Track) = Unit
        override fun pcEnqueue(track: Track, next: Boolean) = Unit
        override fun download(tracks: List<Track>) = Unit
        override fun freeSpace(tracks: List<Track>) = Unit
        override fun dislike(track: Track) = Unit
        override fun clearFeedback(track: Track) = Unit
        override fun openArtist(name: String) = Unit
    }
}

val LocalTrackActions = staticCompositionLocalOf<TrackActions> { TrackActions.None }

class MainTrackActions(
    private val main: MainViewModel,
    private val nav: PulseNavigator,
    private val onPcState: State<Boolean>,
    private val pairingState: State<SettingsStore.Pairing?>,
    private val offlineState: State<OfflineStore.State>,
    private val feedbackState: State<Map<String, Int>>,
) : TrackActions {
    override val onPc get() = onPcState.value
    override val paired get() = pairingState.value != null
    override fun feedbackOf(track: Track) = feedbackState.value[track.id] ?: 0

    override fun downloadState(track: Track): DownloadState {
        if (track.source == SourceType.LOCAL) return DownloadState.LOCAL
        val offline = offlineState.value
        return when {
            offline.pending.any { it.uri == track.uri } -> DownloadState.PENDING
            main.isOffline(track) -> DownloadState.SAVED
            else -> DownloadState.NONE
        }
    }

    override fun playNext(track: Track) = main.playNext(track)
    override fun addToQueue(track: Track) = main.addToQueue(track)
    override fun toggleFavorite(track: Track) = main.toggleFavorite(track)
    override fun addToPlaylist(track: Track) = main.askPlaylist(track)
    override fun playOnPc(track: Track) = main.playOnPc(track)
    override fun pcEnqueue(track: Track, next: Boolean) = main.pcEnqueue(track, next)
    override fun download(tracks: List<Track>) = main.downloadOffline(tracks)
    override fun freeSpace(tracks: List<Track>) = main.removeOffline(tracks)
    override fun dislike(track: Track) = main.dislike(track)
    override fun clearFeedback(track: Track) = main.feedback(track, 0)
    override fun openArtist(name: String) = nav.openArtist(name)
}

@Composable
fun rememberTrackActions(main: MainViewModel, nav: PulseNavigator): TrackActions {
    val onPc = main.onPc.collectAsStateWithLifecycle()
    val pairing = main.pairing.collectAsStateWithLifecycle()
    val offline = main.offlineState.collectAsStateWithLifecycle()
    val feedback = main.feedback.collectAsStateWithLifecycle()
    return remember(main, nav) { MainTrackActions(main, nav, onPc, pairing, offline, feedback) }
}
