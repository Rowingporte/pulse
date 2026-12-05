package com.pulse.app.data.source

import com.pulse.app.core.ErrorKind
import com.pulse.app.core.SourceException
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Playback of Audius tracks (`audius://id`) saved or synced from the PC. */
class AudiusSource(private val client: OkHttpClient) : MusicSource {
    override val type = SourceType.AUDIUS
    override val searchable = false

    override suspend fun search(query: String): List<Track> = emptyList()

    override fun handles(webUrl: String): Boolean = webUrl.startsWith(SCHEME)

    override fun resolveStreamUrl(webUrl: String): String = try {
        val request = Request.Builder()
            .url("https://api.audius.co/v1/tracks/${webUrl.removePrefix(SCHEME)}/stream?no_redirect=true&app_name=Pulse")
            .build()
        client.newCall(request).execute().use { JSONObject(it.body!!.string()).getString("data") }
    } catch (t: Throwable) {
        throw SourceException(ErrorKind.UNAVAILABLE, "Audius n'a pas donné ce titre", t)
    }

    private companion object {
        const val SCHEME = "audius://"
    }
}
