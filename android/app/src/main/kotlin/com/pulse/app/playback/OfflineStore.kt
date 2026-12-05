package com.pulse.app.playback

import com.pulse.app.core.Plog
import com.pulse.app.data.source.MusicSource
import com.pulse.app.data.source.NewPipeDownloader
import com.pulse.app.domain.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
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
) {
    private val pending = ConcurrentHashMap.newKeySet<String>()
    private val oneAtATime = Mutex()

    fun fileFor(url: String): File? = File(folder, name(url)).takeIf { it.length() > 0 }

    fun remove(url: String) {
        File(folder, name(url)).delete()
        messages.tryEmit("Téléchargement supprimé")
    }

    fun download(tracks: List<Track>) {
        val wanted = tracks.filter { t -> sources().any { it.handles(t.uri) } && fileFor(t.uri) == null && pending.add(t.uri) }
        if (wanted.isEmpty()) {
            messages.tryEmit("Déjà disponible hors connexion")
            return
        }
        messages.tryEmit("⤓ ${wanted.size} titre(s) à télécharger")
        scope.launch(Dispatchers.IO) {
            var failed = 0
            wanted.forEach { track ->
                oneAtATime.withLock {
                    runCatching { fetch(track.uri) }.onFailure {
                        failed++
                        Plog.w("offline download failed for ${track.uri}", it)
                    }
                }
                pending.remove(track.uri)
            }
            val tail = if (failed > 0) ", $failed échec(s)" else ""
            messages.emit("Hors connexion : ${wanted.size - failed} titre(s) téléchargé(s)$tail")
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
                        total = if (response.code == 206) {
                            response.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: throw IOException("taille inconnue")
                        } else offset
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
