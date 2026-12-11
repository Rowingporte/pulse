package com.pulse.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

private const val LIBRARY = "(source = 'local' OR id IN (SELECT trackId FROM favorites))"

@Dao
interface TrackDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tracks: List<TrackEntity>)

    /** Keeps the original addedAt when a track is re-imported. */
    @Transaction
    suspend fun upsertKeepingAddedAt(tracks: List<TrackEntity>) {
        upsert(tracks.map { t -> findById(t.id)?.let { t.copy(addedAt = it.addedAt) } ?: t })
    }

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun findById(id: String): TrackEntity?

    @Query("SELECT * FROM tracks")
    suspend fun all(): List<TrackEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(tracks: List<TrackEntity>)

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    suspend fun findByIds(ids: List<String>): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE source = 'local' ORDER BY title COLLATE NOCASE")
    fun observeLocal(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE source = 'local'")
    suspend fun allLocal(): List<TrackEntity>

    @Query("DELETE FROM tracks WHERE id = :id AND source = 'local'")
    suspend fun deleteLocal(id: String)

    @Query(
        "SELECT * FROM tracks WHERE source = 'local' AND (title LIKE :q ESCAPE '\\' OR artist LIKE :q ESCAPE '\\' OR album LIKE :q ESCAPE '\\') " +
            "ORDER BY title COLLATE NOCASE LIMIT 200",
    )
    suspend fun searchLocal(q: String): List<TrackEntity>

    @Query(
        "SELECT album, artist, MAX(artworkUri) AS artworkUri, COUNT(*) AS trackCount FROM tracks " +
            "WHERE $LIBRARY AND album != '' GROUP BY album, artist ORDER BY album COLLATE NOCASE",
    )
    fun observeAlbums(): Flow<List<AlbumRow>>

    @Query(
        "SELECT album, artist, MAX(artworkUri) AS artworkUri, COUNT(*) AS trackCount FROM tracks " +
            "WHERE source = 'local' AND album != '' GROUP BY album, artist ORDER BY album COLLATE NOCASE",
    )
    fun observeLocalAlbums(): Flow<List<AlbumRow>>

    @Query(
        "SELECT album, artist, MAX(artworkUri) AS artworkUri, COUNT(*) AS trackCount, MIN(title) AS sampleTitle FROM tracks " +
            "WHERE source != 'local' AND id IN (SELECT trackId FROM favorites WHERE deleted = 0) AND album != '' GROUP BY album, artist",
    )
    fun observeFavoriteAlbums(): Flow<List<FavAlbumRow>>

    @Query(
        "SELECT album, artist, MAX(artworkUri) AS artworkUri, COUNT(*) AS trackCount FROM tracks " +
            "WHERE source = 'local' AND album != '' AND (album LIKE :q ESCAPE '\\' OR artist LIKE :q ESCAPE '\\') GROUP BY album, artist LIMIT 50",
    )
    suspend fun searchLocalAlbums(q: String): List<AlbumRow>

    @Query(
        "SELECT album, artist, MAX(artworkUri) AS artworkUri, COUNT(*) AS trackCount, MIN(title) AS sampleTitle FROM tracks " +
            "WHERE source != 'local' AND id IN (SELECT trackId FROM favorites WHERE deleted = 0) AND album != '' " +
            "AND (album LIKE :q ESCAPE '\\' OR artist LIKE :q ESCAPE '\\') GROUP BY album, artist LIMIT 50",
    )
    suspend fun searchFavoriteAlbums(q: String): List<FavAlbumRow>

    @Query(
        "SELECT artist, MAX(artworkUri) AS artworkUri, COUNT(*) AS trackCount FROM tracks " +
            "WHERE $LIBRARY AND artist != '' GROUP BY artist ORDER BY artist COLLATE NOCASE",
    )
    fun observeArtists(): Flow<List<ArtistRow>>

    @Query("SELECT * FROM tracks WHERE $LIBRARY AND album = :album AND artist = :artist ORDER BY title COLLATE NOCASE")
    fun observeAlbumTracks(album: String, artist: String): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE $LIBRARY AND artist = :artist ORDER BY album COLLATE NOCASE, title COLLATE NOCASE")
    fun observeArtistTracks(artist: String): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE $LIBRARY AND artist IN (:artists) ORDER BY RANDOM() LIMIT :limit")
    suspend fun libraryByArtists(artists: List<String>, limit: Int): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE source = 'local' ORDER BY addedAt DESC LIMIT :limit")
    suspend fun newestLocal(limit: Int): List<TrackEntity>

    @Query(
        "SELECT album, artist, MAX(artworkUri) AS artworkUri, COUNT(*) AS trackCount FROM tracks " +
            "WHERE $LIBRARY AND album != '' AND (album LIKE :q ESCAPE '\\' OR artist LIKE :q ESCAPE '\\') GROUP BY album, artist LIMIT 50",
    )
    suspend fun searchAlbums(q: String): List<AlbumRow>

    @Query(
        "SELECT artist, MAX(artworkUri) AS artworkUri, COUNT(*) AS trackCount FROM tracks " +
            "WHERE $LIBRARY AND artist != '' AND artist LIKE :q ESCAPE '\\' GROUP BY artist LIMIT 50",
    )
    suspend fun searchArtists(q: String): List<ArtistRow>
}

