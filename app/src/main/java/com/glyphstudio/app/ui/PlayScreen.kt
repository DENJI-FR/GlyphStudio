package com.glyphstudio.app.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.data.PhysicsMode
import com.glyphstudio.app.engine.ReactionPhase
import com.glyphstudio.app.ui.components.FrostedCard
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.ResetConfirmDialog
import com.glyphstudio.app.ui.components.ResetSettingsButton
import com.glyphstudio.app.ui.components.SectionHeader
import com.glyphstudio.app.ui.components.StudioActionButton
import com.glyphstudio.app.ui.components.StudioChip
import com.glyphstudio.app.ui.components.StudioSlider
import com.glyphstudio.app.ui.theme.ConnectedGreen
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SurfaceElevated
import com.glyphstudio.app.ui.theme.TextMuted
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Fun Extras (`Play` tab):
 * 1. Reaction Speed Game (Arc C countdown → full 36-LED white flash → ms timing + saved personal best)
 * 2. Physics Lab (Accelerometer: Gravity Roll & Fluid Slosh via shared PhysicsEngine)
 * 3. Morse Code Beacon (text → 36-LED Morse transmission with adjustable WPM)
 * 4. Visual BPM Metronome (40–220 BPM, Tap Tempo, downbeat on Strip B, sub-beats on Arcs C & A)
 */
