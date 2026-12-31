package com.pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pulse.app.ui.MainViewModel
import com.pulse.app.ui.components.rememberImportActions
import com.pulse.app.ui.theme.LocalCoverColors
import com.pulse.app.ui.theme.PulseColors

const val ONBOARDING_STEPS = 3

@Composable
fun OnboardingScreen(main: MainViewModel, onDone: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    val importer = rememberImportActions(main)
    LaunchedEffect(Unit) { main.messages.collect { message = it } }
    OnboardingContent(
        step = step, onStep = { step = it }, message = message,
        onScan = importer.scanDevice, onImport = importer.pickFiles, onDone = onDone,
    ) { PcLinkSection(main, onOpenRemote = onDone) }
}

@Composable
fun OnboardingContent(
    step: Int,
    onStep: (Int) -> Unit,
    message: String,
    onScan: () -> Unit,
    onImport: () -> Unit,
    onDone: () -> Unit,
    pcSection: @Composable () -> Unit,
) {
    val colors = LocalCoverColors.current
    val last = step >= ONBOARDING_STEPS - 1
    Surface(Modifier.fillMaxSize(), color = PulseColors.Background) {
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(colors.base.copy(alpha = 0.45f), Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.12f), radius = size.width * 1.1f,
                    ),
                )
            },
        ) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Spacer(Modifier.height(48.dp))
                    when (step) {
                        0 -> {
                            Hero(Icons.Rounded.GraphicEq)
                            Heading("Bienvenue dans Pulse")
                            Body("Ta musique et YouTube, sans publicité et sans compte. Quelques réglages rapides, tout reste modifiable ensuite dans les réglages.")
                        }
                        1 -> {
                            Hero(Icons.Rounded.LibraryMusic)
                            Heading("Ta musique")
                            Body("Si tu as des fichiers audio sur ce téléphone, ajoute-les. Sinon, passe : la recherche YouTube marche sans rien importer.")
                            PrimaryButton("Scanner l'appareil", onScan, Modifier.fillMaxWidth())
                            SecondaryButton("Importer des fichiers", onImport, Modifier.fillMaxWidth())
                            if (message.isNotEmpty()) Body(message)
                        }
                        else -> {
                            Hero(Icons.Rounded.Computer)
                            Heading("Téléphone et PC")
                            Body("Facultatif. Sur le PC, ouvre Pulse puis Réglages → Lier un téléphone. Les deux doivent être sur le même Wi-Fi.")
                            pcSection()
                        }
                    }
                }
                StepDots(step, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 16.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val (label, action) = if (step > 0) "Retour" to { onStep(step - 1) } else "Passer" to onDone
                    Text(
                        label, color = Color.White.copy(alpha = 0.7f), fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = action).padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                    Spacer(Modifier.weight(1f))
                    PrimaryButton(if (last) "Terminer" else "Suivant", { if (last) onDone() else onStep(step + 1) })
                }
            }
        }
    }
}

@Composable
private fun Hero(icon: ImageVector) {
    val colors = LocalCoverColors.current
    Box(
        Modifier.size(84.dp).clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(colors.accent, PulseColors.Coral))),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(44.dp)) }
}

@Composable
private fun StepDots(step: Int, modifier: Modifier = Modifier) {
    val accent = LocalCoverColors.current.accent
    Row(
        modifier.semantics { contentDescription = "Étape ${step + 1} sur $ONBOARDING_STEPS" },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(ONBOARDING_STEPS) { i ->
            Box(
                Modifier.height(8.dp).width(if (i == step) 22.dp else 8.dp).clip(CircleShape)
                    .background(if (i == step) accent else Color.White.copy(alpha = 0.25f)),
            )
        }
    }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalCoverColors.current
    Box(
        modifier.height(50.dp).clip(CircleShape).background(colors.accent).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = colors.onAccent, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
}

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.height(50.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
}

@Composable
private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.headlineLarge, color = Color.White)

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.7f))
