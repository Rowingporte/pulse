package com.pulse.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track

/** Universal track cache: everything the app has played, imported or favorited. No FKs point here (REPLACE would cascade). */
@Entity(tableName = "tracks", indices = [Index("source"), Index("artist"), Index("album")])
data class TrackEntity(
    @PrimaryKey val id: String,
    val source: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUri: String?,
    val uri: String,
    val addedAt: Long,
    @ColumnInfo(defaultValue = "") val genre: String = "",
) {
    fun toTrack() = Track(id, SourceType.fromId(source), title, artist, album, durationMs, artworkUri, uri, addedAt, genre)
}

fun Track.toEntity() = TrackEntity(id, source.id, title, artist, album, durationMs, artworkUri, uri, addedAt, genre)

@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val trackId: String,
    val addedAt: Long,
    /** Sync: last change (like or unlike); an unlike keeps the row as a tombstone so it reaches the other device. */
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = addedAt,
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** Sync identity (the autoincrement id is local to a device). */
    @ColumnInfo(defaultValue = "") val uuid: String = java.util.UUID.randomUUID().toString(),
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
)

@Entity(
    tableName = "playlist_tracks",
    primaryKeys = ["playlistId", "trackId"],
    foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("trackId")],
)
data class PlaylistTrackEntity(val playlistId: Long, val trackId: String, val position: Int, val addedAt: Long)

@Entity(tableName = "history", indices = [Index("playedAt"), Index("trackId")])
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: String,
    val playedAt: Long,
    /** Implicit feedback: how long this play lasted and whether it was (almost) finished. */
    @ColumnInfo(defaultValue = "0") val listenedMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val completed: Boolean = false,
)

/** Persisted playback queue, restored after process death / reboot. */
@Entity(tableName = "queue_items")
data class QueueItemEntity(@PrimaryKey val position: Int, val trackId: String, @ColumnInfo(defaultValue = "0") val auto: Boolean = false)

data class PlaylistSummary(
    val id: Long,
    val name: String,
    val updatedAt: Long,
    val trackCount: Int,
    val coverUri: String?,
)

data class AlbumRow(val album: String, val artist: String, val artworkUri: String?, val trackCount: Int)
data class FavAlbumRow(val album: String, val artist: String, val artworkUri: String?, val trackCount: Int, val sampleTitle: String)
data class ArtistRow(val artist: String, val artworkUri: String?, val trackCount: Int)
data class ArtistPlays(val artist: String, val plays: Int)

/** Explicit taste feedback: +1 = "plus comme ça", -1 = "pas intéressé". */
@Entity(tableName = "feedback")
data class FeedbackEntity(@PrimaryKey val trackId: String, val artist: String, val value: Int, val at: Long)

/** Cached discovery results (YouTube radios) so Home loads instantly. */
@Entity(tableName = "reco_cache")
data class RecoCacheEntity(
    @PrimaryKey val trackId: String,
    val source: String, val title: String, val artist: String, val album: String, val durationMs: Long,
    val artworkUri: String?, val uri: String,
    val reason: String, val score: Double, val fetchedAt: Long,
)

/** Local track id -> matching YouTube video id (seeds for radios). */
@Entity(tableName = "yt_map")
data class YtMapEntity(@PrimaryKey val trackId: String, val videoId: String)

data class HistoryRow(
    val trackId: String, val artist: String, val genre: String,
    val playedAt: Long, val listenedMs: Long, val durationMs: Long, val completed: Boolean,
)
