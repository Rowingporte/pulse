package com.pulse.app.update

import com.pulse.app.core.Plog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

sealed interface UpdateUi {
    data object Hidden : UpdateUi
    data class Available(val version: String) : UpdateUi
    data class Downloading(val version: String, val progress: Float?) : UpdateUi
    data class NeedsPermission(val version: String) : UpdateUi
    data class Ready(val version: String) : UpdateUi
    data class Failed(val version: String, val message: String) : UpdateUi
}

class UpdateManager(
    private val scope: CoroutineScope,
    private val checker: UpdateChecker,
    private val downloader: UpdateDownloader,
    private val installer: UpdateInstaller,
    private val store: UpdateStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<UpdateUi>(UpdateUi.Hidden)
    val state: StateFlow<UpdateUi> = _state.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val started = AtomicBoolean(false)
    private var release: Release? = null
    private var apk: File? = null
    private var job: Job? = null

    fun onAppStart() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { downloader.clean() }
            } catch (e: Exception) {
                Plog.w("update cleanup failed", e)
            }
            runCheck(manual = false)
        }
    }

    fun checkNow() {
        if (_checking.value) return
        scope.launch { runCheck(manual = true) }
    }

    private suspend fun runCheck(manual: Boolean) {
        if (_checking.value) return
        _checking.value = true
        try {
            val result = try {
                withContext(Dispatchers.IO) { checker.check(manual) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Plog.w("update check failed", e)
                UpdateChecker.Result.Failed(offline = false)
            }
            when (result) {
                is UpdateChecker.Result.Available -> {
                    if (_state.value.isBusy()) return
                    release = result.release
                    _state.value = UpdateUi.Available(result.release.version)
                }
                UpdateChecker.Result.UpToDate -> if (manual) _messages.tryEmit("Pulse est à jour")
                UpdateChecker.Result.Skipped -> Unit
                is UpdateChecker.Result.Failed -> if (manual) {
                    _messages.tryEmit(if (result.offline) "Pas de connexion : impossible de vérifier les mises à jour" else "Vérification des mises à jour impossible pour l'instant")
                }
            }
        } finally {
            _checking.value = false
        }
    }

    fun download() {
        val r = release ?: return
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = UpdateUi.Downloading(r.version, null)
            try {
                val file = downloader.download(r) { p -> _state.value = UpdateUi.Downloading(r.version, p) }
                val ok = withContext(Dispatchers.IO) { installer.verify(file) }
                if (!ok) {
                    withContext(Dispatchers.IO) { downloader.clean() }
                    _state.value = UpdateUi.Failed(r.version, "Fichier refusé : il ne vient pas de Pulse")
                    return@launch
                }
                apk = file
                install()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Plog.w("update download failed", e)
                _state.value = UpdateUi.Failed(r.version, "Téléchargement impossible. Vérifie ta connexion.")
            } catch (e: Exception) {
                Plog.w("update download failed", e)
                _state.value = UpdateUi.Failed(r.version, "Téléchargement impossible")
            }
        }
    }

    fun install() {
        val r = release ?: return
        val file = apk?.takeIf { it.isFile } ?: run { download(); return }
        if (!installer.canInstall()) {
            _state.value = UpdateUi.NeedsPermission(r.version)
            return
        }
        try {
            installer.install(file)
            _state.value = UpdateUi.Ready(r.version)
        } catch (e: Exception) {
            Plog.w("installer launch failed", e)
            _state.value = UpdateUi.Failed(r.version, "Impossible d'ouvrir l'installateur")
        }
    }

    fun allowInstall() {
        try {
            installer.openUnknownSourcesSettings()
        } catch (e: Exception) {
            Plog.w("unknown sources settings unavailable", e)
            _messages.tryEmit("Ouvre Paramètres › Applis › Pulse › « Installer des applis inconnues »")
        }
    }

    fun onResume() {
        if (_state.value is UpdateUi.NeedsPermission && installer.canInstall()) install()
    }

    fun dismiss() {
        val r = release
        job?.cancel()
        job = null
        _state.value = UpdateUi.Hidden
        if (r != null) scope.launch {
            try {
                withContext(Dispatchers.IO) { store.dismiss(r.version, clock()) }
            } catch (e: Exception) {
                Plog.w("update dismiss not saved", e)
            }
        }
    }

    private fun UpdateUi.isBusy() = this is UpdateUi.Downloading || this is UpdateUi.NeedsPermission || this is UpdateUi.Ready
}
