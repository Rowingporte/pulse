package com.pulse.app.recognize

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.random.Random

data class SongMatch(val title: String, val artist: String, val album: String, val year: String, val artworkUrl: String)

class RecognizeException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Asks Shazam's (unofficial, undocumented) endpoint what a signature is. It can change or stop at any time. */
class ShazamClient(private val client: OkHttpClient) {
    fun recognize(signature: SignatureGenerator.Signature): SongMatch? {
        val now = System.currentTimeMillis()
        val body = JSONObject()
            .put("geolocation", JSONObject().put("altitude", Random.nextDouble(100.0, 500.0)).put("latitude", Random.nextDouble(-90.0, 90.0)).put("longitude", Random.nextDouble(-180.0, 180.0)))
            .put("signature", JSONObject().put("samplems", (signature.seconds * 1000).toInt()).put("timestamp", now).put("uri", SignatureFormat.toUri(signature)))
            .put("timestamp", now)
            .put("timezone", TimeZone.getDefault().id)
            .toString()
        val url = "https://amp.shazam.com/discovery/v5/fr/FR/android/-/tag/${UUID.randomUUID().toString().uppercase()}/${UUID.randomUUID()}" +
            "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&video=v3"
        val request = Request.Builder().url(url)
            .header("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 13; Pixel 6 Build/TQ3A.230901.001)")
            .header("Content-Language", Locale.getDefault().toString())
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw RecognizeException("Shazam a répondu ${response.code}")
                return parse(JSONObject(response.body!!.string()))
            }
        } catch (e: RecognizeException) {
            throw e
        } catch (e: Exception) {
            throw RecognizeException("Shazam n'a pas répondu : ${e.message}", e)
        }
    }

    companion object {
        fun parse(json: JSONObject): SongMatch? {
            val track = json.optJSONObject("track") ?: return null
            val title = track.optString("title").takeIf { it.isNotBlank() } ?: return null
            val meta = mutableMapOf<String, String>()
            val sections = track.optJSONArray("sections")
            for (i in 0 until (sections?.length() ?: 0)) {
                val section = sections!!.getJSONObject(i)
                if (section.optString("type") != "SONG") continue
                val list = section.optJSONArray("metadata") ?: continue
                for (j in 0 until list.length()) list.getJSONObject(j).let { meta[it.optString("title")] = it.optString("text") }
            }
            return SongMatch(title, track.optString("subtitle"), meta["Album"].orEmpty(), meta["Released"].orEmpty(), track.optJSONObject("images")?.optString("coverart").orEmpty())
        }
    }
}
