package com.pulse.app.ui.screens

import com.pulse.app.ui.components.tracksLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.pulse.app.AppContainer
import com.pulse.app.domain.AlbumRules
import com.pulse.app.domain.Playlist
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.ConfirmDialog
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.LocalSelection
import com.pulse.app.ui.components.MenuAction
import com.pulse.app.ui.components.MenuItems
import com.pulse.app.ui.components.NameDialog
import com.pulse.app.ui.components.SelectionBar
import com.pulse.app.ui.components.ShazamButton
import com.pulse.app.ui.components.TrackListSkeleton
import com.pulse.app.ui.components.TrackRow
import com.pulse.app.ui.components.rememberReorderState
import com.pulse.app.ui.components.rememberSelection
import com.pulse.app.ui.components.reorderHandle
import com.pulse.app.ui.components.reorderItem
import com.pulse.app.ui.components.sharePlaylist
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.screens.library.PlayTracks
import com.pulse.app.ui.theme.PulseColors
import com.pulse.app.ui.theme.rememberCoverLook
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

/** Large-cover header (A64): ← · actions · Shazam, centred cover tinted by its own colours, title, subtitle. */
@Composable
private fun DetailHeader(title: String, subtitle: String, cover: String?, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    val look = rememberCoverLook(cover)
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(look.colors.bgTop, Color.Transparent)))
            .statusBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Retour", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            actions()
            ShazamButton(compact = true)
        }
        Artwork(cover, 220.dp, Modifier.padding(top = 8.dp), shape = RoundedCornerShape(12.dp))
        Text(
            title, style = MaterialTheme.typography.headlineMedium, color = Color.White, maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp),
        )
        Text(
            subtitle, style = MaterialTheme.typography.titleMedium, color = look.colors.accent, maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun AlbumScreen(main: MainViewModel, nav: PulseNavigator, artist: String, album: String) {
    val vm = containerViewModel(key = "album/$artist/$album") { CollectionViewModel(it, it.library.albumTracks(album, artist)) }
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val favIds by main.favoriteIds.collectAsStateWithLifecycle()
    CollectionContent(
        title = album, subtitle = "$artist · ${tracksLabel(tracks.size)}", tracks = tracks,
        currentId = rememberCurrentId(main), favIds = favIds,
        onPlay = { list, i, shuffle -> main.play(list, i, shuffle, from = album) }, onBack = nav::back,
    )
}

@Composable
fun ArtistScreen(main: MainViewModel, nav: PulseNavigator, artist: String) {
    val vm = containerViewModel(key = "artist/$artist") { CollectionViewModel(it, it.library.artistTracks(artist)) }
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val favIds by main.favoriteIds.collectAsStateWithLifecycle()
    CollectionContent(
        title = artist, subtitle = "Artiste · ${tracksLabel(tracks.size)}", tracks = tracks,
        currentId = rememberCurrentId(main), favIds = favIds,
        onPlay = { list, i, shuffle -> main.play(list, i, shuffle, from = artist) }, onBack = nav::back,
        headerActions = { TextButton(onClick = { nav.searchOnline(artist) }) { Text("Chercher en ligne") } },
    )
}

/** Album, artist and online album body: header, « Lire » / « Aléatoire », rows, multi-select (A62). */
@Composable
fun CollectionContent(
    title: String,
    subtitle: String,
    tracks: List<Track>,
    currentId: String?,
    favIds: Set<String>,
    onPlay: PlayTracks,
    onBack: () -> Unit,
    cover: String? = tracks.firstOrNull { it.artworkUri != null }?.artworkUri,
    headerActions: @Composable RowScope.() -> Unit = {},
) {
    val selection = rememberSelection(title)
    CompositionLocalProvider(LocalSelection provides selection) {
        Column(Modifier.fillMaxSize()) {
            if (selection.active) Column(Modifier.statusBarsPadding()) { SelectionBar(selection, tracks) }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = LocalBottomInset.current + 16.dp)) {
                item(key = "header") { DetailHeader(title, subtitle, cover, onBack, headerActions) }
                if (tracks.isNotEmpty()) item(key = "play") { PlayAllBar(tracks, { shuffle -> onPlay(tracks, 0, shuffle) }) }
                itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
                    TrackRow(t, currentId == t.id, t.id in favIds) { onPlay(tracks, i, false) }
                }
            }
        }
    }
}

@Composable
fun OnlineAlbumScreen(main: MainViewModel, nav: PulseNavigator) {
    val ui by main.onlineAlbum.collectAsStateWithLifecycle()
    val info by main.albumInfo.collectAsStateWithLifecycle()
    val favIds by main.favoriteIds.collectAsStateWithLifecycle()
    val found = ui as? MainViewModel.AlbumUi.Found
    val liked = found != null && (
        info[AlbumRules.key(found.artist, found.name)]?.liked == true || (found.tracks.isNotEmpty() && found.tracks.all { it.id in favIds })
        )
    OnlineAlbumContent(
        ui = ui, liked = liked, currentId = rememberCurrentId(main), favIds = favIds,
        onPlay = { list, i, shuffle -> main.play(list, i, shuffle, from = found?.name) },
        onToggleLike = { a -> main.toggleAlbumLike(a.name, a.artist, a.tracks) },
        onBack = nav::back,
    )
}

