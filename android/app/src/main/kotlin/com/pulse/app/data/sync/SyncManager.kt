package com.pulse.app.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pulse.app.PulseApp
import com.pulse.app.core.Plog
import com.pulse.app.core.SourceException
import com.pulse.app.data.lan.LanClient
import com.pulse.app.data.lan.NsdDiscovery
import com.pulse.app.data.prefs.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed interface SyncResult {
    data class Success(val received: SyncSummary, val pushed: String) : SyncResult
    data object NotPaired : SyncResult
    data object Unreachable : SyncResult
    data class Failed(val message: String) : SyncResult
}

/**
 * Battery-friendly sync with the paired PC. Nothing runs continuously: a sync is ONE short HTTPS request,
 * triggered (a) when the app opens (if the last sync is old), (b) ~15 s after a like/playlist change,
 * (c) by a periodic WorkManager job (every 6 h, unmetered network, battery not low), (d) by hand.
 * mDNS lookup happens only when the last known address no longer answers.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SyncManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val lan: LanClient,
    private val engine: SyncEngine,
    dataChanged: Flow<Unit>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val _status = MutableStateFlow("")
    /** Human-readable last outcome for the settings screen. */
    val status: StateFlow<String> = _status.asStateFlow()

    init {
        scope.launch { dataChanged.debounce(CHANGE_DEBOUNCE_MS).collect { if (settings.pairingNow() != null) syncNow("change") } }
    }

    suspend fun syncNow(reason: String): SyncResult = mutex.withLock {
        val pairing = settings.pairingNow() ?: return SyncResult.NotPaired
        val state = settings.syncStateNow()
        val started = clock()
        try {
            val body = JSONObject().put("device", engine.deviceId()).put("cursor", state.cursor).put("changes", engine.buildChanges(state.lastPush))
            val (resp, used) = post(pairing, body) ?: return SyncResult.Unreachable.also { _status.value = "PC injoignable" }
            val received = engine.applyChanges(resp.getJSONObject("changes"))
            settings.saveSyncState(SettingsStore.SyncState(resp.getLong("now"), started, clock()))
            val pushed = resp.optString("applied")
            _status.value = "Synchronisé (${used.serverName.ifEmpty { "PC" }}) : ${received.text()}"
            Plog.d("sync[$reason] ok: ${received.text()}")
            SyncResult.Success(received, pushed)
        } catch (e: SourceException) {
            _status.value = e.message; SyncResult.Failed(e.message)
        } catch (e: SyncException) {
            _status.value = e.message ?: "Synchronisation impossible"; SyncResult.Failed(e.message ?: "Synchronisation impossible")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {  // malformed answer, DB error…: report it, never crash the app from a background sync
            com.pulse.app.core.CrashLog.record("sync", e)
            _status.value = "Synchronisation impossible (${e.javaClass.simpleName})"
            SyncResult.Failed("Synchronisation impossible (${e.javaClass.simpleName})")
        }
    }

    /** POST /sync; on a network failure, look the PC up on the LAN once (it may have a new IP) and retry. */
    private suspend fun post(p: SettingsStore.Pairing, body: JSONObject): Pair<JSONObject, SettingsStore.Pairing>? {
        try {
            return lan.call(p, "POST", "/sync", body, timeoutS = 20) to p
        } catch (e: SourceException) {
            if (e.kind != com.pulse.app.core.ErrorKind.NETWORK) throw e
        }
        val moved = relocate(p) ?: return null
        return try { lan.call(moved, "POST", "/sync", body, timeoutS = 20) to moved } catch (e: SourceException) { if (e.kind == com.pulse.app.core.ErrorKind.NETWORK) null else throw e }
    }

    /** The PC no longer answers at the saved address: find it on the LAN (new IP or port) and save where it is now. */
    suspend fun relocate(p: SettingsStore.Pairing): SettingsStore.Pairing? {
        val found = NsdDiscovery.discover(context, 4000, stopAfterFirst = false)
            .firstOrNull { p.serverId.isEmpty() || it.deviceId == p.serverId } ?: return null
        val host = lan.firstReachable(found.candidates, found.port) ?: return null
        if (host == p.host && found.port == p.port) return null
        settings.updateHost(host, found.port)
        return p.copy(host = host, port = found.port)
    }

    /** App opened: refresh only if the last sync is older than [minGapMs]. */
    fun syncIfStale(minGapMs: Long = 10 * 60_000L) {
        scope.launch {
            if (settings.pairingNow() == null) return@launch
            if (clock() - settings.syncStateNow().lastSync >= minGapMs) syncNow("open")
        }
    }

    fun schedulePeriodic() {
        val req = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun cancelPeriodic() { WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME) }

    companion object {
        const val WORK_NAME = "pulse-pc-sync"
        const val CHANGE_DEBOUNCE_MS = 15_000L
    }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val sync = (applicationContext as PulseApp).container.sync
        return when (sync.syncNow("periodic")) {
            is SyncResult.Success, SyncResult.NotPaired -> Result.success()
            else -> Result.success()  // PC off / other network: try again at the next period, never burn battery retrying
        }
    }
}
