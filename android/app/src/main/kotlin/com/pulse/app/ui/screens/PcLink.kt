package com.pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pulse.app.core.SourceException
import com.pulse.app.data.lan.Hello
import com.pulse.app.data.lan.PcAddress
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.screens.settings.ActionRow
import com.pulse.app.ui.screens.settings.GroupDivider
import com.pulse.app.ui.screens.settings.InfoBlock
import com.pulse.app.ui.theme.LocalCoverColors
import com.pulse.app.ui.theme.PulseColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Immutable
data class PcLinkUi(val serverName: String? = null, val lastSync: Long = 0, val status: String = "") {
    val paired get() = serverName != null
}

@Immutable
class PcLinkCallbacks(
    val onLink: () -> Unit = {},
    val onOpenRemote: () -> Unit = {},
    val onSync: () -> Unit = {},
    val onUnpair: () -> Unit = {},
)

@Stable
interface PcPairing {
    suspend fun discover(): List<PcAddress>
    suspend fun reachableHost(pc: PcAddress): String?
    suspend fun hello(host: String, port: Int): Hello
    suspend fun pair(host: String, port: Int, fingerprint: String, code: String): String?
}

private class MainPcPairing(private val main: MainViewModel) : PcPairing {
    override suspend fun discover() = main.discoverPcs()
    override suspend fun reachableHost(pc: PcAddress) = main.reachableHost(pc)
    override suspend fun hello(host: String, port: Int) = main.pcHello(host, port)
    override suspend fun pair(host: String, port: Int, fingerprint: String, code: String) = main.pairPc(host, port, fingerprint, code)
}

@Composable
fun rememberPcLinkUi(main: MainViewModel): PcLinkUi {
    val pairing by main.pairing.collectAsStateWithLifecycle()
    val status by main.syncStatus.collectAsStateWithLifecycle()
    val last by main.lastSync.collectAsStateWithLifecycle()
    return PcLinkUi(pairing?.serverName, last, status)
}

@Composable
fun rememberPcPairing(main: MainViewModel): PcPairing = remember(main) { MainPcPairing(main) }

@Composable
fun PcLinkSection(main: MainViewModel, onOpenRemote: () -> Unit) {
    var pairingOpen by remember { mutableStateOf(false) }
    val ui = rememberPcLinkUi(main)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(com.pulse.app.ui.screens.settings.GroupBackground)) {
        PcLinkContent(ui, PcLinkCallbacks(onLink = { pairingOpen = true }, onOpenRemote = onOpenRemote, onSync = main::syncNowUi, onUnpair = main::unpairPc))
    }
    if (pairingOpen) PairDialog(rememberPcPairing(main)) { pairingOpen = false }
}

@Composable
fun ColumnScope.PcLinkContent(ui: PcLinkUi, callbacks: PcLinkCallbacks) {
    if (!ui.paired) {
        InfoBlock(
            "PC (réseau local)",
            "Lie Pulse Desktop (même Wi-Fi) pour le télécommander et synchroniser likes, playlists et historique. Aucune connexion permanente : la batterie n'est pas sollicitée.",
        )
        GroupDivider()
        ActionRow("💻 Lier un PC", callbacks.onLink, accent = true, chevron = true)
    } else {
        val whenText = if (ui.lastSync > 0) SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE).format(Date(ui.lastSync)) else "jamais"
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                Icons.Rounded.Computer, null, tint = Color.White,
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(LocalCoverColors.current.accent.copy(alpha = 0.35f)).padding(8.dp),
            )
            Column(Modifier.weight(1f)) {
                Text("Lié à ${ui.serverName} · dernière synchro : $whenText", color = Color.White, fontSize = 15.sp)
                if (ui.status.isNotEmpty()) Text(ui.status, color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.bodySmall)
            }
        }
        GroupDivider()
        ActionRow("🎛 Télécommande", callbacks.onOpenRemote, chevron = true)
        GroupDivider()
        ActionRow("🔄 Synchroniser", callbacks.onSync)
        GroupDivider()
        ActionRow("Délier ce PC", callbacks.onUnpair, destructive = true)
    }
}

