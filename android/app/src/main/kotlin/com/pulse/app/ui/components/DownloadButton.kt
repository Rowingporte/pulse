package com.pulse.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.theme.PulseColors

@Composable
fun DownloadButton(track: Track, main: MainViewModel) {
    val downloads by main.offlineState.collectAsState()
    val pending = downloads.pending.any { it.uri == track.uri }
    val saved = !pending && main.isOffline(track)
    IconButton(onClick = { if (!saved && !pending) main.downloadOffline(listOf(track)) }) {
        when {
            saved -> Icon(Icons.Rounded.DownloadDone, "Téléchargé", tint = PulseColors.Violet)
            pending -> Icon(Icons.Rounded.Downloading, "Téléchargement en cours")
            else -> Icon(Icons.Rounded.Download, "Télécharger")
        }
    }
}
