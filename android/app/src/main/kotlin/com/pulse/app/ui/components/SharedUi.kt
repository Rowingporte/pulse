package com.pulse.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.theme.PulseColors
import com.pulse.app.ui.MainViewModel.SharedUi

/** What a link shared to Pulse (or pasted) gave: one track to play, like or download, or a playlist to import. */
@Composable
fun SharedDialogs(main: MainViewModel) {
    val state by main.sharedUi.collectAsStateWithLifecycle()
    when (val s = state) {
        SharedUi.Idle -> Unit
        SharedUi.Loading -> AlertDialog(
            containerColor = PulseColors.SurfaceHigh,
            shape = RoundedCornerShape(20.dp),
            onDismissRequest = { main.dismissShared() },
            title = { Text("Lien reçu") },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(4.dp))
                    Text("Je cherche le titre…")
                }
            },
            confirmButton = { TextButton(onClick = { main.dismissShared() }) { Text("Annuler") } },
        )
        is SharedUi.Failed -> AlertDialog(
            containerColor = PulseColors.SurfaceHigh,
            shape = RoundedCornerShape(20.dp),
            onDismissRequest = { main.dismissShared() },
            title = { Text("Lien reçu") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = { main.dismissShared() }) { Text("Fermer") } },
        )
        is SharedUi.Ready -> if (s.content.playlist) AlertDialog(
            containerColor = PulseColors.SurfaceHigh,
            shape = RoundedCornerShape(20.dp),
            onDismissRequest = { main.dismissShared() },
            title = { Text("Importer la playlist") },
            text = {
                Text(
                    "« ${s.content.name} » (${tracksLabel(s.content.size)}) sera ajoutée à tes playlists." +
                        if (s.content.tracks.isEmpty()) " Pulse cherche chaque titre sur YouTube en arrière-plan, tu peux continuer à utiliser l'app." else "",
                )
            },
            confirmButton = { TextButton(onClick = { main.importShared(s.content) }) { Text("Importer") } },
            dismissButton = { TextButton(onClick = { main.dismissShared() }) { Text("Annuler") } },
        ) else AlertDialog(
            containerColor = PulseColors.SurfaceHigh,
            shape = RoundedCornerShape(20.dp),
            onDismissRequest = { main.dismissShared() },
            title = { Text(s.track?.title ?: s.content.wanted.firstOrNull()?.title ?: "Lien reçu") },
            text = {
                Column {
                    val artist = s.track?.artist ?: s.content.wanted.firstOrNull()?.artist.orEmpty()
                    if (artist.isNotBlank()) Text(artist, style = MaterialTheme.typography.bodyLarge)
                    if (s.track == null) Text("Introuvable sur YouTube.", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                Row {
                    s.track?.let { t ->
                        TextButton(onClick = { main.downloadOffline(listOf(t)); main.dismissShared() }) { Text("⤓") }
                        TextButton(onClick = { main.likeTracks(listOf(t)); main.dismissShared() }) { Text("♥ Favoris") }
                        TextButton(onClick = { main.play(listOf(t), 0); main.dismissShared() }) { Text("▶ Lire") }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { main.dismissShared() }) { Text("Fermer") } },
        )
    }
}
