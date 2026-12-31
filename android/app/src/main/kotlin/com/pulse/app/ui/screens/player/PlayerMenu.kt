package com.pulse.app.ui.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pulse.app.domain.Track
import com.pulse.app.ui.components.DownloadState
import com.pulse.app.ui.components.LocalTrackActions
import com.pulse.app.ui.theme.PulseColors

@Composable
fun PlayerMenuButtons(track: Track, favorite: Boolean, modifier: Modifier = Modifier) {
    val actions = LocalTrackActions.current
    var open by remember { mutableStateOf(false) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { actions.toggleFavorite(track) }) {
            Icon(
                if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                if (favorite) "Retirer des favoris" else "Ajouter aux favoris",
                tint = if (favorite) PulseColors.Coral else Color.White,
            )
        }
        Box {
            IconButton(
                onClick = { open = true },
                modifier = Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)),
            ) { Icon(Icons.Rounded.MoreHoriz, "Plus d'options", tint = Color.White) }
            if (open) PlayerMenu(track, onDismiss = { open = false })
        }
    }
}

@Composable
private fun PlayerMenu(track: Track, onDismiss: () -> Unit) {
    val actions = LocalTrackActions.current
    DropdownMenu(expanded = true, onDismissRequest = onDismiss, modifier = Modifier.widthIn(min = 230.dp)) {
        Entry("Ajouter à une playlist", onDismiss) { actions.addToPlaylist(track) }
        when (actions.downloadState(track)) {
            DownloadState.LOCAL -> Unit
            DownloadState.NONE -> Entry("⤓ Télécharger", onDismiss) { actions.download(listOf(track)) }
            DownloadState.PENDING -> Entry("Téléchargement…", onDismiss, enabled = false) {}
            DownloadState.SAVED -> {
                Entry("✓ Téléchargé", onDismiss, enabled = false) {}
                Entry("Libérer l'espace", onDismiss) { actions.freeSpace(listOf(track)) }
            }
        }
        Entry("👎 Je n'aime pas", onDismiss) { actions.dislike(track) }
        if (actions.feedbackOf(track) != 0) Entry("Retirer l'avis", onDismiss) { actions.clearFeedback(track) }
        if (actions.paired && !actions.onPc) {
            Entry("💻 Lire sur le PC", onDismiss) { actions.playOnPc(track) }
            Entry("💻 Lire ensuite sur le PC", onDismiss) { actions.pcEnqueue(track, next = true) }
            Entry("💻 Ajouter à la file du PC", onDismiss) { actions.pcEnqueue(track, next = false) }
        }
    }
}

@Composable
private fun Entry(label: String, onDismiss: () -> Unit, enabled: Boolean = true, action: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = { onDismiss(); action() })
}
