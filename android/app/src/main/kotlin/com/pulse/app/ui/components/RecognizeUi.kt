package com.pulse.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.domain.Track
import com.pulse.app.recognize.BubbleService
import com.pulse.app.recognize.BubbleView
import com.pulse.app.recognize.RecognizeState
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.theme.LocalCoverColors
import com.pulse.app.ui.theme.PulseColors
import com.pulse.app.ui.theme.rememberCoverLook

@Immutable
class RecognizeCallbacks(
    val onDismiss: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onLike: (Track) -> Unit = {},
    val onPlay: (Track) -> Unit = {},
)

@Composable
fun RecognizeDialogs(main: MainViewModel) {
    val context = LocalContext.current
    val state by main.recognizeUi.collectAsStateWithLifecycle()
    val bubble by main.bubbleEnabled.collectAsStateWithLifecycle()
    val callbacks = remember(main) {
        RecognizeCallbacks(
            onDismiss = main::dismissRecognize,
            onRetry = main::startRecognize,
            onLike = main::likeRecognized,
            onPlay = main::playRecognized,
        )
    }
    RecognizeContent(state, showListening = !BubbleService.canShow(context) && !bubble, callbacks)
}

@Composable
fun RecognizeContent(
    state: RecognizeState,
    showListening: Boolean,
    callbacks: RecognizeCallbacks,
) {
    when (state) {
        RecognizeState.Idle -> Unit
        RecognizeState.Listening -> if (showListening) AlertDialog(
            onDismissRequest = callbacks.onDismiss,
            containerColor = PulseColors.SurfaceHigh,
            shape = RoundedCornerShape(20.dp),
            title = { Text("J'écoute…") },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(4.dp), color = LocalCoverColors.current.accent)
                    Text("Approche le téléphone de la musique. J'arrête dès que je trouve (13 s maximum).")
                }
            },
            confirmButton = { TextButton(onClick = callbacks.onDismiss) { Text("Annuler", color = Color.White) } },
        )
        is RecognizeState.Failed -> AlertDialog(
            onDismissRequest = callbacks.onDismiss,
            containerColor = PulseColors.SurfaceHigh,
            shape = RoundedCornerShape(20.dp),
            title = { Text("Reconnaissance") },
            text = { Text(state.message) },
            confirmButton = { TextButton(onClick = callbacks.onRetry) { Text("Réessayer", color = LocalCoverColors.current.accent) } },
            dismissButton = { TextButton(onClick = callbacks.onDismiss) { Text("Fermer", color = Color.White) } },
        )
        is RecognizeState.Result -> RecognizeResultSheet(state, callbacks)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecognizeResultSheet(result: RecognizeState.Result, callbacks: RecognizeCallbacks) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val match = result.match
    val art = match.artworkUrl.ifBlank { null }
    val look = rememberCoverLook(art)
    val colors = look.colors
    ModalBottomSheet(
        onDismissRequest = callbacks.onDismiss,
        sheetState = sheetState,
        containerColor = colors.bgTop,
        dragHandle = { BottomSheetDefaults.DragHandle(color = Color.White.copy(alpha = 0.4f)) },
    ) {
        CompositionLocalProvider(LocalCoverColors provides colors) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(colors.bgTop, colors.bgBottom)))
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Titre reconnu", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(16.dp))
                Artwork(art, 220.dp, shape = RoundedCornerShape(14.dp))
                Spacer(Modifier.height(20.dp))
                Text(
                    match.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(match.artist, color = Color.White.copy(alpha = 0.8f), fontSize = 17.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (match.album.isNotBlank()) Text(
                    match.album + if (match.year.isNotBlank()) " · ${match.year}" else "",
                    color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(Modifier.height(24.dp))
                val track = result.track
                if (track == null) {
                    Text("Introuvable sur YouTube.", color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SheetButton("♥ Favoris", Color.White.copy(alpha = 0.16f), Color.White, Modifier.weight(1f)) { callbacks.onLike(track) }
                        SheetButton("▶ Lire", colors.accent, colors.onAccent, Modifier.weight(1f)) { callbacks.onPlay(track) }
                    }
                }
                TextButton(onClick = callbacks.onDismiss, modifier = Modifier.padding(top = 8.dp)) { Text("Fermer", color = Color.White.copy(alpha = 0.8f)) }
            }
        }
    }
}

@Composable
private fun SheetButton(text: String, background: Color, content: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(50.dp).clip(CircleShape).background(background).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = content, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
}

@Composable
fun InAppBubble(main: MainViewModel) {
    val context = LocalContext.current
    val enabled by main.bubbleEnabled.collectAsStateWithLifecycle()
    if (!enabled || BubbleService.canShow(context)) return
    val state by main.recognizeUi.collectAsStateWithLifecycle()
    val gate by rememberUpdatedState(rememberRecognizeGate(main))
    val density = LocalDensity.current
    val canvas = 84.dp
    val core = with(density) { 50.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val sizePx = with(density) { canvas.toPx() }
        val edge = (sizePx - core) / 2f
        var x by remember(widthPx) { mutableFloatStateOf(widthPx - sizePx + edge) }
        var y by remember(heightPx) { mutableFloatStateOf(heightPx * 0.38f) }
        AndroidView(
            factory = { BubbleView(it, core) },
            update = { it.listening = state == RecognizeState.Listening },
            modifier = Modifier
                .offset { IntOffset(x.toInt(), y.toInt()) }
                .size(canvas)
                .pointerInput(Unit) {
                    detectTapGestures {
                        if (state == RecognizeState.Listening) main.dismissRecognize() else gate.request { if (!BubbleService.listen(context)) main.startRecognize() }
                    }
                }
                .pointerInput(widthPx) {
                    detectDragGestures(onDragEnd = {
                        x = if (x + sizePx / 2 < widthPx / 2) -edge else widthPx - sizePx + edge
                        y = y.coerceIn(0f, heightPx - sizePx)
                    }) { change, drag ->
                        change.consume()
                        x += drag.x
                        y += drag.y
                    }
                },
        )
    }
}
