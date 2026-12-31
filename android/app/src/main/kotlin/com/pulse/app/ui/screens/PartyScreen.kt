package com.pulse.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.pulse.app.PulseApp
import com.pulse.app.party.PartyState
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.sharePlaylist
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.screens.settings.GroupBackground
import com.pulse.app.ui.screens.settings.GroupDivider
import com.pulse.app.ui.screens.settings.PageHeader
import com.pulse.app.ui.theme.LocalCoverColors
import com.pulse.app.ui.theme.PulseColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private fun qrBitmap(text: String): Bitmap {
    val size = 600
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

@Immutable
class PartyCallbacks(
    val onBack: () -> Unit = {},
    val onStart: () -> Unit = {},
    val onVeto: (String) -> Unit = {},
    val onStop: () -> Unit = {},
)

@Composable
fun PartyScreen(@Suppress("UNUSED_PARAMETER") main: MainViewModel, nav: PulseNavigator) {
    val context = LocalContext.current
    val party = (context.applicationContext as PulseApp).container.party
    val state by party.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    val view = LocalView.current
    DisposableEffect(state.active) {
        view.keepScreenOn = state.active
        onDispose { view.keepScreenOn = false }
    }
    val callbacks = remember(party, nav) {
        PartyCallbacks(
            onBack = nav::back,
            onStart = {
                scope.launch {
                    error = try {
                        party.start()
                        ""
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e.message.orEmpty()
                    }
                }
            },
            onVeto = party::veto,
            onStop = {
                scope.launch {
                    val (title, tracks) = party.stop()
                    if (tracks.isNotEmpty()) sharePlaylist(context, title, tracks)
                }
            },
        )
    }
    PartyContent(state, error, callbacks)
}

@Composable
fun PartyContent(state: PartyState, error: String, callbacks: PartyCallbacks) {
    val colors = LocalCoverColors.current
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            PageHeader(if (state.active) state.title else "Mode soirée", callbacks.onBack, subtitle = if (state.active) "Soirée en cours" else null)
        }
        if (!state.active) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(96.dp).clip(RoundedCornerShape(26.dp)).background(Brush.linearGradient(listOf(colors.accent, PulseColors.Coral))),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.Celebration, null, tint = Color.White, modifier = Modifier.size(52.dp)) }
                    Spacer(Modifier.height(20.dp))
                    Text(
                        "Tes potes scannent un QR code et ajoutent leurs titres depuis leur navigateur, chacun son tour. " +
                            "Ils doivent être sur le même Wi-Fi que ce téléphone, ou sur son partage de connexion. " +
                            "La file à venir sera vidée.",
                        color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
                    )
                    Spacer(Modifier.height(24.dp))
                    BigButton("Lancer la soirée", colors.accent, colors.onAccent, callbacks.onStart)
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
                }
            }
        } else {
            item {
                val code = remember(state.url) { qrBitmap(state.url).asImageBitmap() }
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.clip(RoundedCornerShape(24.dp)).background(Color.White).padding(14.dp)) {
                        Image(code, "QR code de la soirée", Modifier.size(232.dp), filterQuality = FilterQuality.None)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(state.url, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = Color.White.copy(alpha = 0.6f))
                }
            }
            item {
                Text(
                    "À venir", style = MaterialTheme.typography.titleLarge, color = Color.White,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
                )
            }
            if (state.requests.isEmpty()) item {
                Text("Aucune demande pour l'instant.", color = Color.White.copy(alpha = 0.55f), modifier = Modifier.padding(horizontal = 20.dp))
            } else item {
                Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(14.dp)).background(GroupBackground)) {
                    state.requests.forEachIndexed { i, r ->
                        if (i > 0) GroupDivider()
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Artwork(r.track.artworkUri, 44.dp)
                            Column(Modifier.weight(1f)) {
                                Text(r.track.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${r.track.artist} · ${r.name}", style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.55f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { callbacks.onVeto(r.track.id) }) { Icon(Icons.Rounded.Close, "Retirer", tint = Color.White.copy(alpha = 0.7f)) }
                        }
                    }
                }
            }
            item {
                Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
                    BigButton("Terminer la soirée", Color.White.copy(alpha = 0.12f), PulseColors.Error, callbacks.onStop)
                }
            }
        }
        item { Spacer(Modifier.height(LocalBottomInset.current + 24.dp)) }
    }
}

@Composable
private fun BigButton(text: String, background: Color, content: Color, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(52.dp).clip(CircleShape).background(background).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = content, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
}
