package com.pulse.app.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.recognize.BubbleService
import com.pulse.app.recognize.RecognizeState
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.theme.LocalCoverColors
import com.pulse.app.ui.theme.rememberAnimationsEnabled
import com.pulse.app.ui.theme.rememberIsResumed

/** Asks for the user's agreement (sound goes to Shazam) and the microphone permission once, then runs the action. */
class RecognizeGate(val request: (then: () -> Unit) -> Unit)

@Composable
fun rememberRecognizeGate(main: MainViewModel): RecognizeGate {
    val context = LocalContext.current
    val consent by main.recognizeConsent.collectAsStateWithLifecycle()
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
        gate.request { if (!BubbleService.listen(context)) main.startRecognize() }
    }) { Icon(Icons.Rounded.Mic, "Reconnaître un titre") }
}

/** Song recognition as seen by the « Shazam » buttons: tap listens, tap again while listening cancels. */
@Stable
interface Recognition {
    val listening: Boolean
    fun recognize()

    object None : Recognition {
        override val listening = false
        override fun recognize() = Unit
    }
}

val LocalRecognition = staticCompositionLocalOf<Recognition> { Recognition.None }

private class MainRecognition(
    private val state: State<RecognizeState>,
    private val start: State<() -> Unit>,
    private val cancel: () -> Unit,
) : Recognition {
    override val listening get() = state.value == RecognizeState.Listening
    override fun recognize() = if (listening) cancel() else start.value()
}

@Composable
fun rememberRecognition(main: MainViewModel): Recognition {
    val context = LocalContext.current
    val gate = rememberRecognizeGate(main)
    val state = main.recognizeUi.collectAsStateWithLifecycle()
    val start = rememberUpdatedState { gate.request { if (!BubbleService.listen(context)) main.startRecognize() } }
    return remember(main) { MainRecognition(state, start, main::dismissRecognize) }
}

/**
 * « Shazam » entry point: a labelled pill (tab headers) or, [compact], an icon button (player bottom row).
 * The ring pulses only while listening, with the app resumed and system animations on.
 */
@Composable
fun ShazamButton(modifier: Modifier = Modifier, compact: Boolean = false, recognition: Recognition = LocalRecognition.current) {
    val listening = recognition.listening
    val ring = listening && rememberIsResumed() && rememberAnimationsEnabled()
    val accent = LocalCoverColors.current.accent
    val pulse = if (ring) {
        rememberInfiniteTransition(label = "shazam").animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "ring")
    } else null
    val ringModifier = Modifier.drawBehind {
        if (listening) {
            val k = pulse?.value ?: 1f
            val grow = 3.dp.toPx() * k
            drawRoundRect(
                color = accent.copy(alpha = 0.9f - 0.5f * k),
                topLeft = Offset(-grow, -grow),
                size = Size(size.width + 2 * grow, size.height + 2 * grow),
                cornerRadius = CornerRadius(size.height / 2 + grow),
                style = Stroke(width = 2.dp.toPx()),
            )
        }
    }
    if (compact) {
        Box(modifier, contentAlignment = Alignment.Center) {
            IconButton(onClick = recognition::recognize, modifier = ringModifier.semantics { contentDescription = "Shazam" }) {
                Icon(Icons.Rounded.GraphicEq, null, tint = Color.White)
            }
        }
    } else {
        Pill(
            text = "Shazam",
            onClick = recognition::recognize,
            modifier = modifier.then(ringModifier),
            icon = Icons.Rounded.GraphicEq,
        )
    }
}
