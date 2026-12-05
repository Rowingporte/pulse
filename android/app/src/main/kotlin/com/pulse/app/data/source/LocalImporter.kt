package com.pulse.app.data.source

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.pulse.app.core.Plog
import com.pulse.app.data.db.TrackDao
import com.pulse.app.data.db.toEntity
import com.pulse.app.domain.SourceType
import com.pulse.app.domain.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ImportResult(val imported: Int, val failed: Int, val relinked: Int = 0)

/** Brings user-authorised local audio files into the library (SAF picker or MediaStore scan). */
class LocalImporter(
    private val context: Context,
    private val tracks: TrackDao,
    /** Re-links placeholders restored from a backup to the freshly imported files; returns how many. */
    private val relink: suspend (List<Track>) -> Int = { 0 },
) {

    /** Files chosen with ACTION_OPEN_DOCUMENT: no storage permission needed, access persisted per URI. */
    suspend fun importDocuments(uris: List<Uri>): ImportResult = withContext(Dispatchers.IO) {
        var ok = 0
        var failed = 0
        val batch = ArrayList<Track>()
        for (uri in uris) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val track = readDocument(uri)
            if (track == null) failed++ else { batch += track; ok++ }
        }
        tracks.upsertKeepingAddedAt(batch.map { it.toEntity() })
        ImportResult(ok, failed, relink(batch))
    }

    private fun readDocument(uri: Uri): Track? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            val hasAudio = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
            val duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (hasAudio == null && duration <= 0L) return null
            val id = Track.localId(uri.toString())
            val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                ?: displayName(uri)
            val artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                ?: mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)?.takeIf { it.isNotBlank() }
                ?: UNKNOWN_ARTIST
            val album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() } ?: ""
            val genre = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)?.takeIf { it.isNotBlank() } ?: ""
            val art = mmr.embeddedPicture?.let { saveCover(id, it) }
            Track(id, SourceType.LOCAL, title, artist, album, duration, art, uri.toString(), System.currentTimeMillis(), genre)
        } catch (t: Throwable) {
            Plog.w("cannot read $uri", t)
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    private fun displayName(uri: Uri): String {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment ?: "Sans titre"
        return name.substringBeforeLast('.')
    }

    private fun saveCover(id: String, bytes: ByteArray): String? = runCatching {
        val dir = File(context.filesDir, "covers").apply { mkdirs() }
        val f = File(dir, id.replace(':', '_') + ".img")
        f.writeBytes(bytes)
        Uri.fromFile(f).toString()
    }.getOrNull()

    /** Scans MediaStore. Requires READ_MEDIA_AUDIO (API 33+) / READ_EXTERNAL_STORAGE. */
    suspend fun scanDevice(): ImportResult = withContext(Dispatchers.IO) {
        val hasGenre = android.os.Build.VERSION.SDK_INT >= 30
        val projection = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
        ) + (if (hasGenre) arrayOf(MediaStore.Audio.Media.GENRE) else emptyArray())
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 10000"
        val found = ArrayList<Track>()
        val now = System.currentTimeMillis()
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, selection, null,
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE",
        )?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0)).toString()
                val artist = c.getString(2)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: UNKNOWN_ARTIST
                val album = c.getString(3)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: ""
                val art = "content://media/external/audio/albumart/${c.getLong(4)}"
                found += Track(
                    Track.localId(uri), SourceType.LOCAL, c.getString(1) ?: "Sans titre", artist, album,
                    c.getLong(5), art, uri, now,
                    if (hasGenre) (c.getString(6) ?: "") else "",
                )
            }
        }
        // The same file imported through the picker has a different URI: don't list it twice.
        val known = tracks.allLocal().map { Triple(it.title, it.artist, it.durationMs / 1000) }.toSet()
        val fresh = found.filter { Triple(it.title, it.artist, it.durationMs / 1000) !in known || tracks.findById(it.id) != null }
        tracks.upsertKeepingAddedAt(fresh.map { it.toEntity() })
        ImportResult(fresh.size, 0, relink(fresh))
    }

    companion object {
        const val UNKNOWN_ARTIST = "Artiste inconnu"
        val MIME_TYPES = arrayOf("audio/*", "application/ogg", "application/x-flac")
    }
}
