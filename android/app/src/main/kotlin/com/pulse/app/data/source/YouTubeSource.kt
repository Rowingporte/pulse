package com.pulse.app.data.source

import com.pulse.app.core.ErrorKind
import com.pulse.app.core.Plog
import com.pulse.app.core.SourceException
import com.pulse.app.core.toSourceException
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.ConcurrentHashMap

/**
 * YouTube / YouTube Music catalogue through NewPipeExtractor (no API key, no account).
 * NOTE: this is not an official Google API; see README "Limites connues".
 */
class YouTubeSource(client: OkHttpClient) : MusicSource {
    override val type = SourceType.YOUTUBE

    private data class CachedUrl(val url: String, val expiresAt: Long)
    private val urlCache = ConcurrentHashMap<String, CachedUrl>()

    init {
        if (!initialized) {
            synchronized(YouTubeSource::class.java) {
                if (!initialized) {
                    NewPipe.init(NewPipeDownloader(client), Localization("fr", "FR"), ContentCountry("FR"))
                    initialized = true
                }
            }
        }
    }

    override suspend fun search(query: String): List<Track> = withContext(Dispatchers.IO) { searchBlocking(query) }

    /** Blocking variant for background workers (radio, discovery). */
    fun searchBlocking(query: String): List<Track> = try {
        runSearch(query, YoutubeSearchQueryHandlerFactory.MUSIC_SONGS)
            .ifEmpty { runSearch(query, YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS) }
    } catch (t: Throwable) {
        throw t.toYoutubeException()
    }

    /** YouTube's own auto-generated mix for a seed video: their "related" recommendations. Blocking. */
    fun radio(videoId: String, max: Int = 25): List<Track> = try {
        val info = PlaylistInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId&list=RD$videoId")
        info.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { it.toTrack() }
            .filter { it.id != Track.youtubeId(videoId) }.take(max)
    } catch (t: Throwable) {
        throw t.toYoutubeException()
    }

    /** Best YouTube match for a local track (used to seed radios). Blocking. */
    fun findVideoId(artist: String, title: String): String? =
        searchBlocking("$artist $title".trim()).firstOrNull()?.id?.removePrefix("yt:")

    class AlbumResult(val name: String, val artist: String, val artworkUri: String?, val tracks: List<Track>)

