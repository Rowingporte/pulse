package com.pulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pulse.app.core.SourceException
import com.pulse.app.data.lan.Hello
import com.pulse.app.data.lan.PcAddress
import com.pulse.app.data.lan.NsdDiscovery
import com.pulse.app.ui.MainViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings block: link a PC (remote control + sync), see sync status, unlink. */
@Composable
fun PcLinkSection(main: MainViewModel, onOpenRemote: () -> Unit) {
    val pairing by main.pairing.collectAsState()
    val status by main.syncStatus.collectAsState()
    val last by main.lastSync.collectAsState()
    var pairing_open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("PC (réseau local)", style = MaterialTheme.typography.titleMedium)
        val p = pairing
        if (p == null) {
            Text(
                "Lie Pulse Desktop (même Wi-Fi) pour le télécommander et synchroniser likes, playlists et historique. Aucune connexion permanente : la batterie n'est pas sollicitée.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { pairing_open = true }) { Text("💻 Lier un PC") }
        } else {
            val when_ = if (last > 0) SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE).format(Date(last)) else "jamais"
            Text("Lié à ${p.serverName} · dernière synchro : $when_", style = MaterialTheme.typography.bodySmall)
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenRemote) { Text("🎛 Télécommande") }
                OutlinedButton(onClick = main::syncNowUi) { Text("🔄 Synchroniser") }
            }
            TextButton(onClick = main::unpairPc) { Text("Délier ce PC") }
        }
    }
    if (pairing_open) PairDialog(main) { pairing_open = false }
}

private sealed interface Step {
    data object Find : Step
    data class Verify(val host: String, val port: Int, val hello: Hello) : Step
    data class Code(val host: String, val port: Int, val hello: Hello) : Step
}

@Composable
private fun PairDialog(main: MainViewModel, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Find) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<PcAddress>>(emptyList()) }
    var manual by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    fun connect(host: String, port: Int) {
        busy = true; error = null
        scope.launch {
            try { step = Step.Verify(host, port, main.pcHello(host, port)) } catch (e: SourceException) { error = e.message }
            busy = false
        }
    }

    /** mDNS found the PC; it may have announced several networks, so find the one this phone is really on. */
    fun connectFound(pc: PcAddress) {
        busy = true; error = null
        scope.launch {
            val host = main.reachableHost(pc)
            if (host == null) { error = "PC détecté mais injoignable depuis ce téléphone (${pc.candidates.joinToString()}) : même Wi-Fi ? isolation des appareils ?"; busy = false }
            else connect(host, pc.port)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Lier un PC") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (val s = step) {
                    Step.Find -> {
                        Text("Sur le PC : Pulse Desktop → ⚙ Réglages → « Lier un téléphone ». Un code s'affiche.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(enabled = !busy, onClick = {
                            busy = true; error = null
                            scope.launch { found = main.discoverPcs(); if (found.isEmpty()) error = "Aucun PC détecté : saisis son adresse ci-dessous"; busy = false }
                        }) { Text("🔍 Chercher sur le réseau") }
                        found.forEach { pc -> OutlinedButton(onClick = { connectFound(pc) }) { Text(pc.name.ifEmpty { pc.host }) } }
                        OutlinedTextField(
                            value = manual, onValueChange = { manual = it.trim() }, singleLine = true,
                            label = { Text("Adresse du PC (ex. 192.168.1.20:38777)") }, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedButton(enabled = manual.isNotEmpty() && !busy, onClick = {
                            val host = manual.substringBefore(':'); val port = manual.substringAfter(':', "38777").toIntOrNull() ?: 38777
                            connect(host, port)
                        }) { Text("Se connecter") }
                    }
                    is Step.Verify -> {
                        Text("Vérifie que cette empreinte est identique à celle affichée sur le PC :")
                        Text(s.hello.shortFp, style = MaterialTheme.typography.headlineMedium)
                        Text("PC : ${s.hello.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    is Step.Code -> {
                        Text("Saisis le code à 6 chiffres affiché sur le PC.")
                        OutlinedTextField(
                            value = code, onValueChange = { code = it.filter(Char::isDigit).take(6) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), label = { Text("Code") },
                        )
                    }
                }
                if (busy) CircularProgressIndicator(Modifier.padding(4.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            when (val s = step) {
                is Step.Verify -> TextButton(onClick = { step = Step.Code(s.host, s.port, s.hello) }) { Text("C'est la même") }
                is Step.Code -> TextButton(enabled = code.length == 6 && !busy, onClick = {
                    busy = true; error = null
                    scope.launch {
                        val err = main.pairPc(s.host, s.port, s.hello.fingerprint, code)
                        busy = false
                        if (err == null) onDismiss() else error = err
                    }
                }) { Text("Lier") }
                Step.Find -> {}
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}
