package com.pulse.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pulse.app.playback.PlayerState
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.theme.PulseColors

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun MiniPlayer(state: PlayerState, main: MainViewModel, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val track = state.current ?: return
    val position by remember { main.player.positionFlow() }.collectAsState(initial = 0L)
    Column(
        modifier
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(com.pulse.app.ui.theme.PulseColors.r(14).dp))
            .background(PulseColors.SurfaceHigh)
            .clickable(onClick = onOpen)
            .semantics { contentDescription = "Mini-lecteur" },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Artwork(track.artworkUri, 44.dp, shape = RoundedCornerShape(com.pulse.app.ui.theme.PulseColors.r(8).dp))
            Column(Modifier.weight(1f)) {
                Text(track.title, maxLines = 1, style = MaterialTheme.typography.titleMedium, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1500))
                Text(
                    track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (track.source != com.pulse.app.domain.SourceType.LOCAL) DownloadButton(track, main)
            if (state.isBuffering) {
                Box(Modifier.padding(12.dp)) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = PulseColors.Violet) }
            } else {
                IconButton(onClick = { main.player.togglePlay() }) {
                    Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.isPlaying) "Pause" else "Lecture")
                }
            }
            IconButton(onClick = { main.player.next() }, enabled = state.currentIndex < state.queue.lastIndex || state.repeatMode != 0) {
                Icon(Icons.Rounded.SkipNext, "Suivant")
            }
        }
        val progress = if (state.durationMs > 0) (position.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
        LinearProgressIndicator(
            progress = { progress }, modifier = Modifier.fillMaxWidth().height(2.dp),
            color = PulseColors.Violet, trackColor = PulseColors.Surface,
        )
    }
}
