package com.pulse.app.playback

import android.content.Context
import android.net.ConnectivityManager
import android.os.PowerManager
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import com.pulse.app.core.Plog
import com.pulse.app.data.prefs.SettingsStore
import com.pulse.app.data.repo.LibraryRepository
import com.pulse.app.data.repo.RecoInputs
import com.pulse.app.data.repo.TasteEvent
import com.pulse.app.data.repo.TasteRepository
import com.pulse.app.data.source.YouTubeSource
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import com.pulse.app.domain.reco.Autoplay
import com.pulse.app.domain.reco.Dedupe
import com.pulse.app.domain.reco.LocalIndex
import com.pulse.app.domain.reco.Reco
import com.pulse.app.domain.reco.QueueHygiene
import com.pulse.app.domain.reco.RadioPlanner
import com.pulse.app.domain.reco.Reco.Rec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** How much network the radio may use right now: protects battery and mobile data. */
enum class NetBudget(val seeds: Int) { NONE(0), LITE(1), FULL(3) }

/**
 * Infinite radio, running inside the playback service (so it works with the screen off).
 *
 * Quality: scoring uses long-term taste + the session's mood + what you actually play after the current artist
 * + a cooldown on recently heard artists + exploration, then SAMPLES the batch (softmax) so it keeps moving.
 * Hygiene: generated tracks that already played are dropped, the generated tail is capped, and it is
 * re-planned every few plays / minutes with different seeds, so the queue never just piles up.
 * Energy: nothing runs while paused; one short fetch per refill; battery saver / metered data → cached radios and
 * library only; radio results are cached for hours; the taste profile is cached for a minute.
 */
