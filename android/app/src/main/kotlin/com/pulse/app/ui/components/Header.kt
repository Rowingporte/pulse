package com.pulse.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.MoreHoriz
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.theme.LocalCoverColors

/** Tab header (D1): large title · 💻 when a PC is paired · « Shazam » · ⋯ (« Soirée », « Réglages »). */
@Composable
fun ScreenHeader(
    title: String,
    nav: PulseNavigator,
    paired: Boolean,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    Column(modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title, style = MaterialTheme.typography.displaySmall, color = Color.White, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (paired) PcIndicator(onClick = nav::openRemote)
            ShazamButton()
            HeaderMenu(nav)
        }
        if (subtitle != null) Text(
            subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
fun ScreenHeader(title: String, main: MainViewModel, nav: PulseNavigator, modifier: Modifier = Modifier, subtitle: String? = null) {
    val pairing by main.pairing.collectAsStateWithLifecycle()
    ScreenHeader(title, nav, pairing != null, modifier, subtitle)
}

/** 💻 shown while a PC is paired (D4): opens the remote. */
@Composable
fun PcIndicator(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) { Icon(Icons.Rounded.Computer, "Télécommande du PC", tint = Color.White) }
}

@Composable
private fun HeaderMenu(nav: PulseNavigator) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreHoriz, "Plus", tint = Color.White) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Soirée") }, onClick = { open = false; nav.openParty() })
            DropdownMenuItem(text = { Text("Réglages") }, onClick = { open = false; nav.openSettings() })
        }
    }
}

/** Cover-coloured glow behind a tab header (mockup Accueil / Bibliothèque): static, drawn once per colour. */
@Composable
fun HeaderTint(modifier: Modifier = Modifier) {
    val tint = LocalCoverColors.current.base
    Box(
        modifier.fillMaxWidth().height(420.dp).drawBehind {
            drawRect(
                Brush.radialGradient(
                    listOf(tint.copy(alpha = 0.55f), Color.Transparent),
                    center = Offset(size.width * 0.4f, size.height * 0.15f),
                    radius = size.width * 0.9f,
                ),
            )
        },
    )
}
