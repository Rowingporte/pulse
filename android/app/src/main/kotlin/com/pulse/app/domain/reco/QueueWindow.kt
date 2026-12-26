package com.pulse.app.domain.reco

import kotlin.random.Random

/** Playing a long list (340 favourites) must not queue all of it: a window is queued, the backlog is fed in while playing. */
object QueueWindow {
    const val WINDOW = 30
    const val BEHIND = 5
    const val TOPUP = 20
    const val TOPUP_WHEN_REMAINING = 8

    data class Split<T>(val window: List<T>, val startInWindow: Int, val backlog: List<T>)

    fun <T> split(items: List<T>, start: Int, shuffle: Boolean = false, rng: Random = Random.Default, key: (T) -> String = { "" }): Split<T> {
        if (items.isEmpty()) return Split(emptyList(), -1, emptyList())
        val s = start.coerceIn(0, items.lastIndex)
        if (shuffle) {  // whole list shuffled up front (start track first), then windowed
            val order = listOf(items[s]) + SpreadShuffle.shuffle(items.take(s) + items.drop(s + 1), rng, key)
            return Split(order.take(WINDOW + 1), 0, order.drop(WINDOW + 1))
        }
        val lo = maxOf(0, s - BEHIND); val hi = s + 1 + WINDOW
        return Split(items.subList(lo, minOf(hi, items.size)), s - lo, if (hi < items.size) items.subList(hi, items.size) else emptyList())
    }
}
