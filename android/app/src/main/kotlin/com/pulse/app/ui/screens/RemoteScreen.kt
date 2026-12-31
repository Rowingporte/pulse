package com.pulse.app.ui.screens

import com.pulse.app.ui.components.ShazamButton
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.pulse.app.AppContainer
import com.pulse.app.core.Format
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.theme.CoverBackdrop
import com.pulse.app.ui.theme.LocalCoverColors
import com.pulse.app.ui.theme.rememberCoverLook
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

data class RemoteTrack(val id: String, val title: String, val artist: String, val art: String?, val durationMs: Long)

data class RemoteState(
    val track: RemoteTrack? = null, val playing: Boolean = false, val loading: Boolean = false, val positionMs: Long = 0, val volume: Int = 0,
    val shuffle: Boolean = false, val repeat: Int = 0, val queueIndex: Int = -1, val queueSize: Int = 0, val auto: Set<Int> = emptySet(),
    val dataRev: Int = 0, val receivedAt: Long = 0,
) {
    companion object {
        fun from(o: JSONObject, now: Long): RemoteState {
            val t = o.optJSONObject("track")?.let {
                // PC-local covers need the PC's auth and are not shown; remote (YouTube) covers load directly
                RemoteTrack(it.optString("id"), it.optString("title"), it.optString("artist"), it.optString("art").takeIf { a -> a.startsWith("http") }, it.optLong("durationMs"))
            }
            val auto = o.optJSONArray("auto")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() } ?: emptySet()
            return RemoteState(t, o.optBoolean("playing"), o.optBoolean("loading"), o.optLong("positionMs"), o.optInt("volume"), o.optBoolean("shuffle"),
                o.optInt("repeat"), o.optInt("queueIndex", -1), o.optInt("queueSize"), auto, o.optInt("dataRev"), now)
        }
    }
}

class RemoteViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(RemoteState())
    val state: StateFlow<RemoteState> = _state.asStateFlow()
    private val _queue = MutableStateFlow<List<RemoteTrack>>(emptyList())
    val queue: StateFlow<List<RemoteTrack>> = _queue.asStateFlow()
    private val _status = MutableStateFlow("Connexion au PC…")
    val status: StateFlow<String> = _status.asStateFlow()
    private var lastQueueKey = ""
    private var lastDataRev = -1

    /** Runs while the screen is visible (cancelled when it stops): SSE with a gentle reconnect, no background socket. */
    suspend fun run() {
        while (true) {
            val p = c.settings.pairingNow() ?: run { _status.value = "Aucun PC lié"; return }
            try {
                _status.value = "Connecté à ${p.serverName}"
                c.lan.events(p).collect { o ->
                    val st = RemoteState.from(o, System.currentTimeMillis())
                    _state.value = st
                    _status.value = "Connecté à ${p.serverName}"
                    val key = "${st.queueSize}/${st.queueIndex}/${st.track?.id}"
                    if (key != lastQueueKey) { lastQueueKey = key; refreshQueue(p) }
                    if (lastDataRev >= 0 && st.dataRev != lastDataRev) viewModelScope.launch(com.pulse.app.core.safeHandler) { c.sync.syncNow("pc-change") }  // a like on the PC: sync now
                    lastDataRev = st.dataRev
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _status.value = (e as? com.pulse.app.core.SourceException)?.message ?: "Connexion perdue"
                if ((e as? com.pulse.app.core.SourceException)?.kind == com.pulse.app.core.ErrorKind.NETWORK) {
                    _status.value = "Recherche du PC sur le réseau…"
                    if (c.sync.relocate(p) != null) continue
                }
            }
            _status.value = "PC injoignable — nouvelle tentative…"
            delay(3000)
        }
    }

    private suspend fun refreshQueue(p: com.pulse.app.data.prefs.SettingsStore.Pairing) {
        runCatching {
            val o = c.lan.call(p, "GET", "/queue")
            val a = o.getJSONArray("tracks")
            _queue.value = (0 until a.length()).map { i ->
                a.getJSONObject(i).let { RemoteTrack(it.optString("id"), it.optString("title"), it.optString("artist"), it.optString("art").takeIf { x -> x.startsWith("http") }, it.optLong("durationMs")) }
            }
        }
    }

    fun cmd(cmd: String, vararg extra: Pair<String, Any>) {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            val p = c.settings.pairingNow() ?: return@launch
            val body = JSONObject().put("cmd", cmd).also { b -> extra.forEach { (k, v) -> b.put(k, v) } }
            runCatching { c.lan.call(p, "POST", "/cmd", body) }.onFailure { _status.value = (it as? com.pulse.app.core.SourceException)?.message ?: "Commande impossible" }
        }
    }
}