private sealed interface Step {
    data object Find : Step
    data class Verify(val host: String, val port: Int, val hello: Hello) : Step
    data class Code(val host: String, val port: Int, val hello: Hello) : Step
}

@Composable
fun PairDialog(pairing: PcPairing, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) { PairPanel(pairing, onDismiss) }
    }
}

@Composable
fun PairPanel(pairing: PcPairing, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Find) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<PcAddress>>(emptyList()) }
    var manual by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val accent = LocalCoverColors.current.accent
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = accent, focusedLabelColor = accent, cursorColor = accent,
        unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
    )

    fun connect(host: String, port: Int) {
        busy = true; error = null
        scope.launch {
            try { step = Step.Verify(host, port, pairing.hello(host, port)) } catch (e: SourceException) { error = e.message }
            busy = false
        }
    }

    fun connectFound(pc: PcAddress) {
        busy = true; error = null
        scope.launch {
            val host = pairing.reachableHost(pc)
            if (host == null) {
                error = "PC détecté mais injoignable depuis ce téléphone (${pc.candidates.joinToString()}) : même Wi-Fi ? isolation des appareils ?"
                busy = false
            } else connect(host, pc.port)
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(PulseColors.SurfaceHigh)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Lier un PC", style = MaterialTheme.typography.headlineMedium, color = Color.White, modifier = Modifier.padding(bottom = 6.dp))
        when (val s = step) {
            Step.Find -> {
                Text("Sur le PC : Pulse Desktop → ⚙ Réglages → « Lier un téléphone ». Un code s'affiche.", style = MaterialTheme.typography.bodyMedium)
                DialogAction("🔍 Chercher sur le réseau", enabled = !busy) {
                    busy = true; error = null
                    scope.launch {
                        found = pairing.discover()
                        if (found.isEmpty()) error = "Aucun PC détecté : saisis son adresse ci-dessous"
                        busy = false
                    }
                }
                found.forEach { pc -> DialogAction("💻 " + pc.name.ifEmpty { pc.host }, enabled = !busy) { connectFound(pc) } }
                OutlinedTextField(
                    value = manual, onValueChange = { manual = it.trim() }, singleLine = true, colors = fieldColors,
                    label = { Text("Adresse du PC (ex. 192.168.1.20:38777)") }, modifier = Modifier.fillMaxWidth(),
                )
                DialogAction("Se connecter", enabled = manual.isNotEmpty() && !busy) {
                    val host = manual.substringBefore(':')
                    val port = manual.substringAfter(':', "38777").toIntOrNull() ?: 38777
                    connect(host, port)
                }
            }
            is Step.Verify -> {
                Text("Vérifie que cette empreinte est identique à celle affichée sur le PC :")
                Text(s.hello.shortFp, style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, color = Color.White)
                Text("PC : ${s.hello.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is Step.Code -> {
                Text("Saisis le code à 6 chiffres affiché sur le PC.")
                OutlinedTextField(
                    value = code, onValueChange = { code = it.filter(Char::isDigit).take(6) }, singleLine = true, colors = fieldColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), label = { Text("Code") },
                )
            }
        }
        if (busy) CircularProgressIndicator(Modifier.padding(4.dp).size(28.dp), color = accent, strokeWidth = 3.dp)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onDismiss) { Text("Annuler", color = Color.White) }
            when (val s = step) {
                is Step.Verify -> TextButton(onClick = { step = Step.Code(s.host, s.port, s.hello) }) { Text("C'est la même", color = accent) }
                is Step.Code -> TextButton(enabled = code.length == 6 && !busy, onClick = {
                    busy = true; error = null
                    scope.launch {
                        val err = pairing.pair(s.host, s.port, s.hello.fingerprint, code)
                        busy = false
                        if (err == null) onDismiss() else error = err
                    }
                }) { Text("Lier", color = if (code.length == 6 && !busy) accent else Color.White.copy(alpha = 0.4f)) }
                Step.Find -> {}
            }
        }
    }
}

@Composable
private fun DialogAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text,
        color = if (enabled) Color.White else Color.White.copy(alpha = 0.4f),
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    )
}
