package com.pulse.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pulse.app.AppContainer
import com.pulse.app.domain.Album
import com.pulse.app.domain.Artist
import com.pulse.app.domain.Playlist
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.MenuAction
import com.pulse.app.ui.components.NameDialog
import com.pulse.app.ui.components.TrackRow
import com.pulse.app.ui.components.rememberImportActions
import com.pulse.app.ui.containerViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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

private enum class LibTab(val label: String, val icon: ImageVector) {
    FAVORITES("Favoris", Icons.Rounded.FavoriteBorder),
    ALBUMS("Albums", Icons.Rounded.Album),
    ARTISTS("Artistes", Icons.Rounded.Person),
    PLAYLISTS("Playlists", Icons.Rounded.PlaylistPlay),
    LOCAL("Fichiers locaux", Icons.Rounded.FolderOpen),
    HISTORY("Historique", Icons.Rounded.History),
    DOWNLOADS("Téléchargés", Icons.Rounded.History),
    RECOGNIZED("Reconnus", Icons.Rounded.History),
}

@Composable
fun LibraryScreen(
    main: MainViewModel,
    onOpenAlbum: (Album) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    bottomPadding: Dp,
) {
    val vm = containerViewModel { LibraryViewModel(it) }
    var tabName by rememberSaveable { mutableStateOf(LibTab.FAVORITES.name) }
    val tab = LibTab.valueOf(tabName)
    val player by main.playerState.collectAsState()
    val favIds by main.favoriteIds.collectAsState()
    val importer = rememberImportActions(main)
    val favs by vm.favorites.collectAsState()
    val albums by vm.albums.collectAsState()
    val artists by vm.artists.collectAsState()
    val lists by vm.playlists.collectAsState()
    val localTracks by vm.local.collectAsState()
    val hist by vm.history.collectAsState()
    val downloads by main.offlineState.collectAsState()
    val saved by androidx.compose.runtime.produceState(emptyList<Track>(), downloads.revision) { value = main.offlineTracks() }
    val selection = com.pulse.app.ui.components.rememberSelection(tabName)
    val recognized by main.recognizedHistory.collectAsState()
    var importing by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(tab) { filter = "" }
    val words = filter.trim().lowercase().split(' ').filter { it.isNotEmpty() }
    fun List<Track>.f() = if (words.isEmpty()) this else filter { t -> val h = "${t.title} ${t.artist} ${t.album}".lowercase(); words.all { it in h } }
    fun <T> List<T>.g(text: (T) -> String) = if (words.isEmpty()) this else filter { x -> val h = text(x).lowercase(); words.all { it in h } }

    val selectable = when (tab) {
        LibTab.FAVORITES -> favs.f()
        LibTab.DOWNLOADS -> saved.f()
        LibTab.LOCAL -> localTracks.f()
        else -> emptyList()
    }
    androidx.compose.runtime.CompositionLocalProvider(
        com.pulse.app.ui.components.LocalSelection provides selection.takeIf { selectable.isNotEmpty() },
    ) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().padding(top = 12.dp)) {
            Text("Bibliothèque", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(LibTab.entries) { t ->
                    FilterChip(selected = tab == t, onClick = { tabName = t.name }, label = { Text(t.label) })
                }
            }
            androidx.compose.material3.OutlinedTextField(
                value = filter, onValueChange = { filter = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text("Filtrer ${tab.label.lowercase()}") },
                leadingIcon = { androidx.compose.material3.Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (filter.isNotEmpty()) IconButton(onClick = { filter = "" }) { androidx.compose.material3.Icon(Icons.Rounded.Close, "Effacer") } },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            )
        }

        com.pulse.app.ui.components.SelectionBar(
            selection, selectable, main,
            removeLabel = if (tab == LibTab.FAVORITES) "Retirer" else null,
            onRemove = { list -> list.forEach { main.toggleFavorite(it) } },
        )
        LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding + 16.dp)) {
            when (tab) {
                LibTab.DOWNLOADS -> downloadsSection(main, downloads, saved.f(), player.current?.id, favIds)
                LibTab.RECOGNIZED -> {
                    val list = recognized.filter { (e, _) -> words.isEmpty() || words.all { w -> "${e.title} ${e.artist} ${e.album}".lowercase().contains(w) } }
                    val playable = list.mapNotNull { it.second }
                    if (list.isEmpty()) item { EmptyState(Icons.Rounded.History, "Aucun titre reconnu", "Utilise le micro de la recherche ou la bulle pour reconnaître le titre qui passe.") }
                    else if (playable.isNotEmpty()) item { PlayAllBar(playable, main) }
                    items(list.size, key = { "r${list[it].first.at}" }) { i ->
                        val (entry, track) = list[i]
                        val whenText = java.text.SimpleDateFormat("dd/MM à HH:mm", java.util.Locale.FRANCE).format(java.util.Date(entry.at))
                        if (track != null) {
                            TrackRow(track, main, player.current?.id == track.id, track.id in favIds, reason = "Reconnu le $whenText · ${entry.artist}") { main.play(playable, playable.indexOf(track)) }
                        } else Column(
                            Modifier.fillMaxWidth().clickable { main.openShared("${entry.artist} ${entry.title}") }.padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(entry.title, style = MaterialTheme.typography.titleMedium)
                            Text("${entry.artist} · reconnu le $whenText · introuvable sur YouTube, touche pour chercher", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                LibTab.FAVORITES -> {
                    val list = favs.f()
                    if (list.isEmpty()) item {
                        EmptyState(Icons.Rounded.FavoriteBorder, if (words.isNotEmpty()) "Aucun résultat" else "Pas encore de favoris", if (words.isNotEmpty()) "Aucun favori ne correspond au filtre." else "Touchez le cœur dans le lecteur ou le menu d'un titre pour le retrouver ici.")
                    } else {
                        item { PlayAllBar(list, main) }
                        items(list, key = { it.id }) { t ->
                            TrackRow(t, main, player.current?.id == t.id, true) { main.play(list, list.indexOf(t)) }
                        }
                    }
                }
                LibTab.ALBUMS -> {
                    val list = albums.g { "${it.name} ${it.artist}" }
                    if (list.isEmpty()) item { EmptyState(Icons.Rounded.Album, "Aucun album", "Les albums apparaissent avec vos fichiers locaux et vos favoris.") }
                    items(list, key = { it.key }) { a -> CollectionRow(a.artworkUri, a.name, "${a.artist} · ${a.trackCount} titres") { onOpenAlbum(a) } }
                }
                LibTab.ARTISTS -> {
                    val list = artists.g { it.name }
                    if (list.isEmpty()) item { EmptyState(Icons.Rounded.Person, "Aucun artiste", "Importez des fichiers ou ajoutez des favoris.") }
                    items(list, key = { it.name }) { a -> CollectionRow(a.artworkUri, a.name, "${a.trackCount} titres") { onOpenArtist(a.name) } }
                }
                LibTab.PLAYLISTS -> {
                    val list = lists.g { it.name }
                    item {
                        Row(
                            Modifier.fillMaxWidth().clickable { creating = true }.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Rounded.Add, null, tint = MaterialTheme.colorScheme.primary)
                            Text("Créer une playlist", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().clickable { importing = true }.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Rounded.PlaylistPlay, null, tint = MaterialTheme.colorScheme.primary)
                            Text("Importer une playlist (Spotify, Deezer, YouTube)", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    if (list.isEmpty()) item { EmptyState(Icons.Rounded.PlaylistPlay, "Aucune playlist", "Créez votre première playlist pour y ranger vos titres.") }
                    items(list, key = { it.id }) { p -> CollectionRow(p.coverUri, p.name, "${p.trackCount} titres") { onOpenPlaylist(p.id) } }
                }
                LibTab.LOCAL -> {
                    val list = localTracks.f()
                    item {
                        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = importer.pickFiles) { Text("Importer des fichiers") }
                            OutlinedButton(onClick = importer.scanDevice) { Text("Scanner l'appareil") }
                        }
                    }
                    if (list.isEmpty()) item {
                        EmptyState(Icons.Rounded.FolderOpen, if (words.isNotEmpty()) "Aucun résultat" else "Aucun fichier local", if (words.isNotEmpty()) "Aucun titre ne correspond au filtre." else "Importez des MP3, FLAC, AAC ou OGG depuis votre téléphone.")
                    } else {
                        item { PlayAllBar(list, main) }
                        items(list, key = { it.id }) { t ->
                            TrackRow(
                                t, main, player.current?.id == t.id, t.id in favIds,
                                extraMenu = listOf(MenuAction("Retirer de la bibliothèque") { vm.removeLocal(t) }),
                            ) { main.play(list, list.indexOf(t)) }
                        }
                    }
                }
                LibTab.HISTORY -> {
                    val list = hist.f()
                    if (list.isEmpty()) item { EmptyState(Icons.Rounded.History, if (words.isNotEmpty()) "Aucun résultat" else "Historique vide", if (words.isNotEmpty()) "Aucun titre ne correspond au filtre." else "Les titres que vous écoutez apparaîtront ici.") }
                    else item { PlayAllBar(list, main) }
                    itemsIndexedKeyed(list, main, player.current?.id, favIds)
                }
            }
        }
    }
    }
    if (importing) NameDialog("Colle le lien de la playlist", "", "Importer", { importing = false }) { importing = false; main.openShared(it) }
    if (creating) NameDialog("Nouvelle playlist", "", "Créer", { creating = false }) { creating = false; vm.createPlaylist(it) }
}

private fun androidx.compose.foundation.lazy.LazyListScope.itemsIndexedKeyed(
    list: List<Track>, main: MainViewModel, currentId: String?, favIds: Set<String>,
) {
    // History may contain the same track several times: key by position.
    items(list.size, key = { "h$it" }) { i ->
        val t = list[i]
        TrackRow(t, main, currentId == t.id, t.id in favIds) { main.play(list, i) }
    }
}

@Composable
fun PlayAllBar(tracks: List<Track>, main: MainViewModel, offerDownload: Boolean = true) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { main.play(tracks, 0) }) {
            Icon(Icons.Rounded.PlayArrow, null); Text("Lire")
        }
        OutlinedButton(onClick = { main.play(tracks, 0, shuffle = true) }) {
            Icon(Icons.Rounded.Shuffle, null); Text("Aléatoire")
        }
        if (offerDownload && tracks.any { it.source != com.pulse.app.domain.SourceType.LOCAL }) {
            OutlinedButton(onClick = { main.downloadOffline(tracks) }) { Text("⤓ Tout") }
        }
    }
}
