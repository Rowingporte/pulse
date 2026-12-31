package com.pulse.app.ui.screens.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.LocalSelection
import com.pulse.app.ui.components.LocalTrackActions
import com.pulse.app.ui.components.SelectionBar
import com.pulse.app.ui.components.rememberSelection
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.screens.LibraryViewModel
import com.pulse.app.ui.screens.PlayAllBar
import com.pulse.app.ui.screens.filterTracks
import com.pulse.app.ui.screens.filterWords
import com.pulse.app.ui.screens.rememberCurrentId

@Composable
fun FavoritesScreen(main: MainViewModel, nav: PulseNavigator) {
    val vm = containerViewModel { LibraryViewModel(it) }
    val tracks by vm.favorites.collectAsStateWithLifecycle()
    FavoritesContent(
        tracks = tracks,
        currentId = rememberCurrentId(main),
        onPlay = { list, i, shuffle -> main.play(list, i, shuffle, from = "Favoris") },
        onBack = nav::back,
    )
}

@Composable
fun FavoritesContent(tracks: List<Track>, currentId: String?, onPlay: PlayTracks, onBack: () -> Unit) {
    val actions = LocalTrackActions.current
    var filter by rememberSaveable { mutableStateOf("") }
    val words = filterWords(filter)
    val list = remember(tracks, filter) { tracks.filterTracks(words) }
    val favIds = remember(tracks) { tracks.mapTo(HashSet()) { it.id } }
    val selection = rememberSelection("favorites")
    CompositionLocalProvider(LocalSelection provides selection.takeIf { list.isNotEmpty() }) {
        Column(Modifier.fillMaxSize()) {
            LibraryPageHeader("Favoris", onBack, filter, { filter = it }, "Filtrer les favoris")
            SelectionBar(selection, list, removeLabel = "Retirer", onRemove = { chosen -> chosen.forEach(actions::toggleFavorite) })
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = LocalBottomInset.current + 16.dp)) {
                if (list.isEmpty()) item {
                    if (words.isNotEmpty()) EmptyState(Icons.Rounded.FavoriteBorder, "Aucun résultat", "Aucun favori ne correspond au filtre.")
                    else EmptyState(Icons.Rounded.FavoriteBorder, "Pas encore de favoris", "Touchez le cœur dans le lecteur ou le menu d'un titre pour le retrouver ici.")
                } else {
                    item(key = "play") { PlayAllBar(list, { shuffle -> onPlay(list, 0, shuffle) }) }
                    trackItems(list, currentId, favIds, onPlay)
                }
            }
        }
    }
}
