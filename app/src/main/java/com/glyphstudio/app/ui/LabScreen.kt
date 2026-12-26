package com.glyphstudio.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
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
import com.glyphstudio.app.data.VisualizerSource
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
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabScreen(app: GlyphStudioApp) {
    val context = LocalContext.current
    var selectedSection by remember { mutableIntStateOf(0) } // 0 = Pro Visualizer, 1 = Physics Lab

    val liveFrame by app.glyphController.frame.collectAsState()
    val masterBrightness by app.glyphController.masterBrightness.collectAsState()

    // Pro FFT Visualizer state
    val audioRunning by app.audioVisualizerEngine.isRunning.collectAsState()
    val audioMode by app.audioVisualizerEngine.mode.collectAsState()
    val sourcePref by app.audioVisualizerEngine.sourcePreference.collectAsState()
    val activeSource by app.audioVisualizerEngine.activeSourceLabel.collectAsState()
    val sensitivity by app.audioVisualizerEngine.sensitivity.collectAsState()
    val decaySmoothness by app.audioVisualizerEngine.decaySmoothness.collectAsState()
    val maxBrightness by app.audioVisualizerEngine.maxBrightness.collectAsState()
    val subBass by app.audioVisualizerEngine.subBassEnergy.collectAsState()
    val bass by app.audioVisualizerEngine.bassEnergy.collectAsState()
    val mid by app.audioVisualizerEngine.midEnergy.collectAsState()
    val treble by app.audioVisualizerEngine.trebleEnergy.collectAsState()
    val subPeak by app.audioVisualizerEngine.subBassPeak.collectAsState()
    val bassPeak by app.audioVisualizerEngine.bassPeak.collectAsState()
    val midPeak by app.audioVisualizerEngine.midPeak.collectAsState()
    val treblePeak by app.audioVisualizerEngine.treblePeak.collectAsState()
    val beatDrop by app.audioVisualizerEngine.beatDropFlash.collectAsState()
    val audioStatus by app.audioVisualizerEngine.statusMessage.collectAsState()

    // Physics state
    val physicsRunning by app.physicsEngine.isRunning.collectAsState()
    val physicsMode by app.physicsEngine.mode.collectAsState()
    val tiltX by app.physicsEngine.tiltX.collectAsState()
    val tiltY by app.physicsEngine.tiltY.collectAsState()

    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    var showResetDialog by remember { mutableStateOf(false) }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasAudioPermission = granted
        if (granted) {
            app.stopActiveGenerators(clearHardware = false)
            app.audioVisualizerEngine.start(audioMode)
        }
    }

    // Cleanly unregister sensors and stop audio capture when leaving Lab tab (unless launched via QS Tile).
    DisposableEffect(Unit) {
        onDispose {
            app.physicsEngine.stop(clearHardware = false)
            if (!app.isQuickTileActive()) {
                app.audioVisualizerEngine.stop(clearHardware = false)
            }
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
                    Text(text = "PRO LAB", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = "4-BAND FFT VISUALIZER & PHYSICS",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selectedSection == 0 && audioRunning) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(SurfaceElevated)
                                .border(
                                    1.dp,
                                    if (beatDrop > 0.35f) NothingRed else HairlineBorder,
                                    RoundedCornerShape(50)
                                )
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (beatDrop > 0.35f) NothingRed else ConnectedGreen)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (beatDrop > 0.35f) "DROP" else activeSource,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                color = if (beatDrop > 0.35f) NothingRed else TextPrimary
                            )
                        }
                    }
                    ResetSettingsButton(
                        compact = true,
                        onClick = { showResetDialog = true }
                    )
                }
            }
        }

        // Section Switcher
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StudioChip(
                    label = "Pro Visualizer",
                    selected = selectedSection == 0,
                    onClick = {
                        selectedSection = 0
                        app.physicsEngine.stop(clearHardware = false)
                    },
                    modifier = Modifier.weight(1f)
                )
                StudioChip(
                    label = "Physics Lab",
                    selected = selectedSection == 1,
                    onClick = {
                        selectedSection = 1
                        app.audioVisualizerEngine.stop(clearHardware = false)
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Live Ring Preview
        item {
            FrostedCard(
                padding = 14.dp,
                borderColor = if (selectedSection == 0 && beatDrop > 0.4f) {
                    NothingRed.copy(alpha = 0.8f)
                } else {
                    HairlineBorder
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (selectedSection == 0) {
                            if (audioRunning) "LIVE ($activeSource): ${audioMode.label.uppercase()}" else "VISUALIZER IDLE"
                        } else {
                            if (physicsRunning) "SIMULATING: ${physicsMode.label.uppercase()}" else "PHYSICS IDLE"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (physicsRunning || audioRunning) NothingRed else TextSecondary
                    )
                    if (selectedSection == 1) {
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
                        tiltIndicator = if (selectedSection == 1) tiltX to tiltY else null
                    )
                }
            }
        }

        if (selectedSection == 0) {
            // PRO FFT VISUALIZER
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
                            text = audioStatus ?: "Visualizer session 0 + auto mic fallback • 100% on-device",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = TextSecondary
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    SectionHeader(title = "Input Source", trailing = activeSource)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VisualizerSource.entries.forEach { src ->
                            StudioChip(
                                label = src.label,
                                selected = sourcePref == src,
                                onClick = { app.audioVisualizerEngine.setSourcePreference(src) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    SectionHeader(title = "4-Band Windowed FFT", trailing = "ADAPTIVE AGC")
                    Spacer(modifier = Modifier.height(8.dp))
                    PeakEnergyBar("SUB  20–90 Hz", subBass, subPeak)
                    Spacer(modifier = Modifier.height(6.dp))
                    PeakEnergyBar("BASS 90–250 Hz", bass, bassPeak)
                    Spacer(modifier = Modifier.height(6.dp))
                    PeakEnergyBar("MIDS 250–2.5 kHz", mid, midPeak)
                    Spacer(modifier = Modifier.height(6.dp))
                    PeakEnergyBar("HIGH 2.5–12 kHz", treble, treblePeak)

                    Spacer(modifier = Modifier.height(14.dp))
                    SectionHeader(title = "Modes")
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VisualizerMode.entries.forEach { mode ->
                            StudioChip(
                                label = mode.label,
                                selected = audioMode == mode,
                                accentColor = if (audioRunning && audioMode == mode) NothingRed else GlyphWhite,
                                selectedTextColor = if (audioRunning && audioMode == mode) GlyphWhite else VoidBlack,
                                onClick = { app.audioVisualizerEngine.setMode(mode) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = audioMode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    SectionHeader(title = "Tuning")
                    Spacer(modifier = Modifier.height(6.dp))

                    LabeledSliderRow(
                        label = "Sensitivity",
                        valueText = "${"%.2f".format(sensitivity)}x",
                        value = sensitivity,
                        valueRange = 0.3f..2.5f,
                        onValueChange = { app.audioVisualizerEngine.setSensitivity(it) }
                    )
                    LabeledSliderRow(
                        label = "Decay Smoothness",
                        valueText = "${(decaySmoothness * 100).roundToInt()}%",
                        value = decaySmoothness,
                        valueRange = 0.1f..0.95f,
                        onValueChange = { app.audioVisualizerEngine.setDecaySmoothness(it) }
                    )
                    LabeledSliderRow(
                        label = "Max Brightness",
                        valueText = "${(maxBrightness * 100).roundToInt()}%",
                        value = maxBrightness,
                        valueRange = 0.1f..1.0f,
                        onValueChange = { app.audioVisualizerEngine.setMaxBrightness(it) }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    StudioActionButton(
                        label = when {
                            audioRunning -> "Stop Visualizer"
                            !hasAudioPermission -> "Grant Audio & Start"
                            else -> "Start Pro Visualizer"
                        },
                        primary = !audioRunning,
                        danger = audioRunning,
                        onClick = {
                            if (audioRunning) {
                                app.setQuickTileActiveMode(null)
                                app.audioVisualizerEngine.stop(clearHardware = true)
                            } else if (!hasAudioPermission) {
                                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                app.stopActiveGenerators(clearHardware = false)
                                app.audioVisualizerEngine.start(audioMode)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            // FULL 6-MODE PHYSICS LAB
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
        }
    }

    if (showResetDialog) {
        ResetConfirmDialog(
            tabName = "Lab",
            summary = "Stops Visualizer & Physics, resets input source to Auto, mode to Spectrum Split, Sensitivity 1.15x, Decay 62%, Max Brightness 100%, and Physics to Gravity Roll.",
            onConfirm = {
                app.setQuickTileActiveMode(null)
                app.audioVisualizerEngine.resetToDefaults()
                app.physicsEngine.resetToDefaults()
                showResetDialog = false
                Toast.makeText(context, "Lab reset to original settings", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showResetDialog = false }
        )
    }
}

@Composable
private fun PeakEnergyBar(label: String, value: Float, peak: Float) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Text(
                text = "${(value * 100).roundToInt()}% (PK ${(peak * 100).roundToInt()})",
                style = MaterialTheme.typography.labelSmall,
                color = TextPrimary
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(9.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(VoidBlack)
                .border(1.dp, HairlineBorder, RoundedCornerShape(4.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(value.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(if (value > 0.78f) NothingRed else GlyphWhite)
            )
            // Peak-hold marker dot
            if (peak > 0.05f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(peak.coerceIn(0.02f, 1f))
                        .fillMaxHeight(),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(NothingRed)
                    )
                }
            }
        }
    }
}

@Composable
private fun LabeledSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                color = TextPrimary
            )
        }
        StudioSlider(
            value = value,
            valueRange = valueRange,
            onValueChange = onValueChange,
            modifier = Modifier.offset(y = (-4).dp)
        )
    }
}
