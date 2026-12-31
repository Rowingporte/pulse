package com.pulse.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.theme.LocalCoverColors
import com.pulse.app.update.UpdateUi

@Immutable
class UpdateBannerCallbacks(
    val onDownload: () -> Unit = {},
    val onInstall: () -> Unit = {},
    val onAllow: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

@Composable
fun UpdateBannerSlot(main: MainViewModel) {
    val state by main.updateUi.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { main.updateResumed() }
    val callbacks = androidx.compose.runtime.remember(main) {
        UpdateBannerCallbacks(
            onDownload = main::downloadUpdate,
            onInstall = main::installUpdate,
            onAllow = main::allowUpdateInstall,
            onDismiss = main::dismissUpdate,
        )
    }
    UpdateBanner(state, callbacks)
}

@Composable
fun UpdateBanner(state: UpdateUi, callbacks: UpdateBannerCallbacks, modifier: Modifier = Modifier) {
    if (state is UpdateUi.Hidden) return
    val colors = LocalCoverColors.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(shape)
            .background(colors.bgTop.copy(alpha = 0.92f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), shape)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(title(state), color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                detail(state)?.let { Text(it, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp)) }
            }
            action(state, callbacks)?.let { (label, onClick) ->
                TextButton(onClick = onClick) { Text(label, color = colors.accent, fontWeight = FontWeight.SemiBold) }
            }
            IconButton(onClick = callbacks.onDismiss, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Ignorer", tint = Color.White.copy(alpha = 0.6f))
            }
        }
        if (state is UpdateUi.Downloading && state.progress != null) {
            LinearProgressIndicator(
                progress = { state.progress },
                color = colors.accent,
                trackColor = Color.White.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth().padding(end = 12.dp, top = 2.dp, bottom = 4.dp),
            )
        }
    }
}

private fun title(state: UpdateUi): String = when (state) {
    is UpdateUi.Available -> "Nouvelle version ${state.version} disponible"
    is UpdateUi.Downloading -> "Téléchargement de la version ${state.version}…" + (state.progress?.let { " ${(it * 100).toInt()} %" } ?: "")
    is UpdateUi.NeedsPermission -> "Version ${state.version} téléchargée"
    is UpdateUi.Ready -> "Version ${state.version} prête à installer"
    is UpdateUi.Failed -> "Mise à jour ${state.version}"
    UpdateUi.Hidden -> ""
}

private fun detail(state: UpdateUi): String? = when (state) {
    is UpdateUi.NeedsPermission -> "Pour l'installer, autorise Pulse à « installer des applis inconnues », puis reviens ici."
    is UpdateUi.Failed -> state.message
    else -> null
}

private fun action(state: UpdateUi, callbacks: UpdateBannerCallbacks): Pair<String, () -> Unit>? = when (state) {
    is UpdateUi.Available -> "Télécharger" to callbacks.onDownload
    is UpdateUi.NeedsPermission -> "Autoriser" to callbacks.onAllow
    is UpdateUi.Ready -> "Installer" to callbacks.onInstall
    is UpdateUi.Failed -> "Réessayer" to callbacks.onDownload
    is UpdateUi.Downloading, UpdateUi.Hidden -> null
}
