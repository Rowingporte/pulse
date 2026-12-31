package com.pulse.app.ui.screens.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pulse.app.domain.Track
import com.pulse.app.ui.components.MenuItems
import com.pulse.app.ui.components.ShazamButton
import com.pulse.app.ui.components.TrackRow
import com.pulse.app.ui.theme.LocalCoverColors

typealias PlayTracks = (tracks: List<Track>, index: Int, shuffle: Boolean) -> Unit

/** Top of a Bibliothèque sub-screen: ← · « Shazam », large title, optional [chips], then the filter field (A53). */
@Composable
fun LibraryPageHeader(
    title: String,
    onBack: () -> Unit,
    filter: String,
    onFilter: (String) -> Unit,
    filterHint: String,
    modifier: Modifier = Modifier,
    chips: (@Composable () -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Retour", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            ShazamButton()
        }
        Text(
            title, style = MaterialTheme.typography.headlineLarge, color = Color.White, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        if (chips != null) Column(Modifier.padding(top = 6.dp)) { chips() }
        FilterField(filter, onFilter, filterHint)
    }
}

@Composable
fun FilterField(value: String, onChange: (String) -> Unit, hint: String) {
    val accent = LocalCoverColors.current.accent
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        placeholder = { Text(hint) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = { if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Rounded.Close, "Effacer") } },
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = Color.White.copy(alpha = 0.08f),
            focusedContainerColor = Color.White.copy(alpha = 0.10f),
            unfocusedBorderColor = Color.Transparent,
            focusedBorderColor = accent,
            cursorColor = accent,
        ),
    )
}

/** Track rows of a library list; [byPosition] keys rows by index (history repeats tracks). */
fun LazyListScope.trackItems(
    list: List<Track>,
    currentId: String?,
    favIds: Set<String>,
    onPlay: PlayTracks,
    byPosition: Boolean = false,
    menu: ((Track) -> MenuItems)? = null,
) {
    items(list.size, key = { if (byPosition) "p$it" else list[it].id }) { i ->
        val t = list[i]
        val extra = if (menu == null) MenuItems.None else remember(t) { menu(t) }
        TrackRow(t, currentId == t.id, t.id in favIds, extraMenu = extra) { onPlay(list, i, false) }
    }
}
