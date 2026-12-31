package com.pulse.app.update

import com.pulse.app.data.prefs.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class Release(val version: String, val url: String, val size: Long) {
    fun toJson(): String = JSONObject().put("version", version).put("url", url).put("size", size).toString()

    companion object {
        fun fromJson(json: String): Release? = try {
            val o = JSONObject(json)
            val url = o.getString("url")
            val version = o.getString("version")
            if (UpdateRules.parseVersion(version) == null || !UpdateRules.isDownloadUrl(url)) null
            else Release(version, url, o.optLong("size", -1L))
        } catch (e: JSONException) {
            null
        }
    }
}

object UpdateRules {
    const val DAY_MS = 24L * 60 * 60 * 1000
    const val ASSET_NAME = "pulse.apk"
    const val LATEST_URL = "https://api.github.com/repos/Rowingporte/pulse/releases/latest"

    fun parseVersion(raw: String): List<Int>? {
        val core = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
        val parts = core.split('.')
        if (parts.isEmpty() || parts.size > 3) return null
        val numbers = parts.map { p -> if (p.isEmpty() || !p.all(Char::isDigit) || p.length > 9) return null else p.toInt() }
        return numbers + List(3 - numbers.size) { 0 }
    }

    fun compare(a: String, b: String): Int? {
        val x = parseVersion(a) ?: return null
        val y = parseVersion(b) ?: return null
        for (i in 0 until 3) if (x[i] != y[i]) return x[i].compareTo(y[i])
        return 0
    }

    fun isNewer(candidate: String, current: String): Boolean = (compare(candidate, current) ?: 0) > 0

    fun isAllowedHost(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return h == "github.com" || h == "api.github.com" || h == "githubusercontent.com" || h.endsWith(".githubusercontent.com")
    }

    fun isAllowedUrl(url: String): Boolean = url.toHttpUrlOrNull()?.let(::isAllowedUrl) ?: false

    fun isAllowedUrl(url: HttpUrl): Boolean = url.isHttps && isAllowedHost(url.host)

    fun isDownloadUrl(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        return isAllowedUrl(u) && u.host.lowercase() != "api.github.com"
    }

    fun parseRelease(json: String): Release? {
        val o = JSONObject(json)
        if (o.optBoolean("draft", false) || o.optBoolean("prerelease", false)) return null
        val tag = o.optString("tag_name", "")
        if (parseVersion(tag) == null) return null
        val assets = o.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (a.optString("name") != ASSET_NAME) continue
            val url = a.optString("browser_download_url", "")
            return if (isDownloadUrl(url)) Release(tag.trim().removePrefix("v").removePrefix("V"), url, a.optLong("size", -1L)) else null
        }
        return null
    }

    fun isDue(now: Long, lastCheck: Long): Boolean = lastCheck <= 0L || now < lastCheck || now - lastCheck >= DAY_MS

    fun isDismissed(version: String, prefs: SettingsStore.UpdatePrefs, now: Long): Boolean =
        prefs.dismissed == version && now >= prefs.dismissedAt && now - prefs.dismissedAt < DAY_MS
}

class HttpStatusException(val code: Int) : IOException("HTTP $code")

fun interface ReleaseSource {
    suspend fun latestJson(): String
}

fun updateHttpClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .writeTimeout(10, TimeUnit.SECONDS)
    .followSslRedirects(false)
    .addNetworkInterceptor(Interceptor { chain ->
        val url = chain.request().url
        if (!UpdateRules.isAllowedUrl(url)) throw IOException("Hôte refusé : ${url.host}")
        chain.proceed(chain.request())
    })
    .build()

class GitHubReleaseSource(private val http: OkHttpClient) : ReleaseSource {
    override suspend fun latestJson(): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(UpdateRules.LATEST_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Pulse-Android")
            .build()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw HttpStatusException(r.code)
            r.body?.string() ?: throw IOException("Réponse vide")
        }
    }
}

interface UpdateStore {
    suspend fun read(): SettingsStore.UpdatePrefs
    suspend fun saveCheck(at: Long, latest: String?)
    suspend fun dismiss(version: String, at: Long)
}

class SettingsUpdateStore(private val settings: SettingsStore) : UpdateStore {
    override suspend fun read() = settings.updatePrefsNow()
    override suspend fun saveCheck(at: Long, latest: String?) = settings.saveUpdateCheck(at, latest)
    override suspend fun dismiss(version: String, at: Long) = settings.dismissUpdate(version, at)
}

class UpdateChecker(
    private val source: ReleaseSource,
    private val store: UpdateStore,
    private val currentVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    sealed interface Result {
        data class Available(val release: Release) : Result
        data object UpToDate : Result
        data object Skipped : Result
        data class Failed(val offline: Boolean) : Result
    }

    suspend fun check(manual: Boolean): Result {
        val prefs = store.read()
        val now = clock()
        if (!manual) {
            if (!prefs.enabled) return Result.Skipped
            if (!UpdateRules.isDue(now, prefs.lastCheck)) return cached(prefs, now)
        }
        val json = try {
            source.latestJson()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpStatusException) {
            store.saveCheck(now, null)
            return if (e.code == 404) Result.UpToDate else Result.Failed(offline = false)
        } catch (e: IOException) {
            return Result.Failed(offline = true)
        }
        val release = try {
            UpdateRules.parseRelease(json)
        } catch (e: JSONException) {
            store.saveCheck(now, null)
            return Result.Failed(offline = false)
        }
        val newer = release?.takeIf { UpdateRules.isNewer(it.version, currentVersion) }
        store.saveCheck(now, newer?.toJson())
        return when {
            newer == null -> Result.UpToDate
            !manual && UpdateRules.isDismissed(newer.version, prefs, now) -> Result.Skipped
            else -> Result.Available(newer)
        }
    }

    private fun cached(prefs: SettingsStore.UpdatePrefs, now: Long): Result {
        val release = prefs.latest?.let(Release::fromJson) ?: return Result.Skipped
        return if (UpdateRules.isNewer(release.version, currentVersion) && !UpdateRules.isDismissed(release.version, prefs, now)) {
            Result.Available(release)
        } else Result.Skipped
    }
}
