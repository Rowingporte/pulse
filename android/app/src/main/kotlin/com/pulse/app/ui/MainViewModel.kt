package com.pulse.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pulse.app.AppContainer
import com.pulse.app.domain.Playlist
import com.pulse.app.domain.Track
import com.pulse.app.playback.PlayerState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** App-wide state shared by every screen: player mirror, favorites, playlists and one-shot messages. */
class MainViewModel(private val c: AppContainer) : ViewModel() {
    val player = c.player
    val playerState: StateFlow<PlayerState> = player.state

    val favoriteIds: StateFlow<Set<String>> =
        c.library.favoriteIds.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())
    val playlists: StateFlow<List<Playlist>> =
        c.playlists.playlists.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val youtubeEnabled: StateFlow<Boolean> =
        c.settings.youtubeEnabled.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: Flow<String> = merge(_messages.asSharedFlow(), player.errors, c.radioMessages, c.updates.messages)

    val smart: StateFlow<com.pulse.app.data.prefs.SettingsStore.Smart> =
        c.settings.smart.stateIn(viewModelScope, SharingStarted.Eagerly, com.pulse.app.data.prefs.SettingsStore.Smart())

    /** Track waiting for a playlist choice (drives the picker sheet). */
    private val _playlistTarget = MutableStateFlow<Track?>(null)
    val playlistTarget: StateFlow<Track?> = _playlistTarget.asStateFlow()

    init { player.connect() }

    private val favoriteFeedback = FavoriteFeedback(c.library, c.taste)

    private val _feedback = MutableStateFlow<Map<String, Int>>(emptyMap())
    /** Opinion per track id (1, -1, or 0 once removed): drives « Retirer l'avis ». */
    val feedback: StateFlow<Map<String, Int>> = _feedback.asStateFlow()

    private val _playingFrom = MutableStateFlow<String?>(null)
    /** Label of what the local queue was started from (« Depuis X »), null when unknown. */
    val playingFrom: StateFlow<String?> = _playingFrom.asStateFlow()

    init {
        viewModelScope.launch(com.pulse.app.core.safeHandler) { refreshFeedback() }
        viewModelScope.launch(com.pulse.app.core.safeHandler) { c.dataChanged.collect { refreshFeedback() } }
    }

    private suspend fun refreshFeedback() { _feedback.value = c.taste.feedback() }

    fun play(tracks: List<Track>, index: Int = 0, shuffle: Boolean = false, from: String? = null) {
        if (onPc.value && pairing.value != null) pcPlay(tracks, index, shuffle)
        else { _playingFrom.value = from; player.play(tracks, index, shuffle) }
    }
    /**
     * Tapping a search result plays THAT track and lets the infinite radio continue from it — not the other 15
     * versions of the same title that happen to be in the results. Radio off: old behaviour (play the list).
     */
    fun playSearchResult(t: Track, results: List<Track>, index: Int) {
        if (smart.value.autoplay) play(listOf(t), 0) else play(results, index)
    }

    /** "Nouvelle suite": regenerate the upcoming generated tracks. */
    /** Album of the playing track, looked up online (title tap in the player). */
    sealed interface AlbumUi {
        data class Loading(val title: String) : AlbumUi
        data class Found(val name: String, val artist: String, val cover: String?, val tracks: List<Track>) : AlbumUi
        data class Missing(val message: String) : AlbumUi
    }
    val onlineAlbum = kotlinx.coroutines.flow.MutableStateFlow<AlbumUi?>(null)
    fun openAlbumOf(t: Track) {
        onlineAlbum.value = AlbumUi.Loading(t.title)
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            onlineAlbum.value = try {
                val hint = if (t.source == com.pulse.app.domain.SourceType.LOCAL) t.album else ""
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { c.youtube.findAlbum(t.title, t.artist, hint) }
                r?.let { c.settings.setAlbumInfo(it.artist, it.name, it.tracks.size, null) }
                if (r == null) AlbumUi.Missing("Album introuvable pour « ${t.title} »") else AlbumUi.Found(r.name, r.artist, r.artworkUri, r.tracks)
            } catch (e: Exception) {
                AlbumUi.Missing(e.message ?: "YouTube indisponible")
            }
        }
    }

    val recognizeUi: StateFlow<com.pulse.app.recognize.RecognizeState> = c.recognition.state
    val recognizeConsent: StateFlow<Boolean> = c.settings.recognizeConsent.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val bubbleEnabled: StateFlow<Boolean> = c.settings.recognizeBubble.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun acceptRecognize() { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.settings.setRecognizeConsent(true) } }
    fun setBubble(on: Boolean) { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.settings.setRecognizeBubble(on) } }
    fun startRecognize() = c.recognition.start()
    fun dismissRecognize() = c.recognition.dismiss()
    fun playRecognized(t: Track) {
        _playingFrom.value = null
        c.recognition.play(t)
    }
    fun likeRecognized(t: Track) {
        c.recognition.like(t)
        viewModelScope.launch(com.pulse.app.core.safeHandler) { favoriteFeedback.liked(listOf(t)); refreshFeedback() }
    }

    sealed interface SharedUi {
        data object Idle : SharedUi
        data object Loading : SharedUi
        data class Ready(val content: com.pulse.app.data.source.LinkContent, val track: Track?) : SharedUi
        data class Failed(val message: String) : SharedUi
    }
    val sharedUi = kotlinx.coroutines.flow.MutableStateFlow<SharedUi>(SharedUi.Idle)
    private var sharedJob: kotlinx.coroutines.Job? = null

    /** A link or a text from another app (Partager vers Pulse, or pasted): find the track, or offer to import the playlist. */
    fun openShared(text: String) {
        sharedJob?.cancel()
        sharedUi.value = SharedUi.Loading
        sharedJob = viewModelScope.launch(com.pulse.app.core.safeHandler) {
            sharedUi.value = try {
                val content = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { c.links.read(text) }
                val track = if (content.playlist) null else content.tracks.firstOrNull() ?: content.wanted.firstOrNull()?.let { findOnYoutube(it) }
                SharedUi.Ready(content, track)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                SharedUi.Failed(e.message ?: "Lien illisible")
            }
        }
    }

    private suspend fun findOnYoutube(wanted: com.pulse.app.data.source.Wanted): Track? =
        (c.search.searchRemote(wanted.query) as? com.pulse.app.core.Resource.Success)?.data?.let { com.pulse.app.data.source.LinkImport.pick(wanted, it) }

    fun dismissShared() { sharedJob?.cancel(); sharedUi.value = SharedUi.Idle }

    fun likeTracks(tracks: List<Track>) {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            c.library.setFavorites(tracks, true)
            favoriteFeedback.liked(tracks)
            refreshFeedback()
            _messages.tryEmit("♥ Ajouté aux favoris")
        }
    }

    /** Creates the playlist now and fills it in the background, title after title, so leaving the screen does not stop it. */
    fun importShared(content: com.pulse.app.data.source.LinkContent) {
        sharedUi.value = SharedUi.Idle
        c.appScope.launch(com.pulse.app.core.safeHandler) {
            val id = c.playlists.create(content.name)
            if (content.tracks.isNotEmpty()) {
                content.tracks.forEach { c.playlists.addTrack(id, it) }
                c.radioMessages.emit("Playlist « ${content.name} » importée : ${content.tracks.size} titres")
                return@launch
            }
            c.radioMessages.emit("Import de « ${content.name} » : ${content.wanted.size} titres à chercher…")
            var found = 0
            content.wanted.forEachIndexed { i, wanted ->
                runCatching { findOnYoutube(wanted) }.getOrNull()?.let { found++; c.playlists.addTrack(id, it) }
                if ((i + 1) % 15 == 0) c.radioMessages.emit("Import de « ${content.name} » : ${i + 1}/${content.wanted.size}")
            }
            c.radioMessages.emit("Playlist « ${content.name} » importée : $found/${content.wanted.size} titres trouvés sur YouTube")
        }
    }

    val recognizedHistory: StateFlow<List<Pair<com.pulse.app.data.prefs.SettingsStore.Recognized, Track?>>> =
        c.settings.recognized.map { entries ->
            val known = c.database.tracks().findByIds(entries.map { it.trackId }.filter { it.isNotEmpty() }).associate { it.id to it.toTrack() }
            entries.map { it to known[it.trackId] }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch { c.shared.collect { text -> if (text != null) { c.shared.value = null; openShared(text) } } }
    }

    val albumInfo: StateFlow<Map<String, com.pulse.app.domain.AlbumInfo>> =
        c.settings.albumInfo.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Likes every track of an album (and remembers it as a liked album), or removes them all again. */
    fun toggleAlbumLike(name: String, artist: String, tracks: List<Track>) {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            val liked = albumInfo.value[com.pulse.app.domain.AlbumRules.key(artist, name)]?.liked == true
            val stamped = tracks.map { it.copy(album = name, artist = artist.ifBlank { it.artist }) }
            c.library.setFavorites(stamped, !liked)
            c.settings.setAlbumInfo(artist, name, stamped.size, !liked)
            _messages.tryEmit(if (liked) "Album retiré des favoris" else "♥ Album ajouté aux favoris (${stamped.size} titres)")
        }
    }

    val theme: StateFlow<String> = c.settings.theme.stateIn(viewModelScope, SharingStarted.Eagerly, "violet")
    fun setTheme(key: String) { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.settings.setTheme(key) } }

    /** Pre-filled query for the Search tab (artist tap → "search online"). */
    val searchRequest = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    fun requestSearch(q: String) { searchRequest.value = q }

    fun regenerateRadio() { c.taste.requestReshuffle() }

    fun playNext(t: Track) {
        if (onPc.value && pairing.value != null) { pcEnqueue(t, next = true); return }
        player.playNext(t); _messages.tryEmit("« ${t.title} » sera lu ensuite")
    }
    fun addToQueue(t: Track) {
        if (onPc.value && pairing.value != null) { pcEnqueue(t, next = false); return }
        player.addToQueue(t); _messages.tryEmit("Ajouté à la file d'attente")
    }

    fun toggleFavorite(t: Track) {
        val was = t.id in favoriteIds.value
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            favoriteFeedback.toggle(t, was)
            refreshFeedback()
            _messages.tryEmit(if (was) "Retiré des favoris" else "Ajouté aux favoris")
        }
    }

    fun askPlaylist(t: Track) { _playlistTarget.value = t }
    fun dismissPlaylist() { _playlistTarget.value = null }

    fun addToPlaylist(playlistId: Long, name: String, t: Track) {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            c.playlists.addTrack(playlistId, t)
            _messages.tryEmit("Ajouté à « $name »")
        }
        dismissPlaylist()
    }

    fun createPlaylistAndAdd(name: String, t: Track?) {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            val id = c.playlists.create(name)
            if (t != null) {
                c.playlists.addTrack(id, t)
                _messages.tryEmit("Playlist « ${name.trim()} » créée")
            }
        }
        dismissPlaylist()
    }

    fun importDocuments(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(com.pulse.app.core.safeHandler) { report(c.importer.importDocuments(uris)) }
    }

    fun scanDevice() {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            runCatching { c.importer.scanDevice() }
                .onSuccess { report(it) }
                .onFailure { _messages.tryEmit("Analyse impossible : ${it.message}") }
        }
    }

    private fun report(r: com.pulse.app.data.source.ImportResult) {
        val linked = if (r.relinked > 0) " · ${r.relinked} relié(s) à ta sauvegarde" else ""
        _messages.tryEmit(
            when {
                r.imported == 0 && r.failed == 0 -> "Aucun fichier audio trouvé"
                r.failed == 0 -> "${r.imported} titre(s) ajouté(s) à la bibliothèque$linked"
                else -> "${r.imported} ajouté(s), ${r.failed} fichier(s) illisible(s)$linked"
            },
        )
    }

    // -- backup / restore (SAF: no storage permission) ---------------------------------------------------
    /** Parsed backup waiting for the user's confirmation. */
    data class PendingRestore(val data: org.json.JSONObject, val preview: com.pulse.app.data.backup.BackupPreview)
    private val _pendingRestore = MutableStateFlow<PendingRestore?>(null)
    val pendingRestore: StateFlow<PendingRestore?> = _pendingRestore.asStateFlow()

    fun exportBackup(out: android.net.Uri) {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            runCatching {
                val json = c.backup.export()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    (c.appContext.contentResolver.openOutputStream(out, "wt") ?: error("Écriture impossible")).use { it.write(json.toByteArray()) }
                }
            }.onSuccess { _messages.tryEmit("💾 Sauvegarde enregistrée") }
                .onFailure { _messages.tryEmit("Sauvegarde impossible : ${it.message}") }
        }
    }

    fun readBackup(input: android.net.Uri) {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            runCatching {
                val raw = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    (c.appContext.contentResolver.openInputStream(input) ?: error("Lecture impossible")).use { String(it.readBytes()) }
                }
                val data = c.backup.parse(raw)
                PendingRestore(data, c.backup.preview(data))
            }.onSuccess { _pendingRestore.value = it }
                .onFailure { _messages.tryEmit(it.message ?: "Fichier illisible") }
        }
    }

    fun confirmRestore() {
        val p = _pendingRestore.value ?: return
        _pendingRestore.value = null
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            runCatching { c.backup.restore(p.data) }
                .onSuccess { _messages.tryEmit("♻ " + it.text()) }
                .onFailure { _messages.tryEmit(it.message ?: "Restauration impossible") }
        }
    }

    fun cancelRestore() { _pendingRestore.value = null }

    /** value: 1 = plus comme ça, -1 = pas intéressé, 0 = retirer l'avis. */
    fun feedback(t: Track, value: Int) {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            c.taste.setFeedback(t, value)
            refreshFeedback()
            _messages.tryEmit(when (value) { 1 -> "👍 Noté : plus de titres comme ça"; -1 -> "👎 Noté : ce titre sera évité"; else -> "Avis retiré" })
        }
    }

    /** 👎 « Je n'aime pas »: -1 and skip it now if it is playing. */
    fun dislike(t: Track) {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            favoriteFeedback.dislike(t, isCurrent = playerState.value.current?.id == t.id) { player.next() }
            refreshFeedback()
            _messages.tryEmit("👎 Noté : ce titre sera évité")
        }
    }

    fun downloadOffline(tracks: List<Track>) = c.offline.download(tracks)

    fun isOffline(t: Track) = c.offline.fileFor(t.uri) != null

    fun removeOffline(t: Track) = c.offline.remove(t.uri)

    fun removeOffline(tracks: List<Track>) = c.offline.removeAll(tracks.map { it.uri })

    fun cancelOffline(t: Track) = c.offline.cancel(t.uri)

    val offlineState = c.offline.state

    suspend fun offlineTracks(): List<Track> = c.offline.saved()

    val headsetLog: StateFlow<List<String>> = c.headsetLog

    // -- PC link (LAN) -------------------------------------------------------------------------------
    val pairing: StateFlow<com.pulse.app.data.prefs.SettingsStore.Pairing?> =
        c.settings.pairing.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val syncStatus: StateFlow<String> = c.sync.status
    val lastSync: StateFlow<Long> = c.settings.syncState.map { it.lastSync }.stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    suspend fun discoverPcs() = com.pulse.app.data.lan.NsdDiscovery.discover(c.appContext, 4000)
    suspend fun pcHello(host: String, port: Int) = c.lan.hello(host, port)

    /** Picks the announced address that this phone can actually reach (null if none answers). */
    suspend fun reachableHost(pc: com.pulse.app.data.lan.PcAddress): String? = c.lan.firstReachable(pc.candidates, pc.port)

    /** Step 2 of pairing (the user has verified the fingerprint). Returns an error message or null. */
    suspend fun pairPc(host: String, port: Int, pinFp: String, code: String): String? = try {
        val p = c.lan.pair(host, port, pinFp, code, android.os.Build.MODEL ?: "Téléphone")
        c.settings.savePairing(p)
        c.sync.schedulePeriodic()
        c.sync.syncNow("pair")
        _messages.tryEmit("💻 Lié à ${p.serverName}")
        null
    } catch (e: com.pulse.app.core.SourceException) { e.message }

    fun unpairPc() {
        _onPc.value = false
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            val p = c.settings.pairingNow()
            if (p != null) runCatching { c.lan.call(p, "POST", "/unpair") }  // best effort: the PC may be off
            c.settings.clearPairing(); c.sync.cancelPeriodic()
            _messages.tryEmit("PC délié")
        }
    }

    fun syncNowUi() {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            _messages.tryEmit(
                when (val r = c.sync.syncNow("manual")) {
                    is com.pulse.app.data.sync.SyncResult.Success -> "🔄 " + (if (r.received.changed || r.pushed.isNotEmpty()) r.received.text() else "Déjà à jour")
                    com.pulse.app.data.sync.SyncResult.NotPaired -> "Aucun PC lié"
                    com.pulse.app.data.sync.SyncResult.Unreachable -> "PC injoignable : même Wi-Fi ? Pulse Desktop lancé ?"
                    is com.pulse.app.data.sync.SyncResult.Failed -> r.message
                },
            )
        }
    }

    private val _onPc = MutableStateFlow(false)
    /** "Lecture sur le PC": what the user starts on the phone is played by Pulse Desktop instead. */
    val onPc: StateFlow<Boolean> = _onPc.asStateFlow()

    fun setOnPc(on: Boolean) {
        if (on && pairing.value == null) { _messages.tryEmit("Lie d'abord un PC (Réglages → PC)"); return }
        if (on == _onPc.value) return
        _onPc.value = on
        if (on) player.pause()
        _messages.tryEmit(if (on) "💻 Ce que tu lances part sur le PC" else "📱 Lecture sur le téléphone")
    }

    /** "Jouer sur le PC" from a track menu: plays it there and keeps sending to the PC afterwards. */
    fun playOnPc(t: Track) {
        if (pairing.value == null) return
        if (!_onPc.value) { _onPc.value = true; player.pause() }
        pcPlay(listOf(t), 0, false)
    }

    fun pcPlay(tracks: List<Track>, index: Int, shuffle: Boolean) {
        if (tracks.isEmpty()) return
        val body = org.json.JSONObject().put("tracks", org.json.JSONArray().also { a -> tracks.take(500).forEach { a.put(pcJson(it)) } })
            .put("index", index.coerceIn(0, minOf(tracks.size, 500) - 1)).apply { if (shuffle) put("shuffle", true) }
        pcSend("/play", body, "▶ Lancé sur le PC")
    }

    fun pcEnqueue(t: Track, next: Boolean) =
        pcSend("/enqueue", org.json.JSONObject().put("track", pcJson(t)).put("next", next),
            if (next) "💻 « ${t.title} » sera lu ensuite sur le PC" else "💻 Ajouté à la file du PC")

    private fun pcJson(t: Track) = org.json.JSONObject().put("id", t.id).put("source", t.source.id).put("title", t.title).put("artist", t.artist)
        .put("album", t.album).put("durationMs", t.durationMs).put("art", t.artworkUri.orEmpty()).put("uri", t.uri).put("genre", t.genre)

    private fun pcSend(path: String, body: org.json.JSONObject, done: String) {
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            val p = c.settings.pairingNow() ?: return@launch
            runCatching {
                try {
                    c.lan.call(p, "POST", path, body)
                } catch (e: com.pulse.app.core.SourceException) {
                    if (e.kind != com.pulse.app.core.ErrorKind.NETWORK) throw e
                    c.lan.call(c.sync.relocate(p) ?: throw e, "POST", path, body)
                }
            }.onSuccess { _messages.tryEmit(done) }.onFailure { _messages.tryEmit((it as? com.pulse.app.core.SourceException)?.message ?: "PC injoignable") }
        }
    }

    fun setSmart(s: com.pulse.app.data.prefs.SettingsStore.Smart) { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.settings.setSmart(s) } }

    fun setYoutubeEnabled(enabled: Boolean) { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.settings.setYoutubeEnabled(enabled) } }
    fun clearHistory() { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.library.clearHistory(); _messages.tryEmit("Historique effacé") } }
    fun notify(msg: String) { _messages.tryEmit(msg) }

    val updateUi: StateFlow<com.pulse.app.update.UpdateUi> = c.updates.state
    val updateChecking: StateFlow<Boolean> = c.updates.checking
    val updateCheckEnabled: StateFlow<Boolean> =
        c.settings.updatePrefs.map { it.enabled }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun setUpdateCheck(on: Boolean) { viewModelScope.launch(com.pulse.app.core.safeHandler) { c.settings.setUpdateCheck(on) } }
    fun checkUpdateNow() = c.updates.checkNow()
    fun downloadUpdate() = c.updates.download()
    fun installUpdate() = c.updates.install()
    fun allowUpdateInstall() = c.updates.allowInstall()
    fun dismissUpdate() = c.updates.dismiss()
    fun updateResumed() = c.updates.onResume()
}
