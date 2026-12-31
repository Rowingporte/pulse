package com.pulse.app.ui.theme

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState

/** False when the user turned system animations off (developer options or accessibility): continuous motion must then stay still. */
@Composable
fun rememberAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    val resumed by rememberIsResumedState()
    return remember(context, resumed) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
}

/** True only while the screen's lifecycle is RESUMED (visible and in the foreground). */
@Composable
fun rememberIsResumed(): Boolean = rememberIsResumedState().value

@Composable
fun rememberIsResumedState(): State<Boolean> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state = lifecycle.currentStateAsState()
    return remember(state) { derivedStateOf { state.value.isAtLeast(Lifecycle.State.RESUMED) } }
}

/** Rule 1 of the energy budget: continuous animation only when visible, resumed, playing, and system animations on. */
@Composable
fun rememberMotionAllowed(playing: Boolean): Boolean {
    val resumed = rememberIsResumed()
    val animations = rememberAnimationsEnabled()
    return playing && resumed && animations
}
