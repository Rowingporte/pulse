package com.pulse.app.playback

import com.pulse.app.core.Plog
import com.pulse.app.data.source.MusicSource
import com.pulse.app.data.source.NewPipeDownloader
import com.pulse.app.domain.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Titles kept on the phone, downloaded only when the user asks. */
class OfflineStore(
    private val folder: File,
    private val scope: CoroutineScope,
    private val client: OkHttpClient,
    private val sources: () -> List<MusicSource>,
    private val messages: MutableSharedFlow<String>,
    private val remember: suspend (List<Track>) -> Unit,
    private val known: suspend () -> List<Track>,
) {
    data class State(val pending: List<Track> = emptyList(), val running: String? = null, val percent: Int = 0, val revision: Int = 0)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val cancelled = ConcurrentHashMap.newKeySet<String>()
    private val oneAtATime = Mutex()

    suspend fun saved(): List<Track> = known().filter { t -> sources().any { it.handles(t.uri) } && fileFor(t.uri) != null }

    fun isPending(url: String) = _state.value.pending.any { it.uri == url }

    fun cancel(url: String) {
        cancelled.add(url)
        _state.update { s -> s.copy(pending = s.pending.filterNot { it.uri == url }) }
    }

    fun fileFor(url: String): File? = File(folder, name(url)).takeIf { it.length() > 0 }

    fun remove(url: String) = removeAll(listOf(url))

    fun removeAll(urls: List<String>) {
        urls.forEach { File(folder, name(it)).delete() }
        _state.update { it.copy(revision = it.revision + 1) }
        messages.tryEmit(if (urls.size == 1) "Téléchargement supprimé" else "${urls.size} téléchargements supprimés")
    }

    fun download(tracks: List<Track>) {
        val wanted = tracks.distinctBy { it.uri }
            .filter { t -> sources().any { it.handles(t.uri) } && fileFor(t.uri) == null && !isPending(t.uri) }
        if (wanted.isEmpty()) {
            messages.tryEmit("Déjà téléchargé ou en cours")
            return
        }
        wanted.forEach { cancelled.remove(it.uri) }
        _state.update { it.copy(pending = it.pending + wanted) }
        messages.tryEmit("⤓ ${wanted.size} titre(s) à télécharger")
        scope.launch(Dispatchers.IO) {
            remember(wanted)
            var done = 0
            var failed = 0
            wanted.forEach { track ->
                oneAtATime.withLock {
                    if (!isPending(track.uri)) return@withLock
                    _state.update { it.copy(running = track.uri, percent = 0) }
                    runCatching { fetch(track.uri) }
                        .onSuccess { done++ }
                        .onFailure {
                            if (track.uri !in cancelled) {
                                failed++
                                Plog.w("offline download failed for ${track.uri}", it)
                            }
                        }
                    _state.update { s -> s.copy(pending = s.pending.filterNot { it.uri == track.uri }, running = null, percent = 0, revision = s.revision + 1) }
                }
            }
            val tail = if (failed > 0) ", $failed échec(s)" else ""
            if (done + failed > 0) messages.emit("Hors connexion : $done titre(s) téléchargé(s)$tail")
        }
    }

    private fun fetch(url: String) {
        val stream = sources().first { it.handles(url) }.resolveStreamUrl(url)
        folder.mkdirs()
        val part = File(folder, name(url) + ".part")
        try {
            if (stream.startsWith("file:")) {
                File(java.net.URI(stream)).copyTo(part, overwrite = true)
            } else part.outputStream().use { out ->
                var offset = 0L
                var total = Long.MAX_VALUE
                while (offset < total) {
                    val request = Request.Builder().url(stream)
                        .header("User-Agent", NewPipeDownloader.USER_AGENT)
                        .header("Range", "bytes=$offset-${offset + CHUNK - 1}")
                        .build()
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        val copied = response.body!!.byteStream().copyTo(out)
                        if (copied == 0L) throw IOException("réponse vide")
                        offset += copied
                        if (url in cancelled) throw IOException("annulé")
                        total = if (response.code == 206) {
                            response.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: throw IOException("taille inconnue")
                        } else offset
                        _state.update { it.copy(percent = (offset * 100 / total.coerceAtLeast(1)).toInt().coerceIn(0, 100)) }
                    }
                }
            }
            if (!part.renameTo(File(folder, name(url)))) throw IOException("écriture impossible")
        } finally {
            part.delete()
        }
    }

    private fun name(url: String) =
        MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val CHUNK = 1_000_000L
    }
}
