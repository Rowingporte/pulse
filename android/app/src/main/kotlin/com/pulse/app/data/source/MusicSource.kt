package com.pulse.app.data.source

import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track

/**
 * A pluggable catalogue. To add a provider with an official API: implement this interface,
 * register it in [com.pulse.app.AppContainer.remoteSources] and add a [SourceType] entry.
 * A source must only return tracks for which [resolveStreamUrl] can really produce an audio stream.
 */
interface MusicSource {
    val type: SourceType

    val searchable: Boolean get() = true

    /** @throws com.pulse.app.core.SourceException on network / availability problems. */
    suspend fun search(query: String): List<Track>

    /** True when [webUrl] (a Track.uri) belongs to this source. */
    fun handles(webUrl: String): Boolean

    /** Blocking (called on the player's loader thread). Returns a directly playable HTTP(S) audio URL. */
    fun resolveStreamUrl(webUrl: String): String
}
