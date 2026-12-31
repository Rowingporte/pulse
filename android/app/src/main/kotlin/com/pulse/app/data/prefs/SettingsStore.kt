package com.pulse.app.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "pulse_settings")

/** Resume point of the persisted queue. */
data class ResumeState(val index: Int, val positionMs: Long, val shuffle: Boolean, val repeatMode: Int)

class SettingsStore(private val context: Context) {
    private val SEP = "\u001f"

    private object K {
        val youtube = booleanPreferencesKey("source_youtube_enabled")
        val index = intPreferencesKey("resume_index")
        val position = longPreferencesKey("resume_position_ms")
        val shuffle = booleanPreferencesKey("shuffle")
        val repeat = intPreferencesKey("repeat_mode")
        val autoplay = booleanPreferencesKey("autoplay_radio")
        val normalize = booleanPreferencesKey("normalize_volume")
        val fadeSecs = intPreferencesKey("fade_secs")
        val preferLocal = booleanPreferencesKey("prefer_local")
        val novelty = intPreferencesKey("novelty")
        val resumeAfterFocus = booleanPreferencesKey("resume_after_focus")
        val albumInfo = stringSetPreferencesKey("album_info")
        val recognizeConsent = booleanPreferencesKey("recognize_consent")
        val recognizeBubble = booleanPreferencesKey("recognize_bubble")
        val recognized = androidx.datastore.preferences.core.stringPreferencesKey("recognized")
        val theme = androidx.datastore.preferences.core.stringPreferencesKey("theme")
        val onboarded = booleanPreferencesKey("onboarded")
        val pending = androidx.datastore.preferences.core.stringPreferencesKey("pending_relink")
        val deviceId = androidx.datastore.preferences.core.stringPreferencesKey("device_id")
        val radioState = androidx.datastore.preferences.core.stringPreferencesKey("radio_suggested")
        val lanHost = androidx.datastore.preferences.core.stringPreferencesKey("lan_host")
        val lanPort = intPreferencesKey("lan_port")
        val lanToken = androidx.datastore.preferences.core.stringPreferencesKey("lan_token")
        val lanFp = androidx.datastore.preferences.core.stringPreferencesKey("lan_fp")
        val lanServerId = androidx.datastore.preferences.core.stringPreferencesKey("lan_server_id")
        val lanServerName = androidx.datastore.preferences.core.stringPreferencesKey("lan_server_name")
        val lanCursor = longPreferencesKey("lan_cursor")
        val lanLastPush = longPreferencesKey("lan_last_push")
        val lanLastSync = longPreferencesKey("lan_last_sync")
        val updateCheck = booleanPreferencesKey("update_check_enabled")
        val updateLastCheck = longPreferencesKey("update_last_check")
        val updateLatest = androidx.datastore.preferences.core.stringPreferencesKey("update_latest")
        val updateDismissed = androidx.datastore.preferences.core.stringPreferencesKey("update_dismissed")
        val updateDismissedAt = longPreferencesKey("update_dismissed_at")
    }

    data class UpdatePrefs(val enabled: Boolean = true, val lastCheck: Long = 0, val latest: String? = null, val dismissed: String? = null, val dismissedAt: Long = 0)

    val updatePrefs: Flow<UpdatePrefs> = context.dataStore.data.map {
        UpdatePrefs(it[K.updateCheck] ?: true, it[K.updateLastCheck] ?: 0L, it[K.updateLatest], it[K.updateDismissed], it[K.updateDismissedAt] ?: 0L)
    }.distinctUntilChanged()

    suspend fun updatePrefsNow(): UpdatePrefs = updatePrefs.first()

    suspend fun setUpdateCheck(on: Boolean) { context.dataStore.edit { it[K.updateCheck] = on } }

    suspend fun saveUpdateCheck(at: Long, latest: String?) {
        context.dataStore.edit { it[K.updateLastCheck] = at; if (latest == null) it.remove(K.updateLatest) else it[K.updateLatest] = latest }
    }

    suspend fun dismissUpdate(version: String, at: Long) {
        context.dataStore.edit { it[K.updateDismissed] = version; it[K.updateDismissedAt] = at }
    }

    /** Smart-playback switches shared by the service and the UI. */
    data class Smart(val autoplay: Boolean = true, val normalize: Boolean = true, val fadeSecs: Int = 3, val preferLocal: Boolean = true, val novelty: Int = 2, val resumeAfterFocus: Boolean = true)

    val smart: Flow<Smart> = context.dataStore.data.map {
        Smart(it[K.autoplay] ?: true, it[K.normalize] ?: true, it[K.fadeSecs] ?: 3, it[K.preferLocal] ?: true, it[K.novelty] ?: 2, it[K.resumeAfterFocus] ?: true)
    }.distinctUntilChanged()

    suspend fun smartNow(): Smart = smart.first()

