package com.pulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pulse.app.AppContainer
import com.pulse.app.domain.Playlist
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.ConfirmDialog
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.NameDialog
import com.pulse.app.ui.components.TrackRow
import com.pulse.app.ui.containerViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Album / artist: read-only list of tracks. */
class CollectionViewModel(c: AppContainer, source: Flow<List<Track>>) : ViewModel() {
    val tracks: StateFlow<List<Track>> = source.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

class PlaylistViewModel(private val c: AppContainer, val id: Long) : ViewModel() {
    private val keep = SharingStarted.WhileSubscribed(5_000)
    val playlist: StateFlow<Playlist?> = c.playlists.playlist(id).stateIn(viewModelScope, keep, null)
    val tracks: StateFlow<List<Track>> = c.playlists.tracksOf(id).stateIn(viewModelScope, keep, emptyList())

    fun rename(name: String) { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.playlists.rename(id, name) } }
    fun delete() { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.playlists.delete(id) } }
    fun remove(t: Track) { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.playlists.removeTrack(id, t.id) } }
    fun move(from: Int, to: Int) { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.playlists.move(id, from, to) } }
}

@Composable
private fun DetailHeader(title: String, subtitle: String, cover: String?, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Column(Modifier.statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Retour") }
            Row(Modifier.weight(1f)) {}
            actions()
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(cover, 112.dp, shape = androidx.compose.foundation.shape.RoundedCornerShape(com.pulse.app.ui.theme.PulseColors.r(12).dp))
            Column {
                Text(title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun AlbumScreen(main: MainViewModel, album: String, artist: String, onBack: () -> Unit, bottomPadding: Dp) {
    val vm = containerViewModel(key = "album/$artist/$album") { CollectionViewModel(it, it.library.albumTracks(album, artist)) }
    val tracks by vm.tracks.collectAsState()
    CollectionBody(main, album, artist, tracks, onBack, bottomPadding)
}

@Composable
fun ArtistScreen(main: MainViewModel, artist: String, onBack: () -> Unit, bottomPadding: Dp, onSearchOnline: (String) -> Unit = {}) {
    val vm = containerViewModel(key = "artist/$artist") { CollectionViewModel(it, it.library.artistTracks(artist)) }
    val tracks by vm.tracks.collectAsState()
    CollectionBody(main, artist, "Artiste", tracks, onBack, bottomPadding, onSearchOnline = { onSearchOnline(artist) })
}

@Composable
private fun CollectionBody(main: MainViewModel, title: String, kind: String, tracks: List<Track>, onBack: () -> Unit, bottomPadding: Dp, onSearchOnline: (() -> Unit)? = null, headerActions: @Composable () -> Unit = {}) {
    val player by main.playerState.collectAsState()
    val favIds by main.favoriteIds.collectAsState()
    val selection = com.pulse.app.ui.components.rememberSelection(title)
    androidx.compose.runtime.CompositionLocalProvider(com.pulse.app.ui.components.LocalSelection provides selection) {
    Column(Modifier.fillMaxSize()) {
    if (selection.active) Column(Modifier.statusBarsPadding()) { com.pulse.app.ui.components.SelectionBar(selection, tracks, main) }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = bottomPadding + 16.dp)) {
        item { DetailHeader(title, "$kind · ${tracks.size} titres", tracks.firstOrNull { it.artworkUri != null }?.artworkUri, onBack) {
            headerActions()
            if (onSearchOnline != null) androidx.compose.material3.TextButton(onClick = onSearchOnline) { Text("Chercher en ligne") }
        } }
        if (tracks.isNotEmpty()) item { PlayAllBar(tracks, main) }
        itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
            TrackRow(t, main, player.current?.id == t.id, t.id in favIds) { main.play(tracks, i) }
        }
    }
    }
    }
}

@Composable
fun OnlineAlbumScreen(main: MainViewModel, onBack: () -> Unit, bottomPadding: Dp) {
    val ui by main.onlineAlbum.collectAsState()
    when (val u = ui) {
        is MainViewModel.AlbumUi.Found -> {
            val info by main.albumInfo.collectAsState()
            val favIds by main.favoriteIds.collectAsState()
            val liked = info[com.pulse.app.domain.AlbumRules.key(u.artist, u.name)]?.liked == true || (u.tracks.isNotEmpty() && u.tracks.all { it.id in favIds })
            CollectionBody(main, u.name, u.artist, u.tracks, onBack, bottomPadding, headerActions = {
                IconButton(onClick = { main.toggleAlbumLike(u.name, u.artist, u.tracks) }) {
                    Icon(
                        if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        if (liked) "Retirer l'album des favoris" else "Liker l'album",
                        tint = if (liked) com.pulse.app.ui.theme.PulseColors.Coral else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            })
        }
        else -> Column(Modifier.fillMaxSize()) {
            DetailHeader("Album", (u as? MainViewModel.AlbumUi.Loading)?.let { "Recherche de l'album de « ${it.title} »…" } ?: (u as? MainViewModel.AlbumUi.Missing)?.message.orEmpty(), null, onBack)
        }
    }
}

@Composable
fun PlaylistScreen(main: MainViewModel, id: Long, onBack: () -> Unit, bottomPadding: Dp) {
    val vm = containerViewModel(key = "playlist/$id") { PlaylistViewModel(it, id) }
    val playlist by vm.playlist.collectAsState()
    val tracks by vm.tracks.collectAsState()
    val player by main.playerState.collectAsState()
    val favIds by main.favoriteIds.collectAsState()
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    val p = playlist
    if (p == null) { // deleted (or not loaded yet)
        Column(Modifier.statusBarsPadding()) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Retour") }
        }
        return
    }

    val selection = com.pulse.app.ui.components.rememberSelection(id)
    androidx.compose.runtime.CompositionLocalProvider(com.pulse.app.ui.components.LocalSelection provides selection) {
    Column(Modifier.fillMaxSize()) {
    if (selection.active) Column(Modifier.statusBarsPadding()) {
        com.pulse.app.ui.components.SelectionBar(selection, tracks, main, removeLabel = "Retirer", onRemove = { list -> list.forEach { vm.remove(it) } })
    }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = bottomPadding + 16.dp)) {
        item {
            DetailHeader(p.name, "Playlist · ${p.trackCount} titres", p.coverUri, onBack) {
                val context = androidx.compose.ui.platform.LocalContext.current
                IconButton(onClick = { sharePlaylist(context, p.name, tracks) }, enabled = tracks.isNotEmpty()) { Icon(Icons.Rounded.Share, "Partager") }
                IconButton(onClick = { renaming = true }) { Icon(Icons.Rounded.Edit, "Renommer") }
                IconButton(onClick = { deleting = true }) { Icon(Icons.Rounded.Delete, "Supprimer") }
            }
        }
        if (tracks.isEmpty()) item {
            EmptyState(
                Icons.AutoMirrored.Rounded.QueueMusic, "Playlist vide",
                "Ajoutez des titres depuis le menu ⋮ d'un morceau ou depuis le lecteur.",
            )
        } else item { PlayAllBar(tracks, main) }
        itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    TrackRow(
                        t, main, player.current?.id == t.id, t.id in favIds,
                        extraMenu = listOf(com.pulse.app.ui.components.MenuAction("Retirer de la playlist") { vm.remove(t) }),
                    ) { main.play(tracks, i) }
                }
                Column {
                    IconButton(onClick = { vm.move(i, i - 1) }, enabled = i > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "Monter") }
                    IconButton(onClick = { vm.move(i, i + 1) }, enabled = i < tracks.lastIndex) { Icon(Icons.Rounded.KeyboardArrowDown, "Descendre") }
                }
            }
        }
    }
    }
    }
    if (renaming) NameDialog("Renommer la playlist", p.name, "Renommer", { renaming = false }) { renaming = false; vm.rename(it) }
    if (deleting) ConfirmDialog("Supprimer la playlist ?", "« ${p.name} » sera supprimée (les titres restent dans votre bibliothèque).", "Supprimer", { deleting = false }) {
        deleting = false; vm.delete(); onBack()
    }
}
