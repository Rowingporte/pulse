package com.pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.pulse.app.AppContainer
import com.pulse.app.domain.Album
import com.pulse.app.domain.Artist
import com.pulse.app.domain.Playlist
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.HeaderTint
import com.pulse.app.ui.components.LocalTrackActions
import com.pulse.app.ui.components.ScreenHeader
import com.pulse.app.ui.components.SectionHeader
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.nav.Routes
import com.pulse.app.ui.theme.LocalCoverColors
import com.pulse.app.ui.theme.PulseColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(private val c: AppContainer) : ViewModel() {
    private val keep = SharingStarted.WhileSubscribed(5_000)
    val favorites: StateFlow<List<Track>> = c.library.favoriteTracks.stateIn(viewModelScope, keep, emptyList())
    val albums: StateFlow<List<Album>> = c.library.albums.stateIn(viewModelScope, keep, emptyList())
    val artists: StateFlow<List<Artist>> = c.library.artists.stateIn(viewModelScope, keep, emptyList())
    val playlists: StateFlow<List<Playlist>> = c.playlists.playlists.stateIn(viewModelScope, keep, emptyList())
    val local: StateFlow<List<Track>> = c.library.localTracks.stateIn(viewModelScope, keep, emptyList())
    val history: StateFlow<List<Track>> = c.library.historyEvents().stateIn(viewModelScope, keep, emptyList())

    fun createPlaylist(name: String) { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.playlists.create(name) } }
    fun removeLocal(t: Track) { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.library.removeLocal(t.id) } }
}

/** Root rows of the Bibliothèque (D5), each opening its sub-screen route. */
enum class LibraryEntry(val label: String, val icon: ImageVector, val route: String) {
    PLAYLISTS("Playlists", Icons.AutoMirrored.Rounded.QueueMusic, Routes.LIBRARY_PLAYLISTS),
    ALBUMS("Albums", Icons.Rounded.Album, Routes.LIBRARY_ALBUMS),
    ARTISTS("Artistes", Icons.Rounded.Person, Routes.LIBRARY_ARTISTS),
    FAVORITES("Favoris", Icons.Rounded.Favorite, Routes.LIBRARY_FAVORITES),
    DEVICE("Sur cet appareil", Icons.Rounded.PhoneAndroid, Routes.device()),
    HISTORY("Historique", Icons.Rounded.History, Routes.history()),
}

const val RECENT_COUNT = 6

@Composable
fun LibraryScreen(main: MainViewModel, nav: PulseNavigator) {
    val vm = containerViewModel { LibraryViewModel(it) }
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val pairing by main.pairing.collectAsStateWithLifecycle()
    val recent = remember(favorites) { favorites.take(RECENT_COUNT) }
    LibraryContent(
        recent = recent,
        paired = pairing != null,
        nav = nav,
        onPlayRecent = { i -> main.play(recent, i, from = "Ajoutés récemment") },
    )
}

@Composable
fun LibraryContent(recent: List<Track>, paired: Boolean, nav: PulseNavigator, onPlayRecent: (Int) -> Unit) {
    val bottom = LocalBottomInset.current
    Box(Modifier.fillMaxSize()) {
        HeaderTint()
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom + 16.dp)) {
            item(key = "header") { ScreenHeader("Bibliothèque", nav, paired) }
            items(LibraryEntry.entries, key = { it.name }) { entry -> LibraryEntryRow(entry) { nav.openLibrary(entry.route) } }
            if (recent.isNotEmpty()) {
                item(key = "recent-title") { SectionHeader("Ajoutés récemment", Modifier.padding(top = 14.dp, start = 4.dp)) }
                val rows = recent.chunked(2)
                items(rows.size, key = { "recent-$it" }) { r ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        rows[r].forEachIndexed { j, t ->
                            GridCard(t.artworkUri, t.title, t.artist, Modifier.weight(1f)) { onPlayRecent(r * 2 + j) }
                        }
                        if (rows[r].size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryEntryRow(entry: LibraryEntry, onClick: () -> Unit) {
    val accent = LocalCoverColors.current.accent
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(start = 20.dp)) {
        Row(Modifier.height(50.dp).padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(entry.icon, null, tint = accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Text(entry.label, fontSize = 17.sp, color = Color.White, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Color.White.copy(alpha = 0.35f))
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
    }
}

/** Square cover with title and subtitle; fills its share of a 2-column grid. */
@Composable
fun GridCard(artwork: String?, title: String, subtitle: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)) {
        Artwork(artwork, null, Modifier.fillMaxWidth().aspectRatio(1f), shape = RoundedCornerShape(10.dp))
        Text(
            title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            color = Color.White, modifier = Modifier.padding(top = 6.dp),
        )
        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Apple-style « Lire » / « Aléatoire » buttons of list headers (A63); « ⤓ Tout » for non-local tracks when [offerDownload]. */
@Composable
fun PlayAllBar(tracks: List<Track>, onPlay: (shuffle: Boolean) -> Unit, offerDownload: Boolean = true) {
    val actions = LocalTrackActions.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HeaderButton("Lire", Icons.Rounded.PlayArrow, Modifier.weight(1f)) { onPlay(false) }
        HeaderButton("Aléatoire", Icons.Rounded.Shuffle, Modifier.weight(1f)) { onPlay(true) }
        if (offerDownload && tracks.any { it.source != SourceType.LOCAL }) {
            Box(
                Modifier.height(46.dp).clip(RoundedCornerShape(12.dp)).background(PulseColors.SurfaceHigh)
                    .clickable(role = Role.Button) { actions.download(tracks) }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text("⤓ Tout", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        }
    }
}

@Composable
fun HeaderButton(label: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val accent = LocalCoverColors.current.accent
    Row(
        modifier.height(46.dp).clip(RoundedCornerShape(12.dp)).background(PulseColors.SurfaceHigh)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Id of the playing track only, so lists do not recompose on every player state change (§3.5). */
@Composable
fun rememberCurrentId(main: MainViewModel): String? {
    val flow = remember(main) { main.playerState.map { it.current?.id }.distinctUntilChanged() }
    val id by flow.collectAsStateWithLifecycle(main.playerState.value.current?.id)
    return id
}

/** Multi-word filter (A53): every lower-case word must appear in [text]. */
fun filterWords(query: String): List<String> = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }

fun matchesWords(words: List<String>, text: String): Boolean {
    if (words.isEmpty()) return true
    val haystack = text.lowercase()
    return words.all { it in haystack }
}

fun List<Track>.filterTracks(words: List<String>): List<Track> =
    if (words.isEmpty()) this else filter { matchesWords(words, "${it.title} ${it.artist} ${it.album}") }
