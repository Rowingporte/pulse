package com.pulse.app.ui

import com.pulse.app.data.repo.LibraryRepository
import com.pulse.app.data.repo.TasteRepository
import com.pulse.app.domain.Track

/** One ♥ = one like: favourites and the +1 opinion move together, like the desktop `_match_feedback_to_favourite`. */
class FavoriteFeedback(private val library: LibraryRepository, private val taste: TasteRepository) {

    /** Toggles the favourite, aligns the opinion and returns true when the track is now a favourite. */
    suspend fun toggle(track: Track, wasFavorite: Boolean): Boolean {
        library.toggleFavorite(track)
        val liked = !wasFavorite
        align(listOf(track), liked)
        return liked
    }

    /** After tracks were liked through another path (link dialog, recognition result). */
    suspend fun liked(tracks: List<Track>) = align(tracks, true)

    /** 👎: -1, and the current track is skipped right away. */
    suspend fun dislike(track: Track, isCurrent: Boolean, skip: () -> Unit) {
        taste.setFeedback(track, -1)
        if (isCurrent) skip()
    }

    private suspend fun align(tracks: List<Track>, liked: Boolean) {
        val current = taste.feedback()
        tracks.forEach { t ->
            val target = target(liked, current[t.id] ?: 0)
            when {
                target != null -> taste.setFeedback(t, target)
                liked -> taste.notifyLiked(t)
            }
        }
    }

    companion object {
        /** New opinion to store after a ♥ change, or null when the current one already matches. */
        fun target(liked: Boolean, feedback: Int): Int? = when {
            liked && feedback <= 0 -> 1
            !liked && feedback > 0 -> 0
            else -> null
        }
    }
}
