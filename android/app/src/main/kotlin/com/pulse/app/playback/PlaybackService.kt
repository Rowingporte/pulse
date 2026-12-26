package com.pulse.app.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.pulse.app.MainActivity
import com.pulse.app.PulseApp
import com.pulse.app.R
import com.pulse.app.core.Plog
import com.pulse.app.domain.SourceType
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground media service: owns the ExoPlayer and the MediaSession (notification, lock screen,
 * Bluetooth / headset buttons, Android Auto-style controllers all go through the session).
 */
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private var persistence: PlaybackPersistence? = null
    /** Cancelled with the service: radio jobs and settings collectors must not outlive it. */
    private val serviceScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate + com.pulse.app.core.safeHandler)
    private var smartVolume: SmartVolume? = null
    private var autoRadio: AutoRadio? = null
    private var focusResumer: FocusResumer? = null
    @Volatile private var smartCfg = com.pulse.app.data.prefs.SettingsStore.Smart()
    private var consecutiveErrors = 0

    override fun onCreate() {
        super.onCreate()
        val container = (application as PulseApp).container

        // DefaultDataSource routes content:// / file:// to the right reader and http(s) to OkHttp.
        val httpFactory = OkHttpDataSource.Factory(container.okHttp).setUserAgent(com.pulse.app.data.source.NewPipeDownloader.USER_AGENT)
        val dataSourceFactory = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, httpFactory), StreamResolver(container.remoteSources, container.offline))

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true, // pauses on calls / other apps, resumes on transient loss
            )
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_NETWORK) // keep CPU + wifi alive with the screen off
            .build()
        player.addListener(ErrorSkipper(player))
        StreamPrefetcher(player, serviceScope, container.remoteSources).attach()

        val activityIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val buttons = HeadsetButtons(player, serviceScope, { autoRadio?.ensureNext() ?: false }, container.headsetLog, onDownload = {
            player.currentMediaItem?.let { container.offline.download(listOf(it.toTrack())) }
        })
        session = MediaSession.Builder(this, player).setSessionActivity(activityIntent).setCallback(buttons).build()

        val showButton = { updateDownloadButton(player, container.offline) }
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = showButton()
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                if (shuffleModeEnabled) spreadShuffleOrder(player)
            }
        })
        serviceScope.launch { container.offline.state.map { it.revision to it.pending.size }.distinctUntilChanged().collect { showButton() } }

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelName(R.string.playback_channel_name)
                .build()
                .also { it.setSmallIcon(R.drawable.ic_stat_pulse) },
        )

        // Smart-playback switches, kept current for the synchronous callers below.
        container.settings.smart.let { flow -> serviceScope.launch { flow.collect { smartCfg = it } } }
        smartVolume = SmartVolume(player, { smartCfg }).also { it.attach() }
        focusResumer = FocusResumer(player, getSystemService(android.media.AudioManager::class.java), { smartCfg.resumeAfterFocus }).also { it.attach() }
        autoRadio = AutoRadio(
            this, serviceScope, player, container.taste, container.library, container.settings, container.youtube,
            { smartCfg }, container.radioMessages,
            clearBacklog = { container.player.clearBacklog() },
            partyActive = { container.party.active },
            partyReshuffle = { container.party.reshuffle() },
        ).also { it.attach() }

        persistence = PlaybackPersistence(
            player, container.database, container.settings, container.library, container.appScope,
        ).also {
            it.listenListener = autoRadio
            it.attach()
            container.appScope.launch { runCatching { it.restore() }.onFailure { e -> Plog.w("restore failed", e) } }
        }
    }

    private fun updateDownloadButton(player: Player, offline: OfflineStore) {
        val track = player.currentMediaItem?.toTrack()
        val buttons = if (track == null || track.source == SourceType.LOCAL) {
            emptyList()
        } else {
            val (icon, label) = when {
                offline.fileFor(track.uri) != null -> R.drawable.ic_downloaded to "Téléchargé"
                offline.isPending(track.uri) -> R.drawable.ic_downloading to "Téléchargement en cours"
                else -> R.drawable.ic_download to "Télécharger"
            }
            listOf(CommandButton.Builder().setDisplayName(label).setIconResId(icon).setSessionCommand(HeadsetButtons.DOWNLOAD).build())
        }
        session?.setCustomLayout(buttons)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiping the app away stops the service unless music is actually playing. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        persistence?.saveNow()
        persistence?.detach()
        autoRadio?.detach()
        smartVolume?.detach()
        focusResumer?.detach()
        serviceScope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    /**
     * An unplayable item (stream gone, file removed, offline) must not freeze the queue:
     * skip to the next one, but give up after a full loop of failures.
     */
    private inner class ErrorSkipper(private val player: Player) : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            Plog.w("player error ${error.errorCodeName}", error)
            consecutiveErrors++
            val canSkip = player.hasNextMediaItem() && consecutiveErrors < player.mediaItemCount
            if (canSkip) {
                player.seekToNextMediaItem()
                player.prepare()
                player.play()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) consecutiveErrors = 0
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = Unit
    }
}

private fun spreadShuffleOrder(player: ExoPlayer) {
    val n = player.mediaItemCount
    if (n < 3) return
    val cur = player.currentMediaItemIndex
    val rest = (0 until n).filter { it != cur }
    val order = listOf(cur) + com.pulse.app.domain.reco.SpreadShuffle.shuffle(rest) { i ->
        com.pulse.app.domain.reco.SpreadShuffle.artistKey(player.getMediaItemAt(i).mediaMetadata.artist?.toString())
    }
    player.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(order.toIntArray(), System.nanoTime()))
}

