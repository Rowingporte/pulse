package com.pulse.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pulse.app.core.Format
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.theme.PulseColors

/** Set by the nav host: tapping an artist name in any row opens that artist. */
val LocalOpenArtist = androidx.compose.runtime.staticCompositionLocalOf<((String) -> Unit)?> { null }

data class MenuAction(val label: String, val onClick: () -> Unit)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    main: MainViewModel,
    isCurrent: Boolean,
    isFavorite: Boolean,
    modifier: Modifier = Modifier,
    extraMenu: List<MenuAction> = emptyList(),
    /** Why this track is suggested (recommendations). */
    reason: String? = null,
    /** Search results: ♥ (like without playing) and ⏭ (play after the current track) right in the row. */
    quickActions: Boolean = false,
    onClick: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val selection = LocalSelection.current
    val tap = { if (selection?.active == true) selection.toggle(track) else onClick() }
    Row(
        modifier.fillMaxWidth()
            .background(if (selection?.contains(track) == true) PulseColors.Violet.copy(alpha = 0.18f) else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(onClick = tap, onLongClick = selection?.let { s -> { s.toggle(track) } }).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (selection?.active == true) androidx.compose.material3.Checkbox(checked = selection.contains(track), onCheckedChange = { selection.toggle(track) })
        Artwork(track.artworkUri, 52.dp)
        Column(Modifier.weight(1f)) {
            Text(
                track.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) PulseColors.Violet else MaterialTheme.colorScheme.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (isCurrent) Icon(Icons.Rounded.Equalizer, null, tint = PulseColors.Violet, modifier = Modifier.size(14.dp))
                if (isFavorite) Icon(Icons.Rounded.Favorite, null, tint = PulseColors.Coral, modifier = Modifier.size(12.dp))
                val openArtist = LocalOpenArtist.current
                if (reason == null && openArtist != null && track.artist.isNotBlank()) {
                    Text(
                        track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f, fill = false).clickable { openArtist(track.artist) },
                    )
                    if (track.album.isNotBlank()) Text(
                        " · ${track.album}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                } else Text(
                    reason ?: listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        if (track.source != SourceType.LOCAL && !quickActions) SourceBadge(track.source)
        if (quickActions) {
            IconButton(onClick = { main.toggleFavorite(track) }, Modifier.size(40.dp)) {
                Icon(
                    if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    if (isFavorite) "Retirer des favoris" else "Aimer sans lancer",
                    tint = if (isFavorite) PulseColors.Coral else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { main.playNext(track) }, Modifier.size(40.dp)) {
                Icon(Icons.Rounded.PlaylistAdd, "Jouer après", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (track.durationMs > 0) {
            Text(Format.duration(track.durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Options") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.widthIn(min = 220.dp)) {
                val toPc = main.onPc.collectAsState().value
                DropdownMenuItem(text = { Text(if (toPc) "💻 Lire ensuite sur le PC" else "Lire ensuite") }, onClick = { menu = false; main.playNext(track) })
                DropdownMenuItem(text = { Text(if (toPc) "💻 Ajouter à la file du PC" else "Ajouter à la file d'attente") }, onClick = { menu = false; main.addToQueue(track) })
                DropdownMenuItem(
                    text = { Text(if (isFavorite) "Retirer des favoris" else "Ajouter aux favoris") },
                    onClick = { menu = false; main.toggleFavorite(track) },
                )
                DropdownMenuItem(text = { Text("Ajouter à une playlist") }, onClick = { menu = false; main.askPlaylist(track) })
                if (main.pairing.collectAsState().value != null && !main.onPc.collectAsState().value) {
                    DropdownMenuItem(text = { Text("💻 Lire sur le PC") }, onClick = { menu = false; main.playOnPc(track) })
                    DropdownMenuItem(text = { Text("💻 Lire ensuite sur le PC") }, onClick = { menu = false; main.pcEnqueue(track, next = true) })
                    DropdownMenuItem(text = { Text("💻 Ajouter à la file du PC") }, onClick = { menu = false; main.pcEnqueue(track, next = false) })
                }
                if (track.source != SourceType.LOCAL) {
                    val saved = main.isOffline(track)
                    DropdownMenuItem(
                        text = { Text(if (saved) "Supprimer le téléchargement" else "⤓ Télécharger") },
                        onClick = { menu = false; if (saved) main.removeOffline(track) else main.downloadOffline(listOf(track)) },
                    )
                }
                DropdownMenuItem(text = { Text("👍 Plus comme ça") }, onClick = { menu = false; main.feedback(track, 1) })
                DropdownMenuItem(text = { Text("👎 Pas intéressé") }, onClick = { menu = false; main.feedback(track, -1) })
                extraMenu.forEach { a -> DropdownMenuItem(text = { Text(a.label) }, onClick = { menu = false; a.onClick() }) }
            }
        }
    }
}

@Composable
fun SourceBadge(source: SourceType) {
    androidx.compose.foundation.layout.Box(
        Modifier
            .padding(end = 2.dp)
            .then(Modifier),
    ) {
        Text(
            source.label,
            style = MaterialTheme.typography.labelMedium,
            color = PulseColors.Cyan,
            modifier = Modifier
                .androidxBorder()
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

private fun Modifier.androidxBorder(): Modifier =
    this.then(Modifier.border(1.dp, PulseColors.Cyan.copy(alpha = 0.5f), RoundedCornerShape(50)))