@Immutable
class RemoteCallbacks(
    val onBack: () -> Unit = {},
    val onSetOnPc: (Boolean) -> Unit = {},
    val onCommand: (String, List<Pair<String, Any>>) -> Unit = { _, _ -> },
)

private const val TICK_MS = 500L

@Composable
fun rememberRemotePosition(st: RemoteState, clock: () -> Long = System::currentTimeMillis): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentClock by rememberUpdatedState(clock)
    val now = remember { mutableLongStateOf(clock()) }
    LaunchedEffect(st.playing, st.receivedAt, lifecycle) {
        if (!st.playing) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now.longValue = currentClock()
                delay(TICK_MS)
            }
        }
    }
    return remember(st) {
        derivedStateOf {
            val dur = st.track?.durationMs ?: 0L
            if (!st.playing) st.positionMs
            else (st.positionMs + (now.longValue - st.receivedAt).coerceAtLeast(0)).coerceAtMost(if (dur > 0) dur else Long.MAX_VALUE)
        }
    }
}

@Composable
fun RemoteScreen(main: MainViewModel, nav: PulseNavigator) {
    val vm = containerViewModel { RemoteViewModel(it) }
    val st by vm.state.collectAsStateWithLifecycle()
    val queue by vm.queue.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val onPc by main.onPc.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.run() } }
    val position = rememberRemotePosition(st)
    val callbacks = remember(vm, main, nav) {
        RemoteCallbacks(
            onBack = nav::back,
            onSetOnPc = main::setOnPc,
            onCommand = { cmd, extra -> vm.cmd(cmd, *extra.toTypedArray()) },
        )
    }
    RemoteContent(status, st, queue, onPc, position, callbacks)
}

@Composable
fun RemoteContent(
    status: String,
    st: RemoteState,
    queue: List<RemoteTrack>,
    onPc: Boolean,
    position: State<Long>,
    callbacks: RemoteCallbacks,
) {
    val art = st.track?.art
    val look = rememberCoverLook(art)
    CompositionLocalProvider(LocalCoverColors provides look.colors) {
        Box(Modifier.fillMaxSize()) {
            CoverBackdrop(art, showCover = false)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val coverSide = min(maxWidth - 64.dp, 320.dp)
                LazyColumn(Modifier.fillMaxSize()) {
                    item { RemoteTopBar(status, callbacks.onBack) }
                    item { OnPcCard(onPc, callbacks.onSetOnPc) }
                    val t = st.track
                    if (t == null) {
                        item {
                            EmptyState(
                                Icons.Rounded.PlayArrow, "Rien en lecture sur le PC",
                                "Lance un titre depuis Pulse Desktop ou active « Lire mes choix sur le PC » et lance un titre depuis le téléphone.",
                            )
                        }
                    } else {
                        item {
                            Box(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 24.dp), contentAlignment = Alignment.Center) {
                                Artwork(t.art, coverSide, shape = RoundedCornerShape(12.dp))
                            }
                        }
                        item {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(t.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(t.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { callbacks.onCommand("like", emptyList()) }) {
                                    Icon(Icons.Rounded.FavoriteBorder, "Aimer sur le PC", tint = Color.White)
                                }
                            }
                        }
                        item { RemoteSeekBar(t.durationMs, position, callbacks) }
                        item { RemoteControls(st, callbacks) }
                        item { RemoteVolume(st.volume, callbacks) }
                    }
                    if (queue.isNotEmpty()) {
                        item {
                            Text(
                                "File d'attente du PC", color = Color.White, style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 8.dp),
                            )
                        }
                        itemsIndexed(queue) { i, q -> RemoteQueueRow(q, current = i == st.queueIndex, auto = i in st.auto) { callbacks.onCommand("jump", listOf("index" to i)) } }
                    }
                    item { Spacer(Modifier.height(LocalBottomInset.current + 24.dp)) }
                }
            }
        }
    }
}

