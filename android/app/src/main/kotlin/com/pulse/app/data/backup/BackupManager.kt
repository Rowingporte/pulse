package com.pulse.app.data.backup

import androidx.room.withTransaction
import com.pulse.app.data.db.FavoriteEntity
import com.pulse.app.data.db.FeedbackEntity
import com.pulse.app.data.db.HistoryEntity
import com.pulse.app.data.db.PlaylistEntity
import com.pulse.app.data.db.PlaylistTrackEntity
import com.pulse.app.data.db.PulseDatabase
import com.pulse.app.data.db.TrackEntity
import com.pulse.app.data.prefs.SettingsStore
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import com.pulse.app.domain.reco.Dedupe
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs

class BackupException(message: String) : Exception(message)

/** What a restore did (or would do), shown to the user. */
data class RestoreSummary(
    val favorites: Int = 0, val playlists: Int = 0, val playlistTracks: Int = 0, val feedback: Int = 0,
    val history: Int = 0, val settings: Int = 0, val relinked: Int = 0, val pending: Int = 0,
) {
    fun text(): String = buildString {
        append("$favorites favori(s), $playlists playlist(s) ($playlistTracks titres), $feedback avis, $history écoute(s), $settings réglage(s) restaurés")
        if (pending > 0) append(" — $pending titre(s) local(aux) à relier : importe ta musique, ils se relieront automatiquement")
    }
}

/** Header info for the confirmation dialog. */
data class BackupPreview(val app: String, val exportedAt: Long, val favorites: Int, val playlists: Int, val history: Int)

/**
 * One-click backup / restore of favorites, playlists, feedback, history and settings as portable JSON
 * ("pulse-backup" v1, the same format as the Linux client). Local files are matched back to the library by
 * artist+title(+duration); unmatched ones become placeholders re-linked automatically on the next import.
 */
