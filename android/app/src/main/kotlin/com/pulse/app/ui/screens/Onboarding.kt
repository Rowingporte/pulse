package com.pulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.rememberImportActions
import com.pulse.app.ui.theme.Palettes
import com.pulse.app.ui.theme.PulseColors

private const val STEPS = 4

@Composable
fun OnboardingScreen(main: MainViewModel, onDone: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    val themeKey by main.theme.collectAsState()
    val importer = rememberImportActions(main)
    LaunchedEffect(Unit) { main.messages.collect { message = it } }

    Surface(Modifier.fillMaxSize(), color = PulseColors.Background) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding().padding(24.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Spacer(Modifier.padding(top = 32.dp))
                when (step) {
                    0 -> {
                        Heading("Bienvenue dans Pulse")
                        Body("Ta musique et YouTube, sans publicité et sans compte. Quelques réglages rapides, tout reste modifiable ensuite dans les réglages.")
                    }
                    1 -> {
                        Heading("Choisis ton thème")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Palettes.forEach { p ->
                                FilterChip(selected = themeKey == p.key, onClick = { main.setTheme(p.key) }, label = { Text(p.label) })
                            }
                        }
                    }
                    2 -> {
                        Heading("Ta musique")
                        Body("Si tu as des fichiers audio sur ce téléphone, ajoute-les. Sinon, passe : la recherche YouTube marche sans rien importer.")
                        Button(onClick = importer.scanDevice) { Text("Scanner l'appareil") }
                        OutlinedButton(onClick = importer.pickFiles) { Text("Importer des fichiers") }
                        Body(message)
                    }
                    else -> {
                        Heading("Téléphone et PC")
                        Body("Facultatif. Sur le PC, ouvre Pulse puis Réglages → Lier un téléphone. Les deux doivent être sur le même Wi-Fi.")
                        PcLinkSection(main, onOpenRemote = onDone)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step > 0) TextButton(onClick = { step-- }) { Text("Retour") } else TextButton(onClick = onDone) { Text("Passer") }
                Spacer(Modifier.weight(1f))
                Button(onClick = { if (step < STEPS - 1) step++ else onDone() }) { Text(if (step < STEPS - 1) "Suivant" else "Terminer") }
            }
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.headlineLarge)

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
