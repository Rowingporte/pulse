package com.pulse.app.data.source

import com.pulse.app.core.ErrorKind
import com.pulse.app.core.SourceException
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest

/** A track known by its title and artist (from Spotify, Deezer, Shazam…) that still has to be found on YouTube. */
data class Wanted(val title: String, val artist: String, val album: String = "", val durationMs: Long = 0) {
    val query get() = "$artist $title".trim()
}

/** What a shared link or text points to: playable tracks, or titles to find, and whether it is a whole playlist. */
data class LinkContent(val name: String, val wanted: List<Wanted>, val tracks: List<Track>, val playlist: Boolean) {
    val size get() = if (tracks.isNotEmpty()) tracks.size else wanted.size
}

/** Reads links from other music apps through their public pages and APIs, no account. */
class LinkImport(private val client: OkHttpClient, private val youtube: YouTubeSource, private val bandcamp: () -> BandcampSource?) {

    fun read(text: String): LinkContent {
        val link = Regex("https?://\\S+").find(text)?.value?.trimEnd(')', '.', ',')
        if (link == null) {
            val shazam = Regex("(?:discover|découvrir)\\s+(.+?)\\s+(?:by|de|par)\\s+(.+?)(?:\\s+(?:with|avec)\\b|$)", RegexOption.IGNORE_CASE).find(text)
            val wanted = shazam?.let { Wanted(it.groupValues[1].trim(), it.groupValues[2].trim()) } ?: Wanted(text.trim(), "")
            return LinkContent(wanted.title, listOf(wanted), emptyList(), false)
        }
        val lower = link.lowercase()
        return when {
            "spotify." in lower -> spotify(link)
            "deezer." in lower -> deezer(link)
            "shazam.com/" in lower -> shazam(link)
            ("youtube.com/" in lower || "youtu.be/" in lower) && "list=" in lower -> youtube.playlist(link).let { (name, tracks) -> LinkContent(name, emptyList(), tracks, true) }
            "youtube.com/" in lower || "youtu.be/" in lower -> LinkContent("Vidéo", emptyList(), listOfNotNull(youtube.video(link)), false)
            "soundcloud.com/" in lower -> soundcloud(link)
            "bandcamp.com/" in lower -> bandcamp()?.searchBlocking(link).orEmpty().let { LinkContent(it.firstOrNull()?.album?.ifBlank { null } ?: "Bandcamp", emptyList(), it, it.size > 1) }
            else -> throw SourceException(ErrorKind.UNAVAILABLE, "Ce lien n'est pas reconnu par Pulse")
        }
    }