class AutoRadio(
    private val context: Context,
    private val scope: CoroutineScope,
    private val player: ExoPlayer,
    private val taste: TasteRepository,
    private val library: LibraryRepository,
    private val settings: SettingsStore,
    private val youtube: YouTubeSource,
    private val smart: () -> SettingsStore.Smart,
    /** Status messages for the UI (snackbar), e.g. "∞ Radio : 8 titres ajoutés". */
    private val _messages: MutableSharedFlow<String>,
    /** "Nouvelle suite" also empties the not-yet-queued rest of a long played list. */
    private val clearBacklog: () -> Unit = {},
    private val rng: Random = Random.Default,
    private val partyActive: () -> Boolean = { false },
    private val partyReshuffle: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : Player.Listener, ListenListener {

    private var radioJob: Job? = null
    private var pendingSeeds: List<Track>? = null
    private var skipsInARow = 0
    private var playsSinceReplan = 0
    private var lastReplanAt = clock()
    private val planner = RadioPlanner(rng, clock)
    private val radioCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Track>>>()  // videoId -> (fetchedAt, tracks)
    @Volatile private var inputsCache: Pair<Long, RecoInputs>? = null

    fun attach() {
        player.addListener(this)
        scope.launch { planner.importState(settings.radioState()) }
        scope.launch { taste.events.collect { inputsCache = null; onTaste(it) } }
    }

    fun detach() { player.removeListener(this) }

    private val enabled get() = !partyActive() && smart().autoplay && player.repeatMode == Player.REPEAT_MODE_OFF

    // -- triggers ------------------------------------------------------------------------------------
    private val playedIds = LinkedHashSet<String>()
    private var lastItemId: String? = null

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        lastItemId?.let { playedIds += it; while (playedIds.size > 300) playedIds.remove(playedIds.first()) }
        lastItemId = mediaItem?.mediaId
        trimQueue(); checkLow()
    }
    override fun onTimelineChanged(timeline: Timeline, reason: Int) = checkLow()
    override fun onRepeatModeChanged(repeatMode: Int) = checkLow()

    override fun onPlaybackStateChanged(state: Int) {
        // End of queue while it should not stop: refill right now with an instant library batch.
        if (state == Player.STATE_ENDED && enabled && player.mediaItemCount > 0) {
            val oldCount = player.mediaItemCount
            scope.launch {
                val batch = plan(emptyList())
                if (batch.isNotEmpty()) {
                    append(batch, "∞ Radio : suite d'après ton goût du moment")
                    player.seekTo(oldCount, 0L)
                    player.prepare()
                    player.play()
                }
            }
        }
    }

    override fun onSkipped(track: Track) {
        playsSinceReplan++
        skipsInARow++
        if (skipsInARow >= 2) {
            skipsInARow = 0
            scope.launch { refreshUpcoming(null, "∞ Radio : tu zappes — j'ajuste la suite") }
        }
    }

    override fun onCompleted(track: Track) { skipsInARow = 0; playsSinceReplan++ }

    /** Headset/notification "next" with nothing queued: generate instantly, then skip (never a dead button). */
    suspend fun ensureNext(): Boolean {
        if (player.hasNextMediaItem()) return true
        if (!enabled || player.mediaItemCount == 0) return false
        val batch = plan(emptyList())
        if (batch.isEmpty()) return false
        append(batch, "∞ Radio : suite d'après ton goût du moment")
        return player.hasNextMediaItem()
    }

    private fun remaining(): Int {
        val tl = player.currentTimeline
        if (tl.isEmpty) return 0
        var n = 0
        var i = tl.getNextWindowIndex(player.currentMediaItemIndex, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
        while (i != C.INDEX_UNSET) { n++; i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled) }
        return n
    }

    private fun checkLow() {
        if (!enabled || player.mediaItemCount == 0) return
        val stale = playsSinceReplan >= REPLAN_AFTER_PLAYS || clock() - lastReplanAt >= REPLAN_AFTER_MS
        if (stale && hasUpcomingAuto()) {  // periodic flush: renew what has not played yet, with fresh seeds
            if (radioJob?.isActive != true) scope.launch { refreshUpcoming(null, "∞ Radio : je renouvelle la suite") }
            return
        }
        if (remaining() > Autoplay.LOW_WATER) return
        if (radioJob?.isActive == true) return
        scope.launch { startRadio(seeds(null), urgent = remaining() == 0) }
    }

    private suspend fun onTaste(e: TasteEvent) {
        when (e) {
            TasteEvent.Reshuffle -> reshuffleUpcoming()
            is TasteEvent.Liked -> refreshUpcoming(e.track, "∞ Radio : j'ajuste la suite d'après ton like")
            is TasteEvent.Disliked -> {
                val cur = player.currentMediaItem
                refreshUpcoming(null, "∞ Radio : noté, j'évite ce genre de titres")
                if (cur?.mediaId == e.track.id && player.hasNextMediaItem()) player.seekToNextMediaItem()
            }
        }
    }

    /**
     * "Nouvelle suite": the generated upcoming tracks are replaced by a genuinely different list — what was just
     * thrown away is excluded for a while, other seeds are used and sampling is looser (more exploration).
     */
    suspend fun reshuffleUpcoming() {
        if (partyActive()) { partyReshuffle(); return }
        if (player.mediaItemCount == 0) return
        if (!smart().autoplay) { _messages.tryEmit("Active la radio ∞ (Réglages) pour générer une nouvelle suite"); return }
        // flush EVERYTHING that has not played yet (list tail, backlog, generated), not only radio tracks
        val removed = upcomingIndices().map { player.getMediaItemAt(it).toTrack() }
        upcomingIndices().sortedDescending().forEach { player.removeMediaItem(it) }
        clearBacklog()
        planner.noteDiscarded(removed)   // what was just thrown away must not come straight back
        playsSinceReplan = 0; lastReplanAt = clock(); inputsCache = null
        val batch = plan(radioFromCache(), temperature = RESHUFFLE_TEMPERATURE)
        if (batch.isNotEmpty()) append(batch, "🔄 Nouvelle suite : ${batch.size} titres") else _messages.tryEmit("🔄 Nouvelle suite : recherche…")
        startRadio(seeds(null), urgent = false, reshuffle = true)
    }

    /** A like/dislike/skip streak (or the periodic flush): drop generated-but-unplayed tracks and re-plan. */
    suspend fun refreshUpcoming(liked: Track?, reason: String) {
        if (!enabled || player.mediaItemCount == 0) return
        playsSinceReplan = 0; lastReplanAt = clock()
        val removed = removeUpcomingAuto()
        val batch = plan(radioFromCache())
        if (batch.isNotEmpty()) append(batch, reason) else if (removed > 0) _messages.tryEmit("∞ Radio : recherche de nouveaux titres…")
        Plog.d("radio refresh: removed $removed upcoming, planned ${batch.size} (${reason.take(30)})")
        startRadio(seeds(liked), urgent = false)
    }

    // -- queue hygiene ---------------------------------------------------------------------------------
    private fun hasUpcomingAuto() = upcomingIndices().any { player.getMediaItemAt(it).isAuto() }

    private fun upcomingIndices(): List<Int> {
        val tl = player.currentTimeline
        val out = ArrayList<Int>()
        var i = tl.getNextWindowIndex(player.currentMediaItemIndex, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
        while (i != C.INDEX_UNSET) { out += i; i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled) }
        return out
    }

    private fun removeUpcomingAuto(): Int {
        val drop = upcomingIndices().filter { player.getMediaItemAt(it).isAuto() }
        drop.sortedDescending().forEach { player.removeMediaItem(it) }  // descending: indices stay valid
        return drop.size
    }

    /**
     * Keeps the queue from only ever growing: generated tracks that already played are removed (keeping the last
     * few for "previous"), and the generated tail is capped. The user's own tracks are never touched.
     */
    private fun trimQueue() {
        if (player.mediaItemCount == 0) return
        val cur = player.currentMediaItemIndex
        val ids = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val playedIdx = if (!player.shuffleModeEnabled) (0 until cur).toList()
        else ids.indices.filter { it != cur && ids[it] in playedIds }          // shuffle: position says nothing, use what really played
        val played = playedIdx.map { QueueHygiene.Entry(it, player.getMediaItemAt(it).isAuto()) }
        val upcoming = upcomingIndices().map { QueueHygiene.Entry(it, player.getMediaItemAt(it).isAuto()) }
        val drop = QueueHygiene.toRemove(played, upcoming, player.mediaItemCount, KEEP_BEHIND, UPCOMING_CAP, MAX_QUEUE)
        drop.sortedDescending().forEach { player.removeMediaItem(it) }
        Plog.d("queue: ${player.mediaItemCount} items (${(0 until player.mediaItemCount).count { player.getMediaItemAt(it).isAuto() }} generated), removed ${drop.size}")
    }

    // -- planning -----------------------------------------------------------------------------------------
    private fun current(): Track? = player.currentMediaItem?.toTrack()

    private suspend fun inputs(): RecoInputs {
        inputsCache?.takeIf { clock() - it.first < PROFILE_TTL_MS }?.let { return it.second }
        return withContext(Dispatchers.Default) { taste.inputs() }.also { inputsCache = clock() to it }
    }

    /** Library picks (+ [radio] candidates), scored with long-term taste, session mood, continuity and drift, then sampled. */
    private suspend fun plan(radio: List<Rec>, temperature: Double = TEMPERATURE): List<Rec> {
        // Player is main-thread only: snapshot it here, then compute elsewhere.
        val queued = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toTrack() }
        val cur = current()
        return withContext(Dispatchers.Default) {
            val now = clock()
            val inp = inputs()
            val rows = taste.historyRows(now - Autoplay.SESSION_WINDOW_MS)
            val boost = Autoplay.sessionBoost(rows, taste.recentLikes(now - Autoplay.SESSION_WINDOW_MS), cur)
            val ctx = Reco.Context(cur, rows.takeLast(10).map { it.artist })
            val lib = Reco.scoreLibrary(inp.profile, inp.library, now, rng, boost, ctx)
            val recent = taste.recentIds(100).toSet()
            val recentTracks = taste.allTracks().filter { it.id in recent }
            val novelty = smart().novelty
            val known = if (novelty == 0) emptySet() else taste.favoriteIdsNow() + inp.profile.plays.keys
            val freshRadio = if (novelty == 0) radio else radio.filter { it.track.id !in known }.takeIf { it.size >= Autoplay.BATCH } ?: radio
            val rescored = freshRadio.map { r ->
                val a = inp.profile.artist[r.track.artist] ?: 0.0
                val cool = ctx.recentArtists.count { it == r.track.artist }
                r.copy(score = r.score + (if (a > 0) 0.8 else 0.0) + (boost[r.track.artist] ?: 0.0) - 0.9 * minOf(cool, 3))
            }
            planner.planBatch(lib, rescored, queued, recentTracks, temperature = temperature, radioShare = NOVELTY_SHARE[novelty.coerceIn(0, 2)])
        }
    }

    private fun radioFromCache(): List<Rec> {
        val now = clock()
        return radioCache.values.filter { now - it.first < RADIO_TTL }.flatMap { (_, tracks) -> tracks.map { Rec(it, 1.0, "Radio") } }
    }

    /**
     * Varied seeds: what you just liked / the current track first, then a random walk through what you finished lately and
     * your favourite artists' tracks — never the same seed twice within hours (RadioPlanner), so batches come from different corners.
     */
    private suspend fun seeds(liked: Track?, k: Int = 3): List<Track> {
        val must = ArrayList<Track>()
        liked?.let { must += it }
        current()?.let { c -> if (must.none { it.id == c.id }) must += c }
        val since = clock() - Autoplay.SESSION_WINDOW_MS
        withContext(Dispatchers.Default) { taste.recentLikes(since) }.firstOrNull()?.let { t -> if (must.none { it.id == t.id }) must += t }
        val pool = withContext(Dispatchers.Default) {
            val done = taste.completedSince(clock() - 14 * 86_400_000L)
            val inp = inputs()
            val top = inp.profile.topArtists(15).flatMap { a -> inp.library.filter { it.artist == a }.shuffled(rng).take(2) }
            (done + top).distinctBy { it.id }
        }
        return planner.pickSeeds(must.take(2), pool, k)
    }

    // -- network budget (battery / data) ------------------------------------------------------------------------
    private fun budget(urgent: Boolean): NetBudget {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val metered = cm.isActiveNetworkMetered
        val saver = pm.isPowerSaveMode
        return when {
            cm.activeNetwork == null -> NetBudget.NONE
            (saver || metered) && !urgent -> NetBudget.NONE      // cached radios + library only
            saver || metered -> NetBudget.LITE                   // queue nearly empty: one seed, nothing more
            else -> NetBudget.FULL
        }
    }

    private suspend fun startRadio(seeds: List<Track>, urgent: Boolean, reshuffle: Boolean = false) {
        if (seeds.isEmpty()) return
        if (radioJob?.isActive == true) { pendingSeeds = seeds; return }  // a newer signal must not be lost
        val budget = budget(urgent)
        val now = clock()
        // reuse fresh cached radios instead of hitting the network again
        val todo = ArrayList<Track>()
        for (t in seeds.take(maxOf(budget.seeds, 0))) {
            val vid = if (t.source == SourceType.YOUTUBE) t.id.removePrefix("yt:") else taste.ytId(t.id)
            if (!(vid != null && radioCache[vid]?.let { now - it.first < RADIO_TTL } == true)) todo += t
        }
        if (todo.isEmpty()) { fillFromCache(if (reshuffle) RESHUFFLE_TEMPERATURE else TEMPERATURE); return }
        radioJob = scope.launch {
            val fetched = withContext(Dispatchers.IO) { fetchRadios(todo) }
            fetched.forEach { (vid, tracks) -> radioCache[vid] = clock() to tracks }
            pendingSeeds?.let { p -> pendingSeeds = null; launch { startRadio(p, urgent = false) } }
            fillFromCache(if (reshuffle) RESHUFFLE_TEMPERATURE else TEMPERATURE)
        }
    }

    private suspend fun fillFromCache(temperature: Double = TEMPERATURE) {
        if (!enabled || player.mediaItemCount == 0 || remaining() > Autoplay.LOW_WATER + Autoplay.BATCH) return
        val batch = plan(radioFromCache(), temperature)
        if (batch.isNotEmpty()) append(batch, "∞ Radio : ${batch.size} titres ajoutés d'après ton goût du moment")
    }

    /** Blocking network work. One failing seed never kills the radio. */
    private suspend fun fetchRadios(seeds: List<Track>): Map<String, List<Track>> {
        val out = LinkedHashMap<String, List<Track>>()
        val now = clock()
        for (t in seeds) {
            val vid = runCatching {
                if (t.source == SourceType.YOUTUBE) t.id.removePrefix("yt:")
                else taste.ytId(t.id) ?: youtube.findVideoId(t.artist, t.title)?.also { taste.rememberYtId(t.id, it) }
            }.getOrNull() ?: continue
            if (vid in out) continue
            radioCache[vid]?.takeIf { now - it.first < RADIO_TTL }?.let { out[vid] = it.second; return@let }
            if (vid !in out) runCatching { youtube.radio(vid) }.onSuccess { out[vid] = it }.onFailure { Plog.w("radio fetch failed", it) }
        }
        return out
    }

    private suspend fun append(batch: List<Rec>, message: String) {
        if (partyActive()) return
        var tracks = batch.map { it.track }
        if (smart().preferLocal) tracks = LocalIndex(library.localTracksNow()).substitute(tracks).first
        val have = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
        val fresh = tracks.filter { it.id !in have }
        if (fresh.isEmpty()) return
        library.remember(fresh)
        player.addMediaItems(fresh.map { it.toMediaItem(auto = true) })
        lastReplanAt = clock()
        trimQueue()
        scope.launch { settings.setRadioState(planner.exportState()) }  // the suggestion memory survives restarts
        _messages.tryEmit(message)
    }

    companion object {
        private const val RADIO_TTL = 2 * 3600_000L       // long enough to save requests, short enough that the pool is not stale
        private const val PROFILE_TTL_MS = 60_000L
        private const val TEMPERATURE = 0.45
        private val NOVELTY_SHARE = doubleArrayOf(0.35, 0.6, 0.85)
        private const val RESHUFFLE_TEMPERATURE = 0.9
        private const val UPCOMING_CAP = 12
        private const val KEEP_BEHIND = 5
        private const val MAX_QUEUE = 30
        private const val REPLAN_AFTER_PLAYS = 8
        private const val REPLAN_AFTER_MS = 25 * 60_000L
    }
}
