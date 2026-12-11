package com.pulse.app.data.repo

import com.pulse.app.core.ErrorKind
import com.pulse.app.core.Resource
import com.pulse.app.core.SourceException
import com.pulse.app.core.toSourceException
import com.pulse.app.data.db.FavoriteEntity
import com.pulse.app.data.db.HistoryEntity
import com.pulse.app.data.db.PulseDatabase
import com.pulse.app.data.db.PlaylistEntity
import com.pulse.app.data.db.toEntity
import com.pulse.app.data.source.MusicSource
import com.pulse.app.domain.Album
import com.pulse.app.domain.Artist
import com.pulse.app.domain.Playlist
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Escapes LIKE wildcards (ESCAPE '\') and wraps for a contains-search. */
fun likePattern(q: String): String =
    "%" + q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

class LibraryRepository(
    private val db: PulseDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    albumInfo: Flow<Map<String, com.pulse.app.domain.AlbumInfo>> = kotlinx.coroutines.flow.flowOf(emptyMap()),
    /** Called after a change worth syncing (like/unlike); the sync manager debounces it. */
    private val onChange: () -> Unit = {},
) {
    private val tracks = db.tracks()
    private val favorites = db.favorites()
    private val history = db.history()

    val localTracks: Flow<List<Track>> = tracks.observeLocal().map { l -> l.map { it.toTrack() } }
    val favoriteTracks: Flow<List<Track>> = favorites.observeTracks().map { l -> l.map { it.toTrack() } }
    val favoriteIds: Flow<Set<String>> = favorites.observeIds().map { it.toSet() }
    /** Local albums, plus albums of the favourites that were liked whole, are complete, or are single releases. */
    val albums: Flow<List<Album>> = kotlinx.coroutines.flow.combine(tracks.observeLocalAlbums(), tracks.observeFavoriteAlbums(), albumInfo) { local, fav, info ->
        val shown = fav.filter { com.pulse.app.domain.AlbumRules.shownInFavorites(it.trackCount, it.album, it.sampleTitle, info[com.pulse.app.domain.AlbumRules.key(it.artist, it.album)]) }
            .map { Album(it.album, it.artist, it.artworkUri, it.trackCount) }
        (local.map { Album(it.album, it.artist, it.artworkUri, it.trackCount) } + shown)
            .distinctBy { it.key }.sortedBy { it.name.lowercase() }
    }
    val artists: Flow<List<Artist>> = tracks.observeArtists().map { l -> l.map { Artist(it.artist, it.artworkUri, it.trackCount) } }
    fun recentTracks(limit: Int = 20): Flow<List<Track>> = history.observeRecentDistinct(limit).map { l -> l.map { it.toTrack() } }
    fun historyEvents(limit: Int = 200): Flow<List<Track>> = history.observeEvents(limit).map { l -> l.map { it.toTrack() } }
    fun albumTracks(album: String, artist: String): Flow<List<Track>> =
        tracks.observeAlbumTracks(album, artist).map { l -> l.map { it.toTrack() } }
    fun artistTracks(artist: String): Flow<List<Track>> = tracks.observeArtistTracks(artist).map { l -> l.map { it.toTrack() } }

    /** Persists track metadata so favorites / playlists / queue can reference remote tracks. */
    suspend fun remember(list: List<Track>) {
        if (list.isNotEmpty()) tracks.upsertKeepingAddedAt(list.map { it.toEntity() })
    }

    /** Likes or unlikes several tracks at once (an album). */
    suspend fun setFavorites(list: List<Track>, on: Boolean) {
        if (on) remember(list)
        val now = clock()
        list.forEach { t ->
            val liked = favorites.isFavorite(t.id)
            if (on && !liked) favorites.add(FavoriteEntity(t.id, now, now))
            if (!on && liked) favorites.remove(t.id, now)
        }
        onChange()
    }

    suspend fun toggleFavorite(track: Track) {
        if (favorites.isFavorite(track.id)) favorites.remove(track.id, clock())
        else {
            remember(listOf(track))
            val now = clock()
            favorites.add(FavoriteEntity(track.id, now, now))
        }
        onChange()
    }

    suspend fun localTracksNow(): List<Track> = tracks.allLocal().map { it.toTrack() }

    suspend fun removeLocal(trackId: String) = tracks.deleteLocal(trackId)
    suspend fun recordPlay(trackId: String): Long = history.insertReturningId(HistoryEntity(trackId = trackId, playedAt = clock()))
    suspend fun finishPlay(historyId: Long, listenedMs: Long, completed: Boolean) = history.finish(historyId, listenedMs, completed)
    suspend fun clearHistory() = history.clear()

    /** Local-history based suggestions: tracks by your most played artists, excluding what you just heard. */
    suspend fun recommendations(limit: Int = 12): List<Track> {
        val top = history.topArtists(5).map { it.artist }
        val recent = history.observeRecentDistinctOnce(10)
        val candidates = if (top.isEmpty()) tracks.newestLocal(limit * 2).map { it.toTrack() }
        else tracks.libraryByArtists(top, limit * 3).map { it.toTrack() }
        return Recommendations.pick(candidates, recent.toSet(), limit)
    }

    private suspend fun com.pulse.app.data.db.HistoryDao.observeRecentDistinctOnce(n: Int): List<String> =
        observeRecentDistinct(n).first().map { it.id }
}

object Recommendations {
    fun pick(candidates: List<Track>, excludeIds: Set<String>, limit: Int): List<Track> =
        candidates.filter { it.id !in excludeIds }.distinctBy { it.id }.take(limit)
}

class PlaylistRepository(
    private val db: PulseDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onChange: () -> Unit = {},
) {
    private val dao = db.playlists()
    private val tracks = db.tracks()

    val playlists: Flow<List<Playlist>> = dao.observeSummaries().map { l ->
        l.map { Playlist(it.id, it.name, it.trackCount, it.coverUri, it.updatedAt) }
    }
    fun playlist(id: Long): Flow<Playlist?> = playlists.map { l -> l.firstOrNull { it.id == id } }
    fun tracksOf(id: Long): Flow<List<Track>> = dao.observeTracks(id).map { l -> l.map { it.toTrack() } }
    fun playlistsContaining(trackId: String): Flow<Set<Long>> = dao.observePlaylistsContaining(trackId).map { it.toSet() }

    suspend fun create(name: String): Long {
        val now = clock()
        return dao.insert(PlaylistEntity(name = name.trim().ifBlank { "Nouvelle playlist" }, createdAt = now, updatedAt = now)).also { onChange() }
    }

    suspend fun rename(id: Long, name: String) {
        if (name.isNotBlank()) dao.rename(id, name.trim(), clock())
        onChange()
    }

    suspend fun delete(id: Long) { dao.softDelete(id, clock()); onChange() }

    suspend fun addTrack(playlistId: Long, track: Track) {
        tracks.upsertKeepingAddedAt(listOf(track.toEntity()))
        dao.addTrack(playlistId, track.id, clock())
        onChange()
    }

    suspend fun removeTrack(playlistId: Long, trackId: String) { dao.removeTrack(playlistId, trackId, clock()); onChange() }
    suspend fun move(playlistId: Long, from: Int, to: Int) { dao.move(playlistId, from, to, clock()); onChange() }

    suspend fun search(query: String): List<Playlist> {
        val found = dao.search(likePattern(query))
        val all = playlists.first()
        return found.mapNotNull { f -> all.firstOrNull { it.id == f.id } }
    }
}

class SearchRepository(
    private val db: PulseDatabase,
    private val remoteSources: List<MusicSource>,
    private val albumInfoNow: suspend () -> Map<String, com.pulse.app.domain.AlbumInfo> = { emptyMap() },
) {
    private val tracks = db.tracks()

    suspend fun searchLocalTracks(q: String): List<Track> = tracks.searchLocal(likePattern(q)).map { it.toTrack() }
    suspend fun searchAlbums(q: String): List<Album> {
        val info = albumInfoNow()
        val pattern = likePattern(q)
        val shown = tracks.searchFavoriteAlbums(pattern)
            .filter { com.pulse.app.domain.AlbumRules.shownInFavorites(it.trackCount, it.album, it.sampleTitle, info[com.pulse.app.domain.AlbumRules.key(it.artist, it.album)]) }
            .map { Album(it.album, it.artist, it.artworkUri, it.trackCount) }
        return (tracks.searchLocalAlbums(pattern).map { Album(it.album, it.artist, it.artworkUri, it.trackCount) } + shown).distinctBy { it.key }.take(50)
    }
    suspend fun searchArtists(q: String): List<Artist> =
        tracks.searchArtists(likePattern(q)).map { Artist(it.artist, it.artworkUri, it.trackCount) }

    fun hasRemote(): Boolean = remoteSources.isNotEmpty()

    /** Every remote source: YouTube first, Bandcamp after. A source that fails only counts as an error when nothing at all was found. */
    suspend fun searchRemoteAll(q: String): Resource<List<Track>> {
        val link = q.trim().startsWith("http")
        val ordered = remoteSources.filter { it.searchable }.filter { !link || it.type != SourceType.YOUTUBE }
        val results = ordered.map { src -> src to searchRemote(q, src.type) }
        val ok = results.mapNotNull { (_, r) -> (r as? Resource.Success)?.data }
        if (ok.isEmpty()) return results.firstNotNullOfOrNull { (_, r) -> r as? Resource.Failure } ?: Resource.Success(emptyList())
        val seen = HashSet<String>()
        return Resource.Success(ok.flatten().filter { seen.add(it.id) })
    }

    /** Remote search; a failing source yields a [Resource.Failure] instead of crashing the UI. */
    suspend fun searchRemote(q: String, type: SourceType = SourceType.YOUTUBE): Resource<List<Track>> {
        val source = remoteSources.firstOrNull { it.type == type }
            ?: return Resource.Failure(ErrorKind.UNAVAILABLE, "Source indisponible")
        return try {
            Resource.Success(source.search(q.trim()))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            val ex = t as? SourceException ?: t.toSourceException()
            Resource.Failure(ex.kind, ex.message)
        }
    }
}
