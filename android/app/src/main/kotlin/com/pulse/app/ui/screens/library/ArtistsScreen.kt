package com.pulse.app.ui.screens.library

import com.pulse.app.ui.components.tracksLabel
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.domain.Artist
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.CollectionRow
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.screens.LibraryViewModel
import com.pulse.app.ui.screens.filterWords
import com.pulse.app.ui.screens.matchesWords

@Composable
fun ArtistsScreen(main: MainViewModel, nav: PulseNavigator) {
    val vm = containerViewModel { LibraryViewModel(it) }
    val artists by vm.artists.collectAsStateWithLifecycle()
    ArtistsContent(artists, onOpen = nav::openArtist, onBack = nav::back)
}

@Composable
fun ArtistsContent(artists: List<Artist>, onOpen: (String) -> Unit, onBack: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf("") }
    val words = filterWords(filter)
    val list = remember(artists, filter) { artists.filter { matchesWords(words, it.name) } }
    Column(Modifier.fillMaxSize()) {
        LibraryPageHeader("Artistes", onBack, filter, { filter = it }, "Filtrer les artistes")
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 4.dp, bottom = LocalBottomInset.current + 16.dp)) {
            if (list.isEmpty()) item {
                if (words.isNotEmpty()) EmptyState(Icons.Rounded.Person, "Aucun résultat", "Aucun artiste ne correspond au filtre.")
                else EmptyState(Icons.Rounded.Person, "Aucun artiste", "Importez des fichiers ou ajoutez des favoris.")
            }
            items(list, key = { it.name }) { a -> CollectionRow(a.artworkUri, a.name, tracksLabel(a.trackCount)) { onOpen(a.name) } }
        }
    }
}
