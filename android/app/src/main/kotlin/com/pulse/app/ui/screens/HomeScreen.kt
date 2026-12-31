package com.pulse.app.ui.screens

import com.pulse.app.ui.components.tracksLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.pulse.app.AppContainer
import com.pulse.app.core.Format
import com.pulse.app.domain.Playlist
import com.pulse.app.domain.Track
import com.pulse.app.domain.reco.Reco
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.CoverCard
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.HeaderTint
import com.pulse.app.ui.components.ScreenHeader
import com.pulse.app.ui.components.SectionHeader
import com.pulse.app.ui.components.TrackRow
import com.pulse.app.ui.components.rememberImportActions
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.nav.Routes
import com.pulse.app.ui.theme.PulseColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(private val c: AppContainer) : ViewModel() {
    private val keep = SharingStarted.WhileSubscribed(5_000)
    val recent: StateFlow<List<Track>> = c.library.recentTracks(20).stateIn(viewModelScope, keep, emptyList())
    val favorites: StateFlow<List<Track>> = c.library.favoriteTracks.stateIn(viewModelScope, keep, emptyList())
    val playlists: StateFlow<List<Playlist>> = c.playlists.playlists.stateIn(viewModelScope, keep, emptyList())

    private val refresh = MutableStateFlow(0)

    /**
     * Explainable recommendations, re-computed on every taste signal (history, favorites, 👍/👎) and when
     * the YouTube discoveries cache is refreshed.
     */
    val reco: StateFlow<RecoState> = combine(recent, favorites, refresh) { _, _, _ -> }
        .mapLatest {
            withContext(Dispatchers.IO) {
                val inputs = c.taste.inputs()
                val recs = Reco.scoreLibrary(inputs.profile, inputs.library, System.currentTimeMillis())
                val dis = c.taste.cachedDiscoveries().first
                RecoState(
                    mix = if (inputs.profile.totalPlays < 8) Reco.coldStart(inputs.library, 20) else Reco.blend(recs, dis, 20),
                    discoveries = Reco.diversify(dis, 15),
                    rediscover = recs.filter { it.reason.startsWith("À redécouvrir") }.take(10),
                    totalPlays = inputs.profile.totalPlays,
                )
            }
        }.stateIn(viewModelScope, keep, RecoState())

    val refreshing = MutableStateFlow(false)

    fun refreshDiscoveries() {
        if (refreshing.value) return
        refreshing.value = true
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            try { runCatching { c.taste.refreshDiscoveries(force = true) }; refresh.value++ } finally { refreshing.value = false }
        }
    }

    init {
        viewModelScope.launch(com.pulse.app.core.safeHandler) { c.taste.events.collect { refresh.value++ } }
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            // Discovery refresh (network, every 12 h): never blocks the screen.
            runCatching { if (c.taste.refreshDiscoveries() > 0) refresh.value++ }
        }
    }
}

data class RecoState(
    val mix: List<Reco.Rec> = emptyList(),
    val discoveries: List<Reco.Rec> = emptyList(),
    val rediscover: List<Reco.Rec> = emptyList(),
    val totalPlays: Int = 0,
)


/** Everything the Accueil content shows, read from the ViewModels by [HomeScreen]. */
@Immutable
data class HomeUi(
    val greeting: String,
    val paired: Boolean = false,
    val recent: List<Track> = emptyList(),
    val favorites: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val reco: RecoState = RecoState(),
    val refreshing: Boolean = false,
    val currentId: String? = null,
    val favoriteIds: Set<String> = emptySet(),
) {
    val isEmpty get() = recent.isEmpty() && favorites.isEmpty() && playlists.isEmpty()
    val showDiscoveries get() = reco.discoveries.isNotEmpty() || reco.totalPlays >= 8
}

@Stable
class HomeCallbacks(
    val play: (tracks: List<Track>, index: Int, shuffle: Boolean, from: String) -> Unit,
    val openPlaylist: (Long) -> Unit,
    val refreshDiscoveries: () -> Unit,
    val importFiles: () -> Unit,
    val openLibrary: () -> Unit,
)

object HomeTexts {
    const val TITLE = "Accueil"
    const val RESUME = "Reprendre"
    const val RECENT = "Récemment écoutés"
    const val FAVORITES = "Vos favoris"
    const val PLAYLISTS = "Vos playlists"
    const val MIX = "Mix du jour"
    const val DISCOVERIES = "Découvertes pour toi"
    const val REDISCOVER = "À redécouvrir"
    const val REFRESH = "Actualiser"
    const val REFRESHING = "Actualisation…"
    const val LIST_TAG = "home-list"
}

