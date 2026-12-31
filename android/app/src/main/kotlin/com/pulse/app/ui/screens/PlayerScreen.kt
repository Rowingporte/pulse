package com.pulse.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.pulse.app.core.Format
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.ShazamButton
import com.pulse.app.ui.components.rememberPlaybackPosition
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.nav.ShellState
import com.pulse.app.ui.screens.player.MeltedCover
import com.pulse.app.ui.screens.player.PlayerBackdrop
import com.pulse.app.ui.screens.player.PlayerMenuButtons
import com.pulse.app.ui.screens.player.QueueHeader
import com.pulse.app.ui.screens.player.QueuePanel
import com.pulse.app.ui.theme.PulseColors
import kotlin.math.abs

@Immutable
data class PlayerUi(
    val track: Track,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val quality: String = "",
    val favorite: Boolean = false,
    val autoplay: Boolean = false,
    val from: String? = null,
    val queue: List<Track> = listOf(track),
    val currentIndex: Int = 0,
    val autoIndices: Set<Int> = emptySet(),
    val backlog: Int = 0,
    val queueOpen: Boolean = false,
)

@Stable
interface PlayerCallbacks {
    fun close()
    fun openAlbum(track: Track)
    fun openArtist(name: String)
    fun togglePlay()
    fun next()
    fun previous()
    fun seekTo(positionMs: Long)
    fun toggleShuffle()
    fun cycleRepeat()
    fun setQueueOpen(open: Boolean)
    fun setAutoplay(on: Boolean)
    fun regenerate()
    fun skipTo(index: Int)
    fun moveInQueue(from: Int, to: Int)
    fun removeFromQueue(index: Int)
}

private class MainPlayerCallbacks(
    private val main: MainViewModel,
    private val nav: PulseNavigator,
    private val shell: ShellState,
) : PlayerCallbacks {
    override fun close() = shell.closePlayer()
    override fun openAlbum(track: Track) = nav.openOnlineAlbumOf(track)
    override fun openArtist(name: String) = nav.openArtist(name)
    override fun togglePlay() = main.player.togglePlay()
    override fun next() = main.player.next()
    override fun previous() = main.player.previous()
    override fun seekTo(positionMs: Long) = main.player.seekTo(positionMs)
    override fun toggleShuffle() = main.player.toggleShuffle()
    override fun cycleRepeat() = main.player.cycleRepeat()
    override fun setQueueOpen(open: Boolean) { shell.queueOpen = open }
    override fun setAutoplay(on: Boolean) = main.setSmart(main.smart.value.copy(autoplay = on))
    override fun regenerate() = main.regenerateRadio()
    override fun skipTo(index: Int) = main.player.skipTo(index)
    override fun moveInQueue(from: Int, to: Int) = main.player.moveInQueue(from, to)
    override fun removeFromQueue(index: Int) = main.player.removeFromQueue(index)
}

@Composable
fun PlayerScreen(main: MainViewModel, nav: PulseNavigator, shell: ShellState) {
    val state by main.playerState.collectAsStateWithLifecycle()
    val favorites by main.favoriteIds.collectAsStateWithLifecycle()
    val smart by main.smart.collectAsStateWithLifecycle()
    val from by main.playingFrom.collectAsStateWithLifecycle()
    val track = state.current

    LaunchedEffect(track == null) { if (track == null) shell.closePlayer() }
    if (track == null) return

    val position = rememberPlaybackPosition(main)
    val callbacks = remember(main, nav, shell) { MainPlayerCallbacks(main, nav, shell) }
    val ui = PlayerUi(
        track = track,
        playing = state.isPlaying,
        buffering = state.isBuffering,
        durationMs = state.durationMs,
        shuffle = state.shuffle,
        repeatMode = state.repeatMode,
        quality = state.quality,
        favorite = track.id in favorites,
        autoplay = smart.autoplay,
        from = from,
        queue = state.queue,
        currentIndex = state.currentIndex,
        autoIndices = state.autoIndices,
        backlog = state.backlog,
        queueOpen = shell.queueOpen,
    )
    PlayerContent(ui, position = { position.value }, callbacks = callbacks)
}

@Composable
fun PlayerContent(ui: PlayerUi, position: () -> Long, callbacks: PlayerCallbacks, modifier: Modifier = Modifier) {
    val track = ui.track
    BackHandler(enabled = ui.queueOpen) { callbacks.setQueueOpen(false) }
    Box(modifier.fillMaxSize().background(Color.Black)) {
        PlayerBackdrop(track.artworkUri, drifting = ui.playing && !ui.queueOpen, dimmed = ui.queueOpen)
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .swipeGestures(enabled = !ui.queueOpen, callbacks),
        ) {
            Box(
                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp).clickable(onClick = callbacks::close),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(width = 40.dp, height = 5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.5f))
                        .semantics { contentDescription = "Réduire" },
                )
            }
            if (ui.queueOpen) {
                QueueHeader(ui, callbacks, Modifier.padding(top = 12.dp))
                QueuePanel(ui, callbacks, Modifier.weight(1f))
            } else {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    MeltedCover(track.artworkUri, min(min(maxWidth + 48.dp, maxHeight), 360.dp), ui.playing)
                }
                TitleRow(ui, callbacks)
                if (ui.buffering) {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth().padding(top = 8.dp).height(2.dp),
                        color = Color.White, trackColor = Color.Transparent,
                    )
                }
            }
            SeekBar(position, ui.durationMs, ui.quality, callbacks::seekTo, Modifier.padding(top = 10.dp))
            Controls(ui.playing, callbacks)
            BottomRow(ui, callbacks)
        }
    }
}

