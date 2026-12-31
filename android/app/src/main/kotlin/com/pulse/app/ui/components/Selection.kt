package com.pulse.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import com.pulse.app.ui.theme.PulseColors

/** Multiple selection of the lists that provide it: started by a long press on a row. */
class TrackSelection {
    var ids by mutableStateOf(emptySet<String>())
        private set
    val active get() = ids.isNotEmpty()

    fun contains(t: Track) = t.id in ids

    fun toggle(t: Track) {
        ids = if (t.id in ids) ids - t.id else ids + t.id
    }

    fun set(tracks: List<Track>) {
        ids = tracks.map { it.id }.toSet()
    }

    fun clear() {
        ids = emptySet()
    }
}

val LocalSelection = compositionLocalOf<TrackSelection?> { null }

@Composable
fun rememberSelection(key: Any?): TrackSelection = remember(key) { TrackSelection() }

@Composable
fun SelectionBar(
    selection: TrackSelection,
    tracks: List<Track>,
    removeLabel: String? = null,
    onRemove: (List<Track>) -> Unit = {},
) {
    if (!selection.active) return
    BackHandler { selection.clear() }
    val actions = LocalTrackActions.current
    val chosen = tracks.filter { selection.contains(it) }
    val remote = chosen.filter { it.source != SourceType.LOCAL }
    val saved = remote.filter { actions.downloadState(it) == DownloadState.SAVED }
    fun act(action: () -> Unit) {
        action()
        selection.clear()
    }
    Row(
        Modifier.fillMaxWidth().background(PulseColors.SurfaceHigh).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("${chosen.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 8.dp))
        TextButton(onClick = { selection.set(tracks) }) { Text("Tout") }
        if (remote.size > saved.size) TextButton(onClick = { act { actions.download(remote) } }) { Text("⤓ Télécharger") }
        if (saved.isNotEmpty()) TextButton(onClick = { act { actions.freeSpace(saved) } }) { Text("Libérer l'espace") }
        if (removeLabel != null) TextButton(onClick = { act { onRemove(chosen) } }) { Text(removeLabel) }
        TextButton(onClick = { selection.clear() }) { Text("✕") }
    }
}
