package com.pulse.app.domain.reco

import kotlin.random.Random

object SpreadShuffle {
    fun artistKey(artist: String?): String =
        (artist ?: "").substringBefore(",").substringBefore(" feat").trim().lowercase()

    fun <T> shuffle(items: List<T>, rng: Random = Random.Default, key: (T) -> String): List<T> {
        data class Placed<T>(val pos: Double, val tie: Double, val item: T)
        val placed = ArrayList<Placed<T>>(items.size)
        for (group in items.groupBy(key).values) {
            val g = group.shuffled(rng)
            val step = 1.0 / g.size
            val offset = rng.nextDouble() * step
            g.forEachIndexed { i, item ->
                val jitter = (rng.nextDouble() - 0.5) * step * 0.2
                placed += Placed(offset + i * step + jitter, rng.nextDouble(), item)
            }
        }
        return placed.sortedWith(compareBy({ it.pos }, { it.tie })).map { it.item }
    }
}
