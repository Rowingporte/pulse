package com.pulse.app.data.repo

import com.pulse.app.core.Plog
import com.pulse.app.data.db.FeedbackEntity
import com.pulse.app.data.db.PulseDatabase
import com.pulse.app.data.db.RecoCacheEntity
import com.pulse.app.data.db.YtMapEntity
import com.pulse.app.data.db.toEntity
import com.pulse.app.data.source.YouTubeSource
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import com.pulse.app.domain.reco.Reco
import com.pulse.app.domain.reco.Reco.Profile
import com.pulse.app.domain.reco.Reco.Rec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext

/** Taste signals that must reach the playback service immediately (it re-plans the radio queue). */
sealed interface TasteEvent {
    data class Liked(val track: Track) : TasteEvent
    data class Disliked(val track: Track) : TasteEvent
    /** "Nouvelle suite": throw away the generated upcoming tracks and build a different list. */
    data object Reshuffle : TasteEvent
}

data class RecoInputs(val profile: Profile, val library: List<Track>)

class TasteRepository(
    private val db: PulseDatabase,
    private val youtube: YouTubeSource,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onChange: () -> Unit = {},
) {
    private val dao = db.taste()
    private val _events = MutableSharedFlow<TasteEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<TasteEvent> = _events.asSharedFlow()

    suspend fun inputs(): RecoInputs {
        val every = db.tracks().all().map { it.toTrack() }
        val favs = dao.favoriteIds().toSet()
        val byId = every.associateBy { it.id }
        val library = every.filter { it.source == SourceType.LOCAL || it.id in favs }
        val feedback = dao.feedback().associate { it.trackId to (it.artist to it.value) }
        val profile = Reco.buildProfile(db.history().rows(0), favs, byId, dao.playlistMembers().map { it.toTrack() }, feedback, clock())
        return RecoInputs(profile, library)
    }

    suspend fun feedback(): Map<String, Int> = dao.feedback().associate { it.trackId to it.value }

    /** value: 1 = plus comme ça, -1 = pas intéressé, 0 = retirer l'avis. */
    suspend fun setFeedback(track: Track, value: Int) {
        db.tracks().upsertKeepingAddedAt(listOf(track.toEntity()))
        // value 0 is stored as a tombstone (not deleted) so that removing an opinion syncs too
        dao.setFeedback(FeedbackEntity(track.id, track.artist, value, clock()))
        if (value > 0) _events.tryEmit(TasteEvent.Liked(track)) else if (value < 0) _events.tryEmit(TasteEvent.Disliked(track))
        onChange()
    }

    fun requestReshuffle() { _events.tryEmit(TasteEvent.Reshuffle) }

    /** Called when a track is favorited (♥): same immediate effect as a 👍. */
    fun notifyLiked(track: Track) { _events.tryEmit(TasteEvent.Liked(track)) }

    suspend fun recentLikes(since: Long): List<Track> = dao.recentLikes(since).map { it.toTrack() }
    suspend fun historyRows(since: Long) = db.history().rows(since)
    suspend fun recentIds(n: Int) = db.history().recentIds(n)

    /** Tracks you finished (or listened to long) in the last [days]: the pool radio seeds are drawn from. */
    suspend fun completedSince(sinceMs: Long): List<Track> {
        val ids = db.history().rows(sinceMs).filter { it.completed || it.listenedMs >= 90_000 }.map { it.trackId }.distinct()
        val byId = db.tracks().findByIds(ids.takeLast(400)).associateBy { it.id }
        return ids.mapNotNull { byId[it]?.toTrack() }
    }
    suspend fun ytId(trackId: String) = dao.ytId(trackId)
    suspend fun rememberYtId(trackId: String, videoId: String) = dao.setYtId(YtMapEntity(trackId, videoId))
    suspend fun allTracks(): List<Track> = db.tracks().all().map { it.toTrack() }

    // -- discovery (YouTube radios seeded by taste), cached 12 h ---------------------------------
    suspend fun cachedDiscoveries(): Pair<List<Rec>, Long> {
        val rows = dao.discoveries()
        val fb = feedback()
        val recs = rows.filter { fb[it.trackId]?.let { v -> v > 0 } ?: true }.map {
            Rec(Track(it.trackId, SourceType.fromId(it.source), it.title, it.artist, it.album, it.durationMs, it.artworkUri, it.uri), it.score, it.reason)
        }
        return recs to (rows.firstOrNull()?.fetchedAt ?: 0L)
    }

    suspend fun favoriteIdsNow(): Set<String> = dao.favoriteIds().toSet()

    /** Network + CPU heavy: runs on IO. Returns how many discoveries were stored. */
    suspend fun refreshDiscoveries(force: Boolean = false): Int = withContext(Dispatchers.IO) {
        val (_, fetched) = cachedDiscoveries()
        if (!force && clock() - fetched < 3 * 3600_000L) return@withContext 0
        val (profile, library) = inputs()
        if (profile.totalPlays < 8) return@withContext 0
        val known = dao.favoriteIds().toSet() + profile.plays.keys
        val newIds = HashMap<String, String>()
        val recs = Reco.discover(
            profile, library, known,
            findId = { t ->
                if (t.source == SourceType.YOUTUBE) t.id.removePrefix("yt:")
                else dao.ytIdBlocking(t.id) ?: runCatching { youtube.findVideoId(t.artist, t.title) }.getOrNull()?.also { newIds[t.id] = it }
            },
            radio = { vid -> runCatching { youtube.radio(vid) }.getOrElse { Plog.w("radio failed", it); emptyList() } },
        )
        newIds.forEach { (tid, vid) -> dao.setYtId(YtMapEntity(tid, vid)) }
        val now = clock()
        dao.replaceDiscoveries(recs.take(60).map {
            RecoCacheEntity(it.track.id, it.track.source.id, it.track.title, it.track.artist, it.track.album, it.track.durationMs, it.track.artworkUri, it.track.uri, it.reason, it.score, now)
        })
        recs.size
    }
}
