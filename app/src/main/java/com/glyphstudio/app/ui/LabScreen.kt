package com.glyphstudio.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.core.content.ContextCompat
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.data.PhysicsMode
import com.glyphstudio.app.data.VisualizerMode
import com.glyphstudio.app.ui.components.FrostedCard
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.SectionHeader
import com.glyphstudio.app.ui.components.StudioActionButton
import com.glyphstudio.app.ui.components.StudioChip
import com.glyphstudio.app.ui.theme.ConnectedGreen
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SurfaceElevated
import com.glyphstudio.app.ui.theme.TextMuted
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabScreen(app: GlyphStudioApp) {
    val context = LocalContext.current
    var selectedSection by remember { mutableIntStateOf(0) } // 0 = Physics, 1 = Audio

    val liveFrame by app.glyphController.frame.collectAsState()
    val masterBrightness by app.glyphController.masterBrightness.collectAsState()

    // Physics state
    val physicsRunning by app.physicsEngine.isRunning.collectAsState()
    val physicsMode by app.physicsEngine.mode.collectAsState()
    val tiltX by app.physicsEngine.tiltX.collectAsState()
    val tiltY by app.physicsEngine.tiltY.collectAsState()

    // Audio state
    val audioRunning by app.audioVisualizerEngine.isRunning.collectAsState()
    val audioMode by app.audioVisualizerEngine.mode.collectAsState()
    val bass by app.audioVisualizerEngine.bassEnergy.collectAsState()
    val mid by app.audioVisualizerEngine.midEnergy.collectAsState()
    val treble by app.audioVisualizerEngine.trebleEnergy.collectAsState()
    val audioStatus by app.audioVisualizerEngine.statusMessage.collectAsState()

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            app.stopActiveGenerators(clearHardware = false)
            app.audioVisualizerEngine.start(audioMode)
        }
    }

    // Cleanly unregister sensors and stop microphone capture when leaving Lab tab.
    DisposableEffect(Unit) {
        onDispose {
            app.physicsEngine.stop(clearHardware = false)
            app.audioVisualizerEngine.stop(clearHardware = false)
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
            Column {
                Text(text = "PHYSICS & AUDIO LAB", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "SENSOR SIMULATIONS & ON-DEVICE VISUALIZER",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
        }

        // Section Switcher
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StudioChip(
                    label = "Physics Lab",
                    selected = selectedSection == 0,
                    onClick = {
                        selectedSection = 0
                        app.audioVisualizerEngine.stop(clearHardware = false)
                    },
                    modifier = Modifier.weight(1f)
                )
                StudioChip(
                    label = "Audio Visualizer",
                    selected = selectedSection == 1,
                    onClick = {
                        selectedSection = 1
                        app.physicsEngine.stop(clearHardware = false)
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Live Ring Preview
        item {
            FrostedCard(padding = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (selectedSection == 0) {
                            if (physicsRunning) "SIMULATING: ${physicsMode.label.uppercase()}" else "PHYSICS IDLE"
                        } else {
                            if (audioRunning) "MIC LIVE: ${audioMode.label.uppercase()}" else "VISUALIZER IDLE"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (physicsRunning || audioRunning) NothingRed else TextSecondary
                    )
                    if (selectedSection == 0) {
                        Text(
                            text = "G(${"%.2f".format(tiltX)}, ${"%.2f".format(tiltY)})",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextPrimary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphRingCanvas(
                        frame = liveFrame,
                        masterBrightness = masterBrightness,
                        showCameraModule = true,
                        showArcGuides = true,
                        tiltIndicator = if (selectedSection == 0) tiltX to tiltY else null
                    )
                }
            }
        }

        if (selectedSection == 0) {
            // PHYSICS LAB CONTROLS
            item {
                FrostedCard(padding = 14.dp) {
                    SectionHeader(
                        title = "Simulation Modes",
                        trailing = if (app.physicsEngine.hasHardwareSensor) "SENSOR OK" else "VIRTUAL TILT"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PhysicsMode.entries.forEach { mode ->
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
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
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
                                app.stopActiveGenerators(clearHardware = false)
                                app.physicsEngine.start(physicsMode)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Virtual Tilt Pad for desk/emulator previewing
            item {
                FrostedCard(padding = 14.dp) {
                    SectionHeader(title = "Manual Tilt Pad", trailing = "DRAG TO TILT")
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(VoidBlack)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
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
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(NothingRed)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "DRAG HERE TO STEER GRAVITY",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                        }
                    }
                }
            }
        } else {
            // AUDIO VISUALIZER CONTROLS
            item {
                FrostedCard(padding = 14.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = ConnectedGreen,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = audioStatus ?: "100% on-device mic analysis • never recorded or uploaded",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = TextSecondary
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    SectionHeader(title = "Frequency Bands", trailing = "C / A / B")
                    Spacer(modifier = Modifier.height(8.dp))
                    EnergyBar("BASS → ARC C", bass)
                    Spacer(modifier = Modifier.height(6.dp))
                    EnergyBar("MID  → ARC A", mid)
                    Spacer(modifier = Modifier.height(6.dp))
                    EnergyBar("HIGH → STRIP B", treble)

                    Spacer(modifier = Modifier.height(14.dp))
                    SectionHeader(title = "Visualizer Modes")
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VisualizerMode.entries.forEach { mode ->
                            StudioChip(
                                label = mode.label,
                                selected = audioMode == mode,
                                accentColor = if (audioRunning && audioMode == mode) NothingRed else GlyphWhite,
                                selectedTextColor = if (audioRunning && audioMode == mode) GlyphWhite else VoidBlack,
                                onClick = { app.audioVisualizerEngine.setMode(mode) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = audioMode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    StudioActionButton(
                        label = when {
                            audioRunning -> "Stop Visualizer"
                            !hasMicPermission -> "Grant Mic & Start"
                            else -> "Start Mic Visualizer"
                        },
                        primary = !audioRunning,
                        danger = audioRunning,
                        onClick = {
                            if (audioRunning) {
                                app.audioVisualizerEngine.stop(clearHardware = true)
                            } else if (!hasMicPermission) {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                app.stopActiveGenerators(clearHardware = false)
                                app.audioVisualizerEngine.start(audioMode)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun EnergyBar(label: String, value: Float) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Text(
                text = "${(value * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = TextPrimary
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(VoidBlack)
                .border(1.dp, HairlineBorder, RoundedCornerShape(4.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(value.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(if (value > 0.72f) NothingRed else GlyphWhite)
            )
        }
    }
}