@Dao
interface FavoriteDao {
    @Query("SELECT trackId FROM favorites WHERE deleted = 0")
    fun observeIds(): Flow<List<String>>

    @Query("SELECT t.* FROM favorites f JOIN tracks t ON t.id = f.trackId WHERE f.deleted = 0 ORDER BY f.addedAt DESC")
    fun observeTracks(): Flow<List<TrackEntity>>

    /** Insert or revive (REPLACE overwrites a tombstone). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun add(fav: FavoriteEntity)

    /** Unlike = tombstone, so the removal syncs to the other device. */
    @Query("UPDATE favorites SET deleted = 1, updatedAt = :now WHERE trackId = :trackId")
    suspend fun remove(trackId: String, now: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE trackId = :trackId AND deleted = 0)")
    suspend fun isFavorite(trackId: String): Boolean

    @Query("SELECT * FROM favorites WHERE deleted = 0")
    suspend fun all(): List<FavoriteEntity>

    // -- sync -----------------------------------------------------------------------------------------
    @Query("SELECT * FROM favorites WHERE updatedAt > :since")
    suspend fun changedSince(since: Long): List<FavoriteEntity>

    @Query("SELECT * FROM favorites WHERE trackId = :trackId")
    suspend fun raw(trackId: String): FavoriteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRaw(fav: FavoriteEntity)
}

@Dao
interface PlaylistDao {
    @Query(
        "SELECT p.id AS id, p.name AS name, p.updatedAt AS updatedAt, " +
            "(SELECT COUNT(*) FROM playlist_tracks pt WHERE pt.playlistId = p.id) AS trackCount, " +
            "(SELECT t.artworkUri FROM playlist_tracks pt JOIN tracks t ON t.id = pt.trackId " +
            "  WHERE pt.playlistId = p.id AND t.artworkUri IS NOT NULL ORDER BY pt.position LIMIT 1) AS coverUri " +
            "FROM playlists p WHERE p.deleted = 0 ORDER BY p.updatedAt DESC",
    )
    fun observeSummaries(): Flow<List<PlaylistSummary>>

    @Query("SELECT * FROM playlists WHERE id = :id")
    fun observe(id: Long): Flow<PlaylistEntity?>

    @Query(
        "SELECT t.* FROM playlist_tracks pt JOIN tracks t ON t.id = pt.trackId " +
            "WHERE pt.playlistId = :id ORDER BY pt.position",
    )
    fun observeTracks(id: Long): Flow<List<TrackEntity>>

    @Query("SELECT trackId FROM playlist_tracks WHERE playlistId = :id ORDER BY position")
    suspend fun trackIds(id: Long): List<String>

