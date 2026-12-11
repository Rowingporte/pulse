package com.pulse.app.domain

/** What Pulse knows about an album beyond the tracks in favourites: its track count and whether it was liked as a whole. */
data class AlbumInfo(val total: Int, val liked: Boolean)

object AlbumRules {
    fun key(artist: String, album: String) = "$artist\u0000$album"

    /** A remote title is an album of its own only when it is the whole album: a single or an EP of one track. */
    fun looksLikeSingle(album: String, title: String): Boolean {
        fun norm(s: String) = s.lowercase().replace(Regex("[(\\[]?\\s*(single|ep)\\s*[)\\]]?"), "").filter { it.isLetterOrDigit() }
        val a = album.lowercase()
        return norm(album) == norm(title) || Regex("[-(\\[]\\s*(single|ep)\\s*[)\\]]?$").containsMatchIn(a) && norm(album).startsWith(norm(title))
    }

    /** Whether the favourites list shows this album: liked as a whole, every track of it liked, or a one-track release. */
    fun shownInFavorites(favoriteCount: Int, album: String, sampleTitle: String, info: AlbumInfo?): Boolean = when {
        favoriteCount <= 0 -> false
        info?.liked == true -> true
        info != null && info.total > 0 -> favoriteCount >= info.total
        else -> favoriteCount == 1 && looksLikeSingle(album, sampleTitle)
    }
}
