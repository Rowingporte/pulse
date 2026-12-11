package com.pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pulse.app.AppContainer
import com.pulse.app.R
import com.pulse.app.core.Format
import com.pulse.app.domain.Playlist
import com.pulse.app.domain.Track
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.Artwork
import com.pulse.app.ui.components.EmptyState
import com.pulse.app.ui.components.SectionHeader
import com.pulse.app.ui.components.TrackRow
import com.pulse.app.ui.components.rememberImportActions
import com.pulse.app.ui.containerViewModel
import com.pulse.app.ui.theme.PulseColors
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.pulse.app.domain.reco.Reco
import kotlinx.coroutines.flow.stateIn
import java.util.Calendar

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(private val c: AppContainer) : ViewModel() {
    private val keep = SharingStarted.WhileSubscribed(5_000)
    val recent: StateFlow<List<Track>> = c.library.recentTracks(20).stateIn(viewModelScope, keep, emptyList())
    val favorites: StateFlow<List<Track>> = c.library.favoriteTracks.stateIn(viewModelScope, keep, emptyList())
    val playlists: StateFlow<List<Playlist>> = c.playlists.playlists.stateIn(viewModelScope, keep, emptyList())

    private val refresh = MutableStateFlow(0)

    /**
     * Explainable recommendations, re-computed on every taste signal (history, favorites, 👍/👎) and when
     * the YouTube discoveries cache is refreshed.
     */
    val reco: StateFlow<RecoState> = combine(recent, favorites, refresh) { _, _, _ -> }
        .mapLatest {
            withContext(Dispatchers.IO) {
                val inputs = c.taste.inputs()
                val recs = Reco.scoreLibrary(inputs.profile, inputs.library, System.currentTimeMillis())
                val dis = c.taste.cachedDiscoveries().first
                RecoState(
                    mix = if (inputs.profile.totalPlays < 8) Reco.coldStart(inputs.library, 20) else Reco.blend(recs, dis, 20),
                    discoveries = Reco.diversify(dis, 15),
                    rediscover = recs.filter { it.reason.startsWith("À redécouvrir") }.take(10),
                    totalPlays = inputs.profile.totalPlays,
                )
            }
        }.stateIn(viewModelScope, keep, RecoState())

    val refreshing = MutableStateFlow(false)

    fun refreshDiscoveries() {
        if (refreshing.value) return
        refreshing.value = true
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            try { runCatching { c.taste.refreshDiscoveries(force = true) }; refresh.value++ } finally { refreshing.value = false }
        }
    }

    init {
        viewModelScope.launch(com.pulse.app.core.safeHandler) { c.taste.events.collect { refresh.value++ } }
        viewModelScope.launch(com.pulse.app.core.safeHandler) {
            // Discovery refresh (network, every 12 h): never blocks the screen.
            runCatching { if (c.taste.refreshDiscoveries() > 0) refresh.value++ }
        }
    }
}

data class RecoState(
    val mix: List<Reco.Rec> = emptyList(),
    val discoveries: List<Reco.Rec> = emptyList(),
    val rediscover: List<Reco.Rec> = emptyList(),
    val totalPlays: Int = 0,
)

