package com.pulse.app.ui.nav

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.pulse.app.domain.Track

object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val LIBRARY = "library"
    const val LIBRARY_FAVORITES = "library/favorites"
    const val LIBRARY_ALBUMS = "library/albums"
    const val LIBRARY_ARTISTS = "library/artists"
    const val LIBRARY_PLAYLISTS = "library/playlists"
    const val LIBRARY_DEVICE = "library/device?tab={tab}"
    const val LIBRARY_HISTORY = "library/history?tab={tab}"
    const val PLAYLIST = "playlist/{id}"
    const val ALBUM = "album/{artist}/{album}"
    const val ARTIST = "artist/{artist}"
    const val ONLINE_ALBUM = "onlinealbum"
    const val SETTINGS = "settings"
    const val PARTY = "party"
    const val REMOTE = "remote"

    const val DEVICE_DOWNLOADS = "downloads"
    const val DEVICE_FILES = "files"
    const val HISTORY_PLAYED = "played"
    const val HISTORY_RECOGNIZED = "recognized"

    fun device(tab: String = DEVICE_DOWNLOADS) = "library/device?tab=$tab"
    fun history(tab: String = HISTORY_PLAYED) = "library/history?tab=$tab"
    fun playlist(id: Long) = "playlist/$id"
    fun album(artist: String, album: String) = "album/${Uri.encode(artist)}/${Uri.encode(album)}"
    fun artist(name: String) = "artist/${Uri.encode(name)}"
}

enum class Tab(val route: String, val label: String) {
    HOME(Routes.HOME, "Accueil"),
    SEARCH(Routes.SEARCH, "Recherche"),
    LIBRARY(Routes.LIBRARY, "Bibliothèque");

    companion object {
        fun of(route: String?): Tab? = when {
            route == null -> null
            route == Routes.HOME -> HOME
            route == Routes.SEARCH -> SEARCH
            route == Routes.LIBRARY || route.startsWith("library/") -> LIBRARY
            else -> null
        }
    }
}

/** Every screen navigates through this interface only, so screens can be driven by a fake in tests. */
@Stable
interface PulseNavigator {
    fun openPlaylist(id: Long)
    fun openAlbum(artist: String, album: String)
    fun openArtist(name: String)
    fun openOnlineAlbumOf(track: Track)
    fun openLibrary(route: String)
    fun openSettings()
    fun openParty()
    fun openRemote()
    fun searchOnline(q: String)
    fun openPlayer(queue: Boolean = false)
    fun back()
}

/** Overlay state of the shell: the full-screen player and its queue panel sit above the tab stack, not in it. */
@Stable
class ShellState(playerOpen: Boolean = false, queueOpen: Boolean = false) {
    var playerOpen by mutableStateOf(playerOpen)
    var queueOpen by mutableStateOf(queueOpen)

    fun openPlayer(queue: Boolean = false) {
        queueOpen = queue
        playerOpen = true
    }

    fun closePlayer() {
        playerOpen = false
        queueOpen = false
    }

    companion object {
        val Saver: Saver<ShellState, List<Boolean>> = Saver(
            save = { listOf(it.playerOpen, it.queueOpen) },
            restore = { ShellState(it[0], it[1]) },
        )
    }
}

/** Height covered by the floating bottom stack (mini-player or PC bar, tab bar, navigation bar); add it to scrolling content padding. */
val LocalBottomInset = compositionLocalOf { 0.dp }
