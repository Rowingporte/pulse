package com.pulse.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.pulse.app.core.Format
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.theme.PulseColors

@Composable
fun PlayerScreen(main: MainViewModel, onClose: () -> Unit, onOpenArtist: (String) -> Unit = {}, onOpenAlbum: (com.pulse.app.domain.Track) -> Unit = {}) {
    val state by main.playerState.collectAsState()
    val favorites by main.favoriteIds.collectAsState()
    val track = state.current
    var showQueue by remember { mutableStateOf(false) }

    // Nothing to show once the queue is cleared.
    LaunchedEffect(track == null) { if (track == null) onClose() }
    if (track == null) return

    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    val position by remember { main.player.positionFlow() }.collectAsState(initial = 0L)
    val duration = state.durationMs
    val fraction = if (dragging) dragFraction else if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f

    val coverScale by animateFloatAsState(
        if (state.isPlaying) 1f else 0.9f, spring(dampingRatio = 0.7f, stiffness = 200f), label = "cover",
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(PulseColors.Glow, PulseColors.Background, PulseColors.Background)))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.KeyboardArrowDown, "Réduire", Modifier.size(32.dp)) }
            Text(
                "Lecture en cours", Modifier.weight(1f), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val smart by main.smart.collectAsState()
            IconButton(onClick = { main.setSmart(smart.copy(autoplay = !smart.autoplay)) }) {
                Text(
                    "∞", style = MaterialTheme.typography.titleLarge,
                    color = if (smart.autoplay) PulseColors.Violet else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { contentDescription = if (smart.autoplay) "Radio infinie activée" else "Radio infinie désactivée" },
                )
            }
            IconButton(onClick = main::regenerateRadio) { Icon(Icons.Rounded.Refresh, "Nouvelle suite") }
            IconButton(onClick = { showQueue = true }) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "File d'attente") }
        }

        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
            Artwork(
                track.artworkUri, null,
                Modifier.fillMaxWidth().aspectRatio(1f).scale(coverScale),
                shape = RoundedCornerShape(com.pulse.app.ui.theme.PulseColors.r(20).dp),
            )
            if (state.isBuffering) CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp)
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    track.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { onOpenAlbum(track) },
                )
                if (track.artist.isNotBlank()) Text(
                    track.artist, style = MaterialTheme.typography.bodyLarge.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    modifier = Modifier.clickable { onOpenArtist(track.artist) },
                )
                if (state.quality.isNotBlank()) Text(
                    state.quality, style = MaterialTheme.typography.labelSmall,
                    color = if ("Hi-Res" in state.quality) PulseColors.Coral else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, modifier = Modifier.padding(top = 2.dp),
                )
            }
            val fav = track.id in favorites
            IconButton(onClick = { main.toggleFavorite(track) }) {
                Icon(
                    if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    if (fav) "Retirer des favoris" else "Ajouter aux favoris",
                    tint = if (fav) PulseColors.Coral else MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = { main.feedback(track, -1); main.player.next() }) {
                Icon(Icons.Rounded.ThumbDown, "Je n'aime pas", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { main.askPlaylist(track) }) { Icon(Icons.Rounded.PlaylistAdd, "Ajouter à une playlist") }
        }

        Slider(
            value = fraction,
            onValueChange = { dragging = true; dragFraction = it },
            onValueChangeFinished = {
                main.player.seekTo((dragFraction * duration).toLong())
                dragging = false
            },
            enabled = duration > 0,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = PulseColors.Violet, inactiveTrackColor = PulseColors.SurfaceHigh),
            modifier = Modifier.semantics { contentDescription = "Progression" },
        )
        Row(Modifier.fillMaxWidth()) {
            val shown = if (dragging) (dragFraction * duration).toLong() else position
            Text(Format.duration(shown), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(Format.duration(duration), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Row(
            Modifier.fillMaxWidth().padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = { main.player.toggleShuffle() }) {
                Icon(Icons.Rounded.Shuffle, if (state.shuffle) "Aléatoire activé" else "Aléatoire désactivé", tint = if (state.shuffle) PulseColors.Violet else MaterialTheme.colorScheme.onSurface)
            }
            IconButton(onClick = { main.player.previous() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, "Précédent", Modifier.size(38.dp)) }
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(PulseColors.BrandBrush).clickable { main.player.togglePlay() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.isPlaying) "Pause" else "Lecture", Modifier.size(40.dp), tint = PulseColors.OnAccent)
            }
            IconButton(onClick = { main.player.next() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, "Suivant", Modifier.size(38.dp)) }
            IconButton(onClick = { main.player.cycleRepeat() }) {
                val on = state.repeatMode != Player.REPEAT_MODE_OFF
                Icon(
                    if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    when (state.repeatMode) { Player.REPEAT_MODE_ONE -> "Répéter le titre"; Player.REPEAT_MODE_ALL -> "Répéter la file"; else -> "Répétition désactivée" },
                    tint = if (on) PulseColors.Violet else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }

    if (showQueue) QueueSheet(main, onDismiss = { showQueue = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueSheet(main: MainViewModel, onDismiss: () -> Unit) {
    val state by main.playerState.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("File d'attente", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            androidx.compose.material3.OutlinedButton(onClick = main::regenerateRadio) {
                Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)); Text(" Nouvelle suite")
            }
        }
        if (state.queue.isEmpty()) {
            EmptyState(Icons.AutoMirrored.Rounded.QueueMusic, "File vide", "Lancez un titre pour remplir la file d'attente.")
        }
        LazyColumn(Modifier.navigationBarsPadding().height(480.dp)) {
            // A window (5 played, current, 25 ahead): a long list or radio tail stays readable; rows keep their real position.
            val cur = state.currentIndex.coerceAtLeast(0)
            val lo = (cur - 5).coerceAtLeast(0)
            val hi = (cur + 26).coerceAtMost(state.queue.size)
            if (lo > 0) item { Text("… $lo titre(s) déjà joué(s)", Modifier.padding(16.dp, 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            itemsIndexed(state.queue.subList(lo, hi), key = { i, t -> "${lo + i}/${t.id}" }) { rel, t ->
                val index = lo + rel
                val current = index == state.currentIndex
                Row(
                    Modifier.fillMaxWidth().clickable { main.player.skipTo(index) }.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Artwork(t.artworkUri, 44.dp)
                    Column(Modifier.weight(1f)) {
                        Text((if (index in state.autoIndices) "∞ " else "") + t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, color = if (current) PulseColors.Violet else MaterialTheme.colorScheme.onSurface)
                        Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { main.player.moveInQueue(index, index - 1) }, enabled = index > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "Monter") }
                    IconButton(onClick = { main.player.moveInQueue(index, index + 1) }, enabled = index < state.queue.lastIndex) { Icon(Icons.Rounded.KeyboardArrowDown, "Descendre") }
                    IconButton(onClick = { main.player.removeFromQueue(index) }) { Icon(Icons.Rounded.Close, "Retirer de la file") }
                }
            }
            if (hi < state.queue.size || state.backlog > 0) item { Text("… et ${maxOf(0, state.queue.size - hi) + state.backlog} autre(s) titre(s) à suivre", Modifier.padding(16.dp, 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
