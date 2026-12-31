package com.pulse.app.ui.screens.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.BuildConfig
import com.pulse.app.core.CrashLog
import com.pulse.app.data.prefs.SettingsStore
import com.pulse.app.recognize.BubbleService
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.ChipRow
import com.pulse.app.ui.components.ConfirmDialog
import com.pulse.app.ui.components.rememberRecognizeGate
import com.pulse.app.ui.nav.LocalBottomInset
import com.pulse.app.ui.nav.PulseNavigator
import com.pulse.app.ui.screens.PairDialog
import com.pulse.app.ui.screens.PcLinkCallbacks
import com.pulse.app.ui.screens.PcLinkContent
import com.pulse.app.ui.screens.PcLinkUi
import com.pulse.app.ui.screens.rememberPcLinkUi
import com.pulse.app.ui.screens.rememberPcPairing
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val FADE_CHOICES = listOf(0, 2, 3, 5, 8)

@Immutable
data class SettingsUi(
    val youtube: Boolean = true,
    val smart: SettingsStore.Smart = SettingsStore.Smart(),
    val bubble: Boolean = false,
    val bubbleNeedsOverlay: Boolean = false,
    val pc: PcLinkUi = PcLinkUi(),
    val headsetLog: List<String> = emptyList(),
    val crashReport: String? = null,
    val version: String = "",
    val updateCheck: Boolean = true,
    val updateChecking: Boolean = false,
)

@Immutable
class SettingsCallbacks(
    val onBack: () -> Unit = {},
    val onYoutube: (Boolean) -> Unit = {},
    val onSmart: (SettingsStore.Smart) -> Unit = {},
    val onBubble: (Boolean) -> Unit = {},
    val onOverlay: () -> Unit = {},
    val pc: PcLinkCallbacks = PcLinkCallbacks(),
    val onCopyCrash: () -> Unit = {},
    val onClearCrash: () -> Unit = {},
    val onBackup: () -> Unit = {},
    val onRestore: () -> Unit = {},
    val onClearHistory: () -> Unit = {},
    val onUpdateCheck: (Boolean) -> Unit = {},
    val onCheckUpdate: () -> Unit = {},
)

@Composable
fun SettingsScreen(main: MainViewModel, nav: PulseNavigator) {
    val context = LocalContext.current
    val youtube by main.youtubeEnabled.collectAsStateWithLifecycle()
    val smart by main.smart.collectAsStateWithLifecycle()
    val bubble by main.bubbleEnabled.collectAsStateWithLifecycle()
    val headsetLog by main.headsetLog.collectAsStateWithLifecycle()
    val pending by main.pendingRestore.collectAsStateWithLifecycle()
    val updateCheck by main.updateCheckEnabled.collectAsStateWithLifecycle()
    val updateChecking by main.updateChecking.collectAsStateWithLifecycle()
    val pc = rememberPcLinkUi(main)
    var crash by remember { mutableStateOf(CrashLog.read()) }
    var pairingOpen by remember { mutableStateOf(false) }
    val bubbleGate by rememberUpdatedState(rememberRecognizeGate(main))
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) main.exportBackup(uri)
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) main.readBackup(uri)
    }
    val ui = SettingsUi(
        youtube = youtube, smart = smart, bubble = bubble, bubbleNeedsOverlay = bubble && !BubbleService.canShow(context),
        pc = pc, headsetLog = headsetLog, crashReport = crash, version = BuildConfig.VERSION_NAME,
        updateCheck = updateCheck, updateChecking = updateChecking,
    )
    val callbacks = remember(main, nav) {
        SettingsCallbacks(
            onBack = nav::back,
            onYoutube = main::setYoutubeEnabled,
            onSmart = main::setSmart,
            onBubble = { on ->
                if (!on) {
                    main.setBubble(false)
                    BubbleService.stop(context)
                } else bubbleGate.request { main.setBubble(true) }
            },
            onOverlay = {
                main.notify("Si Android refuse (« paramètre restreint »), ouvre Infos sur l'appli, menu ⋮, « Autoriser les paramètres restreints »")
                context.startActivity(BubbleService.overlaySettings(context))
            },
            pc = PcLinkCallbacks(onLink = { pairingOpen = true }, onOpenRemote = nav::openRemote, onSync = main::syncNowUi, onUnpair = main::unpairPc),
            onCopyCrash = {
                val report = CrashLog.read()
                if (report != null) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Pulse crash", report))
                }
            },
            onClearCrash = { CrashLog.clear(); crash = null },
            onBackup = { export.launch("pulse-backup-" + SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date()) + ".json") },
            onRestore = { import.launch(arrayOf("application/json", "application/octet-stream", "text/plain", "*/*")) },
            onClearHistory = main::clearHistory,
            onUpdateCheck = main::setUpdateCheck,
            onCheckUpdate = main::checkUpdateNow,
        )
    }
    SettingsContent(ui, callbacks)
    if (pairingOpen) PairDialog(rememberPcPairing(main)) { pairingOpen = false }
    pending?.let { p ->
        val date = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.FRANCE).format(Date(p.preview.exportedAt))
        ConfirmDialog(
            title = "Restaurer cette sauvegarde ?",
            message = "Sauvegarde du $date (${p.preview.app}) : ${p.preview.favorites} favoris, ${p.preview.playlists} playlists, ${p.preview.history} écoutes.\n\n" +
                "Elle sera fusionnée avec tes données actuelles (rien n'est supprimé).",
            confirmLabel = "Restaurer",
            onDismiss = main::cancelRestore,
            onConfirm = main::confirmRestore,
        )
    }
}

