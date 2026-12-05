package com.pulse.app.playback

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import com.pulse.app.core.SourceException
import com.pulse.app.data.source.MusicSource

/**
 * Turns a remote track's canonical web URL into a fresh audio stream URL right when the player opens it,
 * so queues and playlists never store expiring links. Local content:// / file:// URIs pass through.
 */
class StreamResolver(private val sources: List<MusicSource>, private val offline: OfflineStore) : ResolvingDataSource.Resolver {
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val original = dataSpec.uri.toString()
        offline.fileFor(original)?.let { return dataSpec.withUri(Uri.fromFile(it)) }
        val source = sources.firstOrNull { it.handles(original) } ?: return dataSpec
        // SourceException is an IOException: the player reports it as a source error instead of crashing.
        return dataSpec.withUri(Uri.parse(source.resolveStreamUrl(original)))
    }

    override fun resolveReportedUri(uri: Uri): Uri = uri
}

/** Distinguishes "stream not available" (skip the track) from generic playback failures. */
fun PlaybackException.userMessage(): String {
    (cause as? SourceException)?.let { return it.message }
    return when (errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Connexion perdue, impossible de lire ce titre"
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "Fichier introuvable ou accès retiré"
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "Format audio non pris en charge"
        else -> "Lecture impossible : ${errorCodeName}"
    }
}
