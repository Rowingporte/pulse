package com.pulse.app.data.sync

import androidx.room.withTransaction
import com.pulse.app.data.backup.BackupManager
import com.pulse.app.data.db.FavoriteEntity
import com.pulse.app.data.db.FeedbackEntity
import com.pulse.app.data.db.HistoryEntity
import com.pulse.app.data.db.PlaylistEntity
import com.pulse.app.data.db.PlaylistTrackEntity
import com.pulse.app.data.db.PulseDatabase
import com.pulse.app.data.prefs.SettingsStore
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

class SyncException(message: String) : Exception(message)

data class SyncSummary(val favorites: Int = 0, val feedback: Int = 0, val playlists: Int = 0, val history: Int = 0) {
    val changed get() = favorites + feedback + playlists + history > 0
    fun text() = "$favorites favori(s), $feedback avis, $playlists playlist(s), $history écoute(s) synchronisés"
}

/**
 * Two-way sync of favorites, 👍/👎, playlists and history (last-writer-wins per record), mirroring the desktop
 * `sync.py`. Records keep their origin timestamp, removals travel as tombstones, applying the same data twice is a no-op.
 */
class SyncEngine(
    private val db: PulseDatabase,
    private val settings: SettingsStore,
    private val backup: BackupManager,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun deviceId(): String = settings.deviceId()

    suspend fun buildChanges(sinceMs: Long): JSONObject {
        val favs = db.favorites().changedSince(sinceMs)
        val fbs = db.taste().feedbackChangedSince(sinceMs)
        val lists = db.playlists().changedSince(sinceMs)
        val hist = db.history().playedSince(maxOf(0L, sinceMs - HISTORY_OVERLAP_MS))
        val listIds = lists.associate { it.id to db.playlists().trackIds(it.id) }
        val used = HashSet<String>().apply {
            favs.forEach { add(it.trackId) }; fbs.forEach { add(it.trackId) }; hist.forEach { add(it.trackId) }; listIds.values.forEach { addAll(it) }
        }
        val tracks = used.chunked(400).flatMap { db.tracks().findByIds(it) }
        return JSONObject().put("format", FORMAT).put("version", VERSION).put("device", deviceId()).put("now", clock())
            .put("tracks", JSONArray(tracks.map { t ->
                JSONObject().put("id", t.id).put("source", t.source).put("title", t.title).put("artist", t.artist).put("album", t.album)
                    .put("durationMs", t.durationMs).put("artwork", if (t.source == "local") "" else t.artworkUri.orEmpty()).put("uri", t.uri).put("genre", t.genre)
            }))
            .put("favorites", JSONArray(favs.map { JSONObject().put("trackId", it.trackId).put("at", it.updatedAt).put("deleted", it.deleted) }))
            .put("feedback", JSONArray(fbs.map { JSONObject().put("trackId", it.trackId).put("artist", it.artist).put("value", it.value).put("at", it.at) }))
            .put("playlists", JSONArray(lists.map { p ->
                JSONObject().put("uuid", p.uuid).put("name", p.name).put("updatedAt", p.updatedAt).put("deleted", p.deleted)
                    .put("tracks", JSONArray(listIds[p.id].orEmpty()))
            }))
            .put("history", JSONArray(hist.map {
                JSONObject().put("trackId", it.trackId).put("playedAt", it.playedAt).put("listenedMs", it.listenedMs).put("completed", it.completed)
            }))
    }

    /** Merge a peer's changeset (all or nothing). */
    suspend fun applyChanges(ch: JSONObject): SyncSummary {
        if (ch.optString("format") != FORMAT) throw SyncException("Changeset invalide")
        if (ch.optInt("version", 0) > VERSION) throw SyncException("Version de synchronisation plus récente : mets l'application à jour")
        var s = SyncSummary()
        try {
            val pending = JSONArray(settings.pendingRelink())
            db.withTransaction {
                val remap = backup.resolveTracks(ch.optJSONArray("tracks") ?: JSONArray(), pending).remap
                fun m(id: String) = remap[id] ?: id

                val favs = ch.optJSONArray("favorites") ?: JSONArray()
                for (i in 0 until favs.length()) {
                    val f = favs.getJSONObject(i)
                    val id = m(f.getString("trackId")); val at = f.getLong("at"); val dele = f.optBoolean("deleted")
                    val raw = db.favorites().raw(id)
                    if (raw == null) { db.favorites().upsertRaw(FavoriteEntity(id, at, at, dele)); s = s.copy(favorites = s.favorites + 1) }
                    else if (at > raw.updatedAt) {
                        db.favorites().upsertRaw(raw.copy(updatedAt = at, deleted = dele, addedAt = if (!dele) at else raw.addedAt))
                        s = s.copy(favorites = s.favorites + 1)
                    }
                }
                val fbs = ch.optJSONArray("feedback") ?: JSONArray()
                for (i in 0 until fbs.length()) {
                    val f = fbs.getJSONObject(i)
                    val id = m(f.getString("trackId")); val at = f.getLong("at")
                    val raw = db.taste().feedbackRaw(id)
                    if (raw == null || at > raw.at) { db.taste().setFeedback(FeedbackEntity(id, f.optString("artist"), f.getInt("value"), at)); s = s.copy(feedback = s.feedback + 1) }
                }
                val lists = ch.optJSONArray("playlists") ?: JSONArray()
                for (i in 0 until lists.length()) if (applyPlaylist(lists.getJSONObject(i), ::m)) s = s.copy(playlists = s.playlists + 1)

                val hist = ch.optJSONArray("history") ?: JSONArray()
                for (i in 0 until hist.length()) {
                    val h = hist.getJSONObject(i)
                    val id = m(h.getString("trackId")); val at = h.getLong("playedAt")
                    val listened = h.optLong("listenedMs"); val done = h.optBoolean("completed")
                    val row = db.history().near(id, at)
                    if (row == null) { db.history().insert(HistoryEntity(trackId = id, playedAt = at, listenedMs = listened, completed = done)); s = s.copy(history = s.history + 1) }
                    else if (listened > row.listenedMs || (done && !row.completed)) db.history().finish(row.id, maxOf(listened, row.listenedMs), done || row.completed)
                }
            }
            settings.setPendingRelink(pending.toString())
        } catch (e: JSONException) {
            throw SyncException("Changeset corrompu (${e.message}) — rien n'a été modifié")
        }
        return s
    }

    private suspend fun applyPlaylist(p: JSONObject, m: (String) -> String): Boolean {
        val uuid = p.getString("uuid"); val name = p.getString("name"); val upd = p.getLong("updatedAt"); val dele = p.optBoolean("deleted")
        val ids = (p.optJSONArray("tracks") ?: JSONArray()).let { a -> (0 until a.length()).map { m(a.getString(it)) } }.distinct()
        val dao = db.playlists()
        val row = dao.byUuid(uuid)
        if (row == null) {
            val twin = if (dele) null else dao.liveTwin(name, uuid)
            if (twin != null) {  // same name created independently on both devices: adopt the peer uuid and merge the contents
                dao.setUuid(twin.id, uuid)
                val have = dao.trackIds(twin.id)
                setEntries(twin.id, have + ids.filter { it !in have })
                dao.setMeta(twin.id, twin.name, clock(), false)  // merged result differs from both: send it back
            } else {
                val id = dao.insert(PlaylistEntity(name = name, createdAt = upd, updatedAt = upd, uuid = uuid, deleted = dele))
                setEntries(id, ids)
            }
            return true
        }
        if (upd > row.updatedAt) {  // last writer wins on the whole playlist (name, order, deletion)
            dao.setMeta(row.id, name, upd, dele)
            setEntries(row.id, ids)
            return true
        }
        return false
    }

    private suspend fun setEntries(playlistId: Long, ids: List<String>) {
        db.playlists().clearEntries(playlistId)
        ids.forEachIndexed { pos, id -> db.playlists().insertEntry(PlaylistTrackEntity(playlistId, id, pos, clock())) }
    }

    companion object {
        const val FORMAT = "pulse-sync"
        const val VERSION = 1
        const val HISTORY_OVERLAP_MS = 3_600_000L
    }
}
