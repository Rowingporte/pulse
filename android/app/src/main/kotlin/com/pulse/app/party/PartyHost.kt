package com.pulse.app.party

import android.content.Context
import androidx.media3.common.Player
import com.pulse.app.data.repo.LibraryRepository
import com.pulse.app.data.repo.PlaylistRepository
import com.pulse.app.data.source.YouTubeSource
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import com.pulse.app.domain.party.PartyRequests
import com.pulse.app.domain.party.Request
import com.pulse.app.domain.party.related
import com.pulse.app.playback.PlaybackController
import com.pulse.app.playback.toMediaItem
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

private const val FILL_AHEAD = 3
private const val SEARCH_GAP_MS = 1500L

data class PartyState(
    val active: Boolean = false,
    val title: String = "",
    val url: String = "",
    val requests: List<Request> = emptyList(),
)

class PartyHost(
    private val context: Context,
    private val scope: CoroutineScope,
    private val controller: PlaybackController,
    private val library: LibraryRepository,
    private val playlists: PlaylistRepository,
    private val youtube: YouTubeSource,
) : PartyBackend {
    private val _state = MutableStateFlow(PartyState())
    val state: StateFlow<PartyState> = _state.asStateFlow()
    val active get() = _state.value.active

    private var server: PartyHttpServer? = null
    private var watcher: Job? = null
    private var requests = PartyRequests()
    private var playlistId = 0L
    private var startedOn: String? = null
    private val mixes = LinkedHashMap<String, List<Track>>()
    private val heard = HashSet<String>()
    private val found = ConcurrentHashMap<String, Track>()
    private val lastSearch = ConcurrentHashMap<String, Long>()
    private val slots = Semaphore(2)

    fun localAddress(): Inet4Address? = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        .filter { it.isUp && !it.isLoopback && listOf("tun", "rmnet", "ccmni", "ppp", "dummy").none(it.name::startsWith) }
        .sortedByDescending { n -> listOf("wlan", "swlan", "ap", "eth").any(n.name::startsWith) }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }

    suspend fun start() {
        if (active) return
        val address = withContext(Dispatchers.IO) { localAddress() } ?: error("Aucun réseau Wi-Fi ou partage de connexion détecté")
        val page = withContext(Dispatchers.IO) { context.assets.open("party.html").bufferedReader().use { it.readText() } }
        val http = withContext(Dispatchers.IO) { PartyHttpServer(address, page, this@PartyHost) }
        val title = SimpleDateFormat("'Soirée du' dd/MM 'à' HH'h'mm", Locale.FRANCE).format(Date())
        requests = PartyRequests()
        mixes.clear(); heard.clear(); found.clear()
        playlistId = playlists.create(title)
        startedOn = controller.state.value.current?.id
        server = http
        _state.value = PartyState(active = true, title = title, url = http.url)
        controller.clearBacklog()
        controller.edit { p ->
            p.shuffleModeEnabled = false
            p.repeatMode = Player.REPEAT_MODE_OFF
            if (p.mediaItemCount > p.currentMediaItemIndex + 1) p.removeMediaItems(p.currentMediaItemIndex + 1, p.mediaItemCount)
        }
        watcher = scope.launch {
            controller.state.map { it.current }.distinctUntilChanged { a, b -> a?.id == b?.id }.collect { track ->
                if (track != null && track.id != startedOn) onPlaying(track)
            }
        }
        http.start()
    }

    suspend fun stop(): Pair<String, List<Track>> {
        val title = _state.value.title
        val tracks = playlists.tracksOf(playlistId).first()
        server?.stop(); server = null
        watcher?.cancel(); watcher = null
        _state.value = PartyState()
        if (tracks.isEmpty()) playlists.delete(playlistId)
        return title to tracks
    }

    fun veto(trackId: String) {
        requests.remove(trackId)
        publish()
        scope.launch {
            controller.edit { p ->
                for (i in p.mediaItemCount - 1 downTo p.currentMediaItemIndex + 1) {
                    if (p.getMediaItemAt(i).mediaId == trackId) p.removeMediaItem(i)
                }
            }
        }
    }

    fun reshuffle() {
        scope.launch {
            controller.edit { p ->
                for (i in p.mediaItemCount - 1 downTo p.currentMediaItemIndex + 1) {
                    heard += p.getMediaItemAt(i).mediaId
                    p.removeMediaItem(i)
                }
            }
            arrange()
        }
    }

    private suspend fun onPlaying(track: Track) {
        startedOn = null
        heard += track.id
        requests.played(track.id)
        publish()
        playlists.addTrack(playlistId, track)
        arrange()
    }

    private suspend fun arrange() {
        if (!active) return
        controller.edit { p ->
            val wanted = requests.ordered().map { it.track }
            val currentId = p.currentMediaItem?.mediaId
            val ids = wanted.mapTo(HashSet()) { it.id }
            for (i in p.mediaItemCount - 1 downTo 0) {
                if (i != p.currentMediaItemIndex && p.getMediaItemAt(i).mediaId in ids) p.removeMediaItem(i)
            }
            val next = wanted.filter { it.id != currentId }.map { it.toMediaItem() }
            if (p.mediaItemCount == 0) {
                if (next.isNotEmpty()) { p.setMediaItems(next); p.prepare(); p.play() }
                return@edit
            }
            if (next.isNotEmpty()) p.addMediaItems(p.currentMediaItemIndex + 1, next)
            val ahead = p.mediaItemCount - 1 - p.currentMediaItemIndex
            val queued = (0 until p.mediaItemCount).mapTo(HashSet()) { p.getMediaItemAt(it).mediaId }
            val picks = related(mixes.values.toList(), heard + queued + mixes.keys, FILL_AHEAD - ahead)
            if (picks.isNotEmpty()) p.addMediaItems(picks.map { it.toMediaItem(auto = true) })
            if (p.playbackState == Player.STATE_ENDED && p.hasNextMediaItem()) { p.seekToNextMediaItem(); p.play() }
            if (p.playbackState == Player.STATE_IDLE) { p.prepare(); p.play() }
        }
    }

    private fun loadMix(track: Track) {
        if (track.source != SourceType.YOUTUBE || track.id in mixes) return
        val started = server
        scope.launch {
            val mix = withContext(Dispatchers.IO) { runCatching { youtube.radio(track.id.removePrefix("yt:")) }.getOrNull() } ?: return@launch
            if (server !== started) return@launch
            mixes[track.id] = mix
            library.remember(mix)
            arrange()
        }
    }

    private fun publish() {
        if (active) _state.value = _state.value.copy(requests = requests.ordered())
    }

    override fun search(client: String, query: String): Result<List<Found>> {
        val now = System.currentTimeMillis()
        if (now - (lastSearch.put(client, now) ?: 0L) < SEARCH_GAP_MS) return Result.failure(IllegalStateException("Doucement, réessaie dans une seconde"))
        if (!slots.tryAcquire(8, TimeUnit.SECONDS)) return Result.failure(IllegalStateException("Trop de recherches en même temps"))
        return try {
            runCatching {
                runBlocking { youtube.search(query) }.take(12).map { t ->
                    found[t.id] = t
                    Found(t.id, t.title, t.artist)
                }
            }
        } finally {
            slots.release()
        }
    }

    override fun add(client: String, name: String, trackId: String): String = runBlocking(Dispatchers.Main) {
        val track = found[trackId]
        if (!active || track == null) return@runBlocking "Refais la recherche"
        val error = requests.add(client, name, track)
        if (error.isEmpty()) {
            publish()
            library.remember(listOf(track))
            loadMix(track)
            arrange()
        }
        error
    }

    override fun state(): Pair<Found?, List<Queued>> {
        val now = controller.state.value.current?.let { Found(it.id, it.title, it.artist) }
        return now to _state.value.requests.map { Queued(it.track.title, it.track.artist, it.name) }
    }
}