@Composable
fun SettingsContent(ui: SettingsUi, callbacks: SettingsCallbacks, scroll: ScrollState = rememberScrollState()) {
    val smart = ui.smart
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = LocalBottomInset.current + 24.dp)) {
        PageHeader("Réglages", callbacks.onBack)
        SettingsGroup("Sources") {
            SwitchRow(
                "Source YouTube", "Recherche et lecture via YouTube (non officiel). Désactivez pour n'utiliser que vos fichiers.",
                ui.youtube, callbacks.onYoutube,
            )
        }
        SettingsGroup("Lecture") {
            SwitchRow(
                "Radio infinie ∞", "Génère la suite d'après vos derniers likes et skips quand la file se termine.",
                smart.autoplay,
            ) { callbacks.onSmart(smart.copy(autoplay = it)) }
            GroupDivider()
            SwitchRow("Normaliser le volume", "Applique le gain ReplayGain des fichiers (si présent dans les tags).", smart.normalize) {
                callbacks.onSmart(smart.copy(normalize = it))
            }
            GroupDivider()
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Text("Fondu entre les titres", color = Color.White, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp))
                ChipRow(
                    options = FADE_CHOICES, selected = smart.fadeSecs,
                    label = { if (it == 0) "Off" else "${it}s" },
                    onSelect = { callbacks.onSmart(smart.copy(fadeSecs = it)) },
                )
            }
            GroupDivider()
            SwitchRow(
                "Reprendre après une vidéo",
                "Relance la musique quand une autre appli (vidéo, jeu) qui l'avait coupée s'arrête. Pas après une pause de ta part.",
                smart.resumeAfterFocus,
            ) { callbacks.onSmart(smart.copy(resumeAfterFocus = it)) }
            GroupDivider()
            SwitchRow("Préférer ma version locale", "Joue le fichier local quand le même titre existe sur YouTube.", smart.preferLocal) {
                callbacks.onSmart(smart.copy(preferLocal = it))
            }
        }
        SettingsGroup("Shazam") {
            SwitchRow(
                "Bulle de reconnaissance",
                "Une bulle animée dans Pulse pour trouver le titre qui passe. Quand tu l'utilises, une notification avec un bouton « Reconnaître » reste 10 minutes pour réessayer depuis une autre appli, puis disparaît.",
                ui.bubble, callbacks.onBubble,
            )
            if (ui.bubbleNeedsOverlay) {
                GroupDivider()
                ActionRow("Option : bulle par-dessus les autres applis", callbacks.onOverlay, accent = true, chevron = true)
            }
        }
        SettingsGroup("PC") { PcLinkContent(ui.pc, callbacks.pc) }
        SettingsGroup("Sauvegarde", footer = "Favoris, playlists, avis, historique et réglages dans un fichier JSON — à restaurer après une réinstallation (ou sur le PC).") {
            ActionRow("💾 Sauvegarder", callbacks.onBackup, chevron = true)
            GroupDivider()
            ActionRow("♻ Restaurer", callbacks.onRestore, chevron = true)
        }
        SettingsGroup("Mises à jour", footer = "Version installée : ${ui.version}. Seule la page des versions de Pulse sur GitHub est consultée, sans aucune donnée d'écoute.") {
            SwitchRow(
                "Vérifier les mises à jour", "Au démarrage, au plus une fois par jour.",
                ui.updateCheck, callbacks.onUpdateCheck,
            )
            GroupDivider()
            ActionRow(
                if (ui.updateChecking) "Recherche en cours…" else "Rechercher une mise à jour",
                callbacks.onCheckUpdate, accent = true, enabled = !ui.updateChecking,
            )
        }
        SettingsGroup("Avancé") {
            InfoBlock(
                "🎧 Casque / boutons",
                "1 appui = lecture/pause · 2 = suivant · 3 = précédent. Appuie sur ton casque puis reviens ici : les touches reçues s'affichent. Rien = le casque n'envoie pas la touche.",
            ) {
                val lines = if (ui.headsetLog.isEmpty()) listOf("Aucune touche reçue pour l'instant") else ui.headsetLog.take(5)
                lines.forEach { Text(it, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall) }
            }
            ui.crashReport?.let { report ->
                GroupDivider()
                InfoBlock("⚠ Rapport d'incident", report.lineSequence().firstOrNull().orEmpty().take(120))
                Row(Modifier.fillMaxWidth()) {
                    ActionRow("Copier", callbacks.onCopyCrash, Modifier.weight(1f), accent = true)
                    ActionRow("Effacer", callbacks.onClearCrash, Modifier.weight(1f), destructive = true)
                }
            }
            GroupDivider()
            ActionRow("Effacer l'historique d'écoute", callbacks.onClearHistory, destructive = true)
        }
        Text(
            "Version ${ui.version}", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.4f),
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
        )
    }
}
