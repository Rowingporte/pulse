package com.pulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pulse.app.domain.Track
import com.pulse.app.playback.OfflineStore
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.TrackRow

fun LazyListScope.downloadsSection(
    main: MainViewModel,
    state: OfflineStore.State,
    saved: List<Track>,
    currentId: String?,
    favIds: Set<String>,
) {
    if (state.pending.isNotEmpty()) {
        item { Text("En cours (${state.pending.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        items(state.pending, key = { "pending ${it.uri}" }) { t ->
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (state.running == t.uri) {
                        LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    } else {
                        Text("En attente", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = { main.cancelOffline(t) }) { Icon(Icons.Rounded.Close, "Annuler") }
            }
        }
    }
    if (saved.isEmpty()) {
        if (state.pending.isEmpty()) item { EmptyState(Icons.Rounded.Download, "Aucun titre téléchargé", "Utilisez « Télécharger » dans le menu d'un titre ou dans le lecteur.") }
        return
    }
    item { PlayAllBar(saved, main, offerDownload = false) }
    items(saved, key = { it.id }) { t ->
        TrackRow(t, main, currentId == t.id, t.id in favIds) { main.play(saved, saved.indexOf(t)) }
    }
}
