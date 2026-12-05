package com.pulse.app.domain.reco

import com.pulse.app.domain.Track
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Same song in the local library and on YouTube: prefer the local file (better quality, offline). */
object Dedupe {
    private val NOISE = Regex(
        "\\(.*?\\)|\\[.*?]|\\b(official|video|audio|lyrics?|lyric video|hd|hq|4k|remaster(ed)?|clip|visuali[sz]er|feat\\.?|ft\\.?|featuring)\\b.*$",
        RegexOption.IGNORE_CASE,
    )
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    fun norm(s: String): String {
        val ascii = Normalizer.normalize(s, Normalizer.Form.NFKD).replace(Regex("[^\\p{ASCII}]"), "").lowercase(Locale.ROOT)
        return NON_ALNUM.replace(NOISE.replace(ascii, " "), " ").trim()
    }

    /** Title without a leading "Artist - " (typical YouTube naming). */
    fun keyTitle(t: Track): String {
        val title = norm(t.title); val artist = norm(t.artist)
        return if (artist.isNotEmpty() && title.startsWith("$artist ")) title.substring(artist.length + 1) else title
    }

    /** Stable "artist|title" identity used to avoid replaying the same song from another source. */
    fun key(t: Track) = "${norm(t.artist)}|${norm(t.title)}"
}

class LocalIndex(local: List<Track>) {
    private val byTitle = local.groupBy { Dedupe.keyTitle(it) }

    fun find(remote: Track): Track? {
        if (remote.source.id == "local") return null
        val key = Dedupe.keyTitle(remote)
        if (key.length < 3) return null
        val ra = Dedupe.norm(remote.artist)
        for (cand in byTitle[key].orEmpty()) {
            val ca = Dedupe.norm(cand.artist)
            if (ca.isNotEmpty() && (ca == ra || ra.contains(ca) || ca.contains(ra) || Dedupe.norm(remote.title).contains(ca))) {
                if (cand.durationMs > 0 && remote.durationMs > 0 && abs(cand.durationMs - remote.durationMs) > 30_000) continue
                return cand
            }
        }
        return null
    }

    fun substitute(tracks: List<Track>): Pair<List<Track>, Int> {
        var n = 0
        val out = tracks.map { t -> find(t)?.also { n++ } ?: t }
        return out to n
    }
}