@Composable
fun HomeScreen(main: MainViewModel, onOpenPlaylist: (Long) -> Unit, onOpenLibrary: () -> Unit, onOpenRemote: () -> Unit, onOpenParty: () -> Unit, bottomPadding: androidx.compose.ui.unit.Dp) {
    val vm = containerViewModel { HomeViewModel(it) }
    val refreshing by vm.refreshing.collectAsState()
    val recent by vm.recent.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val reco by vm.reco.collectAsState()
    val player by main.playerState.collectAsState()
    val favIds by main.favoriteIds.collectAsState()
    val importer = rememberImportActions(main)
    var settings by remember { mutableStateOf(false) }
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }

    LazyColumn(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = bottomPadding + 16.dp),
    ) {
        item {
            Row(
                Modifier.statusBarsPadding().padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(R.drawable.logo_mark), contentDescription = androidx.compose.ui.res.stringResource(R.string.app_name),
                    modifier = Modifier.size(44.dp).padding(end = 12.dp),
                    colorFilter = if (com.pulse.app.ui.theme.PulseColors.key == "mono") androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) }) else null,
                )
                Column(Modifier.weight(1f)) {
                    Text(Format.greeting(hour), style = MaterialTheme.typography.headlineLarge)
                    Text(
                        "Bienvenue sur ${androidx.compose.ui.res.stringResource(R.string.app_name)} — sans publicité.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (main.pairing.collectAsState().value != null) {
                    IconButton(onClick = onOpenRemote) { Icon(Icons.Rounded.Computer, "Télécommande du PC") }
                }
                IconButton(onClick = onOpenParty) { Icon(Icons.Rounded.Celebration, "Soirée") }
                IconButton(onClick = { settings = true }) { Icon(Icons.Rounded.Settings, "Réglages") }
            }
        }

        if (recent.isEmpty() && favorites.isEmpty() && playlists.isEmpty()) {
            item {
                EmptyState(
                    Icons.Rounded.LibraryMusic, "Votre musique commence ici",
                    "Importez vos fichiers audio ou cherchez un titre pour remplir l'accueil.",
                    actionLabel = "Importer des fichiers", onAction = importer.pickFiles,
                )
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    OutlinedButton(onClick = onOpenLibrary) { Text("Ouvrir la bibliothèque") }
                }
            }
        }

        if (recent.isNotEmpty()) {
            item { SectionHeader("Reprendre") }
            item {
                val shortcuts = recent.take(6)
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shortcuts.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { t ->
                                ShortcutCard(t, Modifier.weight(1f)) { main.play(recent, recent.indexOf(t)) }
                            }
                            if (pair.size == 1) Box(Modifier.weight(1f))
                        }
                    }
                }
            }
            item { SectionHeader("Récemment écoutés") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(recent, key = { it.id }) { t ->
                        CoverCard(t.artworkUri, t.title, t.artist) { main.play(recent, recent.indexOf(t)) }
                    }
                }
            }
        }

        if (favorites.isNotEmpty()) {
            item {
                SectionHeader("Vos favoris") {
                    TextButton(onClick = { main.play(favorites, 0, shuffle = true) }) { Text("Aléatoire") }
                }
            }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(favorites.take(20), key = { it.id }) { t ->
                        CoverCard(t.artworkUri, t.title, t.artist) { main.play(favorites, favorites.indexOf(t)) }
                    }
                }
            }
        }

        if (playlists.isNotEmpty()) {
            item { SectionHeader("Vos playlists") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(playlists, key = { it.id }) { p ->
                        CoverCard(p.coverUri, p.name, "${p.trackCount} titres") { onOpenPlaylist(p.id) }
                    }
                }
            }
        }

        if (reco.mix.isNotEmpty()) {
            item { SectionHeader("Mix du jour") }
            item {
                Text(
                    if (reco.totalPlays < 8) "Écoute un peu de musique (${reco.totalPlays}/8 écoutes) pour que les suggestions te ressemblent"
                    else "D'après ${reco.totalPlays} écoutes : durée, skips, favoris, playlists, heure",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, bottom = 4.dp),
                )
            }
            val mixTracks = reco.mix.map { it.track }
            itemsIndexed(reco.mix, key = { _, r -> "mix-" + r.track.id }) { i, r ->
                TrackRow(r.track, main, isCurrent = player.current?.id == r.track.id, isFavorite = r.track.id in favIds, reason = r.reason) {
                    main.play(mixTracks, i)
                }
            }
        }
        if (reco.discoveries.isNotEmpty() || reco.totalPlays >= 8) {
            item {
                SectionHeader("Découvertes", trailing = {
                    androidx.compose.material3.TextButton(onClick = vm::refreshDiscoveries, enabled = !refreshing) { Text(if (refreshing) "Actualisation…" else "↻ Actualiser") }
                })
            }
            item {
                val dTracks = reco.discoveries.map { it.track }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(reco.discoveries, key = { _, r -> "dis-" + r.track.id }) { i, r ->
                        CoverCard(r.track.artworkUri, r.track.title, r.reason) { main.play(dTracks, i) }
                    }
                }
            }
        }
        if (reco.rediscover.isNotEmpty()) {
            item { SectionHeader("À redécouvrir") }
            item {
                val rTracks = reco.rediscover.map { it.track }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(reco.rediscover, key = { _, r -> "red-" + r.track.id }) { i, r ->
                        CoverCard(r.track.artworkUri, r.track.title, r.reason) { main.play(rTracks, i) }
                    }
                }
            }
        }
    }

    if (settings) SettingsDialog(main, onOpenRemote = onOpenRemote) { settings = false }
}