@Composable
fun PlayScreen(app: GlyphStudioApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var section by remember { mutableIntStateOf(0) } // 0=Reaction, 1=Physics, 2=Morse, 3=Metronome
    var showResetDialog by remember { mutableStateOf(false) }

    val liveFrame by app.glyphController.frame.collectAsState()
    val masterBrightness by app.glyphController.masterBrightness.collectAsState()

    // Reaction state
    val reactionPhase by app.playEngine.reactionPhase.collectAsState()
    val lastReactionMs by app.playEngine.lastReactionMs.collectAsState()
    val bestReactionMs by app.animationStore.reactionBestMsFlow.collectAsState(initial = null)
    var isNewRecord by remember { mutableStateOf(false) }

    // Physics state (reuses existing PhysicsEngine)
    val physicsRunning by app.physicsEngine.isRunning.collectAsState()
    val physicsMode by app.physicsEngine.mode.collectAsState()
    val tiltX by app.physicsEngine.tiltX.collectAsState()
    val tiltY by app.physicsEngine.tiltY.collectAsState()

    // Morse state
    var morseText by remember { mutableStateOf("HELLO 3A") }
    val morseRunning by app.playEngine.morseRunning.collectAsState()
    val morseWpm by app.playEngine.morseWpm.collectAsState()
    val morseLoop by app.playEngine.morseLoop.collectAsState()
    val morseChar by app.playEngine.morseActiveChar.collectAsState()
    val morsePattern by app.playEngine.morseActivePattern.collectAsState()

    // Metronome state
    val metroRunning by app.playEngine.metronomeRunning.collectAsState()
    val bpm by app.playEngine.bpm.collectAsState()
    val beatsPerBar by app.playEngine.beatsPerBar.collectAsState()
    val currentBeat by app.playEngine.currentBeat.collectAsState()

    // Cleanly unregister sensors and stop play loops when leaving the Play tab.
    DisposableEffect(Unit) {
        onDispose {
            app.physicsEngine.stop(clearHardware = false)
            app.playEngine.stopAll(clearHardware = false)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "PLAY", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = "GAMES, PHYSICS, MORSE & METRONOME",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                ResetSettingsButton(
                    compact = true,
                    onClick = { showResetDialog = true }
                )
            }
        }

        // Sub-mode switcher
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("React", "Physics", "Morse", "BPM").forEachIndexed { idx, label ->
                    StudioChip(
                        label = label,
                        selected = section == idx,
                        onClick = {
                            section = idx
                            app.physicsEngine.stop(clearHardware = false)
                            app.playEngine.stopAll(clearHardware = false)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Shared live ring preview
        item {
            FrostedCard(padding = 14.dp) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 34.dp),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphRingCanvas(
                        frame = liveFrame,
                        masterBrightness = masterBrightness,
                        showCameraModule = true,
                        showArcGuides = true,
                        tiltIndicator = if (section == 1) tiltX to tiltY else null
                    )
                }
            }
        }

        when (section) {
            0 -> {
                // REACTION SPEED GAME
                item {
                    val activeColor = when (reactionPhase) {
                        ReactionPhase.FLASH -> GlyphWhite
                        ReactionPhase.TOO_EARLY -> NothingRed
                        else -> SurfaceElevated
                    }
                    val borderColor = when (reactionPhase) {
                        ReactionPhase.FLASH -> GlyphWhite
                        ReactionPhase.TOO_EARLY -> NothingRed
                        ReactionPhase.WAITING -> NothingRed.copy(alpha = 0.6f)
                        else -> HairlineBorder
                    }
                    FrostedCard(padding = 16.dp, borderColor = borderColor) {
                        SectionHeader(
                            title = "Reaction Speed",
                            trailing = bestReactionMs?.let { "BEST ${it} MS" } ?: "NO RECORD",
                            accentRed = reactionPhase == ReactionPhase.WAITING || reactionPhase == ReactionPhase.TOO_EARLY
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(150.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(activeColor)
                                .border(1.dp, borderColor, RoundedCornerShape(18.dp))
                                .clickable {
                                    when (reactionPhase) {
                                        ReactionPhase.IDLE, ReactionPhase.TOO_EARLY, ReactionPhase.RESULT -> {
                                            isNewRecord = false
                                            app.stopActiveGenerators(clearHardware = false)
                                            app.playEngine.startReactionGame()
                                        }

                                        ReactionPhase.COUNTDOWN, ReactionPhase.WAITING, ReactionPhase.FLASH -> {
                                            val ms = app.playEngine.onReactionTap()
                                            if (ms != null) {
                                                scope.launch {
                                                    isNewRecord = app.animationStore.updateReactionBestMs(ms)
                                                }
                                            }
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = when (reactionPhase) {
                                        ReactionPhase.IDLE -> "TAP TO START"
                                        ReactionPhase.COUNTDOWN -> "WATCH ARC C…"
                                        ReactionPhase.WAITING -> "WAIT FOR FLASH…"
                                        ReactionPhase.FLASH -> "TAP NOW!"
                                        ReactionPhase.TOO_EARLY -> "TOO EARLY!"
                                        ReactionPhase.RESULT -> "${lastReactionMs ?: 0} MS"
                                    },
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = when (reactionPhase) {
                                        ReactionPhase.FLASH -> VoidBlack
                                        ReactionPhase.TOO_EARLY -> GlyphWhite
                                        else -> TextPrimary
                                    }
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = when (reactionPhase) {
                                        ReactionPhase.RESULT -> if (isNewRecord) "NEW PERSONAL BEST • TAP TO RETRY" else "TAP TO PLAY AGAIN"
                                        ReactionPhase.TOO_EARLY -> "TAP TO RETRY"
                                        ReactionPhase.IDLE -> "Arc C counts down → 36-LED white flash"
                                        else -> "Keep eyes on the back Glyph or screen"
                                    },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = when (reactionPhase) {
                                        ReactionPhase.FLASH -> VoidBlack.copy(alpha = 0.7f)
                                        ReactionPhase.RESULT -> if (isNewRecord) ConnectedGreen else TextSecondary
                                        ReactionPhase.TOO_EARLY -> GlyphWhite.copy(alpha = 0.85f)
                                        else -> TextMuted
                                    }
                                )
                            }
                        }
                    }
                }
            }

            1 -> {
                // PHYSICS LAB (Gravity Roll & Fluid Slosh)
                item {
                    FrostedCard(padding = 14.dp) {
                        SectionHeader(
                            title = "Physics Lab",
                            trailing = if (app.physicsEngine.hasHardwareSensor) "ACCELEROMETER" else "VIRTUAL TILT"
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(PhysicsMode.GRAVITY_ROLL, PhysicsMode.FLUID_SLOSH).forEach { mode ->
                                StudioChip(
                                    label = mode.label,
                                    selected = physicsMode == mode,
                                    accentColor = if (physicsRunning && physicsMode == mode) NothingRed else GlyphWhite,
                                    selectedTextColor = if (physicsRunning && physicsMode == mode) GlyphWhite else VoidBlack,
                                    onClick = {
                                        app.physicsEngine.setMode(mode)
                                        if (!physicsRunning) {
                                            app.stopActiveGenerators(clearHardware = false)
                                            app.physicsEngine.start(mode)
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = physicsMode.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        StudioActionButton(
                            label = if (physicsRunning) "Stop Physics" else "Start ${physicsMode.label}",
                            primary = !physicsRunning,
                            danger = physicsRunning,
                            onClick = {
                                if (physicsRunning) {
                                    app.physicsEngine.stop(clearHardware = true)
                                } else {
                                    val target = if (physicsMode == PhysicsMode.FLUID_SLOSH) {
                                        PhysicsMode.FLUID_SLOSH
                                    } else {
                                        PhysicsMode.GRAVITY_ROLL
                                    }
                                    app.stopActiveGenerators(clearHardware = false)
                                    app.physicsEngine.start(target)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                item {
                    FrostedCard(padding = 14.dp) {
                        SectionHeader(title = "Tilt Pad", trailing = "G(${"%.2f".format(tiltX)}, ${"%.2f".format(tiltY)})")
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(104.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(VoidBlack)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
                                .pointerInput(Unit) {
                                    detectDragGestures { change, _ ->
                                        val cx = size.width * 0.5f
                                        val cy = size.height * 0.5f
                                        val dx = ((change.position.x - cx) / cx).coerceIn(-1f, 1f)
                                        val dy = ((change.position.y - cy) / cy).coerceIn(-1f, 1f)
                                        app.physicsEngine.nudgeTilt(dx, dy)
                                        change.consume()
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(NothingRed)
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "TILT PHONE OR DRAG HERE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted
                                )
                            }
                        }
                    }
                }
            }

            2 -> {
                // MORSE CODE BEACON
                item {
                    val encoded = remember(morseText) { app.playEngine.encodeMorsePreview(morseText) }
                    FrostedCard(padding = 14.dp) {
                        SectionHeader(
                            title = "Morse Code Beacon",
                            trailing = if (morseRunning) "TX $morseChar $morsePattern" else "$morseWpm WPM",
                            accentRed = morseRunning
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = morseText,
                            onValueChange = { if (it.length <= 64) morseText = it },
                            label = { Text("Message to transmit") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GlyphWhite,
                                unfocusedBorderColor = HairlineBorder,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(VoidBlack)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                                .padding(10.dp)
                        ) {
                            Text(
                                text = encoded.ifBlank { "Type letters or digits (A–Z, 0–9)" },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = if (morseRunning) NothingRed else TextSecondary
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("SPEED (WPM)", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            Text("$morseWpm WPM", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
                        }
                        StudioSlider(
                            value = morseWpm.toFloat(),
                            valueRange = 5f..35f,
                            onValueChange = { app.playEngine.setMorseWpm(it.roundToInt()) }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StudioChip(
                                label = "Loop",
                                selected = morseLoop,
                                onClick = { app.playEngine.setMorseLoop(!morseLoop) }
                            )
                            StudioActionButton(
                                label = if (morseRunning) "Stop Beacon" else "Transmit Morse",
                                primary = !morseRunning,
                                danger = morseRunning,
                                enabled = morseText.isNotBlank() || morseRunning,
                                onClick = {
                                    if (morseRunning) {
                                        app.playEngine.stopMorse(clearHardware = true)
                                    } else {
                                        app.stopActiveGenerators(clearHardware = false)
                                        app.playEngine.startMorse(morseText)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            3 -> {
                // VISUAL BPM METRONOME
                item {
                    FrostedCard(padding = 14.dp) {
                        SectionHeader(
                            title = "Visual Metronome",
                            trailing = if (metroRunning) "LIVE • $beatsPerBar/4" else "STRIP B = DOWNBEAT",
                            accentRed = metroRunning
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$bpm BPM",
                                style = MaterialTheme.typography.displaySmall,
                                color = if (metroRunning && currentBeat == 1) NothingRed else TextPrimary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (b in 1..beatsPerBar) {
                                    val lit = metroRunning && currentBeat == b
                                    Box(
                                        modifier = Modifier
                                            .size(if (b == 1) 14.dp else 10.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when {
                                                    lit && b == 1 -> NothingRed
                                                    lit -> GlyphWhite
                                                    else -> SurfaceElevated
                                                }
                                            )
                                            .border(1.dp, HairlineBorder, CircleShape)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        StudioSlider(
                            value = bpm.toFloat(),
                            valueRange = 40f..220f,
                            onValueChange = { app.playEngine.setBpm(it.roundToInt()) }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StudioActionButton(
                                label = "−5",
                                onClick = { app.playEngine.setBpm(bpm - 5) },
                                modifier = Modifier.weight(0.7f)
                            )
                            StudioActionButton(
                                label = "Tap Tempo",
                                onClick = { app.playEngine.tapTempo() },
                                modifier = Modifier.weight(1.4f)
                            )
                            StudioActionButton(
                                label = "+5",
                                onClick = { app.playEngine.setBpm(bpm + 5) },
                                modifier = Modifier.weight(0.7f)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(2, 3, 4, 6).forEach { sig ->
                                StudioChip(
                                    label = "$sig/4",
                                    selected = beatsPerBar == sig,
                                    onClick = { app.playEngine.setBeatsPerBar(sig) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        StudioActionButton(
                            label = if (metroRunning) "Stop Metronome" else "Start Metronome",
                            primary = !metroRunning,
                            danger = metroRunning,
                            onClick = {
                                if (metroRunning) {
                                    app.playEngine.stopMetronome(clearHardware = true)
                                } else {
                                    app.stopActiveGenerators(clearHardware = false)
                                    app.playEngine.startMetronome()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    if (showResetDialog) {
        ResetConfirmDialog(
            tabName = "Play",
            summary = "Stops all Play loops, clears Reaction Speed personal best, resets Physics to Gravity Roll, Morse to \"HELLO 3A\" (14 WPM, Loop OFF), and Metronome to 120 BPM (4/4).",
            onConfirm = {
                isNewRecord = false
                morseText = "HELLO 3A"
                app.playEngine.resetToDefaults()
                app.physicsEngine.resetToDefaults()
                scope.launch {
                    app.animationStore.clearReactionBestMs()
                }
                showResetDialog = false
                Toast.makeText(context, "Play reset to original settings", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showResetDialog = false }
        )
    }
}