    /**
     * Album of a track. The playing video is often a clip with no album metadata, so ask YouTube Music: list the artist's
     * albums, read their tracklists and keep the biggest one that contains the title. Blocking (a handful of requests).
     */
    fun findAlbum(title: String, artist: String, hint: String = ""): AlbumResult? = try {
        val service = ServiceList.YouTube
        val q = if (hint.isNotBlank()) "$artist $hint" else artist.ifBlank { title }
        val handler = service.searchQHFactory.fromQuery(q, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS), "")
        val albums = SearchInfo.getInfo(service, handler).relatedItems
            .filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>().take(6)
        val want = norm(title)
        var best: AlbumResult? = null
        for (a in albums) {
            if (hint.isNotBlank() && !norm(a.name).let { it.contains(norm(hint)) || norm(hint).contains(it) }) continue
            val info = runCatching { PlaylistInfo.getInfo(service, a.url) }.getOrNull() ?: continue
            val tracks = info.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { it.toTrack() }
                .map { it.copy(album = a.name) }
            val hit = hint.isNotBlank() || tracks.any { norm(it.title).let { n -> n.contains(want) || want.contains(n) } }
            if (hit && tracks.isNotEmpty() && (best == null || tracks.size > best.tracks.size)) {
                best = AlbumResult(a.name, (info.uploaderName ?: artist).removeSuffix(" - Topic"), a.thumbnails.maxByOrNull { it.height }?.url, tracks)
            }
        }
        best
    } catch (t: Throwable) {
        throw t.toYoutubeException()
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** A YouTube / YouTube Music playlist link: its name and tracks (several pages, up to [limit]). */
    fun playlist(url: String, limit: Int = 500): Pair<String, List<Track>> = try {
        val service = ServiceList.YouTube
        val info = PlaylistInfo.getInfo(service, url)
        val items = info.relatedItems.filterIsInstance<StreamInfoItem>().toMutableList()
        var page = info.nextPage
        while (page != null && items.size < limit) {
            val more = PlaylistInfo.getMoreItems(service, url, page)
            items += more.items.filterIsInstance<StreamInfoItem>()
            page = more.nextPage
        }
        info.name to items.mapNotNull { it.toTrack() }.take(limit)
    } catch (t: Throwable) {
        throw t.toYoutubeException()
    }

    /** A single YouTube video link as a track. */
    fun video(url: String): Track? = try {
        val info = StreamInfo.getInfo(ServiceList.YouTube, url)
        Track(
            id = Track.youtubeId(info.id), source = SourceType.YOUTUBE, title = info.name,
            artist = (info.uploaderName ?: "").removeSuffix(" - Topic"), album = "",
            durationMs = info.duration * 1000, artworkUri = info.thumbnails.maxByOrNull { it.height }?.url, uri = "https://www.youtube.com/watch?v=${info.id}",
        )
    } catch (t: Throwable) {
        throw t.toYoutubeException()
    }

    private fun runSearch(query: String, filter: String): List<Track> {
        val service = ServiceList.YouTube
        val handler = service.searchQHFactory.fromQuery(query, listOf(filter), "")
        val info = SearchInfo.getInfo(service, handler)
        return info.relatedItems.filterIsInstance<StreamInfoItem>().mapNotNull { it.toTrack() }
    }

    private fun StreamInfoItem.toTrack(): Track? {
        val videoId = runCatching { ServiceList.YouTube.streamLHFactory.getId(url) }.getOrNull() ?: return null
        if (isShortFormContent) return null
        return Track(
            id = Track.youtubeId(videoId),
            source = SourceType.YOUTUBE,
            title = name,
            artist = (uploaderName ?: "").removeSuffix(" - Topic"),
            album = "",
            durationMs = if (duration > 0) duration * 1000 else 0L,
            artworkUri = thumbnails.maxByOrNull { it.height }?.url,
            uri = "https://www.youtube.com/watch?v=$videoId",
        )
    }

    override fun handles(webUrl: String): Boolean = YOUTUBE_URL.containsMatchIn(webUrl)

    override fun resolveStreamUrl(webUrl: String): String {
        val now = System.currentTimeMillis()
        urlCache[webUrl]?.takeIf { it.expiresAt > now }?.let { return it.url }
        try {
            val info = StreamInfo.getInfo(ServiceList.YouTube, webUrl)
            val stream = selectBestAudio(info.audioStreams)
                ?: throw SourceException(ErrorKind.UNAVAILABLE, "Aucun flux audio disponible pour ce titre")
            urlCache[webUrl] = CachedUrl(stream.content, now + URL_TTL_MS)
            return stream.content
        } catch (t: Throwable) {
            Plog.w("stream resolve failed for $webUrl", t)
            throw t.toYoutubeException()
        }
    }

    private fun Throwable.toYoutubeException(): SourceException = when (this) {
        is SourceException -> this
        is ReCaptchaException ->
            SourceException(ErrorKind.RATE_LIMITED, "YouTube limite temporairement les requêtes, réessayez plus tard", this)
        is ContentNotAvailableException ->
            SourceException(ErrorKind.UNAVAILABLE, "Ce titre n'est pas disponible (restriction, âge ou région)", this)
        else -> toSourceException("Erreur YouTube")
    }

    companion object {
        private val YOUTUBE_URL = Regex("^https?://(www\\.|music\\.|m\\.)?youtube\\.com/watch")
        private const val URL_TTL_MS = 60 * 60 * 1000L
        @Volatile private var initialized = false

        /** Highest-bitrate progressive stream; AAC (m4a) preferred at equal bitrate for widest decoder support. */
        fun selectBestAudio(streams: List<AudioStream>): AudioStream? =
            streams.filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && it.content.isNotBlank() }
                .maxWithOrNull(
                    compareBy<AudioStream> { it.averageBitrate }
                        .thenBy { it.format?.suffix == "m4a" },
                )
    }
}
