package com.pulse.app.data.source

import com.pulse.app.core.ErrorKind
import com.pulse.app.core.SourceException
import com.pulse.app.core.toSourceException
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.security.MessageDigest

/** Bandcamp through NewPipeExtractor: search, pasted track/album links, streams. Needs [YouTubeSource] built first (NewPipe init). */
class BandcampSource(@Suppress("unused") private val initializedBy: YouTubeSource) : MusicSource {
    override val type = SourceType.BANDCAMP

    override suspend fun search(query: String): List<Track> = withContext(Dispatchers.IO) { searchBlocking(query) }

    fun searchBlocking(query: String): List<Track> = try {
        if (query.startsWith("http")) fromLink(query) else fromSearch(query)
    } catch (t: Throwable) {
        throw (t as? SourceException) ?: blocked(t)
    }

    private fun fromSearch(query: String): List<Track> {
        val service = ServiceList.Bandcamp
        val handler = service.searchQHFactory.fromQuery(query, listOf("tracks"), "")
        return SearchInfo.getInfo(service, handler).relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { it.toTrack() }.take(10)
    }

    private class PageTrack(val title: String, val durationMs: Long, val url: String, val stream: String?)
    private class Page(val artist: String, val album: String, val cover: String?, val tracks: List<PageTrack>)

    /** Bandcamp pages embed their whole tracklist (and stream URLs) as JSON in `data-tralbum`: more robust than the NewPipe page scraper. */
    private fun readPage(url: String): Page? = runCatching {
        val html = NewPipe.getDownloader().get(url).responseBody()
        val raw = Regex("data-tralbum=\"([^\"]*)\"").find(html)?.groupValues?.get(1) ?: return null
        val json = JSONObject(unescape(raw))
        val origin = Regex("^https?://[^/]+").find(url)?.value ?: ""
        val artist = json.optString("artist")
        val album = json.optJSONObject("current")?.optString("title").orEmpty()
        val art = json.optLong("art_id", 0L).takeIf { it > 0 }?.let { "https://f4.bcbits.com/img/a${it}_5.jpg" }
        val info = json.optJSONArray("trackinfo") ?: return null
        val tracks = (0 until info.length()).mapNotNull { i ->
            val t = info.getJSONObject(i)
            val link = t.optString("title_link").takeIf { it.isNotBlank() && it != "null" }
            val trackUrl = if (link != null) origin + link else url
            PageTrack(t.optString("title"), (t.optDouble("duration", 0.0) * 1000).toLong(), trackUrl, t.optJSONObject("file")?.optString("mp3-128")?.takeIf { it.isNotBlank() })
        }
        Page(artist, album, art, tracks)
    }.getOrNull()

    private fun unescape(s: String) = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    private fun fromLink(url: String): List<Track> {
        readPage(url)?.takeIf { it.tracks.isNotEmpty() }?.let { page ->
            return page.tracks.map { t ->
                Track(
                    id = idOf(t.url), source = SourceType.BANDCAMP, title = t.title, artist = page.artist, album = page.album,
                    durationMs = t.durationMs, artworkUri = page.cover, uri = t.url,
                )
            }
        }
        val service = ServiceList.Bandcamp
        if ("/album/" in url) {
            val info = PlaylistInfo.getInfo(service, url)
            val cover = info.thumbnails.maxByOrNull { it.height }?.url
            return info.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { it.toTrack(info.name, cover) }
        }
        val info = StreamInfo.getInfo(service, url)
        return listOf(
            Track(
                id = idOf(info.url), source = SourceType.BANDCAMP, title = info.name, artist = info.uploaderName ?: "",
                album = "", durationMs = if (info.duration > 0) info.duration * 1000 else 0L,
                artworkUri = info.thumbnails.maxByOrNull { it.height }?.url, uri = info.url,
            ),
        )
    }

    private fun StreamInfoItem.toTrack(album: String = "", cover: String? = null): Track? {
        if (url.isNullOrBlank()) return null
        return Track(
            id = idOf(url), source = SourceType.BANDCAMP, title = name, artist = uploaderName ?: "", album = album,
            durationMs = if (duration > 0) duration * 1000 else 0L,
            artworkUri = thumbnails.maxByOrNull { it.height }?.url ?: cover, uri = url,
        )
    }

    private fun blocked(t: Throwable) = SourceException(
        ErrorKind.UNAVAILABLE, "Bandcamp n'a pas répondu à l'appli (protection anti-robot). Ce titre se lit depuis Pulse sur le PC.", t,
    )

    override fun handles(webUrl: String): Boolean = BANDCAMP_URL.containsMatchIn(webUrl)

    override fun resolveStreamUrl(webUrl: String): String {
        readPage(webUrl)?.let { page ->
            val t = page.tracks.firstOrNull { it.url == webUrl && it.stream != null } ?: page.tracks.firstOrNull { it.stream != null }
            t?.stream?.let { return it }
        }
        try {
            val info = StreamInfo.getInfo(ServiceList.Bandcamp, webUrl)
            return YouTubeSource.selectBestAudio(info.audioStreams)?.content
                ?: throw SourceException(ErrorKind.UNAVAILABLE, "Aucun flux audio disponible pour ce titre Bandcamp")
        } catch (t: Throwable) {
            throw (t as? SourceException) ?: blocked(t)
        }
    }

    companion object {
        private val BANDCAMP_URL = Regex("^https?://([a-z0-9-]+\\.)?bandcamp\\.com/")

        fun idOf(url: String): String =
            "bc:" + MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    }
}
