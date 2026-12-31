package com.pulse.app.playback

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.pulse.app.core.Plog
import com.pulse.app.data.source.MusicSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StreamPrefetcher(
    private val player: Player,
    private val scope: CoroutineScope,
    private val sources: List<MusicSource>,
    private val ahead: Int = 2,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) : Player.Listener {

    private val launched = object : LinkedHashMap<String, Long>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > MAX_REMEMBERED
    }

    fun attach() = player.addListener(this)

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = prefetch()

    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = prefetch()

    private fun prefetch() {
        val first = player.currentMediaItemIndex + 1
        val urls = (first until minOf(first + ahead, player.mediaItemCount))
            .mapNotNull { player.getMediaItemAt(it).localConfiguration?.uri?.toString() }
            .filter(::claim)
        if (urls.isEmpty()) return
        scope.launch {
            withContext(Dispatchers.IO) {
                urls.forEach { url ->
                    val source = sources.firstOrNull { it.handles(url) } ?: return@forEach
                    runCatching { source.resolveStreamUrl(url) }.onFailure {
                        Plog.w("prefetch failed for $url", it)
                        forget(url)
                    }
                }
            }
        }
    }

    private fun claim(url: String): Boolean = synchronized(launched) {
        val at = now()
        val previous = launched[url]
        if (previous != null && at - previous < FRESH_MS) return false
        launched.remove(url)
        launched[url] = at
        true
    }

    private fun forget(url: String) = synchronized(launched) { launched.remove(url) }

    companion object {
        private const val MAX_REMEMBERED = 32
        private const val FRESH_MS = 10 * 60 * 1000L
    }
}
