package com.pulse.app.ui.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.pulse.app.domain.Track
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.PillToggle
import com.pulse.app.ui.components.ReorderState
import com.pulse.app.ui.components.rememberReorderState
import com.pulse.app.ui.components.reorderHandle
import com.pulse.app.ui.components.reorderItem
import com.pulse.app.ui.screens.PlayerCallbacks
import com.pulse.app.ui.screens.PlayerUi
import com.pulse.app.ui.theme.LocalCoverColors

@Immutable
data class QueueWindow(val from: Int, val to: Int, val current: Int, val playedBefore: Int, val moreAfter: Int) {
    val upcoming: IntRange get() = (current + 1) until to

    /** First visible list item when the panel opens: the current row with at most one played row above it, after the « déjà joué(s) » hint item. */
    val initialScrollIndex: Int get() = (if (playedBefore > 0) 1 else 0) + (current - from - 1).coerceAtLeast(0)

    companion object {
        const val PLAYED = 5
        const val AHEAD = 25

        fun of(size: Int, currentIndex: Int, backlog: Int): QueueWindow {
            if (size <= 0) return QueueWindow(0, 0, -1, 0, backlog.coerceAtLeast(0))
            val current = currentIndex.coerceIn(0, size - 1)
            val from = (current - PLAYED).coerceAtLeast(0)
            val to = (current + AHEAD + 1).coerceAtMost(size)
            return QueueWindow(from, to, current, from, (size - to) + backlog.coerceAtLeast(0))
        }
    }
}

fun upNextSubtitle(from: String?, autoplay: Boolean): String? = when {
    from != null && autoplay -> "Depuis $from · radio ∞ ensuite"
    from != null -> "Depuis $from"
    autoplay -> "radio ∞ ensuite"
    else -> null
}

@Composable
fun QueueHeader(ui: PlayerUi, callbacks: PlayerCallbacks, modifier: Modifier = Modifier) {
    val track = ui.track
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Artwork(track.artworkUri, 56.dp, shape = RoundedCornerShape(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { callbacks.openAlbum(track) },
                )
                if (track.artist.isNotBlank()) {
                    Text(
                        track.artist, color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { callbacks.openArtist(track.artist) },
                    )
                }
            }
            PlayerMenuButtons(track, ui.favorite)
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillToggle(ui.shuffle, callbacks::toggleShuffle, Modifier.weight(1f)) {
                Icon(Icons.Rounded.Shuffle, "Aléatoire", Modifier.size(18.dp), tint = Color.White)
            }
            PillToggle(ui.repeatMode != Player.REPEAT_MODE_OFF, callbacks::cycleRepeat, Modifier.weight(1f)) {
                Icon(
                    if (ui.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    "Répéter", Modifier.size(18.dp), tint = Color.White,
                )
            }
            PillToggle(ui.autoplay, { callbacks.setAutoplay(!ui.autoplay) }, Modifier.weight(1f)) {
                Text("∞", color = Color.White, fontSize = 18.sp, modifier = Modifier.semantics { contentDescription = "Radio infinie" })
            }
            if (ui.autoplay) {
                Box(
                    Modifier.weight(1f).height(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f))
                        .clickable(role = Role.Button, onClick = callbacks::regenerate),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Refresh, "Nouvelle suite", Modifier.size(18.dp), tint = Color.White) }
            }
        }
        Text("À suivre", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 18.dp))
        upNextSubtitle(ui.from, ui.autoplay)?.let {
            Text(it, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun QueuePanel(ui: PlayerUi, callbacks: PlayerCallbacks, modifier: Modifier = Modifier) {
    val queue = ui.queue
    if (queue.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            EmptyState(Icons.AutoMirrored.Rounded.QueueMusic, "File vide", "Lancez un titre pour remplir la file d'attente.")
        }
        return
    }
    val window = QueueWindow.of(queue.size, ui.currentIndex, ui.backlog)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = window.initialScrollIndex)
    val reorder = rememberReorderState(listState, queue.size, callbacks::moveInQueue)
    val muted = Color.White.copy(alpha = 0.6f)
    LazyColumn(modifier.fillMaxWidth().padding(top = 6.dp), state = listState) {
        if (window.playedBefore > 0) item(key = "played") {
            Text("… ${window.playedBefore} titre(s) déjà joué(s)", Modifier.padding(vertical = 6.dp), fontSize = 12.sp, color = muted)
        }
        for (index in window.from until window.to) {
            val t = queue[index]
            val key = "$index/${t.id}"
            item(key = key) {
                QueueRow(
                    track = t,
                    index = index,
                    itemKey = key,
                    window = window,
                    radio = index in ui.autoIndices,
                    reorder = reorder,
                    callbacks = callbacks,
                )
            }
        }
        if (window.upcoming.isEmpty() && window.moreAfter == 0) item(key = "nothing") {
            Text("Rien à suivre", Modifier.padding(vertical = 12.dp), fontSize = 14.sp, color = muted)
        }
        if (window.moreAfter > 0) item(key = "more") {
            Text("… et ${window.moreAfter} autre(s) titre(s) à suivre", Modifier.padding(vertical = 6.dp), fontSize = 12.sp, color = muted)
        }
    }
}

@Composable
private fun QueueRow(
    track: Track,
    index: Int,
    itemKey: String,
    window: QueueWindow,
    radio: Boolean,
    reorder: ReorderState,
    callbacks: PlayerCallbacks,
) {
    val current = index == window.current
    val played = index < window.current
    val accent = LocalCoverColors.current.accent
    val muted = Color.White.copy(alpha = 0.6f)
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .reorderItem(reorder, itemKey)
            .clip(RoundedCornerShape(10.dp))
            .background(if (current) accent.copy(alpha = 0.22f) else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clickable { callbacks.skipTo(index) }
                .padding(start = 6.dp, end = 4.dp)
                .semantics { if (current) contentDescription = "En cours" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Artwork(track.artworkUri, 42.dp, shape = RoundedCornerShape(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    (if (radio) "∞ " else "") + track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                    color = when {
                        current -> accent
                        played -> Color.White.copy(alpha = 0.5f)
                        else -> Color.White
                    },
                )
                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = if (played) muted.copy(alpha = 0.4f) else muted)
            }
        }
        if (!current) {
            IconButton(onClick = { callbacks.removeFromQueue(index) }, Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Close, "Retirer de la file", Modifier.size(18.dp), tint = Color.White.copy(alpha = 0.45f))
            }
        }
        if (index in window.upcoming) {
            Box(
                Modifier.size(40.dp).reorderHandle(reorder, itemKey, index, window.upcoming)
                    .semantics { contentDescription = "Déplacer ${track.title}" },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.DragHandle, null, tint = Color.White.copy(alpha = 0.4f)) }
        } else {
            Box(Modifier.size(40.dp))
        }
    }
}
