package com.pulse.app.ui.screens.library

import com.pulse.app.ui.components.tracksLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.domain.Album
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.screens.GridCard
import com.pulse.app.ui.screens.LibraryViewModel
import com.pulse.app.ui.screens.filterWords
import com.pulse.app.ui.screens.matchesWords

@Composable
fun AlbumsScreen(main: MainViewModel, nav: PulseNavigator) {
    val vm = containerViewModel { LibraryViewModel(it) }
    val albums by vm.albums.collectAsStateWithLifecycle()
    AlbumsContent(albums, onOpen = { nav.openAlbum(it.artist, it.name) }, onBack = nav::back)
}

@Composable
fun AlbumsContent(albums: List<Album>, onOpen: (Album) -> Unit, onBack: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf("") }
    val words = filterWords(filter)
    val list = remember(albums, filter) { albums.filter { matchesWords(words, "${it.name} ${it.artist}") } }
    Column(Modifier.fillMaxSize()) {
        LibraryPageHeader("Albums", onBack, filter, { filter = it }, "Filtrer les albums")
        LazyVerticalGrid(
            GridCells.Fixed(2),
            Modifier.weight(1f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = LocalBottomInset.current + 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                if (words.isNotEmpty()) EmptyState(Icons.Rounded.Album, "Aucun résultat", "Aucun album ne correspond au filtre.")
                else EmptyState(Icons.Rounded.Album, "Aucun album", "Les albums apparaissent avec vos fichiers locaux et vos favoris.")
            }
            items(list, key = { it.key }) { a ->
                GridCard(a.artworkUri, a.name, "${a.artist} · ${tracksLabel(a.trackCount)}") { onOpen(a) }
            }
        }
    }
}
