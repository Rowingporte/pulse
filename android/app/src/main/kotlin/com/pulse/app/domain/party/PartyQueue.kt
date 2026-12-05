package com.pulse.app.domain.party

import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track

const val MAX_PENDING_PER_GUEST = 5
private const val LINK_SIZE = 50

data class Request(val guest: String, val name: String, val track: Track)

class PartyRequests {
    private val pending = ArrayList<Request>()
    private val served = HashMap<String, Int>()

    fun add(guest: String, name: String, track: Track): String {
        if (pending.any { it.track.id == track.id }) return "Déjà dans la file"
        if (pending.count { it.guest == guest } >= MAX_PENDING_PER_GUEST) return "Tu as déjà $MAX_PENDING_PER_GUEST titres en attente"
        pending += Request(guest, name, track)
        return ""
    }

    fun ordered(): List<Request> {
        val turns = HashMap<String, Int>()
        return pending.mapIndexed { position, r ->
            val turn = turns.getOrDefault(r.guest, 0)
            turns[r.guest] = turn + 1
            Triple(turn, position, r)
        }.sortedWith(compareBy({ it.first }, { served.getOrDefault(it.third.guest, 0) }, { it.second })).map { it.third }
    }

    fun played(trackId: String) {
        pending.filter { it.track.id == trackId }.forEach { served[it.guest] = served.getOrDefault(it.guest, 0) + 1 }
        remove(trackId)
    }

    fun remove(trackId: String) {
        pending.removeAll { it.track.id == trackId }
    }
}

fun related(mixes: List<List<Track>>, taken: Set<String>, count: Int): List<Track> {
    val used = HashSet(taken)
    val picks = ArrayList<Track>()
    val depth = mixes.maxOfOrNull { it.size } ?: 0
    for (rank in 0 until depth) {
        for (mix in mixes.asReversed()) {
            val track = mix.getOrNull(rank) ?: continue
            if (picks.size < count && used.add(track.id)) picks += track
        }
    }
    return picks
}

fun youtubeLinks(tracks: List<Track>): List<String> =
    tracks.filter { it.source == SourceType.YOUTUBE }.map { it.id.removePrefix("yt:") }.chunked(LINK_SIZE)
        .map { "https://www.youtube.com/watch_videos?video_ids=" + it.joinToString(",") }

fun shareText(title: String, tracks: List<Track>): String = buildString {
    appendLine(title)
    appendLine()
    tracks.forEachIndexed { i, t ->
        append("${i + 1}. ${t.title} — ${t.artist}")
        if (t.uri.startsWith("http")) append("  ${t.uri}")
        appendLine()
    }
    val links = youtubeLinks(tracks)
    if (links.isNotEmpty()) {
        appendLine()
        appendLine("Tout écouter sur YouTube :")
        links.forEach { appendLine(it) }
    }
}.trimEnd()
