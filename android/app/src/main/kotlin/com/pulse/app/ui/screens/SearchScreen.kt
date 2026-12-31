package com.pulse.app.ui.screens

import com.pulse.app.ui.components.tracksLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.pulse.app.ui.components.ChipRow
import com.pulse.app.ui.components.CollectionRow
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.ErrorState
import com.pulse.app.ui.components.ScreenHeader
import com.pulse.app.ui.components.SectionHeader
import com.pulse.app.ui.components.TrackListSkeleton
import com.pulse.app.ui.components.TrackRow
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.theme.LocalCoverColors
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
import kotlinx.coroutines.flow.map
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

    companion object {
        private val LINK = Regex("^https?://[^\\s/]+\\.\\S+$", RegexOption.IGNORE_CASE)

        fun linkOf(text: String): String? = text.trim().takeIf { LINK.matches(it) }
    }
}

/** Everything the Recherche content shows, read from the ViewModels by [SearchScreen]. */
@Immutable
data class SearchUi(
    val query: String = "",
    val scope: SearchScope = SearchScope.ALL,
    val kind: SearchKind = SearchKind.TRACKS,
    val local: LocalResults = LocalResults(),
    val remote: Resource<List<Track>> = Resource.Idle,
    val youtubeEnabled: Boolean = true,
    val paired: Boolean = false,
    val currentId: String? = null,
    val favoriteIds: Set<String> = emptySet(),
) {
    val scopes get() = SearchScope.entries.filter { it != SearchScope.YOUTUBE || youtubeEnabled }
    val showLocal get() = scope != SearchScope.YOUTUBE
    val showRemote get() = scope != SearchScope.LOCAL && kind == SearchKind.TRACKS && youtubeEnabled
}

@Stable
class SearchCallbacks(
    val onQueryChange: (String) -> Unit,
    val onOpenLink: (String) -> Unit,
    val onScope: (SearchScope) -> Unit,
    val onKind: (SearchKind) -> Unit,
    val onRetry: () -> Unit,
    val onPlayResult: (track: Track, results: List<Track>, index: Int) -> Unit,
    val openAlbum: (Album) -> Unit,
    val openArtist: (String) -> Unit,
    val openPlaylist: (Long) -> Unit,
)

object SearchTexts {
    const val TITLE = "Recherche"
    const val PLACEHOLDER = "Rechercher ou coller un lien"
    const val FIELD_TAG = "search-field"
    const val RESULTS_TAG = "search-results"
}

@Composable
fun SearchScreen(main: MainViewModel, nav: PulseNavigator) {
    val vm = containerViewModel { SearchViewModel(it) }
    val query by vm.query.collectAsStateWithLifecycle()
    val scope by vm.scope.collectAsStateWithLifecycle()
    val kind by vm.kind.collectAsStateWithLifecycle()
    val local by vm.local.collectAsStateWithLifecycle()
    val remote by vm.remote.collectAsStateWithLifecycle()
    val youtubeEnabled by main.youtubeEnabled.collectAsStateWithLifecycle()
    val currentIdFlow = remember(main) { main.playerState.map { it.current?.id }.distinctUntilChanged() }
    val currentId by currentIdFlow.collectAsStateWithLifecycle(null)
    val favIds by main.favoriteIds.collectAsStateWithLifecycle()
    val pairing by main.pairing.collectAsStateWithLifecycle()

    LaunchedEffect(main, vm) {
        main.searchRequest.collect { q ->
            if (q != null) {
                vm.query.value = q
                vm.scope.value = SearchScope.ALL
                vm.kind.value = SearchKind.TRACKS
                main.searchRequest.value = null
            }
        }
    }

    val callbacks = remember(main, nav, vm) {
        SearchCallbacks(
            onQueryChange = { vm.query.value = it },
            onOpenLink = main::openShared,
            onScope = { vm.scope.value = it },
            onKind = { vm.kind.value = it },
            onRetry = vm::retry,
            onPlayResult = main::playSearchResult,
            openAlbum = { nav.openAlbum(it.artist, it.name) },
            openArtist = nav::openArtist,
            openPlaylist = nav::openPlaylist,
        )
    }
    SearchContent(
        SearchUi(query, scope, kind, local, remote, youtubeEnabled, pairing != null, currentId, favIds),
        nav,
        callbacks,
    )
}

@Composable
fun SearchContent(ui: SearchUi, nav: PulseNavigator, callbacks: SearchCallbacks, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        ScreenHeader(SearchTexts.TITLE, nav, ui.paired)
        SearchField(ui.query, callbacks, Modifier.padding(horizontal = 16.dp))
        Column(Modifier.padding(top = 10.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChipRow(ui.scopes, ui.scope, { it.label }, callbacks.onScope)
            ChipRow(SearchKind.entries, ui.kind, { it.label }, callbacks.onKind)
        }
        if (ui.query.isBlank()) {
            EmptyState(
                Icons.Rounded.Search, "Que voulez-vous écouter ?",
                "Cherchez dans vos fichiers locaux et dans le catalogue YouTube.",
            )
        } else {
            SearchResults(ui, callbacks)
        }
    }
}

