package com.pulse.app.domain.reco

import com.pulse.app.data.db.HistoryRow
import com.pulse.app.domain.Track
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Deterministic, explainable recommendation engine (no AI, no account, everything local).
 * Signals: listen time / completion (skips hurt), favorites, playlist membership, explicit 👍/👎,
 * recency (exponential decay), time-of-day habits and artist co-listening. Mirrors the desktop `reco.py`.
 */
object Reco {
    const val HALF_LIFE_DAYS = 30.0
    const val SESSION_GAP_MS = 45 * 60 * 1000L
    const val SKIP_MS = 30_000L
    private const val DAY_MS = 86_400_000.0

    fun hourBucket(ts: Long): String {
        val h = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.HOUR_OF_DAY)
        return when {
            h < 6 -> "night"; h < 12 -> "morning"; h < 18 -> "afternoon"; else -> "evening"
        }
    }

    /** +1 finished, small + for a long partial, strongly negative for an early skip, neutral for pre-v2 plays. */
    fun playWeight(listenedMs: Long, durationMs: Long, completed: Boolean): Double {
        if (completed) return 1.0
        if (listenedMs <= 0) return 0.5
        if (listenedMs < SKIP_MS && (durationMs <= 0 || durationMs > 60_000)) return -0.8
        val frac = if (durationMs > 0) listenedMs.toDouble() / durationMs else 0.5
        return 0.2 + 0.6 * min(1.0, frac)
    }

    fun genres(raw: String): Set<String> =
        raw.replace("/", ";").split(";").map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()

    data class Profile(
        val artist: Map<String, Double> = emptyMap(),
        val genre: Map<String, Double> = emptyMap(),
        val hourArtist: Map<Pair<String, String>, Double> = emptyMap(),
        val plays: Map<String, Int> = emptyMap(),
        val lastPlay: Map<String, Long> = emptyMap(),
        val skips: Map<String, Int> = emptyMap(),
        val disliked: Set<String> = emptySet(),
        val cooc: Map<String, Map<String, Double>> = emptyMap(),
        /** Directed "what you actually play after this artist" (session-based next-item model). */
        val trans: Map<String, Map<String, Double>> = emptyMap(),
        val artistPlays: Map<String, Int> = emptyMap(),
        val totalPlays: Int = 0,
    ) {
        fun topArtists(n: Int = 8): List<String> = artist.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(n).map { it.key }
    }

    data class Rec(val track: Track, val score: Double, val reason: String)

    /** What is playing right now and who was heard recently: drives continuity (transitions) and cooldown (drift). */
    data class Context(val current: Track? = null, val recentArtists: List<String> = emptyList())

    fun buildProfile(
        rows: List<HistoryRow>, favorites: Set<String>, byId: Map<String, Track>, playlistMembers: List<Track>,
        feedback: Map<String, Pair<String, Int>>, now: Long,
    ): Profile {
        val art = HashMap<String, Double>(); val gen = HashMap<String, Double>(); val ha = HashMap<Pair<String, String>, Double>()
        val plays = HashMap<String, Int>(); val last = HashMap<String, Long>(); val skips = HashMap<String, Int>()
        for (r in rows) {
            val decay = 0.5.pow(max(0.0, (now - r.playedAt) / DAY_MS) / HALF_LIFE_DAYS)
            val w = playWeight(r.listenedMs, r.durationMs, r.completed) * decay
            if (r.artist.isNotEmpty()) {
                art.merge(r.artist, w, Double::plus)
                ha.merge(r.artist to hourBucket(r.playedAt), max(w, 0.0), Double::plus)
            }
            genres(r.genre).forEach { gen.merge(it, w, Double::plus) }
            plays.merge(r.trackId, 1, Int::plus)
            last[r.trackId] = max(last[r.trackId] ?: 0L, r.playedAt)
            if (r.listenedMs > 0 && w < 0) skips.merge(r.trackId, 1, Int::plus)
        }
        for (id in favorites) byId[id]?.let { t ->
            art.merge(t.artist, 3.0, Double::plus)
            genres(t.genre).forEach { gen.merge(it, 1.5, Double::plus) }
        }
        for (t in playlistMembers) art.merge(t.artist, 1.2, Double::plus)
        val disliked = HashSet<String>()
        for ((id, fb) in feedback) {
            if (fb.second > 0) art.merge(fb.first, 2.5, Double::plus) else { art.merge(fb.first, -3.0, Double::plus); disliked += id }
        }
        // co-listening: artists played in the same session (gap < 45 min) are linked
        val co = HashMap<String, HashMap<String, Double>>()
        val session = ArrayList<String>()
        var lastAt: Long? = null
        val tr = HashMap<String, HashMap<String, Double>>()
        val artistPlays = HashMap<String, Int>()
        var prev: HistoryRow? = null
        for (r in rows) {
            if (r.artist.isNotEmpty()) artistPlays.merge(r.artist, 1, Int::plus)
            val pv = prev
            if (pv != null && pv.artist.isNotEmpty() && r.artist.isNotEmpty() && pv.artist != r.artist && r.playedAt - pv.playedAt <= 15 * 60_000L &&
                playWeight(pv.listenedMs, pv.durationMs, pv.completed) > 0 && playWeight(r.listenedMs, r.durationMs, r.completed) > 0
            ) {
                val decay = 0.5.pow(max(0.0, (now - r.playedAt) / DAY_MS) / HALF_LIFE_DAYS)
                tr.getOrPut(pv.artist) { HashMap() }.merge(r.artist, decay, Double::plus)
            }
            prev = r
            if (lastAt != null && r.playedAt - lastAt > SESSION_GAP_MS) session.clear()
            if (r.artist.isNotEmpty()) {
                for (other in session.takeLast(6).toSet()) if (other != r.artist) {
                    co.getOrPut(r.artist) { HashMap() }.merge(other, 1.0, Double::plus)
                    co.getOrPut(other) { HashMap() }.merge(r.artist, 1.0, Double::plus)
                }
                session += r.artist
            }
            lastAt = r.playedAt
        }
        return Profile(art, gen, ha, plays, last, skips, disliked, co, tr, artistPlays, rows.size)
    }

    fun scoreLibrary(
        p: Profile, tracks: List<Track>, now: Long, rng: Random = Random.Default, boost: Map<String, Double> = emptyMap(),
        context: Context = Context(),
    ): List<Rec> {
        val top = max(p.artist.values.maxOrNull() ?: 1.0, 1.0)
        val gtop = max(p.genre.values.maxOfOrNull { abs(it) } ?: 1.0, 1.0)
        val bucket = hourBucket(now)
        val liked = p.artist.filter { it.value > 0.5 }.keys
        val outgoing = context.current?.artist?.let { p.trans[it] }
        val maxOut = max(outgoing?.values?.maxOrNull() ?: 0.0, 1e-9)
        val recentCount = context.recentArtists.groupingBy { it }.eachCount()
        val out = ArrayList<Rec>()
        for (t in tracks) {
            if (t.id in p.disliked) continue
            val a = (p.artist[t.artist] ?: 0.0) / top
            if (a < -0.2) continue
            val gs = genres(t.genre).map { p.genre[it] ?: 0.0 }
            var s = 2.0 * a + 0.8 * ((gs.maxOrNull() ?: 0.0) / gtop)
            var reason = if (a > 0.3) "Tu écoutes souvent ${t.artist}" else "Dans ta bibliothèque"
            val n = p.plays[t.id] ?: 0
            val days = p.lastPlay[t.id]?.let { (now - it) / DAY_MS }
            if (n == 0 && a > 0.15) { s += 1.0; reason = "Pas encore écouté — tu aimes ${t.artist}" }
            else if (days != null && days < 1.5) s -= 2.5
            else if (days != null && days > 20 && a > 0.25) { s += 0.9; reason = "À redécouvrir — plus écouté depuis ${days.toInt()} j" }
            s -= 0.9 * (p.skips[t.id] ?: 0)
            boost[t.artist]?.let { b ->
                s += b
                if (b >= 1.0) reason = if (b >= 1.5) "Dans l'élan : tu viens d'aimer ${t.artist}" else "Comme ce que tu écoutes (${t.artist})"
            }
            if ((p.hourArtist[t.artist to bucket] ?: 0.0) > 0) {
                s += 0.4
                if (a > 0.2) reason += " · souvent le " + when (bucket) { "morning" -> "matin"; "evening" -> "soir"; "afternoon" -> "après-midi"; else -> "soir tard" }
            }
            val coT = p.cooc[t.artist]
            if (t.artist !in liked && coT != null) {
                val sim = coT.filterKeys { it in liked }.values.sum()
                if (sim > 0) {
                    s += min(0.8, 0.25 * sim)
                    reason = "Souvent écouté avec ${coT.filterKeys { it in liked }.maxByOrNull { it.value }!!.key}"
                }
            }
            // session continuity: artists you really play after the current one (directed next-item model)
            outgoing?.get(t.artist)?.let { w ->
                s += 1.2 * (w / maxOut)
                if (w / maxOut > 0.5) reason = "Souvent enchaîné après ${context.current!!.artist}"
            }
            // drift: an artist heard a lot in the last plays cools down, so the mix moves on instead of piling up
            val heard = recentCount[t.artist] ?: 0
            if (heard > 0) s -= 0.9 * min(heard, 3)
            // exploration (UCB-style): little-known artists you lean towards get a bonus that shrinks as evidence grows
            if (a > 0.1) s += 0.6 / kotlin.math.sqrt(1.0 + (p.artistPlays[t.artist] ?: 0))
            out += Rec(t, s + rng.nextDouble() * 0.15, reason)
        }
        return out.sortedByDescending { it.score }
    }

    /** Best first, at most [perArtist] tracks per artist so the mix stays varied. */
    fun diversify(recs: List<Rec>, limit: Int, perArtist: Int = 2): List<Rec> {
        val out = ArrayList<Rec>(); val count = HashMap<String, Int>()
        for (r in recs) {
            val c = count[r.track.artist] ?: 0
            if (c >= perArtist) continue
            count[r.track.artist] = c + 1
            out += r
            if (out.size >= limit) break
        }
        return out
    }

    /**
     * Sampled diversification: instead of always taking the top of the ranking (which keeps returning the same
     * neighbourhood), draw [n] tracks with softmax weights over the best candidates (temperature [temperature];
     * 0 = greedy), at most [perArtist] per artist. Taste still dominates, but each batch explores a bit.
     */
    fun sampleDiverse(recs: List<Rec>, n: Int, perArtist: Int = 2, temperature: Double = 0.0, rng: Random = Random.Default): List<Rec> {
        if (temperature <= 0.0) return diversify(recs, n, perArtist)
        val pool = recs.take(n * 4).toMutableList()
        val out = ArrayList<Rec>(); val count = HashMap<String, Int>()
        while (out.size < n && pool.isNotEmpty()) {
            val top = pool.maxOf { it.score }
            val w = pool.map { kotlin.math.exp((it.score - top) / temperature) }
            var r = rng.nextDouble() * w.sum(); var pick = 0
            for (i in w.indices) { r -= w[i]; if (r <= 0) { pick = i; break } }
            val c = pool.removeAt(pick)
            if ((count[c.track.artist] ?: 0) >= perArtist) continue
            count.merge(c.track.artist, 1, Int::plus); out += c
        }
        return out
    }

    /** Interleave library picks and discoveries (~40 % new music when available). */
    fun blend(library: List<Rec>, discovery: List<Rec>, limit: Int = 30, discoveryShare: Double = 0.4): List<Rec> {
        val lib0 = diversify(library, limit); val dis0 = diversify(discovery, limit)
        val nDis = if (dis0.isEmpty()) 0 else min(dis0.size, Math.round(limit * discoveryShare).toInt())
        val nLib = min(lib0.size, limit - nDis)
        val lib = lib0.take(nLib); val dis = dis0.take(nDis)
        val out = ArrayList<Rec>(); var i = 0; var j = 0
        while (i < lib.size || j < dis.size) {
            repeat(3) { if (i < lib.size) out += lib[i++] }
            repeat(2) { if (j < dis.size) out += dis[j++] }
        }
        return out.take(limit)
    }

    /**
     * Radio-based discovery. [findId] and [radio] are injected (NewPipe in the app, fakes in tests).
     * Candidates proposed by several seeds score higher (agreement).
     */
    fun discover(
        p: Profile, library: List<Track>, knownIds: Set<String>, findId: (Track) -> String?, radio: (String) -> List<Track>, seeds: Int = 5,
        rng: kotlin.random.Random = kotlin.random.Random.Default,
    ): List<Rec> {
        val seedTracks = ArrayList<Pair<Track, Double>>()
        for (artist in p.topArtists(seeds * 3).shuffled(rng).take(seeds)) {
            val cands = library.filter { it.artist == artist && it.id !in p.disliked }.sortedByDescending { p.plays[it.id] ?: 0 }
            cands.take(3).randomOrNull(rng)?.let { seedTracks += it to (p.artist[artist] ?: 0.0) }
        }
        val index = LocalIndex(library.filter { it.source.id == "local" })
        val badArtists = p.artist.filter { it.value < -1.0 }.keys
        val pool = LinkedHashMap<String, Rec>()
        for ((seed, weight) in seedTracks) {
            val vid = findId(seed) ?: continue
            for (t in radio(vid)) {
                if (t.id in knownIds || t.id in p.disliked || t.artist in badArtists || index.find(t) != null) continue
                val key = "${Dedupe.norm(t.artist)}|${Dedupe.norm(t.title)}"
                val gain = 1.0 + 0.3 * min(weight, 5.0)
                val r = pool[key]
                pool[key] = if (r != null) Rec(r.track, r.score + gain, "Proposé par plusieurs de tes goûts (dont ${seed.artist})")
                else Rec(t, gain + if ((p.artist[t.artist] ?: 0.0) > 0) 0.4 else 0.0, "Dans la radio de ${seed.artist} — ${seed.title.take(40)}")
            }
        }
        return pool.values.sortedByDescending { it.score }
    }

    fun coldStart(library: List<Track>, limit: Int = 30): List<Rec> =
        library.take(limit).map { Rec(it, 0.0, "Dans ta bibliothèque — écoute un peu pour affiner") }
}
