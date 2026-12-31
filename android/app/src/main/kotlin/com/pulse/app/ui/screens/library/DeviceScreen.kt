package com.pulse.app.ui.screens.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.domain.Track
import com.pulse.app.playback.OfflineStore
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.ChipRow
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.LocalSelection
import com.pulse.app.ui.components.MenuAction
import com.pulse.app.ui.components.MenuItems
import com.pulse.app.ui.components.SelectionBar
import com.pulse.app.ui.components.rememberImportActions
import com.pulse.app.ui.components.rememberSelection
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.nav.Routes
import com.pulse.app.ui.screens.HeaderButton
import com.pulse.app.ui.screens.LibraryViewModel
import com.pulse.app.ui.screens.PlayAllBar
import com.pulse.app.ui.screens.filterTracks
import com.pulse.app.ui.screens.filterWords
import com.pulse.app.ui.screens.rememberCurrentId
import com.pulse.app.ui.theme.LocalCoverColors

enum class DeviceTab(val label: String, val route: String) {
    DOWNLOADS("Téléchargés", Routes.DEVICE_DOWNLOADS),
    FILES("Fichiers", Routes.DEVICE_FILES);

    companion object {
        fun of(route: String) = entries.firstOrNull { it.route == route } ?: DOWNLOADS
    }
}

/** « Sur cet appareil »: [tab] is [Routes.DEVICE_DOWNLOADS] or [Routes.DEVICE_FILES]. */
@Composable
fun DeviceScreen(main: MainViewModel, nav: PulseNavigator, tab: String) {
    val vm = containerViewModel { LibraryViewModel(it) }
    var chip by rememberSaveable { mutableStateOf(DeviceTab.of(tab)) }
    val offline by main.offlineState.collectAsStateWithLifecycle()
    val saved by produceState(emptyList<Track>(), offline.revision, chip) {
        if (chip == DeviceTab.DOWNLOADS) value = main.offlineTracks()
    }
    val local by vm.local.collectAsStateWithLifecycle()
    val favIds by main.favoriteIds.collectAsStateWithLifecycle()
    val importer = rememberImportActions(main)
    DeviceContent(
        tab = chip,
        onTab = { chip = it },
        offline = offline,
        saved = saved,
        local = local,
        currentId = rememberCurrentId(main),
        favIds = favIds,
        onPlay = { list, i, shuffle -> main.play(list, i, shuffle, from = "Sur cet appareil") },
        onCancel = main::cancelOffline,
        onPickFiles = importer.pickFiles,
        onScan = importer.scanDevice,
        onRemoveLocal = vm::removeLocal,
        onBack = nav::back,
    )
}

@Composable
fun DeviceContent(
    tab: DeviceTab,
    onTab: (DeviceTab) -> Unit,
    offline: OfflineStore.State,
    saved: List<Track>,
    local: List<Track>,
    currentId: String?,
    favIds: Set<String>,
    onPlay: PlayTracks,
    onCancel: (Track) -> Unit,
    onPickFiles: () -> Unit,
    onScan: () -> Unit,
    onRemoveLocal: (Track) -> Unit,
    onBack: () -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf("") }
    val words = filterWords(filter)
    val source = if (tab == DeviceTab.DOWNLOADS) saved else local
    val list = remember(source, filter) { source.filterTracks(words) }
    val selection = rememberSelection(tab)
    CompositionLocalProvider(LocalSelection provides selection.takeIf { list.isNotEmpty() }) {
        Column(Modifier.fillMaxSize()) {
            LibraryPageHeader(
                "Sur cet appareil", onBack, filter, { filter = it },
                if (tab == DeviceTab.DOWNLOADS) "Filtrer les téléchargés" else "Filtrer les fichiers",
                chips = { ChipRow(DeviceTab.entries, tab, { it.label }, { filter = ""; onTab(it) }) },
            )
            SelectionBar(selection, list)
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 4.dp, bottom = LocalBottomInset.current + 16.dp)) {
                when (tab) {
                    DeviceTab.DOWNLOADS -> downloads(offline, list, words.isNotEmpty(), currentId, favIds, onPlay, onCancel)
                    DeviceTab.FILES -> files(list, words.isNotEmpty(), currentId, favIds, onPlay, onPickFiles, onScan, onRemoveLocal)
                }
            }
        }
    }
}

private fun LazyListScope.downloads(
    state: OfflineStore.State,
    saved: List<Track>,
    filtered: Boolean,
    currentId: String?,
    favIds: Set<String>,
    onPlay: PlayTracks,
    onCancel: (Track) -> Unit,
) {
    if (state.pending.isNotEmpty()) {
        item(key = "pending-title") {
            Text("En cours (${state.pending.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }
        items(state.pending, key = { "pending ${it.uri}" }) { t -> PendingRow(t, state, onCancel) }
    }
    if (saved.isEmpty()) {
        if (filtered) item { EmptyState(Icons.Rounded.Search, "Aucun résultat", "Aucun titre ne correspond au filtre.") }
        else if (state.pending.isEmpty()) item { EmptyState(Icons.Rounded.Download, "Aucun titre téléchargé", "Utilisez « Télécharger » dans le menu d'un titre ou dans le lecteur.") }
        return
    }
    item(key = "play") { PlayAllBar(saved, { shuffle -> onPlay(saved, 0, shuffle) }, offerDownload = false) }
    trackItems(saved, currentId, favIds, onPlay)
}

@Composable
private fun PendingRow(t: Track, state: OfflineStore.State, onCancel: (Track) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White)
            if (state.running == t.uri) {
                LinearProgressIndicator(
                    progress = { state.percent / 100f },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    color = LocalCoverColors.current.accent,
                    trackColor = Color.White.copy(alpha = 0.12f),
                )
            } else {
                Text("En attente", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = { onCancel(t) }) { Icon(Icons.Rounded.Close, "Annuler") }
    }
}

private fun LazyListScope.files(
    list: List<Track>,
    filtered: Boolean,
    currentId: String?,
    favIds: Set<String>,
    onPlay: PlayTracks,
    onPickFiles: () -> Unit,
    onScan: () -> Unit,
    onRemoveLocal: (Track) -> Unit,
) {
    item(key = "import") {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HeaderButton("Importer des fichiers", Icons.Rounded.FileOpen, Modifier.weight(1f), onPickFiles)
            HeaderButton("Scanner l'appareil", Icons.Rounded.FolderOpen, Modifier.weight(1f), onScan)
        }
    }
    if (list.isEmpty()) {
        item {
            if (filtered) EmptyState(Icons.Rounded.FolderOpen, "Aucun résultat", "Aucun titre ne correspond au filtre.")
            else EmptyState(Icons.Rounded.FolderOpen, "Aucun fichier local", "Importez des MP3, FLAC, AAC ou OGG depuis votre téléphone.")
        }
        return
    }
    item(key = "play") { PlayAllBar(list, { shuffle -> onPlay(list, 0, shuffle) }) }
    trackItems(list, currentId, favIds, onPlay, menu = { t -> MenuItems(MenuAction("Retirer") { onRemoveLocal(t) }) })
}