@Composable
fun HomeScreen(main: MainViewModel, nav: PulseNavigator) {
    val vm = containerViewModel { HomeViewModel(it) }
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val reco by vm.reco.collectAsStateWithLifecycle()
    val currentIdFlow = remember(main) { main.playerState.map { it.current?.id }.distinctUntilChanged() }
    val currentId by currentIdFlow.collectAsStateWithLifecycle(null)
    val favIds by main.favoriteIds.collectAsStateWithLifecycle()
    val pairing by main.pairing.collectAsStateWithLifecycle()
    val importer = rememberImportActions(main)
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val callbacks = remember(main, nav, vm, importer) {
        HomeCallbacks(
            play = { tracks, index, shuffle, from -> main.play(tracks, index, shuffle, from) },
            openPlaylist = nav::openPlaylist,
            refreshDiscoveries = vm::refreshDiscoveries,
            importFiles = importer.pickFiles,
            openLibrary = { nav.openLibrary(Routes.LIBRARY) },
        )
    }
    HomeContent(
        HomeUi(
            greeting = Format.greeting(hour),
            paired = pairing != null,
            recent = recent,
            favorites = favorites,
            playlists = playlists,
            reco = reco,
            refreshing = refreshing,
            currentId = currentId,
            favoriteIds = favIds,
        ),
        nav,
        callbacks,
    )
}

@Composable
fun HomeContent(ui: HomeUi, nav: PulseNavigator, callbacks: HomeCallbacks, modifier: Modifier = Modifier) {
    val bottomPadding = LocalBottomInset.current
    val listState = rememberLazyListState()
    Box(modifier.fillMaxSize()) {
        HeaderTint(
            Modifier.graphicsLayer {
                val atTop = listState.firstVisibleItemIndex == 0
                alpha = if (atTop) 1f else 0f
                translationY = if (atTop) -listState.firstVisibleItemScrollOffset.toFloat() else 0f
            },
        )
        LazyColumn(
            Modifier.fillMaxSize().testTag(HomeTexts.LIST_TAG),
            state = listState,
            contentPadding = PaddingValues(bottom = bottomPadding + 16.dp),
        ) {
            item(key = "header") { ScreenHeader(HomeTexts.TITLE, nav, ui.paired, subtitle = ui.greeting) }

            if (ui.isEmpty) item(key = "empty") { HomeEmpty(callbacks) }

            if (ui.showDiscoveries) {
                item(key = "dis-title") { RecoHeader(HomeTexts.DISCOVERIES, ui.refreshing, callbacks.refreshDiscoveries) }
                item(key = "dis-row") {
                    val tracks = remember(ui.reco.discoveries) { ui.reco.discoveries.map { it.track } }
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        itemsIndexed(ui.reco.discoveries, key = { _, r -> "dis-" + r.track.id }) { i, r ->
                            LargeCard(r.track, r.reason.ifBlank { r.track.artist }) { callbacks.play(tracks, i, false, HomeTexts.DISCOVERIES) }
                        }
                    }
                }
            }

            if (ui.reco.rediscover.isNotEmpty()) {
                item(key = "red-title") { RecoHeader(HomeTexts.REDISCOVER, ui.refreshing, callbacks.refreshDiscoveries) }
                item(key = "red-row") {
                    val tracks = remember(ui.reco.rediscover) { ui.reco.rediscover.map { it.track } }
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(ui.reco.rediscover, key = { _, r -> "red-" + r.track.id }) { i, r ->
                            SmallCard(r.track) { callbacks.play(tracks, i, false, HomeTexts.REDISCOVER) }
                        }
                    }
                }
            }

            if (ui.recent.isNotEmpty()) {
                item(key = "resume-title") { HomeSection(HomeTexts.RESUME) }
                item(key = "resume-grid") { ResumeGrid(ui.recent) { i -> callbacks.play(ui.recent, i, false, HomeTexts.RESUME) } }
                item(key = "recent-title") { HomeSection(HomeTexts.RECENT) }
                item(key = "recent-row") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(ui.recent, key = { _, t -> "rec-" + t.id }) { i, t ->
                            CoverCard(t.artworkUri, t.title, t.artist) { callbacks.play(ui.recent, i, false, HomeTexts.RECENT) }
                        }
                    }
                }
            }

            if (ui.favorites.isNotEmpty()) {
                item(key = "fav-title") {
                    HomeSection(HomeTexts.FAVORITES) {
                        TextButton(onClick = { callbacks.play(ui.favorites, 0, true, HomeTexts.FAVORITES) }) { Text("Aléatoire") }
                    }
                }
                item(key = "fav-row") {
                    val shown = remember(ui.favorites) { ui.favorites.take(20) }
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(shown, key = { _, t -> "fav-" + t.id }) { i, t ->
                            CoverCard(t.artworkUri, t.title, t.artist) { callbacks.play(ui.favorites, i, false, HomeTexts.FAVORITES) }
                        }
                    }
                }
            }

            if (ui.playlists.isNotEmpty()) {
                item(key = "pl-title") { HomeSection(HomeTexts.PLAYLISTS) }
                item(key = "pl-row") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(ui.playlists, key = { "pl-" + it.id }) { p ->
                            CoverCard(p.coverUri, p.name, tracksLabel(p.trackCount)) { callbacks.openPlaylist(p.id) }
                        }
                    }
                }
            }

            if (ui.reco.mix.isNotEmpty()) {
                item(key = "mix-title") { RecoHeader(HomeTexts.MIX, ui.refreshing, callbacks.refreshDiscoveries) }
                item(key = "mix-hint") {
                    Text(
                        mixSubtitle(ui.reco.totalPlays),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp),
                    )
                }
                val mixTracks = ui.reco.mix.map { it.track }
                itemsIndexed(ui.reco.mix, key = { _, r -> "mix-" + r.track.id }) { i, r ->
                    TrackRow(r.track, isCurrent = ui.currentId == r.track.id, isFavorite = r.track.id in ui.favoriteIds, reason = r.reason) {
                        callbacks.play(mixTracks, i, false, HomeTexts.MIX)
                    }
                }
            }
        }
    }
}

