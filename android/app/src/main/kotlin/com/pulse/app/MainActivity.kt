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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        (application as PulseApp).container.sync.syncIfStale()  // opened the app: refresh from the PC if the last sync is old
        val container = (application as PulseApp).container
        setContent {
            val themeKey by container.settings.theme.collectAsState(initial = "violet")
            com.pulse.app.ui.theme.PulseColors.apply(themeKey)
            PulseTheme {
                val main: MainViewModel = viewModel(factory = viewModelFactory { initializer { MainViewModel(container) } })
                NotificationPermissionOnFirstPlay(main)
                PulseRoot(main)
            }
        }
    }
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
