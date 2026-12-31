package com.pulse.app.ui.screens.library

import com.pulse.app.ui.components.tracksLabel
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.domain.Playlist
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.CollectionRow
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.NameDialog
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.screens.LibraryViewModel
import com.pulse.app.ui.screens.filterWords
import com.pulse.app.ui.screens.matchesWords
import com.pulse.app.ui.theme.LocalCoverColors

@Composable
fun PlaylistsScreen(main: MainViewModel, nav: PulseNavigator) {
    val vm = containerViewModel { LibraryViewModel(it) }
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    PlaylistsContent(
        playlists,
        onOpen = nav::openPlaylist,
        onCreate = vm::createPlaylist,
        onImport = main::openShared,
        onBack = nav::back,
    )
}

@Composable
fun PlaylistsContent(
    playlists: List<Playlist>,
    onOpen: (Long) -> Unit,
    onCreate: (String) -> Unit,
    onImport: (String) -> Unit,
    onBack: () -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val words = filterWords(filter)
    val list = remember(playlists, filter) { playlists.filter { matchesWords(words, it.name) } }
    Column(Modifier.fillMaxSize()) {
        LibraryPageHeader("Playlists", onBack, filter, { filter = it }, "Filtrer les playlists")
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 4.dp, bottom = LocalBottomInset.current + 16.dp)) {
            item(key = "create") { ActionRow(Icons.Rounded.Add, "Créer une playlist") { creating = true } }
            item(key = "import") { ActionRow(Icons.Rounded.Link, "Importer une playlist (Spotify, Deezer, YouTube)") { importing = true } }
            if (list.isEmpty()) item {
                if (words.isNotEmpty()) EmptyState(Icons.AutoMirrored.Rounded.QueueMusic, "Aucun résultat", "Aucune playlist ne correspond au filtre.")
                else EmptyState(Icons.AutoMirrored.Rounded.QueueMusic, "Aucune playlist", "Créez votre première playlist pour y ranger vos titres.")
            }
            items(list, key = { it.id }) { p -> CollectionRow(p.coverUri, p.name, tracksLabel(p.trackCount)) { onOpen(p.id) } }
        }
    }
    if (importing) NameDialog("Colle le lien de la playlist", "", "Importer", { importing = false }) { importing = false; onImport(it) }
    if (creating) NameDialog("Nouvelle playlist", "", "Créer", { creating = false }) { creating = false; onCreate(it) }
}

@Composable
private fun ActionRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, tint = LocalCoverColors.current.accent)
        Text(label, style = MaterialTheme.typography.titleMedium, color = LocalCoverColors.current.accent)
    }
}
