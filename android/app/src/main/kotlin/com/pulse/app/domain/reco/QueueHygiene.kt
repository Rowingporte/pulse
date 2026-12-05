package com.pulse.app.domain.reco

/**
 * Keeps the queue short. Pure: decides which queue positions to drop.
 *  - tracks that already played go (the last [keepBehind] stay for "previous"): generated ones always; your own ones too
 *    once the queue is longer than [maxQueue] (a 340-track favourites list must not stay stacked behind you);
 *  - the generated tail after the current track is capped at [upcomingCap].
 * Your own *upcoming* tracks are never removed.
 */
object QueueHygiene {
    data class Entry(val index: Int, val auto: Boolean)

    /** [played]: entries already played (oldest first). [upcoming]: entries still to come, in play order. */
    fun toRemove(
        played: List<Entry>, upcoming: List<Entry>, total: Int,
        keepBehind: Int = 5, upcomingCap: Int = 12, maxQueue: Int = 30,
    ): Set<Int> {
        val out = HashSet<Int>()
        val removablePlayed = played.dropLast(keepBehind)
        removablePlayed.forEach { if (it.auto || total > maxQueue) out += it.index }
        upcoming.filter { it.auto }.drop(upcomingCap).forEach { out += it.index }
        return out
    }
}