    /** Album key (artist, album) -> track count and "liked as a whole"; kept as `artist|album|total|liked` lines. */
    val albumInfo: Flow<Map<String, com.pulse.app.domain.AlbumInfo>> = context.dataStore.data.map { prefs ->
        prefs[K.albumInfo].orEmpty().mapNotNull { line ->
            val p = line.split(SEP)
            if (p.size != 4) null else com.pulse.app.domain.AlbumRules.key(p[0], p[1]) to com.pulse.app.domain.AlbumInfo(p[2].toIntOrNull() ?: 0, p[3] == "1")
        }.toMap()
    }.distinctUntilChanged()

    suspend fun albumInfoNow(): Map<String, com.pulse.app.domain.AlbumInfo> = albumInfo.first()

    suspend fun setAlbumInfo(artist: String, album: String, total: Int, liked: Boolean?) {
        context.dataStore.edit { prefs ->
            val key = com.pulse.app.domain.AlbumRules.key(artist, album)
            val old = prefs[K.albumInfo].orEmpty().filterNot { it.split(SEP).let { p -> p.size == 4 && com.pulse.app.domain.AlbumRules.key(p[0], p[1]) == key } }
            val wasLiked = prefs[K.albumInfo].orEmpty().any { it.startsWith("$artist$SEP$album$SEP") && it.endsWith("${SEP}1") }
            prefs[K.albumInfo] = old.toSet() + listOf(listOf(artist, album, total.toString(), if (liked ?: wasLiked) "1" else "0").joinToString(SEP))
        }
    }

    /** Portable settings for backups (volatile queue position excluded). */
    suspend fun exportMap(): Map<String, String> {
        val s = smartNow()
        return mapOf(
            "source_youtube" to youtubeEnabled.first().toString(), "autoplay" to s.autoplay.toString(),
            "norm" to s.normalize.toString(), "fade" to s.fadeSecs.toString(), "prefer_local" to s.preferLocal.toString(), "novelty" to s.novelty.toString(),
        )
    }

    /** Applies known keys only (a desktop backup carries desktop-only keys that are ignored). Returns how many were applied. */
    suspend fun importMap(m: Map<String, String>): Int {
        var n = 0
        val cur = smartNow()
        fun b(k: String) = m[k]?.lowercase()?.let { it == "true" || it == "1" }
        val next = cur.copy(
            autoplay = b("autoplay") ?: cur.autoplay, normalize = b("norm") ?: cur.normalize,
            fadeSecs = m["fade"]?.toFloatOrNull()?.toInt()?.coerceIn(0, 12) ?: cur.fadeSecs, preferLocal = b("prefer_local") ?: cur.preferLocal,
            novelty = m["novelty"]?.toIntOrNull()?.coerceIn(0, 2) ?: cur.novelty,
        )
        n += listOf("autoplay", "norm", "fade", "prefer_local", "novelty").count { it in m }
        setSmart(next)
        b("source_youtube")?.let { setYoutubeEnabled(it); n++ }
        return n
    }

    /** The paired PC (host/port are refreshed by discovery when they change; the token + pinned fingerprint are the identity). */
    data class Pairing(val host: String, val port: Int, val token: String, val fingerprint: String, val serverId: String, val serverName: String)

    /** Sync bookkeeping: [cursor] = the PC's clock at the last exchange, [lastPush] = our clock at the last successful push. */
    data class SyncState(val cursor: Long = 0, val lastPush: Long = 0, val lastSync: Long = 0)

    val pairing: Flow<Pairing?> = context.dataStore.data.map { p ->
        val token = p[K.lanToken]
        if (token == null) null
        else Pairing(p[K.lanHost].orEmpty(), p[K.lanPort] ?: 0, token, p[K.lanFp].orEmpty(), p[K.lanServerId].orEmpty(), p[K.lanServerName].orEmpty())
    }.distinctUntilChanged()

    suspend fun pairingNow(): Pairing? = pairing.first()

    suspend fun savePairing(p: Pairing) {
        context.dataStore.edit {
            it[K.lanHost] = p.host; it[K.lanPort] = p.port; it[K.lanToken] = p.token; it[K.lanFp] = p.fingerprint
            it[K.lanServerId] = p.serverId; it[K.lanServerName] = p.serverName
            it[K.lanCursor] = 0L; it[K.lanLastPush] = 0L
        }
    }

    suspend fun updateHost(host: String, port: Int) { context.dataStore.edit { it[K.lanHost] = host; it[K.lanPort] = port } }

    suspend fun clearPairing() {
        context.dataStore.edit { p -> listOf(K.lanHost, K.lanToken, K.lanFp, K.lanServerId, K.lanServerName).forEach { p.remove(it) }; p.remove(K.lanPort); p.remove(K.lanCursor); p.remove(K.lanLastPush); p.remove(K.lanLastSync) }
    }

    val syncState: Flow<SyncState> = context.dataStore.data.map { SyncState(it[K.lanCursor] ?: 0L, it[K.lanLastPush] ?: 0L, it[K.lanLastSync] ?: 0L) }.distinctUntilChanged()

