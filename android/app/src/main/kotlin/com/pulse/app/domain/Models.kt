package com.pulse.app.domain

import java.security.MessageDigest

enum class SourceType(val id: String, val label: String) {
    LOCAL("local", "Local"),
    YOUTUBE("youtube", "YouTube"),
    BANDCAMP("bandcamp", "Bandcamp"),
    SOUNDCLOUD("soundcloud", "SoundCloud"),
    AUDIUS("audius", "Audius");

    companion object {
        fun fromId(id: String): SourceType = entries.firstOrNull { it.id == id } ?: LOCAL
    }
}

/**
 * A playable item. [uri] is either a content:// URI (local) or a canonical web URL (remote sources,
 * resolved to a real audio stream only at playback time so no expiring link is ever persisted).
 */
data class Track(
    val id: String,
    val source: SourceType,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUri: String?,
    val uri: String,
    val addedAt: Long = 0L,
    val genre: String = "",
) {
    companion object {
        fun localId(uri: String): String = "local:" + sha1(uri).take(20)
        fun youtubeId(videoId: String): String = "yt:$videoId"
        private fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

data class Album(val name: String, val artist: String, val artworkUri: String?, val trackCount: Int) {
    val key: String get() = "$artist\u0000$name"
}

data class Artist(val name: String, val artworkUri: String?, val trackCount: Int)

data class Playlist(
    val id: Long,
    val name: String,
    val trackCount: Int,
    val coverUri: String?,
    val updatedAt: Long,
)

enum class SearchScope(val label: String) { ALL("Tout"), LOCAL("Local"), YOUTUBE("YouTube") }
enum class SearchKind(val label: String) { TRACKS("Titres"), ALBUMS("Albums"), ARTISTS("Artistes"), PLAYLISTS("Playlists") }
