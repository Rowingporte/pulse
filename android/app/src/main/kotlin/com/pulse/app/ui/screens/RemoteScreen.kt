package com.pulse.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.pulse.app.AppContainer
import com.pulse.app.core.Format
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.theme.PulseColors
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

@Composable
fun RemoteScreen(main: MainViewModel, onBack: () -> Unit) {
    val vm = containerViewModel { RemoteViewModel(it) }
    val st by vm.state.collectAsState()
    val queue by vm.queue.collectAsState()
    val status by vm.status.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.run() } }

    // local ticker between pushes (the PC sends one update per second while playing)
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(st.playing) { while (st.playing) { now = System.currentTimeMillis(); delay(500) } }
    val dur = st.track?.durationMs ?: 0L
    val pos = if (st.playing) (st.positionMs + (now - st.receivedAt)).coerceAtMost(if (dur > 0) dur else Long.MAX_VALUE) else st.positionMs
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    var volDrag by remember { mutableStateOf<Float?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Retour") }
            Column(Modifier.weight(1f)) {
                Text("Télécommande", style = MaterialTheme.typography.titleLarge)
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val onPc by main.onPc.collectAsState()
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Lire mes choix sur le PC", style = MaterialTheme.typography.bodyLarge)
                Text("Recherche, favoris, albums, lire ensuite : tout part sur le PC", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            androidx.compose.material3.Switch(checked = onPc, onCheckedChange = { main.setOnPc(it) })
        }
        val t = st.track
        if (t == null) {
            EmptyState(Icons.Rounded.PlayArrow, "Rien en lecture sur le PC", "Lance un titre depuis Pulse Desktop ou active « Lire mes choix sur le PC » et lance un titre depuis le téléphone.")
        } else {
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(t.art, 96.dp, shape = androidx.compose.foundation.shape.RoundedCornerShape(com.pulse.app.ui.theme.PulseColors.r(12).dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                IconButton(onClick = { vm.cmd("like") }) { Icon(Icons.Rounded.FavoriteBorder, "Aimer sur le PC") }
            }
            Slider(
                value = if (dragging) dragFraction else if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
                onValueChange = { dragging = true; dragFraction = it },
                onValueChangeFinished = { vm.cmd("seek", "positionMs" to (dragFraction * dur).toLong()); dragging = false },
                enabled = dur > 0,
            )
            Row(Modifier.fillMaxWidth()) {
                Text(Format.duration(if (dragging) (dragFraction * dur).toLong() else pos), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(Format.duration(dur), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.cmd("shuffle", "value" to !st.shuffle) }) {
                    Icon(Icons.Rounded.Shuffle, "Aléatoire", tint = if (st.shuffle) PulseColors.Violet else MaterialTheme.colorScheme.onSurface)
                }
                IconButton(onClick = { vm.cmd("prev") }, Modifier.size(52.dp)) { Icon(Icons.Rounded.SkipPrevious, "Précédent", Modifier.size(34.dp)) }
                IconButton(onClick = { vm.cmd("toggle") }, Modifier.size(64.dp)) {
                    Icon(if (st.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (st.playing) "Pause" else "Lecture", Modifier.size(44.dp), tint = PulseColors.Violet)
                }
                IconButton(onClick = { vm.cmd("next") }, Modifier.size(52.dp)) { Icon(Icons.Rounded.SkipNext, "Suivant", Modifier.size(34.dp)) }
                IconButton(onClick = { vm.cmd("repeat", "value" to (st.repeat + 1) % 3) }) {
                    Icon(if (st.repeat == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Répéter", tint = if (st.repeat != 0) PulseColors.Violet else MaterialTheme.colorScheme.onSurface)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.VolumeUp, "Volume du PC", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(
                    value = volDrag ?: (st.volume / 100f), onValueChange = { volDrag = it },
                    onValueChangeFinished = { volDrag?.let { vm.cmd("volume", "value" to (it * 100).toInt()) }; volDrag = null },
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        if (queue.isNotEmpty()) {
            Text("File d'attente du PC", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(queue) { i, q ->
                    Row(Modifier.fillMaxWidth().clickable { vm.cmd("jump", "index" to i) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Artwork(q.art, 40.dp)
                        Column(Modifier.weight(1f)) {
                            Text((if (i in st.auto) "∞ " else "") + q.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                                color = if (i == st.queueIndex) PulseColors.Violet else MaterialTheme.colorScheme.onSurface)
                            Text(q.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        } else Spacer(Modifier.height(1.dp))
    }
}
