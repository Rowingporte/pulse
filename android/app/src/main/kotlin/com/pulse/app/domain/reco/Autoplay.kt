package com.pulse.app.domain.reco

import com.pulse.app.data.db.HistoryRow
import com.pulse.app.domain.Track
import com.pulse.app.domain.reco.Reco.Rec
import kotlin.math.max
import kotlin.math.min

/** Pure planning for the infinite radio (mirrors the desktop `autoplay.py`). */
object Autoplay {
    const val BATCH = 8
    const val LOW_WATER = 3
    const val SESSION_WINDOW_MS = 3 * 3600 * 1000L

    /** Same song under another artist/uploader/edit: its title (without artist, brackets, "official video"…) is already known. */
    fun isSameSong(t: Track, titles: Set<String>): Boolean {
        val k = Dedupe.keyTitle(t)
        return k.length >= 4 && k in titles
    }

    /** Short-term mood: recent likes and finished plays push their artists up; recent skips push them down. */
    fun sessionBoost(rows: List<HistoryRow>, recentLikes: List<Track>, current: Track?): Map<String, Double> {
        val boost = HashMap<String, Double>()
        for (r in rows) {
            if (r.artist.isEmpty()) continue
            val w = Reco.playWeight(r.listenedMs, r.durationMs, r.completed)
            if (w < 0) boost.merge(r.artist, -1.0, Double::plus) else if (r.completed) boost.merge(r.artist, 0.4, Double::plus)
        }
        for (t in recentLikes) boost.merge(t.artist, 1.6, Double::plus)
        if (current != null && current.artist.isNotEmpty()) boost.merge(current.artist, 1.0, Double::plus)  // radio continuity
        return boost.mapValues { max(-2.5, min(3.0, it.value)) }
    }

    /**
     * Next batch: library picks (scored with session boost) and radio picks interleaved, never repeating
     * what is queued / recently played, at most 2 tracks per artist.
     */
    fun planBatch(
        library: List<Rec>, radio: List<Rec>, excludeIds: Set<String>, excludeKeys: Set<String>, n: Int = BATCH, radioShare: Double = 0.5,
        temperature: Double = 0.0, rng: kotlin.random.Random = kotlin.random.Random.Default,
        /** Song titles (artist stripped) already queued / just played: other uploads and versions of the same song are not repeated. */
        excludeTitles: Set<String> = emptySet(),
    ): List<Rec> {
        fun ok(r: Rec) = r.track.id !in excludeIds && Dedupe.key(r.track) !in excludeKeys && !isSameSong(r.track, excludeTitles)
        val lib0 = Reco.sampleDiverse(library.filter(::ok), n * 2, 2, temperature, rng)
        val rad0 = Reco.sampleDiverse(radio.filter(::ok), n * 2, 2, temperature, rng)
        var takeRad = if (rad0.isEmpty()) 0 else min(rad0.size, Math.round(n * radioShare).toInt())
        val takeLib = min(lib0.size, n - takeRad)
        takeRad = min(rad0.size, n - takeLib)  // library short -> radio fills the gap
        val lib = lib0.take(takeLib); val rad = rad0.take(takeRad)
        val out = ArrayList<Rec>(); val seen = HashSet<String>()
        var i = 0; var j = 0
        while (i < lib.size || j < rad.size) {
            for (isLib in listOf(true, false)) {
                val r = if (isLib) lib.getOrNull(i)?.also { i++ } else rad.getOrNull(j)?.also { j++ }
                if (r != null && seen.add(r.track.id) && seen.add(Dedupe.key(r.track))) out += r
            }
        }
        return out.take(n)
    }
}
