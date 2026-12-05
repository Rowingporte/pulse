package com.pulse.app.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.pulse.app.PulseApp
import com.pulse.app.domain.Track
import com.pulse.app.domain.party.shareText
import kotlinx.coroutines.launch

fun sharePlaylist(context: Context, title: String, tracks: List<Track>) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, shareText(title, tracks))
    context.startActivity(Intent.createChooser(send, "Envoyer la playlist").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun qrBitmap(text: String): Bitmap {
    val size = 600
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

@Composable
fun PartyScreen(onBack: () -> Unit, bottomPadding: Dp) {
    val context = LocalContext.current
    val party = (context.applicationContext as PulseApp).container.party
    val state by party.state.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    val view = LocalView.current
    DisposableEffect(state.active) {
        view.keepScreenOn = state.active
        onDispose { view.keepScreenOn = false }
    }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Retour") }
                Text(if (state.active) state.title else "Mode soirée", style = MaterialTheme.typography.titleLarge)
            }
        }
        if (!state.active) {
            item {
                Text(
                    "Tes potes scannent un QR code et ajoutent leurs titres depuis leur navigateur, chacun son tour. " +
                        "Ils doivent être sur le même Wi-Fi que ce téléphone, ou sur son partage de connexion. " +
                        "La file à venir sera vidée.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                Button(onClick = { scope.launch { error = runCatching { party.start() }.exceptionOrNull()?.message.orEmpty() } }) { Text("Lancer la soirée") }
            }
            if (error.isNotEmpty()) item { Text(error, color = MaterialTheme.colorScheme.error) }
        } else {
            item {
                val code = remember(state.url) { qrBitmap(state.url).asImageBitmap() }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(code, "QR code de la soirée", Modifier.size(260.dp), filterQuality = FilterQuality.None)
                    Spacer(Modifier.size(8.dp))
                    Text(state.url, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { Text("À venir", style = MaterialTheme.typography.titleMedium) }
            if (state.requests.isEmpty()) item { Text("Aucune demande pour l'instant.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(state.requests, key = { it.track.id }) { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.track.title, maxLines = 1)
                        Text("${r.track.artist} · ${r.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    IconButton(onClick = { party.veto(r.track.id) }) { Icon(Icons.Rounded.Close, "Retirer") }
                }
            }
            item {
                Button(onClick = {
                    scope.launch {
                        val (title, tracks) = party.stop()
                        if (tracks.isNotEmpty()) sharePlaylist(context, title, tracks)
                    }
                }) { Text("Terminer la soirée") }
            }
        }
        item { Spacer(Modifier.size(bottomPadding + 24.dp)) }
    }
}
