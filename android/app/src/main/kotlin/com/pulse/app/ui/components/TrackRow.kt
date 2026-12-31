package com.pulse.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulse.app.core.Format
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import com.pulse.app.ui.theme.LocalCoverColors
import com.pulse.app.ui.theme.PulseColors

/**
 * One track in any list. Parameters are stable; actions come from [LocalTrackActions].
 * [quickActions]: search results show ♥ (like without playing) and « Jouer après » in the row.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    isCurrent: Boolean,
    isFavorite: Boolean,
    modifier: Modifier = Modifier,
    extraMenu: MenuItems = MenuItems.None,
    reason: String? = null,
    quickActions: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val actions = LocalTrackActions.current
    val selection = LocalSelection.current
    val selecting = selection?.active == true
    val selected = selection?.contains(track) == true
    val accent = if (selected || isCurrent) LocalCoverColors.current.accent else Color.Unspecified
    Row(
        modifier.fillMaxWidth()
            .background(if (selected) accent.copy(alpha = 0.18f) else Color.Transparent)
            .combinedClickable(
                onClick = { if (selecting) selection?.toggle(track) else onClick() },
                onLongClick = selection?.let { s -> { s.toggle(track) } },
            )
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (selecting) Checkbox(checked = selected, onCheckedChange = { selection?.toggle(track) })
        Artwork(track.artworkUri, 52.dp)
        Column(Modifier.weight(1f)) {
            Text(
                track.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) accent else MaterialTheme.colorScheme.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (isCurrent) Icon(Icons.Rounded.Equalizer, "En cours", tint = accent, modifier = Modifier.size(14.dp))
                if (isFavorite) Icon(Icons.Rounded.Favorite, "Favori", tint = PulseColors.Coral, modifier = Modifier.size(12.dp))
                SourceBadge(track.source)
                if (reason == null && track.artist.isNotBlank()) {
                    Text(
                        track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = if (selecting) Modifier else Modifier.clickable { actions.openArtist(track.artist) },
                    )
                    if (track.album.isNotBlank()) Text(
                        "· ${track.album}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                } else Text(
                    reason ?: track.album,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (quickActions) {
                IconButton(onClick = { actions.toggleFavorite(track) }, Modifier.size(40.dp)) {
                    Icon(
                        if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        if (isFavorite) "Retirer des favoris" else "Aimer sans lancer",
                        tint = if (isFavorite) PulseColors.Coral else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { actions.playNext(track) }, Modifier.size(40.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Jouer après", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (track.durationMs > 0) {
                Text(Format.duration(track.durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TrackMenuButton(track, isFavorite, extraMenu)
            trailing?.invoke()
        }
    }
}

@Composable
fun TrackMenuButton(track: Track, isFavorite: Boolean, extraMenu: MenuItems = MenuItems.None) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, "Options") }
        TrackMenu(track, isFavorite, open, onDismiss = { open = false }, extraMenu = extraMenu)
    }
}

/** Track menu (A69): queue, ♥, playlist, PC, download / « Libérer l'espace », 👎 and « Retirer l'avis », then [extraMenu]. */
@Composable
fun TrackMenu(track: Track, isFavorite: Boolean, expanded: Boolean, onDismiss: () -> Unit, extraMenu: MenuItems = MenuItems.None) {
    if (!expanded) return
    val actions = LocalTrackActions.current
    DropdownMenu(expanded = true, onDismissRequest = onDismiss, modifier = Modifier.widthIn(min = 220.dp)) {
        val toPc = actions.onPc
        MenuEntry(if (toPc) "💻 Lire ensuite sur le PC" else "Lire ensuite", onDismiss) { actions.playNext(track) }
        MenuEntry(if (toPc) "💻 Ajouter à la file du PC" else "Ajouter à la file d'attente", onDismiss) { actions.addToQueue(track) }
        MenuEntry(if (isFavorite) "Retirer des favoris" else "Ajouter aux favoris", onDismiss) { actions.toggleFavorite(track) }
        MenuEntry("Ajouter à une playlist", onDismiss) { actions.addToPlaylist(track) }
        if (actions.paired && !toPc) {
            MenuEntry("💻 Lire sur le PC", onDismiss) { actions.playOnPc(track) }
            MenuEntry("💻 Lire ensuite sur le PC", onDismiss) { actions.pcEnqueue(track, next = true) }
            MenuEntry("💻 Ajouter à la file du PC", onDismiss) { actions.pcEnqueue(track, next = false) }
        }
        when (actions.downloadState(track)) {
            DownloadState.LOCAL -> Unit
            DownloadState.NONE -> MenuEntry("⤓ Télécharger", onDismiss) { actions.download(listOf(track)) }
            DownloadState.PENDING -> MenuEntry("Téléchargement…", onDismiss, enabled = false) {}
            DownloadState.SAVED -> MenuEntry("Libérer l'espace", onDismiss) { actions.freeSpace(listOf(track)) }
        }
        MenuEntry("👎 Je n'aime pas", onDismiss) { actions.dislike(track) }
        if (actions.feedbackOf(track) != 0) MenuEntry("Retirer l'avis", onDismiss) { actions.clearFeedback(track) }
        extraMenu.items.forEach { a -> MenuEntry(a.label, onDismiss) { a.onClick() } }
    }
}

@Composable
private fun MenuEntry(label: String, onDismiss: () -> Unit, enabled: Boolean = true, action: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = { onDismiss(); action() })
}

/**
 * Discreet source mark (A68), Apple « E »-badge style: nothing for YouTube (the default source) and local files, a
 * tinted initial for the other sources; the full source name stays available to screen readers.
 */
@Composable
fun SourceBadge(source: SourceType) {
    if (source == SourceType.YOUTUBE || source == SourceType.LOCAL) return
    Box(
        Modifier
            .size(14.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(PulseColors.Cyan.copy(alpha = 0.22f))
            .clearAndSetSemantics { contentDescription = source.label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            source.label.take(1),
            color = PulseColors.Cyan,
            fontSize = 9.sp,
            lineHeight = 9.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