@Composable
private fun RemoteTopBar(status: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, "Retour", tint = Color.White, modifier = Modifier.padding(start = 6.dp)) }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Télécommande", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(status, color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        ShazamButton(compact = true)
    }
}

@Composable
private fun OnPcCard(onPc: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LocalCoverColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Lire mes choix sur le PC", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Recherche, favoris, albums, lire ensuite : tout part sur le PC", color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall)
        }
        Switch(
            checked = onPc, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White, checkedTrackColor = colors.accent, checkedBorderColor = colors.accent,
                uncheckedThumbColor = Color.White, uncheckedTrackColor = Color.White.copy(alpha = 0.2f), uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
private fun whiteSlider() = SliderDefaults.colors(
    thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.25f),
    disabledThumbColor = Color.White.copy(alpha = 0.4f), disabledInactiveTrackColor = Color.White.copy(alpha = 0.15f),
)

@Composable
private fun RemoteSeekBar(dur: Long, position: State<Long>, callbacks: RemoteCallbacks) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    val pos = position.value
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Slider(
            value = if (dragging) dragFraction else if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
            onValueChange = { dragging = true; dragFraction = it },
            onValueChangeFinished = { callbacks.onCommand("seek", listOf("positionMs" to (dragFraction * dur).toLong())); dragging = false },
            enabled = dur > 0,
            colors = whiteSlider(),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(Format.duration(if (dragging) (dragFraction * dur).toLong() else pos), color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.weight(1f))
            Text("-" + Format.duration((dur - pos).coerceAtLeast(0)), color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RemoteControls(st: RemoteState, callbacks: RemoteCallbacks) {
    val accent = LocalCoverColors.current.accent
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { callbacks.onCommand("shuffle", listOf("value" to !st.shuffle)) }) {
            Icon(Icons.Rounded.Shuffle, "Aléatoire", tint = if (st.shuffle) accent else Color.White.copy(alpha = 0.8f))
        }
        IconButton(onClick = { callbacks.onCommand("prev", emptyList()) }, Modifier.size(56.dp)) {
            Icon(Icons.Rounded.SkipPrevious, "Précédent", Modifier.size(40.dp), tint = Color.White)
        }
        Box(
            Modifier.size(72.dp).clip(CircleShape).background(Color.White).clickable(role = Role.Button) { callbacks.onCommand("toggle", emptyList()) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (st.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (st.playing) "Pause" else "Lecture", Modifier.size(42.dp), tint = Color.Black)
        }
        IconButton(onClick = { callbacks.onCommand("next", emptyList()) }, Modifier.size(56.dp)) {
            Icon(Icons.Rounded.SkipNext, "Suivant", Modifier.size(40.dp), tint = Color.White)
        }
        IconButton(onClick = { callbacks.onCommand("repeat", listOf("value" to (st.repeat + 1) % 3)) }) {
            Icon(if (st.repeat == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Répéter", tint = if (st.repeat != 0) accent else Color.White.copy(alpha = 0.8f))
        }
    }
}

@Composable
private fun RemoteVolume(volume: Int, callbacks: RemoteCallbacks) {
    var volDrag by remember { mutableStateOf<Float?>(null) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Rounded.VolumeDown, null, tint = Color.White.copy(alpha = 0.65f))
        Slider(
            value = volDrag ?: (volume / 100f), onValueChange = { volDrag = it },
            onValueChangeFinished = { volDrag?.let { callbacks.onCommand("volume", listOf("value" to (it * 100).toInt())) }; volDrag = null },
            colors = whiteSlider(),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Volume du PC", tint = Color.White.copy(alpha = 0.65f))
    }
}

@Composable
private fun RemoteQueueRow(q: RemoteTrack, current: Boolean, auto: Boolean, onClick: () -> Unit) {
    val accent = LocalCoverColors.current.accent
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (current) Color.White.copy(alpha = 0.10f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(q.art, 44.dp)
        Column(Modifier.weight(1f)) {
            Text(
                (if (auto) "∞ " else "") + q.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                color = if (current) accent else Color.White,
            )
            Text(q.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.6f))
        }
    }
}