    @Insert
    suspend fun insert(p: PlaylistEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntry(e: PlaylistTrackEntity): Long

    @Query("UPDATE playlists SET name = :name, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: Long, name: String, now: Long)

    @Query("UPDATE playlists SET updatedAt = :now WHERE id = :id")
    suspend fun touch(id: Long, now: Long)

    /** Tombstone: the deletion syncs to the other device. */
    @Query("UPDATE playlists SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun softDelete(id: Long, now: Long)

    // -- sync -----------------------------------------------------------------------------------------
    @Query("SELECT * FROM playlists WHERE updatedAt > :since")
    suspend fun changedSince(since: Long): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE uuid = :uuid")
    suspend fun byUuid(uuid: String): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE name = :name AND deleted = 0 AND uuid != :uuid LIMIT 1")
    suspend fun liveTwin(name: String, uuid: String): PlaylistEntity?

    @Query("UPDATE playlists SET uuid = :uuid WHERE id = :id")
    suspend fun setUuid(id: Long, uuid: String)

    @Query("UPDATE playlists SET name = :name, updatedAt = :updatedAt, deleted = :deleted WHERE id = :id")
    suspend fun setMeta(id: Long, name: String, updatedAt: Long, deleted: Boolean)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :id")
    suspend fun clearEntries(id: Long)

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_tracks WHERE playlistId = :id")
    suspend fun nextPosition(id: Long): Int

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :id AND trackId = :trackId")
    suspend fun removeEntry(id: Long, trackId: String)

    @Query("UPDATE playlist_tracks SET position = :position WHERE playlistId = :id AND trackId = :trackId")
    suspend fun setPosition(id: Long, trackId: String, position: Int)

    @Query("SELECT * FROM playlists WHERE deleted = 0")
    suspend fun allPlaylists(): List<PlaylistEntity>

    @Query("SELECT * FROM playlist_tracks ORDER BY playlistId, position")
    suspend fun allEntries(): List<PlaylistTrackEntity>

    @Query("SELECT playlistId FROM playlist_tracks WHERE trackId = :trackId")
    fun observePlaylistsContaining(trackId: String): Flow<List<Long>>

    @Query("SELECT * FROM playlists WHERE deleted = 0 AND name LIKE :q ESCAPE '\\' ORDER BY name COLLATE NOCASE LIMIT 50")
    suspend fun search(q: String): List<PlaylistEntity>

    @Transaction
    suspend fun addTrack(playlistId: Long, trackId: String, now: Long) {
        insertEntry(PlaylistTrackEntity(playlistId, trackId, nextPosition(playlistId), now))
        touch(playlistId, now)
    }

    /** Removes the entry and re-packs positions so they stay contiguous. */
    @Transaction
    suspend fun removeTrack(playlistId: Long, trackId: String, now: Long) {
        removeEntry(playlistId, trackId)
        repack(playlistId)
        touch(playlistId, now)
    }

    @Transaction
    suspend fun move(playlistId: Long, from: Int, to: Int, now: Long) {
        val ids = trackIds(playlistId).toMutableList()
        if (from !in ids.indices || to !in ids.indices || from == to) return
        ids.add(to, ids.removeAt(from))
        ids.forEachIndexed { i, id -> setPosition(playlistId, id, i) }
        touch(playlistId, now)
    }

    private suspend fun repack(playlistId: Long) {
        trackIds(playlistId).forEachIndexed { i, id -> setPosition(playlistId, id, i) }
    }
}

@Dao
interface HistoryDao {
    @Insert
    suspend fun insert(h: HistoryEntity)

    /** Latest play events (duplicates kept) — the "historique" list. */
    @Query("SELECT t.* FROM history h JOIN tracks t ON t.id = h.trackId ORDER BY h.playedAt DESC, h.id DESC LIMIT :limit")
    fun observeEvents(limit: Int): Flow<List<TrackEntity>>

    /** Distinct recently played tracks. */
    @Query(
        "SELECT t.* FROM tracks t JOIN (SELECT trackId, MAX(playedAt) AS m FROM history GROUP BY trackId) h " +
            "ON h.trackId = t.id ORDER BY h.m DESC LIMIT :limit",
    )
    fun observeRecentDistinct(limit: Int): Flow<List<TrackEntity>>

    @Query(
        "SELECT t.artist AS artist, COUNT(*) AS plays FROM history h JOIN tracks t ON t.id = h.trackId " +
            "WHERE t.artist != '' GROUP BY t.artist ORDER BY plays DESC LIMIT :limit",
    )
    suspend fun topArtists(limit: Int): List<ArtistPlays>

    @Query("DELETE FROM history")
    suspend fun clear()

    @Insert
    suspend fun insertReturningId(h: HistoryEntity): Long

    @Query("UPDATE history SET listenedMs = :listenedMs, completed = :completed WHERE id = :id")
    suspend fun finish(id: Long, listenedMs: Long, completed: Boolean)

    @Query(
        "SELECT h.trackId AS trackId, t.artist AS artist, t.genre AS genre, h.playedAt AS playedAt, h.listenedMs AS listenedMs, " +
            "t.durationMs AS durationMs, h.completed AS completed FROM history h JOIN tracks t ON t.id = h.trackId " +
            "WHERE h.playedAt >= :since ORDER BY h.playedAt",
    )
    suspend fun rows(since: Long): List<HistoryRow>

    @Query("SELECT trackId FROM history ORDER BY playedAt DESC, id DESC LIMIT :n")
    suspend fun recentIds(n: Int): List<String>

    @Query("SELECT * FROM history ORDER BY playedAt DESC LIMIT :n")
    suspend fun latest(n: Int): List<HistoryEntity>

    @Query("SELECT * FROM history WHERE playedAt >= :since ORDER BY playedAt")
    suspend fun playedSince(since: Long): List<HistoryEntity>

    @Query("SELECT * FROM history WHERE trackId = :trackId AND ABS(playedAt - :at) < 1000 LIMIT 1")
    suspend fun near(trackId: String, at: Long): HistoryEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM history WHERE trackId = :trackId AND playedAt = :playedAt)")
    suspend fun exists(trackId: String, playedAt: Long): Boolean
}

@Dao
interface TasteDao {
    /** Live opinions only: value 0 is a tombstone (the removal syncs). */
    @Query("SELECT * FROM feedback WHERE value != 0")
    suspend fun feedback(): List<FeedbackEntity>

    @Query("SELECT * FROM feedback WHERE at > :since")
    suspend fun feedbackChangedSince(since: Long): List<FeedbackEntity>

    @Query("SELECT * FROM feedback WHERE trackId = :id")
    suspend fun feedbackRaw(id: String): FeedbackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setFeedback(f: FeedbackEntity)

    @Query("DELETE FROM feedback WHERE trackId = :id")
    suspend fun clearFeedback(id: String)

    @Query("SELECT trackId FROM favorites WHERE deleted = 0")
    suspend fun favoriteIds(): List<String>

    @Query("SELECT t.* FROM playlist_tracks pt JOIN tracks t ON t.id = pt.trackId JOIN playlists p ON p.id = pt.playlistId WHERE p.deleted = 0")
    suspend fun playlistMembers(): List<TrackEntity>

    /** Tracks favorited or 👍'd since [since]. */
    @Query(
        "SELECT * FROM tracks WHERE id IN (SELECT trackId FROM favorites WHERE deleted = 0 AND addedAt >= :since " +
            "UNION SELECT trackId FROM feedback WHERE value > 0 AND at >= :since)",
    )
    suspend fun recentLikes(since: Long): List<TrackEntity>

    @Query("SELECT videoId FROM yt_map WHERE trackId = :id")
    suspend fun ytId(id: String): String?

    // -- re-linking placeholders to newly imported files: every reference moves to the new id ----------
    @Query("UPDATE OR IGNORE favorites SET trackId = :newId WHERE trackId = :old")
    suspend fun moveFavorites(old: String, newId: String)
    @Query("DELETE FROM favorites WHERE trackId = :old")
    suspend fun dropFavorites(old: String)
    @Query("UPDATE OR IGNORE playlist_tracks SET trackId = :newId WHERE trackId = :old")
    suspend fun movePlaylistEntries(old: String, newId: String)
    @Query("DELETE FROM playlist_tracks WHERE trackId = :old")
    suspend fun dropPlaylistEntries(old: String)
    @Query("UPDATE history SET trackId = :newId WHERE trackId = :old")
    suspend fun moveHistory(old: String, newId: String)
    @Query("UPDATE OR IGNORE feedback SET trackId = :newId WHERE trackId = :old")
    suspend fun moveFeedback(old: String, newId: String)
    @Query("DELETE FROM feedback WHERE trackId = :old")
    suspend fun dropFeedback(old: String)
    @Query("UPDATE queue_items SET trackId = :newId WHERE trackId = :old")
    suspend fun moveQueue(old: String, newId: String)
    @Query("UPDATE OR IGNORE yt_map SET trackId = :newId WHERE trackId = :old")
    suspend fun moveYtMap(old: String, newId: String)
    @Query("DELETE FROM yt_map WHERE trackId = :old")
    suspend fun dropYtMap(old: String)
    @Query("DELETE FROM tracks WHERE id = :old")
    suspend fun dropTrack(old: String)

    @Transaction
    suspend fun relink(old: String, newId: String) {
        moveFavorites(old, newId); dropFavorites(old)
        movePlaylistEntries(old, newId); dropPlaylistEntries(old)
        moveHistory(old, newId)
        moveFeedback(old, newId); dropFeedback(old)
        moveQueue(old, newId)
        moveYtMap(old, newId); dropYtMap(old)
        dropTrack(old)
    }

    @Query("SELECT videoId FROM yt_map WHERE trackId = :id")
    fun ytIdBlocking(id: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setYtId(m: YtMapEntity)

    @Query("SELECT * FROM reco_cache ORDER BY score DESC")
    suspend fun discoveries(): List<RecoCacheEntity>

    @Query("DELETE FROM reco_cache")
    suspend fun clearDiscoveries()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDiscoveries(items: List<RecoCacheEntity>)

    @Transaction
    suspend fun replaceDiscoveries(items: List<RecoCacheEntity>) {
        clearDiscoveries()
        insertDiscoveries(items)
    }
}

@Dao
interface QueueDao {
    @Query("SELECT t.* FROM queue_items q JOIN tracks t ON t.id = q.trackId ORDER BY q.position")
    suspend fun tracks(): List<TrackEntity>

    @Query("DELETE FROM queue_items")
    suspend fun clear()

    @Insert
    suspend fun insertAll(items: List<QueueItemEntity>)

    @Query("SELECT trackId FROM queue_items WHERE auto = 1")
    suspend fun autoIds(): List<String>

    /** [autoIds]: queue entries generated by the infinite radio (stay replaceable after a restart). */
    @Transaction
    suspend fun replace(trackIds: List<String>, autoIds: Set<String> = emptySet()) {
        clear()
        insertAll(trackIds.mapIndexed { i, id -> QueueItemEntity(i, id, id in autoIds) })
    }
}
