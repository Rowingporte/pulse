package com.pulse.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.theme.LocalCoverColors
import com.pulse.app.ui.theme.rememberMotionAllowed
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** What the mini-player shows; built from PlayerState with distinctUntilChanged so position ticks never reach it. */
@Immutable
data class NowPlaying(val track: Track, val playing: Boolean, val buffering: Boolean, val canNext: Boolean, val durationMs: Long)

/** Floating mini-player (A8): glass tinted by the cover, marquee title (D7), 2 dp progress read in the draw phase. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MiniPlayer(
    now: NowPlaying,
    progress: () -> Float,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
) {
    val colors = LocalCoverColors.current
    val track = now.track
    val marquee = rememberMarqueeOnce(track.id, rememberMotionAllowed(now.playing && active))
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.bgTop.copy(alpha = 0.85f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .semantics { contentDescription = "Mini-lecteur" },
    ) {
        Row(
            Modifier.fillMaxWidth().height(60.dp).padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Artwork(track.artworkUri, 44.dp, shape = RoundedCornerShape(8.dp))
            Column(Modifier.weight(1f)) {
                key(track.id) {
                    val title = if (marquee) Modifier.basicMarquee(iterations = MARQUEE_PASSES, initialDelayMillis = MARQUEE_DELAY_MS) else Modifier
                    Text(track.title, maxLines = 1, overflow = if (marquee) TextOverflow.Clip else TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, modifier = title)
                }
                Text(
                    track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f),
                )
            }
            if (now.buffering) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = colors.accent)
                }
            } else {
                IconButton(onClick = onToggle) {
                    Icon(if (now.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now.playing) "Pause" else "Lecture", tint = Color.White)
                }
            }
            IconButton(onClick = onNext, enabled = now.canNext) {
                Icon(Icons.Rounded.SkipNext, "Suivant", tint = if (now.canNext) Color.White else Color.White.copy(alpha = 0.35f))
            }
        }
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.dp).drawBehind {
                drawRect(Color.White.copy(alpha = 0.12f))
                drawLine(colors.accent, Offset(0f, size.height / 2), Offset(size.width * progress().coerceIn(0f, 1f), size.height / 2), size.height)
            },
        )
    }
}

private const val MARQUEE_PASSES = 3
private const val MARQUEE_DELAY_MS = 1500

/**
 * D7 marquee budget: one run of [MARQUEE_PASSES] passes per track. A run interrupted after it started scrolling
 * (pause, background, player opened) is spent, so pause/play never restarts it; the title then stays ellipsized.
 */
@Composable
private fun rememberMarqueeOnce(trackId: String, allowed: Boolean): Boolean {
    var startedAt by remember(trackId) { mutableLongStateOf(-1L) }
    var spent by remember(trackId) { mutableStateOf(false) }
    val run = allowed && !spent
    LaunchedEffect(trackId, run) {
        val now = withFrameMillis { it }
        if (run) startedAt = now
        else if (startedAt >= 0 && now - startedAt >= MARQUEE_DELAY_MS) spent = true
    }
    return run
}

/**
 * Mini-player bound to the app: collects only what it shows. [active] is false while something covers it (the
 * full-screen player): the position stops polling and the marquee stops.
 */
@Composable
fun MiniPlayer(main: MainViewModel, onOpen: () -> Unit, modifier: Modifier = Modifier, active: Boolean = true) {
    val flow = remember(main) {
        main.playerState.map { s ->
            s.current?.let { NowPlaying(it, s.isPlaying, s.isBuffering, s.currentIndex < s.queue.lastIndex || s.repeatMode != 0, s.durationMs) }
        }.distinctUntilChanged()
    }
    val now by flow.collectAsStateWithLifecycle(null)
    val current = now ?: return
    val position = rememberPlaybackPosition(main, active)
    MiniPlayer(
        current,
        progress = { if (current.durationMs > 0) position.value.toFloat() / current.durationMs else 0f },
        onOpen = onOpen,
        onToggle = main.player::togglePlay,
        onNext = main.player::next,
        modifier = modifier,
        active = active,
    )
}
