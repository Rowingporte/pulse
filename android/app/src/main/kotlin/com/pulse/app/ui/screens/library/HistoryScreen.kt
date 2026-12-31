package com.pulse.app.ui.screens.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.data.prefs.SettingsStore
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.ChipRow
import com.pulse.app.ui.components.TrackRow
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.nav.Routes
import com.pulse.app.ui.screens.LibraryViewModel
import com.pulse.app.ui.screens.PlayAllBar
import com.pulse.app.ui.screens.filterTracks
import com.pulse.app.ui.screens.filterWords
import com.pulse.app.ui.screens.matchesWords
import com.pulse.app.ui.screens.rememberCurrentId
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class HistoryTab(val label: String, val route: String) {
    PLAYED("Écoutés", Routes.HISTORY_PLAYED),
    RECOGNIZED("Reconnus", Routes.HISTORY_RECOGNIZED);

    companion object {
        fun of(route: String) = entries.firstOrNull { it.route == route } ?: PLAYED
    }
}

typealias RecognizedEntry = Pair<SettingsStore.Recognized, Track?>

/** « Historique »: [tab] is [Routes.HISTORY_PLAYED] or [Routes.HISTORY_RECOGNIZED]. */
@Composable
fun HistoryScreen(main: MainViewModel, nav: PulseNavigator, tab: String) {
    val vm = containerViewModel { LibraryViewModel(it) }
    var chip by rememberSaveable { mutableStateOf(HistoryTab.of(tab)) }
    val played by vm.history.collectAsStateWithLifecycle()
    val recognized by main.recognizedHistory.collectAsStateWithLifecycle()
    val favIds by main.favoriteIds.collectAsStateWithLifecycle()
    HistoryContent(
        tab = chip,
        onTab = { chip = it },
        played = played,
        recognized = recognized,
        currentId = rememberCurrentId(main),
        favIds = favIds,
        onPlay = { list, i, shuffle -> main.play(list, i, shuffle, from = "Historique") },
        onSearchMissing = main::openShared,
        onBack = nav::back,
    )
}

@Composable
fun HistoryContent(
    tab: HistoryTab,
    onTab: (HistoryTab) -> Unit,
    played: List<Track>,
    recognized: List<RecognizedEntry>,
    currentId: String?,
    favIds: Set<String>,
    onPlay: PlayTracks,
    onSearchMissing: (String) -> Unit,
    onBack: () -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf("") }
    val words = filterWords(filter)
    Column(Modifier.fillMaxSize()) {
        LibraryPageHeader(
            "Historique", onBack, filter, { filter = it },
            if (tab == HistoryTab.PLAYED) "Filtrer les écoutes" else "Filtrer les titres reconnus",
            chips = { ChipRow(HistoryTab.entries, tab, { it.label }, { filter = ""; onTab(it) }) },
        )
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 4.dp, bottom = LocalBottomInset.current + 16.dp)) {
            when (tab) {
                HistoryTab.PLAYED -> {
                    val list = played.filterTracks(words)
                    if (list.isEmpty()) item {
                        if (words.isNotEmpty()) EmptyState(Icons.Rounded.History, "Aucun résultat", "Aucun titre ne correspond au filtre.")
                        else EmptyState(Icons.Rounded.History, "Historique vide", "Les titres que vous écoutez apparaîtront ici.")
                    } else {
                        item(key = "play") { PlayAllBar(list, { shuffle -> onPlay(list, 0, shuffle) }) }
                        trackItems(list, currentId, favIds, onPlay, byPosition = true)
                    }
                }
                HistoryTab.RECOGNIZED -> recognizedItems(
                    recognized.filter { (e, _) -> matchesWords(words, "${e.title} ${e.artist} ${e.album}") },
                    words.isNotEmpty(), currentId, favIds, onPlay, onSearchMissing,
                )
            }
        }
    }
}

private fun LazyListScope.recognizedItems(
    list: List<RecognizedEntry>,
    filtered: Boolean,
    currentId: String?,
    favIds: Set<String>,
    onPlay: PlayTracks,
    onSearchMissing: (String) -> Unit,
) {
    val playable = list.mapNotNull { it.second }
    if (list.isEmpty()) {
        item {
            if (filtered) EmptyState(Icons.Rounded.GraphicEq, "Aucun résultat", "Aucun titre reconnu ne correspond au filtre.")
            else EmptyState(Icons.Rounded.GraphicEq, "Aucun titre reconnu", "Touchez « Shazam » pour reconnaître le titre qui passe : il apparaîtra ici.")
        }
        return
    }
    if (playable.isNotEmpty()) item(key = "play") { PlayAllBar(playable, { shuffle -> onPlay(playable, 0, shuffle) }) }
    items(list.size, key = { "r${list[it].first.at}" }) { i ->
        val (entry, track) = list[i]
        val whenText = remember(entry.at) { SimpleDateFormat("dd/MM à HH:mm", Locale.FRANCE).format(Date(entry.at)) }
        if (track != null) {
            TrackRow(track, currentId == track.id, track.id in favIds, reason = "Reconnu le $whenText · ${entry.artist}") {
                onPlay(playable, playable.indexOf(track), false)
            }
        } else {
            Column(Modifier.fillMaxWidth().clickable { onSearchMissing("${entry.artist} ${entry.title}") }.padding(horizontal = 20.dp, vertical = 10.dp)) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium, color = Color.White)
                Text(
                    "${entry.artist} · reconnu le $whenText · introuvable sur YouTube, touche pour chercher",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