    private fun get(url: String, accept: String = "text/html"): Pair<String, String> {
        val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 14)").header("Accept", accept).build()
        try {
            client.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw SourceException(ErrorKind.UNAVAILABLE, "Lien illisible (${r.code})")
                return r.request.url.toString() to r.body!!.string()
            }
        } catch (e: SourceException) {
            throw e
        } catch (e: Exception) {
            throw SourceException(ErrorKind.NETWORK, "Lien illisible : ${e.message}", e)
        }
    }

    private fun clean(s: String) = s.replace("&amp;", "&").replace("&#x27;", "'").replace("&#39;", "'").replace("&quot;", "\"").replace(' ', ' ').trim()

    private fun og(page: String) = Regex("<meta property=\"og:(title|description)\" content=\"([^\"]*)\"").findAll(page).associate { it.groupValues[1] to clean(it.groupValues[2]) }

    fun spotify(url: String): LinkContent {
        val (final, page) = get(url)
        val m = Regex("open\\.spotify\\.com/(?:intl-[a-z]+/)?(track|album|playlist)/([A-Za-z0-9]+)").find(final)
            ?: throw SourceException(ErrorKind.UNAVAILABLE, "Lien Spotify non reconnu")
        val (what, id) = m.destructured
        if (what == "track") {
            val tags = og(page)
            val parts = tags["description"].orEmpty().split("·").map { it.trim() }
            val title = tags["title"]?.takeIf { it.isNotBlank() } ?: throw SourceException(ErrorKind.UNAVAILABLE, "Titre Spotify introuvable")
            return LinkContent(title, listOf(Wanted(title, parts.firstOrNull().orEmpty(), if (parts.size > 2) parts[1] else "")), emptyList(), false)
        }
        val (_, embed) = get("https://open.spotify.com/embed/$what/$id")
        val json = Regex("<script id=\"__NEXT_DATA__\" type=\"application/json\">(.*?)</script>", RegexOption.DOT_MATCHES_ALL).find(embed)?.groupValues?.get(1)
            ?: throw SourceException(ErrorKind.UNAVAILABLE, "Playlist Spotify illisible")
        val entity = JSONObject(json).getJSONObject("props").getJSONObject("pageProps").getJSONObject("state").getJSONObject("data").getJSONObject("entity")
        val name = clean(entity.optString("name", "Playlist Spotify"))
        val list = entity.optJSONArray("trackList")
        val wanted = (0 until (list?.length() ?: 0)).mapNotNull { i ->
            val t = list!!.getJSONObject(i)
            val title = clean(t.optString("title")).takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Wanted(title, clean(t.optString("subtitle")).split(",").first().trim(), if (what == "album") name else "", t.optLong("duration"))
        }
        return LinkContent(name, wanted, emptyList(), true)
    }

    fun deezer(url: String): LinkContent {
        val final = if ("page.link" in url || "link.deezer" in url) get(url).first else url
        val m = Regex("deezer\\.com/(?:[a-z]{2}/)?(track|album|playlist)/(\\d+)").find(final)
            ?: throw SourceException(ErrorKind.UNAVAILABLE, "Lien Deezer non reconnu")
        val (what, id) = m.destructured
        val data = JSONObject(get("https://api.deezer.com/$what/$id", "application/json").second)
        if (data.has("error")) throw SourceException(ErrorKind.UNAVAILABLE, "Contenu Deezer introuvable")
        fun wanted(t: JSONObject, album: String) = Wanted(
            t.getString("title"), t.getJSONObject("artist").getString("name"),
            album.ifBlank { t.optJSONObject("album")?.optString("title").orEmpty() }, t.optLong("duration") * 1000,
        )
        if (what == "track") return wanted(data, "").let { LinkContent(it.title, listOf(it), emptyList(), false) }
        val items = mutableListOf<JSONObject>()
        var page: JSONObject? = data.getJSONObject("tracks")
        while (page != null && items.size < 1000) {
            val arr = page.optJSONArray("data")
            for (i in 0 until (arr?.length() ?: 0)) items += arr!!.getJSONObject(i)
            page = page.optString("next").takeIf { it.startsWith("http") }?.let { JSONObject(get(it, "application/json").second) }
        }
        val album = if (what == "album") data.optString("title") else ""
        return LinkContent(data.optString("title", "Playlist Deezer"), items.map { wanted(it, album) }, emptyList(), true)
    }

    fun shazam(url: String): LinkContent {
        val title = og(get(url).second)["title"].orEmpty()
        val m = Regex("(.+?)\\s*[-–]\\s*(.+?)(?::\\s.*)?$").find(title) ?: throw SourceException(ErrorKind.UNAVAILABLE, "Titre Shazam introuvable")
        val wanted = Wanted(m.groupValues[1].trim(), m.groupValues[2].trim())
        return LinkContent(wanted.title, listOf(wanted), emptyList(), false)
    }

    private fun soundcloud(url: String): LinkContent {
        val client = org.schabi.newpipe.extractor.services.soundcloud.SoundcloudParsingHelper.clientId()
        val json = JSONObject(get("https://api-v2.soundcloud.com/resolve?url=${java.net.URLEncoder.encode(url, "UTF-8")}&client_id=$client", "application/json").second)
        val track = Track(
            id = "sc:" + MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(16),
            source = SourceType.SOUNDCLOUD, title = json.optString("title", "SoundCloud"), artist = json.optJSONObject("user")?.optString("username").orEmpty(),
            album = "", durationMs = json.optLong("duration"), artworkUri = json.optString("artwork_url").takeIf { it.startsWith("http") }, uri = url,
        )
        return LinkContent(track.title, emptyList(), listOf(track), false)
    }

    companion object {
        /** The YouTube result for a wanted track: the closest duration among the first results, with the clean title, artist and album. */
        fun pick(wanted: Wanted, results: List<Track>): Track? {
            val best = (if (wanted.durationMs > 0) results.firstOrNull { it.durationMs > 0 && kotlin.math.abs(it.durationMs - wanted.durationMs) <= 15_000 } else null)
                ?: results.firstOrNull() ?: return null
            return best.copy(title = wanted.title, artist = wanted.artist.ifBlank { best.artist }, album = wanted.album.ifBlank { best.album })
        }
    }
}
