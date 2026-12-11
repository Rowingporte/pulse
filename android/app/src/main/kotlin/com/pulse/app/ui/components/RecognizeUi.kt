package com.pulse.app.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.pulse.app.recognize.BubbleService
import com.pulse.app.recognize.RecognizeState
import com.pulse.app.ui.MainViewModel

/** Asks for the user's agreement (sound goes to Shazam) and the microphone permission once, then runs the action. */
class RecognizeGate(val request: (then: () -> Unit) -> Unit)

@Composable
fun rememberRecognizeGate(main: MainViewModel): RecognizeGate {
    val context = LocalContext.current
    val consent by main.recognizeConsent.collectAsState()
    var asking by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pending
        pending = null
        if (granted) action?.invoke() else main.notify("Permission du micro refusée")
    }
    fun withMic(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else { pending = action; permission.launch(Manifest.permission.RECORD_AUDIO) }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false; pending = null },
        title = { Text("Reconnaître un titre") },
        text = {
            Text(
                "Pulse écoute avec le micro (de 4 à 13 secondes, jusqu'à ce que le titre soit trouvé) et envoie des empreintes de ce son à Shazam. " +
                    "C'est la seule fonction qui envoie des données sonores hors de ton téléphone. Elle passe par un accès non officiel à Shazam et peut cesser de marcher.",
            )
        },
        confirmButton = { TextButton(onClick = { asking = false; main.acceptRecognize(); pending?.let { action -> withMic(action) } }) { Text("Continuer") } },
        dismissButton = { TextButton(onClick = { asking = false; pending = null }) { Text("Annuler") } },
    )
    return remember(consent) {
        RecognizeGate { action -> if (consent) withMic(action) else { pending = action; asking = true } }
    }
}

/** Microphone button of the search bar: listens through the floating bubble when allowed, or in a dialog otherwise. */
@Composable
fun RecognizeButton(main: MainViewModel) {
    val context = LocalContext.current
    val gate = rememberRecognizeGate(main)
    IconButton(onClick = {
        gate.request { if (BubbleService.canShow(context)) BubbleService.listen(context, persistent = main.bubbleEnabled.value) else main.startRecognize() }
    }) { Icon(Icons.Rounded.Mic, "Reconnaître un titre") }
}

/** In-app answers: the result (a bit more visible than over other apps) and, without the overlay permission, the listening dialog. */
@Composable
fun RecognizeDialogs(main: MainViewModel) {
    val context = LocalContext.current
    val state by main.recognizeUi.collectAsState()
    when (val s = state) {
        RecognizeState.Idle -> Unit
        RecognizeState.Listening -> if (!BubbleService.canShow(context)) AlertDialog(
            onDismissRequest = { main.dismissRecognize() },
            title = { Text("J'écoute…") },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(4.dp))
                    Text("Approche le téléphone de la musique. J'arrête dès que je trouve (13 s maximum).")
                }
            },
            confirmButton = { TextButton(onClick = { main.dismissRecognize() }) { Text("Annuler") } },
        )
        is RecognizeState.Failed -> AlertDialog(
            onDismissRequest = { main.dismissRecognize() },
            title = { Text("Reconnaissance") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = { main.startRecognize() }) { Text("Réessayer") } },
            dismissButton = { TextButton(onClick = { main.dismissRecognize() }) { Text("Fermer") } },
        )
        is RecognizeState.Result -> AlertDialog(
            onDismissRequest = { main.dismissRecognize() },
            title = { Text("Titre reconnu") },
            text = {
                Column {
                    Text(s.match.title, style = MaterialTheme.typography.titleLarge)
                    Text(s.match.artist, style = MaterialTheme.typography.bodyLarge)
                    if (s.match.album.isNotBlank()) Text(s.match.album + if (s.match.year.isNotBlank()) " · ${s.match.year}" else "", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (s.track == null) Text("Introuvable sur YouTube.", modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                Row {
                    if (s.track != null) TextButton(onClick = { main.likeRecognized(s.track) }) { Text("♥ Favoris") }
                    if (s.track != null) TextButton(onClick = { main.playRecognized(s.track) }) { Text("▶ Lire") }
                }
            },
            dismissButton = { TextButton(onClick = { main.dismissRecognize() }) { Text("Fermer") } },
        )
    }
}