/** Album found from the player title (A66): loading and missing states, then the list with the album ♥. */
@Composable
fun OnlineAlbumContent(
    ui: MainViewModel.AlbumUi?,
    liked: Boolean,
    currentId: String?,
    favIds: Set<String>,
    onPlay: PlayTracks,
    onToggleLike: (MainViewModel.AlbumUi.Found) -> Unit,
    onBack: () -> Unit,
) {
    when (ui) {
        is MainViewModel.AlbumUi.Found -> CollectionContent(
            title = ui.name, subtitle = "${ui.artist} · ${tracksLabel(ui.tracks.size)}", tracks = ui.tracks,
            currentId = currentId, favIds = favIds, onPlay = onPlay, onBack = onBack,
            cover = ui.cover ?: ui.tracks.firstOrNull { it.artworkUri != null }?.artworkUri,
            headerActions = {
                IconButton(onClick = { onToggleLike(ui) }) {
                    Icon(
                        if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        if (liked) "Retirer l'album des favoris" else "Liker l'album",
                        tint = if (liked) PulseColors.Coral else Color.White,
                    )
                }
            },
        )
        is MainViewModel.AlbumUi.Loading -> Column(Modifier.fillMaxSize()) {
            DetailHeader("Album", "Recherche de l'album de « ${ui.title} »…", null, onBack)
            TrackListSkeleton(modifier = Modifier.padding(top = 16.dp))
        }
        is MainViewModel.AlbumUi.Missing -> Column(Modifier.fillMaxSize()) { DetailHeader("Album", ui.message, null, onBack) }
        null -> Column(Modifier.fillMaxSize()) { DetailHeader("Album", "", null, onBack) }
    }
}

@Composable
fun PlaylistScreen(main: MainViewModel, nav: PulseNavigator, id: Long) {
    val vm = containerViewModel(key = "playlist/$id") { PlaylistViewModel(it, id) }
    val playlist by vm.playlist.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val favIds by main.favoriteIds.collectAsStateWithLifecycle()
    val context = LocalContext.current
    PlaylistContent(
        playlist = playlist, tracks = tracks, currentId = rememberCurrentId(main), favIds = favIds,
        onPlay = { list, i, shuffle -> main.play(list, i, shuffle, from = playlist?.name) },
        onBack = nav::back,
        onShare = { p -> sharePlaylist(context, p.name, tracks) },
        onRename = vm::rename,
        onDelete = vm::delete,
        onRemove = { list -> list.forEach(vm::remove) },
        onMove = vm::move,
    )
}

/** Playlist (A67): Partager / Renommer / Supprimer, drag ≡ to reorder (one [onMove] on drop), « Retirer ». */
@Composable
fun PlaylistContent(
    playlist: Playlist?,
    tracks: List<Track>,
    currentId: String?,
    favIds: Set<String>,
    onPlay: PlayTracks,
    onBack: () -> Unit,
    onShare: (Playlist) -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onRemove: (List<Track>) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
) {
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val p = playlist
    if (p == null) {
        Box(Modifier.statusBarsPadding()) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Retour", tint = Color.White) }
        }
        return
    }
    val selection = rememberSelection(p.id)
    val listState = rememberLazyListState()
    val reorder = rememberReorderState(listState, tracks.size, onMove)
    CompositionLocalProvider(LocalSelection provides selection) {
        Column(Modifier.fillMaxSize()) {
            if (selection.active) Column(Modifier.statusBarsPadding()) {
                SelectionBar(selection, tracks, removeLabel = "Retirer", onRemove = onRemove)
            }
            LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(bottom = LocalBottomInset.current + 16.dp)) {
                item(key = "header") {
                    DetailHeader(p.name, "Playlist · ${tracksLabel(p.trackCount)}", p.coverUri ?: tracks.firstOrNull { it.artworkUri != null }?.artworkUri, onBack) {
                        IconButton(onClick = { onShare(p) }, enabled = tracks.isNotEmpty()) { Icon(Icons.Rounded.Share, "Partager", tint = Color.White) }
                        IconButton(onClick = { renaming = true }) { Icon(Icons.Rounded.Edit, "Renommer", tint = Color.White) }
                        IconButton(onClick = { deleting = true }) { Icon(Icons.Rounded.Delete, "Supprimer", tint = Color.White) }
                    }
                }
                if (tracks.isEmpty()) item(key = "empty") {
                    EmptyState(Icons.AutoMirrored.Rounded.QueueMusic, "Playlist vide", "Ajoutez des titres depuis le menu ⋮ d'un morceau ou depuis le lecteur.")
                } else item(key = "play") { PlayAllBar(tracks, { shuffle -> onPlay(tracks, 0, shuffle) }) }
                itemsIndexed(tracks, key = { _, t -> t.id }) { i, t ->
                    val dragging = reorder.draggingKey == t.id
                    val extra = remember(t) { MenuItems(MenuAction("Retirer") { onRemove(listOf(t)) }) }
                    Row(
                        Modifier.reorderItem(reorder, t.id).background(if (dragging) PulseColors.SurfaceHigh else Color.Transparent),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrackRow(t, currentId == t.id, t.id in favIds, Modifier.weight(1f), extraMenu = extra) { onPlay(tracks, i, false) }
                        Box(
                            Modifier.padding(end = 4.dp).size(44.dp).reorderHandle(reorder, t.id, i, tracks.indices),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.DragHandle, "Déplacer", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }
    if (renaming) NameDialog("Renommer la playlist", p.name, "Renommer", { renaming = false }) { renaming = false; onRename(it) }
    if (deleting) ConfirmDialog("Supprimer la playlist ?", "« ${p.name} » sera supprimée (les titres restent dans votre bibliothèque).", "Supprimer", { deleting = false }) {
        deleting = false
        onDelete()
        onBack()
    }
}
