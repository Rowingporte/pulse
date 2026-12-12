package com.pulse.app.recognize

import com.pulse.app.core.Resource
import com.pulse.app.data.repo.LibraryRepository
import com.pulse.app.data.repo.SearchRepository
import com.pulse.app.domain.Track
import com.pulse.app.playback.PlaybackController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface RecognizeState {
    data object Idle : RecognizeState
    data object Listening : RecognizeState
    data class Result(val match: SongMatch, val track: Track?) : RecognizeState
    data class Failed(val message: String) : RecognizeState
}

/** One listening session at a time, shared by the in-app dialogs and the floating bubble. */
class RecognizeController(
    private val scope: CoroutineScope,
    private val recognizer: Recognizer,
    private val search: SearchRepository,
    private val library: LibraryRepository,
    private val player: PlaybackController,
    private val messages: MutableSharedFlow<String>,
    private val onRecognized: suspend (SongMatch, Track?) -> Unit = { _, _ -> },
) {
    private val _state = MutableStateFlow<RecognizeState>(RecognizeState.Idle)
    val state: StateFlow<RecognizeState> = _state
    private var job: Job? = null

    fun start() {
        job?.cancel()
        _state.value = RecognizeState.Listening
        job = scope.launch {
            _state.value = try {
                val match = recognizer.identifyProgressively()
                if (match == null) RecognizeState.Failed("Titre non reconnu") else {
                    val found = (search.searchRemote("${match.artist} ${match.title}") as? Resource.Success)?.data?.firstOrNull()
                    val track = found?.copy(
                        title = match.title, artist = match.artist, album = match.album.ifBlank { found.album },
                        artworkUri = match.artworkUrl.ifBlank { found.artworkUri },
                    )
                    runCatching { onRecognized(match, track) }
                    RecognizeState.Result(match, track)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RecognizeException) {
                RecognizeState.Failed(e.message ?: "Reconnaissance impossible")
            } catch (e: Exception) {
                RecognizeState.Failed("Reconnaissance impossible : ${e.message}")
            }
        }
    }

    fun dismiss() {
        job?.cancel()
        _state.value = RecognizeState.Idle
    }

    fun play(track: Track) {
        player.play(listOf(track), 0)
        _state.value = RecognizeState.Idle
    }

    fun like(track: Track) {
        scope.launch {
            library.setFavorites(listOf(track), true)
            messages.tryEmit("♥ Ajouté aux favoris : ${track.title}")
            _state.value = RecognizeState.Idle
        }
    }
}