private fun Modifier.swipeGestures(enabled: Boolean, callbacks: PlayerCallbacks): Modifier =
    if (!enabled) this else pointerInput(callbacks) {
        var dx = 0f
        var dy = 0f
        detectDragGestures(
            onDragStart = { dx = 0f; dy = 0f },
            onDragEnd = {
                when {
                    dy > 160f && dy > abs(dx) -> callbacks.close()
                    dx < -120f && abs(dx) > abs(dy) -> callbacks.next()
                    dx > 120f && abs(dx) > abs(dy) -> callbacks.previous()
                }
            },
        ) { change, amount ->
            change.consume()
            dx += amount.x
            dy += amount.y
        }
    }

@Composable
private fun TitleRow(ui: PlayerUi, callbacks: PlayerCallbacks) {
    val track = ui.track
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f)) {
            Text(
                track.title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 30.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { callbacks.openAlbum(track) },
            )
            if (track.artist.isNotBlank()) {
                Text(
                    track.artist, color = Color.White.copy(alpha = 0.65f), fontSize = 17.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp).clickable { callbacks.openArtist(track.artist) },
                )
            }
        }
        PlayerMenuButtons(track, ui.favorite)
    }
}

@Composable
private fun SeekBar(position: () -> Long, durationMs: Long, quality: String, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val now = position()
    val shown = if (dragging) (dragFraction * durationMs).toLong() else now
    val fraction = if (dragging) dragFraction else if (durationMs > 0) (now.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val muted = Color.White.copy(alpha = 0.55f)
    Column(modifier.fillMaxWidth()) {
        Slider(
            value = fraction,
            onValueChange = { dragging = true; dragFraction = it },
            onValueChangeFinished = {
                if (dragging) onSeek((dragFraction * durationMs).toLong())
                dragging = false
            },
            enabled = durationMs > 0,
            colors = SliderDefaults.colors(
                thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                disabledThumbColor = Color.White.copy(alpha = 0.5f), disabledInactiveTrackColor = Color.White.copy(alpha = 0.18f),
            ),
            modifier = Modifier.height(28.dp).semantics { contentDescription = "Progression" },
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(Format.duration(shown), color = muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text(
                quality, maxLines = 1, fontSize = 11.sp, textAlign = TextAlign.Center,
                color = if ("Hi-Res" in quality) PulseColors.Coral else muted,
                fontWeight = if ("Hi-Res" in quality) FontWeight.Bold else FontWeight.Normal,
            )
            Text(
                "-" + Format.duration((durationMs - shown).coerceAtLeast(0)), color = muted, fontSize = 11.sp,
                textAlign = TextAlign.End, modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun Controls(playing: Boolean, callbacks: PlayerCallbacks) {
    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        IconButton(onClick = callbacks::previous, Modifier.size(64.dp)) {
            Icon(Icons.Rounded.SkipPrevious, "Précédent", Modifier.size(44.dp), tint = Color.White)
        }
        IconButton(onClick = callbacks::togglePlay, Modifier.size(80.dp)) {
            Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Lecture", Modifier.size(62.dp), tint = Color.White)
        }
        IconButton(onClick = callbacks::next, Modifier.size(64.dp)) {
            Icon(Icons.Rounded.SkipNext, "Suivant", Modifier.size(44.dp), tint = Color.White)
        }
    }
}

@Composable
private fun BottomRow(ui: PlayerUi, callbacks: PlayerCallbacks) {
    val off = Color.White.copy(alpha = 0.5f)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = callbacks::toggleShuffle) {
            Icon(Icons.Rounded.Shuffle, if (ui.shuffle) "Aléatoire activé" else "Aléatoire désactivé", tint = if (ui.shuffle) Color.White else off)
        }
        IconButton(
            onClick = { callbacks.setQueueOpen(!ui.queueOpen) },
            modifier = Modifier.clip(CircleShape).background(if (ui.queueOpen) Color.White.copy(alpha = 0.92f) else Color.Transparent),
        ) {
            Icon(Icons.AutoMirrored.Rounded.QueueMusic, "File d'attente", tint = if (ui.queueOpen) Color.Black else Color.White)
        }
        ShazamButton(compact = true)
        IconButton(onClick = callbacks::cycleRepeat) {
            Icon(
                if (ui.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                when (ui.repeatMode) {
                    Player.REPEAT_MODE_ONE -> "Répéter le titre"
                    Player.REPEAT_MODE_ALL -> "Répéter la file"
                    else -> "Répétition désactivée"
                },
                tint = if (ui.repeatMode != Player.REPEAT_MODE_OFF) Color.White else off,
            )
        }
    }
}
