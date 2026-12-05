package com.pulse.app.playback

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
) : Player.Listener {

    fun attach() = player.addListener(this)

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = prefetch()

    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = prefetch()

    private fun prefetch() {
        val first = player.currentMediaItemIndex + 1
        val urls = (first until minOf(first + ahead, player.mediaItemCount))
            .mapNotNull { player.getMediaItemAt(it).localConfiguration?.uri?.toString() }
        if (urls.isEmpty()) return
        scope.launch {
            withContext(Dispatchers.IO) {
                urls.forEach { url ->
                    val source = sources.firstOrNull { it.handles(url) } ?: return@forEach
                    runCatching { source.resolveStreamUrl(url) }.onFailure { Plog.w("prefetch failed for $url", it) }
                }
            }
        }
    }
}
