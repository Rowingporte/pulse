package com.pulse.app.ui.components

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.pulse.app.data.source.LocalImporter
import com.pulse.app.ui.MainViewModel

class ImportActions(val pickFiles: () -> Unit, val scanDevice: () -> Unit)

/** File picker (no permission) and MediaStore scan (asks READ_MEDIA_AUDIO only when chosen). */
@Composable
fun rememberImportActions(main: MainViewModel): ImportActions {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { main.importDocuments(it) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) main.scanDevice() else main.notify("Permission refusée : utilisez « Importer des fichiers » à la place")
    }
    return remember(picker, permission) {
        ImportActions(
            pickFiles = { picker.launch(LocalImporter.MIME_TYPES) },
            scanDevice = {
                val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
                permission.launch(perm)
            },
        )
    }
}