    suspend fun syncStateNow(): SyncState = syncState.first()

    suspend fun saveSyncState(s: SyncState) { context.dataStore.edit { it[K.lanCursor] = s.cursor; it[K.lanLastPush] = s.lastPush; it[K.lanLastSync] = s.lastSync } }

    /** The radio's suggestion memory (survives restarts: yesterday's suggestions are not repeated today). */
    suspend fun radioState(): String = context.dataStore.data.first()[K.radioState] ?: "[]"
    suspend fun setRadioState(json: String) { context.dataStore.edit { it[K.radioState] = json } }

    /** Stable id of this installation, used by the sync protocol. */
    suspend fun deviceId(): String {
        context.dataStore.data.first()[K.deviceId]?.let { return it }
        val id = java.util.UUID.randomUUID().toString()
        context.dataStore.edit { it[K.deviceId] = id }
        return id
    }

    /** Placeholders restored from a backup waiting for their file (JSON array). */
    suspend fun pendingRelink(): String = context.dataStore.data.first()[K.pending] ?: "[]"
    suspend fun setPendingRelink(json: String) { context.dataStore.edit { it[K.pending] = json } }

    suspend fun setSmart(s: Smart) {
        context.dataStore.edit {
            it[K.autoplay] = s.autoplay; it[K.normalize] = s.normalize; it[K.fadeSecs] = s.fadeSecs.coerceIn(0, 12); it[K.preferLocal] = s.preferLocal; it[K.novelty] = s.novelty.coerceIn(0, 2); it[K.resumeAfterFocus] = s.resumeAfterFocus
        }
    }

    // distinctUntilChanged: DataStore re-emits on EVERY write (the playback position is saved every 2 s),
    // which would otherwise restart anything collecting these flows (e.g. the running search).
    val youtubeEnabled: Flow<Boolean> = context.dataStore.data.map { it[K.youtube] ?: true }.distinctUntilChanged()

    val theme: Flow<String> = context.dataStore.data.map { it[K.theme] ?: "violet" }.distinctUntilChanged()

    val onboarded: Flow<Boolean> = context.dataStore.data.map { it[K.onboarded] ?: false }.distinctUntilChanged()

    suspend fun setOnboarded() {
        context.dataStore.edit { it[K.onboarded] = true }
    }

    suspend fun setTheme(key: String) {
        context.dataStore.edit { it[K.theme] = key }
    }

    val recognizeConsent: Flow<Boolean> = context.dataStore.data.map { it[K.recognizeConsent] ?: false }.distinctUntilChanged()

    data class Recognized(val at: Long, val title: String, val artist: String, val album: String, val trackId: String)

    /** Titles found with "Reconnaître", newest first (at most 300). */
    val recognized: Flow<List<Recognized>> = context.dataStore.data.map { prefs ->
        runCatching {
            val arr = org.json.JSONArray(prefs[K.recognized] ?: "[]")
            (0 until arr.length()).map { i -> arr.getJSONObject(i).let { Recognized(it.getLong("at"), it.getString("title"), it.getString("artist"), it.optString("album"), it.optString("track")) } }
        }.getOrDefault(emptyList())
    }.distinctUntilChanged()

    suspend fun addRecognized(entry: Recognized) {
        context.dataStore.edit { prefs ->
            val old = runCatching { org.json.JSONArray(prefs[K.recognized] ?: "[]") }.getOrDefault(org.json.JSONArray())
            val next = org.json.JSONArray().put(org.json.JSONObject().put("at", entry.at).put("title", entry.title).put("artist", entry.artist).put("album", entry.album).put("track", entry.trackId))
            for (i in 0 until minOf(old.length(), 299)) next.put(old.get(i))
            prefs[K.recognized] = next.toString()
        }
    }

    val recognizeBubble: Flow<Boolean> = context.dataStore.data.map { it[K.recognizeBubble] ?: false }.distinctUntilChanged()

    suspend fun setRecognizeBubble(on: Boolean) {
        context.dataStore.edit { it[K.recognizeBubble] = on }
    }

    suspend fun setRecognizeConsent(ok: Boolean) {
        context.dataStore.edit { it[K.recognizeConsent] = ok }
    }

    suspend fun setYoutubeEnabled(enabled: Boolean) {
        context.dataStore.edit { it[K.youtube] = enabled }
    }

    suspend fun saveResume(index: Int, positionMs: Long) {
        context.dataStore.edit { it[K.index] = index; it[K.position] = positionMs }
    }

    suspend fun saveModes(shuffle: Boolean, repeatMode: Int) {
        context.dataStore.edit { it[K.shuffle] = shuffle; it[K.repeat] = repeatMode }
    }

    suspend fun readResume(): ResumeState = context.dataStore.data.first().toResume()

    private fun Preferences.toResume() =
        ResumeState(this[K.index] ?: 0, this[K.position] ?: 0L, this[K.shuffle] ?: false, this[K.repeat] ?: 0)
}
