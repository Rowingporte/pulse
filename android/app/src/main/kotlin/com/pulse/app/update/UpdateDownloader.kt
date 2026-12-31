package com.pulse.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

class UpdateDownloader(private val http: OkHttpClient, private val dir: File) {
    fun fileFor(version: String): File = File(dir, "pulse-" + version.replace(Regex("[^0-9A-Za-z.]"), "_") + ".apk")

    suspend fun download(release: Release, onProgress: (Float?) -> Unit): File = withContext(Dispatchers.IO) {
        if (!UpdateRules.isDownloadUrl(release.url)) throw IOException("Adresse de téléchargement refusée")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Dossier de mise à jour indisponible")
        clean()
        val target = fileFor(release.version)
        val part = File(dir, target.name + ".part")
        val request = Request.Builder().url(release.url)
            .header("Accept", "application/octet-stream")
            .header("User-Agent", "Pulse-Android")
            .build()
        try {
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw HttpStatusException(r.code)
                val body = r.body ?: throw IOException("Réponse vide")
                val total = body.contentLength().takeIf { it > 0 } ?: release.size.takeIf { it > 0 }
                if (total != null && total > MAX_BYTES) throw IOException("Fichier trop gros")
                var read = 0L
                var lastStep = -1
                onProgress(if (total == null) null else 0f)
                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            read += n
                            if (read > MAX_BYTES) throw IOException("Fichier trop gros")
                            if (total != null) {
                                val step = (read * 100 / total).toInt().coerceIn(0, 100)
                                if (step != lastStep) { lastStep = step; onProgress(step / 100f) }
                            }
                        }
                    }
                }
                if (read == 0L || (total != null && read != total)) throw IOException("Téléchargement incomplet")
            }
            if (!part.renameTo(target)) throw IOException("Fichier de mise à jour non enregistré")
            target
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    fun clean() {
        dir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val MAX_BYTES = 300L * 1024 * 1024
    }
}
