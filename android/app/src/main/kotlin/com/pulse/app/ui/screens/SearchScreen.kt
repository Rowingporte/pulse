package com.pulse.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pulse.app.AppContainer
import com.pulse.app.core.Resource
import com.pulse.app.domain.Album
import com.pulse.app.domain.Artist
import com.pulse.app.domain.Playlist
import com.pulse.app.domain.SearchKind
import com.pulse.app.domain.SearchScope
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.ErrorState
import com.pulse.app.ui.components.SectionHeader
import com.pulse.app.ui.components.TrackListSkeleton
import com.pulse.app.ui.components.TrackRow
import com.pulse.app.ui.containerViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

data class LocalResults(
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
) {
    val isEmpty get() = tracks.isEmpty() && albums.isEmpty() && artists.isEmpty() && playlists.isEmpty()
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class SearchViewModel(private val c: AppContainer) : ViewModel() {
    val query = MutableStateFlow("")
    val scope = MutableStateFlow(SearchScope.ALL)
    val kind = MutableStateFlow(SearchKind.TRACKS)
    private val retry = MutableStateFlow(0)

    /** Instant: straight from Room on every keystroke (lightly debounced to avoid query storms). */
    val local: StateFlow<LocalResults> = query.debounce(120).distinctUntilChanged().mapLatest { q ->
        if (q.isBlank()) LocalResults()
        else LocalResults(
            c.search.searchLocalTracks(q), c.search.searchAlbums(q), c.search.searchArtists(q), c.playlists.search(q),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LocalResults())

    /** Network: debounced harder, cancelled by newer input. */
    val remote: StateFlow<Resource<List<Track>>> = combine(
        query.debounce(500).distinctUntilChanged(), scope, kind, c.settings.youtubeEnabled, retry,
    ) { q, s, k, enabled, r -> (if (q.trim().length >= 2 && s != SearchScope.LOCAL && k == SearchKind.TRACKS && enabled) q else null) to r }
        // Same query + same retry counter = same search: never restart it on unrelated upstream emissions.
        .distinctUntilChanged()
        .flatMapLatest { (q, _) ->
            if (q == null) flow { emit(Resource.Idle) }
            else flow {
                emit(Resource.Loading)
                val res = c.search.searchRemoteAll(q)
                emit(
                    if (res is Resource.Success && c.settings.smartNow().preferLocal) {
                        // Same song already in the library: the local file wins, the duplicate is hidden.
                        val idx = com.pulse.app.domain.reco.LocalIndex(c.library.localTracksNow())
                        Resource.Success(res.data.filter { idx.find(it) == null })
                    } else res,
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Resource.Idle)

    fun retry() { retry.value++ }
}

@Composable
fun SearchScreen(
    main: MainViewModel,
    onOpenAlbum: (Album) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    bottomPadding: Dp,
) {
    val vm = containerViewModel { SearchViewModel(it) }
    val query by vm.query.collectAsState()
    val scope by vm.scope.collectAsState()
    val kind by vm.kind.collectAsState()
    val local by vm.local.collectAsState()
    val remote by vm.remote.collectAsState()
    val youtubeEnabled by main.youtubeEnabled.collectAsState()
    val player by main.playerState.collectAsState()
    val favIds by main.favoriteIds.collectAsState()

    androidx.compose.runtime.LaunchedEffect(Unit) {   // artist tap elsewhere → "search online" prefilled
        main.searchRequest.collect { q ->
            if (q != null) { vm.query.value = q; vm.scope.value = SearchScope.ALL; vm.kind.value = SearchKind.TRACKS; main.searchRequest.value = null }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("Recherche", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(bottom = 12.dp))
            OutlinedTextField(
                value = query, onValueChange = { vm.query.value = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Titres, artistes, albums, playlists") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Rounded.Close, "Effacer") }
                    else com.pulse.app.ui.components.RecognizeButton(main)
                },
                shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.retry() }),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                items(SearchScope.entries.filter { it != SearchScope.YOUTUBE || youtubeEnabled }) { s ->
                    FilterChip(selected = scope == s, onClick = { vm.scope.value = s }, label = { Text(s.label) })
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SearchKind.entries) { k ->
                    FilterChip(selected = kind == k, onClick = { vm.kind.value = k }, label = { Text(k.label) })
                }
            }
        }

        if (query.isBlank()) {
            EmptyState(
                Icons.Rounded.Search, "Que voulez-vous écouter ?",
                "Cherchez dans vos fichiers locaux et dans le catalogue YouTube.",
            )
            return@Column
        }

        val showLocal = scope != SearchScope.YOUTUBE
        val showRemote = scope != SearchScope.LOCAL && kind == SearchKind.TRACKS && youtubeEnabled
        val localTracks = if (showLocal && kind == SearchKind.TRACKS) local.tracks else emptyList()

        LazyColumn(contentPadding = PaddingValues(bottom = bottomPadding + 16.dp)) {
            if (showLocal) when (kind) {
                SearchKind.TRACKS -> {
                    if (localTracks.isNotEmpty()) item { SectionHeader("Sur l'appareil") }
                    items(localTracks, key = { "l-" + it.id }) { t ->
                        TrackRow(t, main, player.current?.id == t.id, t.id in favIds, quickActions = true) { main.playSearchResult(t, localTracks, localTracks.indexOf(t)) }
                    }
                }
                SearchKind.ALBUMS -> items(local.albums, key = { "a-" + it.key }) { a ->
                    CollectionRow(a.artworkUri, a.name, "${a.artist} · ${a.trackCount} titres") { onOpenAlbum(a) }
                }
                SearchKind.ARTISTS -> items(local.artists, key = { "r-" + it.name }) { a ->
                    CollectionRow(a.artworkUri, a.name, "${a.trackCount} titres") { onOpenArtist(a.name) }
                }
                SearchKind.PLAYLISTS -> items(local.playlists, key = { "p-" + it.id }) { p ->
                    CollectionRow(p.coverUri, p.name, "${p.trackCount} titres") { onOpenPlaylist(p.id) }
                }
            }

            if (showRemote) {
                item { SectionHeader("En ligne") }
                when (val r = remote) {
                    Resource.Idle -> Unit
                    Resource.Loading -> item { TrackListSkeleton() }
                    is Resource.Failure -> item { ErrorState(r.message, onRetry = vm::retry) }
                    is Resource.Success -> {
                        if (r.data.isEmpty()) item {
                            Text("Aucun résultat YouTube", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(r.data, key = { "y-" + it.id }) { t ->
                            TrackRow(t, main, player.current?.id == t.id, t.id in favIds, quickActions = true) { main.playSearchResult(t, r.data, r.data.indexOf(t)) }
                        }
                    }
                }
            }

            val nothingLocal = when (kind) {
                SearchKind.TRACKS -> local.tracks.isEmpty()
                SearchKind.ALBUMS -> local.albums.isEmpty()
                SearchKind.ARTISTS -> local.artists.isEmpty()
                SearchKind.PLAYLISTS -> local.playlists.isEmpty()
            }
            val remoteDone = !showRemote || (remote is Resource.Success && (remote as Resource.Success).data.isEmpty())
            if ((!showLocal || nothingLocal) && remoteDone) {
                item {
                    EmptyState(
                        Icons.Rounded.SearchOff, "Aucun résultat",
                        if (kind != SearchKind.TRACKS) "Albums, artistes et playlists sont cherchés dans votre bibliothèque."
                        else "Essayez une autre orthographe ou un autre filtre.",
                    )
                }
            }
        }
    }
}

@Composable
fun CollectionRow(artwork: String?, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().androidxClickable(onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        com.pulse.app.ui.components.Artwork(artwork, 56.dp)
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, style = MaterialTheme.typography.titleMedium, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(subtitle, maxLines = 1, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

private fun Modifier.androidxClickable(onClick: () -> Unit): Modifier = this.then(Modifier.clickable(onClick = onClick))