class BackupManager(
    private val db: PulseDatabase,
    private val settings: SettingsStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // -- export ----------------------------------------------------------------------------------------
    suspend fun export(): String {
        val favorites = db.favorites().all()
        val entries = db.playlists().allEntries()
        val playlists = db.playlists().allPlaylists()
        val feedback = db.taste().feedback()
        val history = db.history().latest(HISTORY_CAP)
        val used = HashSet<String>().apply {
            favorites.forEach { add(it.trackId) }; entries.forEach { add(it.trackId) }
            feedback.forEach { add(it.trackId) }; history.forEach { add(it.trackId) }
        }
        val tracks = db.tracks().all().filter { it.id in used }
        val root = JSONObject()
            .put("format", FORMAT).put("version", VERSION).put("app", "android").put("exportedAt", clock())
            .put("settings", JSONObject(settings.exportMap()))
            .put("tracks", JSONArray(tracks.map { t ->
                JSONObject().put("id", t.id).put("source", t.source).put("title", t.title).put("artist", t.artist).put("album", t.album)
                    .put("durationMs", t.durationMs).put("artwork", if (t.source == "local") "" else t.artworkUri.orEmpty())
                    .put("uri", t.uri).put("genre", t.genre)
            }))
            .put("favorites", JSONArray(favorites.map { JSONObject().put("trackId", it.trackId).put("at", it.addedAt) }))
            .put("playlists", JSONArray(playlists.map { p ->
                JSONObject().put("name", p.name).put("createdAt", p.createdAt).put("updatedAt", p.updatedAt)
                    .put("tracks", JSONArray(entries.filter { it.playlistId == p.id }.sortedBy { it.position }.map { it.trackId }))
            }))
            .put("feedback", JSONArray(feedback.map { JSONObject().put("trackId", it.trackId).put("artist", it.artist).put("value", it.value).put("at", it.at) }))
            .put("history", JSONArray(history.map {
                JSONObject().put("trackId", it.trackId).put("playedAt", it.playedAt).put("listenedMs", it.listenedMs).put("completed", it.completed)
            }))
        return root.toString(1)
    }

    // -- import ----------------------------------------------------------------------------------------
    fun parse(raw: String): JSONObject {
        val data = try { JSONObject(raw) } catch (e: JSONException) { throw BackupException("Fichier illisible (JSON invalide)") }
        if (data.optString("format") != FORMAT) throw BackupException("Ce fichier n'est pas une sauvegarde Pulse")
        if (data.optInt("version", 0) > VERSION) throw BackupException("Sauvegarde créée par une version plus récente de Pulse : mets l'application à jour")
        return data
    }

    fun preview(data: JSONObject) = BackupPreview(
        data.optString("app", "?"), data.optLong("exportedAt"), data.optJSONArray("favorites")?.length() ?: 0,
        data.optJSONArray("playlists")?.length() ?: 0, data.optJSONArray("history")?.length() ?: 0,
    )

    /** Merge into the database (nothing is deleted). Atomic: any malformed entry rolls everything back. */
    suspend fun restore(data: JSONObject): RestoreSummary {
        var s = RestoreSummary()
        try {
            val pending = JSONArray(settings.pendingRelink())
            db.withTransaction {
                val resolved = resolveTracks(data.optJSONArray("tracks") ?: JSONArray(), pending)
                val remap = resolved.remap
                s = s.copy(relinked = s.relinked + resolved.relinked, pending = s.pending + resolved.pendingAdded)
                fun m(id: String) = remap[id] ?: id

                val favs = data.optJSONArray("favorites") ?: JSONArray()
                for (i in 0 until favs.length()) {
                    val f = favs.getJSONObject(i)
                    val id = m(f.getString("trackId"))
                    if (!db.favorites().isFavorite(id)) { db.favorites().add(FavoriteEntity(id, f.optLong("at", clock()))); s = s.copy(favorites = s.favorites + 1) }
                }
                val lists = data.optJSONArray("playlists") ?: JSONArray()
                val byName = db.playlists().allPlaylists().associateBy { it.name }.toMutableMap()
                for (i in 0 until lists.length()) {
                    val p = lists.getJSONObject(i)
                    val name = p.getString("name")
                    val pl = byName[name] ?: run {
                        val e = PlaylistEntity(name = name, createdAt = p.optLong("createdAt", clock()), updatedAt = p.optLong("updatedAt", clock()))
                        e.copy(id = db.playlists().insert(e)).also { byName[name] = it; s = s.copy(playlists = s.playlists + 1) }
                    }
                    val ids = p.optJSONArray("tracks") ?: JSONArray()
                    for (j in 0 until ids.length()) {
                        val tid = m(ids.getString(j))
                        val added = db.playlists().insertEntry(PlaylistTrackEntity(pl.id, tid, db.playlists().nextPosition(pl.id), clock()))
                        if (added != -1L) s = s.copy(playlistTracks = s.playlistTracks + 1)
                    }
                }
                val fbs = data.optJSONArray("feedback") ?: JSONArray()
                val current = db.taste().feedback().associateBy { it.trackId }
                for (i in 0 until fbs.length()) {
                    val f = fbs.getJSONObject(i)
                    val id = m(f.getString("trackId")); val at = f.optLong("at", clock())
                    if ((current[id]?.at ?: Long.MIN_VALUE) < at) {
                        db.taste().setFeedback(FeedbackEntity(id, f.optString("artist"), f.getInt("value"), at)); s = s.copy(feedback = s.feedback + 1)
                    }
                }
                val hist = data.optJSONArray("history") ?: JSONArray()
                for (i in 0 until minOf(hist.length(), HISTORY_CAP)) {
                    val h = hist.getJSONObject(i)
                    val id = m(h.getString("trackId")); val at = h.getLong("playedAt")
                    if (!db.history().exists(id, at)) {
                        db.history().insert(HistoryEntity(trackId = id, playedAt = at, listenedMs = h.optLong("listenedMs"), completed = h.optBoolean("completed")))
                        s = s.copy(history = s.history + 1)
                    }
                }
            }
            val st = data.optJSONObject("settings")
            if (st != null) {
                val map = st.keys().asSequence().associateWith { st.optString(it) }
                s = s.copy(settings = settings.importMap(map))
            }
            settings.setPendingRelink(pending.toString())
        } catch (e: JSONException) {
            throw BackupException("Sauvegarde invalide ou corrompue (${e.message}) — rien n'a été modifié")
        }
        return s
    }


    /** Result of matching a backup/sync track list against this device's library. */
    data class Resolved(val remap: Map<String, String>, val relinked: Int, val pendingAdded: Int)

    /**
     * Inserts the tracks of a backup / sync changeset and returns {foreign id -> local id}.
     * Local files are matched to the current library by artist+title(+duration); unmatched ones become
     * placeholders appended to [pending] (re-linked at the next import). Call inside a transaction.
     */
    suspend fun resolveTracks(tracks: JSONArray, pending: JSONArray): Resolved {
        val known = db.tracks().all().map { it.id }.toSet()
        val localNow = db.tracks().allLocal().groupBy { key(it.artist, it.title) }
        val remap = HashMap<String, String>()
        val toInsert = ArrayList<TrackEntity>()
        var relinked = 0; var pendingAdded = 0
        for (i in 0 until tracks.length()) {
            val t = tracks.getJSONObject(i)
            val id = t.getString("id"); val source = t.optString("source", "local")
            val dur = t.optLong("durationMs")
            if (source == SourceType.LOCAL.id && id !in known) {
                val k = key(t.optString("artist"), t.optString("title"))
                val match = localNow[k]?.firstOrNull { dur == 0L || it.durationMs == 0L || abs(it.durationMs - dur) <= 30_000 }
                if (match != null) { remap[id] = match.id; relinked++; continue }
                pending.put(JSONObject().put("oldId", id).put("key", k).put("durationMs", dur))
                pendingAdded++
            }
            toInsert += TrackEntity(
                id, source, t.optString("title"), t.optString("artist"), t.optString("album"), dur,
                t.optString("artwork").ifEmpty { null }, t.optString("uri"), clock(), t.optString("genre"),
            )
        }
        db.tracks().insertIgnore(toInsert)
        return Resolved(remap, relinked, pendingAdded)
    }

    /** Newly imported local files take over the references of the placeholders restored from a backup. */
    suspend fun relink(imported: List<Track>): Int {
        val pending = JSONArray(settings.pendingRelink())
        if (pending.length() == 0 || imported.isEmpty()) return 0
        val byKey = imported.groupBy { key(it.artist, it.title) }
        val still = JSONArray(); var done = 0
        db.withTransaction {
            for (i in 0 until pending.length()) {
                val p = pending.getJSONObject(i)
                val dur = p.optLong("durationMs")
                val match = byKey[p.getString("key")]?.firstOrNull { dur == 0L || it.durationMs == 0L || abs(it.durationMs - dur) <= 30_000 }
                if (match == null || match.id == p.getString("oldId")) { still.put(p); continue }
                db.taste().relink(p.getString("oldId"), match.id)
                done++
            }
        }
        settings.setPendingRelink(still.toString())
        return done
    }

    private fun key(artist: String, title: String) = "${Dedupe.norm(artist)}|${Dedupe.norm(title)}"

    companion object {
        const val FORMAT = "pulse-backup"
        const val VERSION = 1
        const val HISTORY_CAP = 5000
    }
}
