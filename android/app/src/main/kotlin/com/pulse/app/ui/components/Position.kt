package com.pulse.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pulse.app.ui.MainViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Playback position for a progress bar (energy rule 6): polls only while playing, [active] and the screen is at
 * least STARTED; when paused it reads a single value each time the screen starts. Read the returned state as late as possible (draw lambdas).
 */
@Composable
fun rememberPlaybackPosition(main: MainViewModel, active: Boolean = true): State<Long> {
    val flows = remember(main) {
        main.playerState.map { it.isPlaying }.distinctUntilChanged() to
            main.playerState.map { it.current?.id to it.durationMs }.distinctUntilChanged()
    }
    val playing by flows.first.collectAsStateWithLifecycle(main.playerState.value.isPlaying)
    val track by flows.second.collectAsStateWithLifecycle(null)
    return rememberPlaybackPosition(playing, active, track, main.player::positionFlow)
}

/** Same gate, with the position source passed in (tests drive it with a fake flow). */
@Composable
fun rememberPlaybackPosition(playing: Boolean, active: Boolean, key: Any?, positions: () -> Flow<Long>): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val position = remember { mutableLongStateOf(0L) }
    LaunchedEffect(playing, active, key, lifecycle) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (playing) positions().collect { position.longValue = it } else position.longValue = positions().first()
        }
    }
    return position
}
