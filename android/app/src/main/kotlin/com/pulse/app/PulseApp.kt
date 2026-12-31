package com.pulse.app

import android.app.Application
import com.pulse.app.data.db.PulseDatabase
import com.pulse.app.data.prefs.SettingsStore
import com.pulse.app.data.repo.LibraryRepository
import com.pulse.app.data.repo.PlaylistRepository
import com.pulse.app.data.repo.SearchRepository
import com.pulse.app.data.source.LocalImporter
import com.pulse.app.data.source.MusicSource
import com.pulse.app.data.source.YouTubeSource
import com.pulse.app.playback.PlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class PulseApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        com.pulse.app.core.CrashLog.install(this)
        container = AppContainer(this)
        container.appScope.launch {
            // Keep the sync manager alive (it listens for likes/playlist edits) and the 6 h job scheduled while a PC is paired.
            if (container.settings.pairingNow() != null) container.sync.schedulePeriodic()
        }
    }
}

/** Hand-wired dependency graph (small app: no DI framework needed). Shared by UI and PlaybackService. */
class AppContainer(app: Application) {
    val appContext: android.content.Context = app
    /** Process-lifetime scope for persistence work that must outlive screens. Main-safe suspend calls only. */
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            kotlinx.coroutines.CoroutineExceptionHandler { _, t -> com.pulse.app.core.Plog.e("background task failed", t) },
    )

    val okHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val database: PulseDatabase by lazy { PulseDatabase.build(app) }
    val settings = SettingsStore(app)

    /** Catalogue connectors. Add new official-API providers here. */
    val youtube: YouTubeSource by lazy { YouTubeSource(okHttp) }
    val remoteSources: List<MusicSource> by lazy {
        listOf(
            youtube,
            com.pulse.app.data.source.BandcampSource(youtube),
            com.pulse.app.data.source.SoundCloudSource(youtube, java.io.File(appContext.cacheDir, "soundcloud")),
            com.pulse.app.data.source.AudiusSource(okHttp),
        )
    }

    /** Emitted after likes / playlist edits / opinions; the sync manager debounces it (~15 s) before one short sync. */
    val dataChanged = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private val notifyChanged: () -> Unit = { dataChanged.tryEmit(Unit) }

    val library by lazy { LibraryRepository(database, onChange = notifyChanged, albumInfo = settings.albumInfo) }
    val taste by lazy { com.pulse.app.data.repo.TasteRepository(database, youtube, onChange = notifyChanged) }
    /** Messages from the service-side radio to the UI. */
    /** Last media-button events received (diagnostics shown in Réglages → Casque). */
    val headsetLog = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
    val radioMessages = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 8)
    val offline by lazy {
        com.pulse.app.playback.OfflineStore(java.io.File(appContext.filesDir, "offline"), appScope, okHttp, { remoteSources }, radioMessages,
            remember = { library.remember(it) }, known = { database.tracks().all().map { it.toTrack() } })
    }
    @Volatile var inForeground = false
    val recognition by lazy {
        com.pulse.app.recognize.RecognizeController(appScope, recognizer, search, library, player, radioMessages) { match, track ->
            if (track != null) library.remember(listOf(track))
            settings.addRecognized(com.pulse.app.data.prefs.SettingsStore.Recognized(System.currentTimeMillis(), match.title, match.artist, match.album, track?.id.orEmpty()))
        }
    }
    /** Text shared to Pulse from another app (a link or a sentence), picked up by the UI. */
    val shared = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val links by lazy { com.pulse.app.data.source.LinkImport(okHttp, youtube) { remoteSources.filterIsInstance<com.pulse.app.data.source.BandcampSource>().firstOrNull() } }
    val recognizer by lazy { com.pulse.app.recognize.Recognizer(com.pulse.app.recognize.ShazamClient(okHttp)) }
    val playlists by lazy { PlaylistRepository(database, onChange = notifyChanged) }
    val search by lazy { SearchRepository(database, remoteSources, settings::albumInfoNow) }
    val backup by lazy { com.pulse.app.data.backup.BackupManager(database, settings) }
    val lan by lazy { com.pulse.app.data.lan.LanClient(okHttp, settings) }
    val syncEngine by lazy { com.pulse.app.data.sync.SyncEngine(database, settings, backup) }
    val sync by lazy { com.pulse.app.data.sync.SyncManager(app, appScope, settings, lan, syncEngine, dataChanged) }
    val importer by lazy { LocalImporter(app, database.tracks(), backup::relink) }
    val player by lazy { PlaybackController(app, appScope, library, settings) }
    val party by lazy { com.pulse.app.party.PartyHost(appContext, appScope, player, library, playlists, youtube) }
    val updates by lazy {
        val http = com.pulse.app.update.updateHttpClient(okHttp)
        val store = com.pulse.app.update.SettingsUpdateStore(settings)
        com.pulse.app.update.UpdateManager(
            appScope,
            com.pulse.app.update.UpdateChecker(com.pulse.app.update.GitHubReleaseSource(http), store, BuildConfig.VERSION_NAME),
            com.pulse.app.update.UpdateDownloader(http, java.io.File(appContext.cacheDir, "updates")),
            com.pulse.app.update.UpdateInstaller(appContext),
            store,
        )
    }
}