fun mixSubtitle(totalPlays: Int): String =
    if (totalPlays < 8) "Écoute un peu de musique ($totalPlays/8 écoutes) pour que les suggestions te ressemblent"
    else "D'après $totalPlays écoutes : durée, skips, favoris, playlists, heure"

@Composable
private fun HomeEmpty(callbacks: HomeCallbacks) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        EmptyState(
            Icons.Rounded.LibraryMusic, "Votre musique commence ici",
            "Importez vos fichiers audio ou cherchez un titre pour remplir l'accueil.",
            actionLabel = "Importer des fichiers", onAction = callbacks.importFiles,
        )
        OutlinedButton(onClick = callbacks.openLibrary) { Text("Ouvrir la bibliothèque") }
    }
}

@Composable
private fun HomeSection(title: String, trailing: @Composable (() -> Unit)? = null) {
    SectionHeader(title, Modifier.padding(start = 4.dp, top = 14.dp), trailing)
}

@Composable
private fun RecoHeader(title: String, refreshing: Boolean, onRefresh: () -> Unit) {
    HomeSection(title) {
        if (refreshing) {
            Box(
                Modifier.size(40.dp).semantics { contentDescription = HomeTexts.REFRESHING },
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(Modifier.size(18.dp), color = Color.White.copy(alpha = 0.7f), strokeWidth = 2.dp) }
        } else {
            IconButton(onClick = onRefresh, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Refresh, "${HomeTexts.REFRESH} : $title", tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun ResumeGrid(recent: List<Track>, onPlay: (Int) -> Unit) {
    val shortcuts = recent.take(6)
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shortcuts.chunked(2).forEachIndexed { row, pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEachIndexed { col, t ->
                    ShortcutCard(t, Modifier.weight(1f)) { onPlay(row * 2 + col) }
                }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ShortcutCard(track: Track, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(10.dp)).background(PulseColors.SurfaceHigh).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(track.artworkUri, 52.dp, shape = RoundedCornerShape(0.dp))
        Text(
            track.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp),
        )
    }
}

@Composable
private fun LargeCard(track: Track, caption: String, onClick: () -> Unit) {
    Column(Modifier.width(200.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)) {
        Artwork(track.artworkUri, 200.dp, shape = RoundedCornerShape(10.dp))
        Text(
            track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp),
        )
        Text(caption, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = Color.White.copy(alpha = 0.6f))
    }
}

@Composable
private fun SmallCard(track: Track, onClick: () -> Unit) {
    Column(Modifier.width(130.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)) {
        Artwork(track.artworkUri, 130.dp, shape = RoundedCornerShape(8.dp))
        Text(
            track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp),
        )
        Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = Color.White.copy(alpha = 0.6f))
    }
}
