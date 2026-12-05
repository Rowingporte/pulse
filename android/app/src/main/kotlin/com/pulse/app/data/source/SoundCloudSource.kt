package com.pulse.app.data.source

import com.pulse.app.core.ErrorKind
import com.pulse.app.core.SourceException
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.services.soundcloud.SoundcloudParsingHelper
import java.io.File
import java.net.URI
import java.net.URLDecoder

/**
 * Playback of SoundCloud tracks saved or synced from the PC. SoundCloud only serves segmented audio, so the
 * segments are joined into one file in [cache]. Needs [YouTubeSource] built first (NewPipe init).
 */
class SoundCloudSource(@Suppress("unused") private val initializedBy: YouTubeSource, private val cache: File) : MusicSource {
    override val type = SourceType.SOUNDCLOUD
    override val searchable = false

    override suspend fun search(query: String): List<Track> = emptyList()

    override fun handles(webUrl: String): Boolean = webUrl.startsWith(API_PREFIX) || PAGE_URL.containsMatchIn(webUrl)

    @Synchronized
    override fun resolveStreamUrl(webUrl: String): String {
        val file = File(cache, "sc-${webUrl.hashCode().toUInt()}.m4a")
        if (file.length() == 0L) {
            try {
                join(playlistUrl(webUrl), file)
            } catch (t: Throwable) {
                throw (t as? SourceException) ?: SourceException(ErrorKind.UNAVAILABLE, "SoundCloud n'a pas donné ce titre", t)
            }
            trim()
        }
        return file.toURI().toString()
    }

    private fun get(url: String): String {
        val response = NewPipe.getDownloader().get(url)
        if (response.responseCode() !in 200..299) throw SourceException(ErrorKind.UNAVAILABLE, "SoundCloud a répondu ${response.responseCode()}")
        return response.responseBody()
    }

    private fun playlistUrl(webUrl: String): String {
        val client = SoundcloudParsingHelper.clientId()
        val track = if (webUrl.startsWith(API_PREFIX)) {
            val id = URLDecoder.decode(webUrl.removePrefix(API_PREFIX), "UTF-8").substringAfterLast(':')
            JSONObject(get("https://api-v2.soundcloud.com/tracks/$id?client_id=$client"))
        } else {
            JSONObject(get("https://api-v2.soundcloud.com/resolve?url=${java.net.URLEncoder.encode(webUrl, "UTF-8")}&client_id=$client"))
        }
        val offers = track.getJSONObject("media").getJSONArray("transcodings")
        val best = (0 until offers.length()).map { offers.getJSONObject(it) }.firstOrNull {
            val format = it.getJSONObject("format")
            !it.optBoolean("snipped") && format.getString("protocol") == "hls" && format.getString("mime_type").startsWith("audio/mp4")
        } ?: throw SourceException(ErrorKind.UNAVAILABLE, "Ce titre SoundCloud n'est pas disponible en entier")
        val authorization = track.optString("track_authorization")
        return JSONObject(get("${best.getString("url")}?client_id=$client&track_authorization=$authorization")).getString("url")
    }

    private fun join(playlist: String, target: File) {
        val lines = get(playlist).lines().map { it.trim() }
        val header = lines.firstNotNullOfOrNull { Regex("^#EXT-X-MAP:URI=\"([^\"]+)\"").find(it)?.groupValues?.get(1) }
        val segments = listOfNotNull(header) + lines.filter { it.isNotEmpty() && !it.startsWith("#") }
        if (segments.isEmpty() || lines.any { it.startsWith("#EXT-X-KEY") && "METHOD=NONE" !in it }) {
            throw SourceException(ErrorKind.UNAVAILABLE, "Ce titre SoundCloud est protégé")
        }
        cache.mkdirs()
        val part = File(cache, target.name + ".part")
        try {
            part.outputStream().use { out ->
                segments.forEach { segment ->
                    URI(playlist).resolve(segment).toURL().openConnection().apply { connectTimeout = 15_000; readTimeout = 30_000 }
                        .getInputStream().use { it.copyTo(out) }
                }
            }
            if (!part.renameTo(target)) throw SourceException(ErrorKind.UNAVAILABLE, "Écriture impossible")
        } finally {
            part.delete()
        }
    }

    private fun trim() {
        cache.listFiles { f -> f.name.endsWith(".m4a") }?.sortedByDescending { it.lastModified() }?.drop(KEPT)?.forEach { it.delete() }
    }

    private companion object {
        const val API_PREFIX = "https://api.soundcloud.com/tracks/"
        const val KEPT = 20
        val PAGE_URL = Regex("^https?://(www\\.|m\\.)?soundcloud\\.com/")
    }
}