@Composable
private fun ShortcutCard(track: Track, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(com.pulse.app.ui.theme.PulseColors.r(10).dp)).background(PulseColors.SurfaceHigh).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(track.artworkUri, 52.dp, shape = RoundedCornerShape(0.dp))
        Text(
            track.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp),
        )
    }
}

@Composable
fun CoverCard(artwork: String?, title: String, subtitle: String, onClick: () -> Unit) {
    Column(Modifier.width(140.dp).clip(RoundedCornerShape(com.pulse.app.ui.theme.PulseColors.r(10).dp)).clickable(onClick = onClick)) {
        Artwork(artwork, 140.dp, shape = RoundedCornerShape(com.pulse.app.ui.theme.PulseColors.r(10).dp))
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsDialog(main: MainViewModel, onOpenRemote: () -> Unit, onDismiss: () -> Unit) {
    val youtube by main.youtubeEnabled.collectAsState()
    val smart by main.smart.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Réglages") },
        text = {
            // scrollable: the dialog has more sections than a phone screen shows (backup, crash report… were unreachable)
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingSwitch("Source YouTube", "Recherche et lecture via YouTube (non officiel). Désactivez pour n'utiliser que vos fichiers.", youtube) { main.setYoutubeEnabled(it) }
                SettingSwitch("Radio infinie ∞", "Génère la suite d'après vos derniers likes et skips quand la file se termine.", smart.autoplay) { main.setSmart(smart.copy(autoplay = it)) }
                SettingSwitch("Normaliser le volume", "Applique le gain ReplayGain des fichiers (si présent dans les tags).", smart.normalize) { main.setSmart(smart.copy(normalize = it)) }
                SettingSwitch("Reprendre après une vidéo", "Relance la musique quand une autre appli (vidéo, jeu) qui l'avait coupée s'arrête. Pas après une pause de ta part.", smart.resumeAfterFocus) { main.setSmart(smart.copy(resumeAfterFocus = it)) }
                val bubble by main.bubbleEnabled.collectAsState()
                val bubbleContext = androidx.compose.ui.platform.LocalContext.current
                val bubbleGate = com.pulse.app.ui.components.rememberRecognizeGate(main)
                SettingSwitch(
                    "Bulle de reconnaissance", "Une bulle animée dans Pulse pour trouver le titre qui passe. Quand tu l'utilises, une notification avec un bouton « Reconnaître » reste 10 minutes pour réessayer depuis une autre appli, puis disparaît.",
                    bubble,
                ) { on ->
                    if (!on) {
                        main.setBubble(false)
                        com.pulse.app.recognize.BubbleService.stop(bubbleContext)
                    } else bubbleGate.request { main.setBubble(true) }
                }
                if (bubble && !com.pulse.app.recognize.BubbleService.canShow(bubbleContext)) androidx.compose.material3.TextButton(onClick = {
                    main.notify("Si Android refuse (« paramètre restreint »), ouvre Infos sur l'appli, menu ⋮, « Autoriser les paramètres restreints »")
                    bubbleContext.startActivity(com.pulse.app.recognize.BubbleService.overlaySettings(bubbleContext))
                }) { Text("Option : bulle par-dessus les autres applis") }
                SettingSwitch("Préférer ma version locale", "Joue le fichier local quand le même titre existe sur YouTube.", smart.preferLocal) { main.setSmart(smart.copy(preferLocal = it)) }
                Column {
                    Text("Thème", style = MaterialTheme.typography.titleMedium)
                    val themeKey by main.theme.collectAsState()
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                        com.pulse.app.ui.theme.Palettes.forEach { p ->
                            androidx.compose.material3.FilterChip(
                                selected = themeKey == p.key, onClick = { main.setTheme(p.key) },
                                label = { Text(p.label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
                Column {
                    Text("Radio ∞ : nouveautés", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                        listOf(0 to "Connu", 1 to "Équilibré", 2 to "Nouveau").forEach { (v, label) ->
                            androidx.compose.material3.FilterChip(
                                selected = smart.novelty == v, onClick = { main.setSmart(smart.copy(novelty = v)) },
                                label = { Text(label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
                Column {
                    Text("Fondu entre les titres", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                        listOf(0, 2, 3, 5, 8).forEach { s ->
                            androidx.compose.material3.FilterChip(
                                selected = smart.fadeSecs == s, onClick = { main.setSmart(smart.copy(fadeSecs = s)) },
                                label = { Text(if (s == 0) "Off" else "${s}s", maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
                PcLinkSection(main) { onDismiss(); onOpenRemote() }
                HeadsetSection(main)
                CrashReportSection()
                BackupSection(main)
                OutlinedButton(onClick = { main.clearHistory() }) { Text("Effacer l'historique d'écoute") }
                Text("Version ${com.pulse.app.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun BackupSection(main: MainViewModel) {
    val export = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> if (uri != null) main.exportBackup(uri) }
    val import = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) main.readBackup(uri) }
    val pending by main.pendingRestore.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Sauvegarde", style = MaterialTheme.typography.titleMedium)
        Text(
            "Favoris, playlists, avis, historique et réglages dans un fichier JSON — à restaurer après une réinstallation (ou sur le PC).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { export.launch("pulse-backup-" + java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(java.util.Date()) + ".json") }) { Text("💾 Sauvegarder") }
            OutlinedButton(onClick = { import.launch(arrayOf("application/json", "application/octet-stream", "text/plain", "*/*")) }) { Text("♻ Restaurer") }
        }
    }
    pending?.let { p ->
        val date = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.FRANCE).format(java.util.Date(p.preview.exportedAt))
        AlertDialog(
            onDismissRequest = main::cancelRestore,
            title = { Text("Restaurer cette sauvegarde ?") },
            text = {
                Text(
                    "Sauvegarde du $date (${p.preview.app}) : ${p.preview.favorites} favoris, ${p.preview.playlists} playlists, ${p.preview.history} écoutes.\n\n" +
                        "Elle sera fusionnée avec tes données actuelles (rien n'est supprimé).",
                )
            },
            confirmButton = { TextButton(onClick = main::confirmRestore) { Text("Restaurer") } },
            dismissButton = { TextButton(onClick = main::cancelRestore) { Text("Annuler") } },
        )
    }
}

/** If the app crashed (or a background task failed) the report is here: copy it and send it. */
@Composable
private fun CrashReportSection() {
    var report by remember { mutableStateOf(com.pulse.app.core.CrashLog.read()) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val r = report ?: return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("⚠ Rapport d'incident", style = MaterialTheme.typography.titleMedium)
        Text(
            r.lineSequence().firstOrNull().orEmpty().take(120),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Pulse crash", r))
            }) { Text("Copier") }
            OutlinedButton(onClick = { com.pulse.app.core.CrashLog.clear(); report = null }) { Text("Effacer") }
        }
    }
}

/** Diagnostics: which media keys the phone really delivered (a double tap should show NEXT or 2× PLAY_PAUSE). */
@Composable
private fun HeadsetSection(main: MainViewModel) {
    val log by main.headsetLog.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("🎧 Casque / boutons", style = MaterialTheme.typography.titleMedium)
        Text(
            "1 appui = lecture/pause · 2 = suivant · 3 = précédent. Appuie sur ton casque puis reviens ici : les touches reçues s'affichent. Rien = le casque n'envoie pas la touche.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (log.isEmpty()) Text("Aucune touche reçue pour l'instant", style = MaterialTheme.typography.bodySmall)
        else log.take(5).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