@Composable
private fun SearchField(query: String, callbacks: SearchCallbacks, modifier: Modifier = Modifier) {
    val current by rememberUpdatedState(query)
    val colors = LocalCoverColors.current
    val fill = Color.White.copy(alpha = 0.10f)
    fun openLink(link: String) {
        callbacks.onOpenLink(link)
        callbacks.onQueryChange("")
    }
    TextField(
        value = query,
        onValueChange = { next ->
            val link = SearchViewModel.linkOf(next)
            if (link != null && next.length - current.length > 1) openLink(link) else callbacks.onQueryChange(next)
        },
        modifier = modifier.fillMaxWidth().testTag(SearchTexts.FIELD_TAG),
        singleLine = true,
        placeholder = { Text(SearchTexts.PLACEHOLDER) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { callbacks.onQueryChange("") }) { Icon(Icons.Rounded.Close, "Effacer") }
        },
        shape = RoundedCornerShape(12.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = fill,
            unfocusedContainerColor = fill,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            cursorColor = colors.accent,
            focusedLeadingIconColor = Color.White,
            unfocusedLeadingIconColor = Color.White.copy(alpha = 0.6f),
            focusedPlaceholderColor = Color.White.copy(alpha = 0.5f),
            unfocusedPlaceholderColor = Color.White.copy(alpha = 0.5f),
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            val link = SearchViewModel.linkOf(current)
            if (link != null) openLink(link) else callbacks.onRetry()
        }),
    )
}

@Composable
private fun SearchResults(ui: SearchUi, callbacks: SearchCallbacks) {
    val bottomPadding = LocalBottomInset.current
    val kind = ui.kind
    val local = ui.local
    val remote = ui.remote
    val localTracks = if (ui.showLocal && kind == SearchKind.TRACKS) local.tracks else emptyList()

    LazyColumn(Modifier.fillMaxSize().testTag(SearchTexts.RESULTS_TAG), contentPadding = PaddingValues(bottom = bottomPadding + 16.dp)) {
        if (ui.showLocal) when (kind) {
            SearchKind.TRACKS -> {
                if (localTracks.isNotEmpty()) item(key = "local-title") { SectionHeader("Sur l'appareil") }
                itemsIndexed(localTracks, key = { _, t -> "l-" + t.id }) { i, t ->
                    TrackRow(t, ui.currentId == t.id, t.id in ui.favoriteIds, quickActions = true) { callbacks.onPlayResult(t, localTracks, i) }
                }
            }
            SearchKind.ALBUMS -> items(local.albums, key = { "a-" + it.key }) { a ->
                CollectionRow(a.artworkUri, a.name, "${a.artist} · ${tracksLabel(a.trackCount)}") { callbacks.openAlbum(a) }
            }
            SearchKind.ARTISTS -> items(local.artists, key = { "r-" + it.name }) { a ->
                CollectionRow(a.artworkUri, a.name, tracksLabel(a.trackCount)) { callbacks.openArtist(a.name) }
            }
            SearchKind.PLAYLISTS -> items(local.playlists, key = { "p-" + it.id }) { p ->
                CollectionRow(p.coverUri, p.name, tracksLabel(p.trackCount)) { callbacks.openPlaylist(p.id) }
            }
        }

        if (ui.showRemote) {
            item(key = "remote-title") { SectionHeader("En ligne") }
            when (remote) {
                Resource.Idle -> Unit
                Resource.Loading -> item(key = "remote-loading") { TrackListSkeleton() }
                is Resource.Failure -> item(key = "remote-error") { ErrorState(remote.message, onRetry = callbacks.onRetry) }
                is Resource.Success -> {
                    if (remote.data.isEmpty()) item(key = "remote-none") {
                        Text("Aucun résultat YouTube", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    itemsIndexed(remote.data, key = { _, t -> "y-" + t.id }) { i, t ->
                        TrackRow(t, ui.currentId == t.id, t.id in ui.favoriteIds, quickActions = true) { callbacks.onPlayResult(t, remote.data, i) }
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
        val remoteDone = !ui.showRemote || (remote is Resource.Success && remote.data.isEmpty())
        if ((!ui.showLocal || nothingLocal) && remoteDone) {
            item(key = "none") {
                EmptyState(
                    Icons.Rounded.SearchOff, "Aucun résultat",
                    if (kind != SearchKind.TRACKS) "Albums, artistes et playlists sont cherchés dans votre bibliothèque."
                    else "Essayez une autre orthographe ou un autre filtre.",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
