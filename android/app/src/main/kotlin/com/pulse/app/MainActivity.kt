package com.pulse.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.nav.PulseRoot
import com.pulse.app.ui.theme.PulseTheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.pulse.app.ui.screens.OnboardingScreen
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        val container = (application as PulseApp).container
        container.inForeground = true
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
    }

    private fun takeShared(intent: android.content.Intent?) {
        if (intent?.action != android.content.Intent.ACTION_SEND) return
        val text = listOfNotNull(intent.getStringExtra(android.content.Intent.EXTRA_SUBJECT), intent.getStringExtra(android.content.Intent.EXTRA_TEXT))
            .joinToString(" ").trim()
        if (text.isNotEmpty()) (application as PulseApp).container.shared.value = text
        intent.action = null
    }

    override fun onStop() {
        (application as PulseApp).container.inForeground = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        takeShared(intent)
        enableEdgeToEdge()
        (application as PulseApp).container.sync.syncIfStale()  // opened the app: refresh from the PC if the last sync is old
        val container = (application as PulseApp).container
        setContent {
            val themeKey by container.settings.theme.collectAsState(initial = "violet")
            com.pulse.app.ui.theme.PulseColors.apply(themeKey)
            PulseTheme {
                val main: MainViewModel = viewModel(factory = viewModelFactory { initializer { MainViewModel(container) } })
                NotificationPermissionOnFirstPlay(main)
                val onboarded by remember { onboardedState(container) }.collectAsState(initial = null)
                val scope = rememberCoroutineScope()
                when (onboarded) {
                    true -> androidx.compose.foundation.layout.Box { PulseRoot(main); com.pulse.app.ui.components.InAppBubble(main); com.pulse.app.ui.components.RecognizeDialogs(main); com.pulse.app.ui.components.SharedDialogs(main) }
                    false -> OnboardingScreen(main) { scope.launch { container.settings.setOnboarded() } }
                    null -> Unit
                }
            }
        }
    }
}

private fun onboardedState(container: AppContainer): Flow<Boolean> = flow {
    if (!container.settings.onboarded.first() &&
        (container.library.favoriteTracks.first().isNotEmpty() || container.library.recentTracks(1).first().isNotEmpty())
    ) {
        container.settings.setOnboarded()
    }
    emitAll(container.settings.onboarded)
}

/** The media notification needs POST_NOTIFICATIONS on Android 13+: ask once, when music actually starts. */
@androidx.compose.runtime.Composable
private fun NotificationPermissionOnFirstPlay(main: MainViewModel) {
    if (Build.VERSION.SDK_INT < 33) return
    val context = androidx.compose.ui.platform.LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val playing = main.playerState.collectAsState().value.isPlaying
    LaunchedEffect(playing) {
        if (playing && !asked) {
            asked = true
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
