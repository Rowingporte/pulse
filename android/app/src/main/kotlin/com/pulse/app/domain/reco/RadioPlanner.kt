package com.pulse.app.domain.reco

import com.pulse.app.domain.Track
import com.pulse.app.domain.reco.Reco.Rec
import org.json.JSONArray
import kotlin.random.Random

/**
 * The infinite radio's anti-repetition brain (pure and testable, state survives restarts through [exportState]).
 *
 *  - SUGGESTION MEMORY: everything that was put in the queue is remembered by song identity (artist|title and the bare
 *    title, so other uploads of the same song count too). Suggested in the last hours = excluded; older = penalised
 *    until a day has passed. This is what stops "always the same stuff": a flushed/skipped suggestion is NOT forgotten.
 *  - SEED ROTATION: radios are launched from varied seeds (a random walk through what you liked/finished lately), and
 *    a seed is not reused for hours, so successive batches come from different corners of the catalogue.
 *  - Radio candidates are sampled, not taken in YouTube's order.
 */
class RadioPlanner(private val rng: Random = Random.Default, private val clock: () -> Long = System::currentTimeMillis) {
    private val suggested = LinkedHashMap<String, Long>()   // identity -> suggested at
    private val seedUsed = LinkedHashMap<String, Long>()    // track id -> used as seed at

    private fun identities(t: Track) = listOf(Dedupe.key(t), "t|" + Dedupe.keyTitle(t)).filter { it.length > 3 }

    /** 0 = never / long ago … 1 = just suggested. Linear fade between [HARD_MS] and [SOFT_MS]. */
    private fun heat(t: Track, now: Long): Double {
        val last = identities(t).mapNotNull { suggested[it] }.maxOrNull() ?: return 0.0
        val age = now - last
        return when {
            age < HARD_MS -> 1.0
            age >= SOFT_MS -> 0.0
            else -> 1.0 - (age - HARD_MS).toDouble() / (SOFT_MS - HARD_MS)
        }
    }

    /** Next batch: filters queued/known songs, applies the memory, samples radio candidates, records what it returns. */
    fun planBatch(
        library: List<Rec>, radio: List<Rec>, queued: List<Track>, recentlyPlayed: List<Track>, n: Int = Autoplay.BATCH,
        temperature: Double = 0.45, radioShare: Double = 0.5,
    ): List<Rec> {
        val now = clock()
        val ids = (queued + recentlyPlayed).map { it.id }.toSet()
        val keys = (queued + recentlyPlayed).flatMap { identities(it) }.toSet()
        // progressively relax the memory if the catalogue is small (never return nothing because of it)
        for (hardMs in listOf(HARD_MS, 2 * 3600_000L, 20 * 60_000L, 0L)) {
            val batch = pick(library, radio, ids, keys, now, hardMs, n, temperature, radioShare)
            if (batch.size >= n / 2 || hardMs == 0L) {
                batch.forEach { r -> identities(r.track).forEach { suggested[it] = now } }
                trim()
                return batch
            }
        }
        return emptyList()
    }

    private fun pick(
        library: List<Rec>, radio: List<Rec>, ids: Set<String>, keys: Set<String>, now: Long, hardMs: Long, n: Int, temperature: Double, radioShare: Double,
    ): List<Rec> {
        fun ok(r: Rec): Boolean {
            if (r.track.id in ids || identities(r.track).any { it in keys }) return false
            val last = identities(r.track).mapNotNull { suggested[it] }.maxOrNull()
            return last == null || now - last >= hardMs
        }
        fun penalised(r: Rec) = r.copy(score = r.score - 2.0 * heat(r.track, now))
        val lib = library.filter(::ok).map(::penalised).sortedByDescending { it.score }
        // radio: random subset (YouTube returns similar lists for similar seeds) then ranked
        val rad = radio.filter(::ok).shuffled(rng).take(RADIO_POOL).map(::penalised).sortedByDescending { it.score }
        return Autoplay.planBatch(lib, rad, emptySet(), emptySet(), n, radioShare, temperature, rng)
    }

    /** Seeds for the next radio fetches: [must] (just liked, current…) first, then random picks not used as seeds lately. */
    fun pickSeeds(must: List<Track>, pool: List<Track>, k: Int): List<Track> {
        val now = clock()
        val out = ArrayList<Track>()
        for (t in must) if (out.none { it.id == t.id } && out.size < k) out += t
        val fresh = pool.filter { c -> out.none { it.id == c.id } && (seedUsed[c.id]?.let { now - it >= SEED_COOLDOWN_MS } ?: true) }
        val candidates = fresh.ifEmpty { pool.sortedBy { seedUsed[it.id] ?: 0L }.take(5) }   // everything used lately: oldest first
        val shuffled = candidates.shuffled(rng)
        for (t in shuffled) { if (out.size >= k) break; if (out.none { it.id == t.id }) out += t }
        out.forEach { seedUsed[it.id] = now }
        while (seedUsed.size > 200) seedUsed.remove(seedUsed.keys.first())
        return out
    }

    /** Forget the "just thrown away" window so a manual "Nouvelle suite" really differs (those stay excluded: they are already remembered). */
    fun noteDiscarded(tracks: List<Track>) { val now = clock(); tracks.forEach { t -> identities(t).forEach { suggested[it] = now } } }

    fun exportState(): String {
        val a = JSONArray()
        suggested.entries.toList().takeLast(MAX_MEMORY).forEach { a.put(JSONArray().put(it.key).put(it.value)) }
        return a.toString()
    }

    fun importState(json: String) {
        runCatching {
            val a = JSONArray(json)
            val now = clock()
            for (i in 0 until a.length()) {
                val e = a.getJSONArray(i)
                if (now - e.getLong(1) < SOFT_MS) suggested[e.getString(0)] = e.getLong(1)
            }
        }
    }

    private fun trim() { while (suggested.size > MAX_MEMORY) suggested.remove(suggested.keys.first()) }

    companion object {
        const val HARD_MS = 6 * 3600_000L
        const val SOFT_MS = 24 * 3600_000L
        const val SEED_COOLDOWN_MS = 6 * 3600_000L
        const val MAX_MEMORY = 600
        const val RADIO_POOL = 40
    }
}
