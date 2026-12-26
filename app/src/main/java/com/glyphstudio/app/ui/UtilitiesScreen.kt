package com.glyphstudio.app.ui

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.R
import com.glyphstudio.app.data.QuickTileMode
import com.glyphstudio.app.service.GlyphQuickTileService
import com.glyphstudio.app.system.GlyphWidgetReceiver
import com.glyphstudio.app.ui.components.FrostedCard
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.ResetConfirmDialog
import com.glyphstudio.app.ui.components.ResetSettingsButton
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
import kotlinx.coroutines.launch

@Composable
fun UtilitiesScreen(app: GlyphStudioApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val liveFrame by app.glyphController.frame.collectAsState()
    val masterBrightness by app.glyphController.masterBrightness.collectAsState()

    val batteryPercent by app.utilityEngine.batteryPercent.collectAsState()
    val isCharging by app.utilityEngine.isCharging.collectAsState()
    val batteryGaugeActive by app.utilityEngine.batteryGaugeActive.collectAsState()

    val timerDurationSec by app.utilityEngine.timerDurationSec.collectAsState()
    val timerRemainingSec by app.utilityEngine.timerRemainingSec.collectAsState()
    val timerRunning by app.utilityEngine.timerRunning.collectAsState()

    val quickTileMode by app.animationStore.quickTileModeFlow.collectAsState(initial = QuickTileMode.VISUALIZER)
    val lastSequenceId by app.animationStore.lastSequenceIdFlow.collectAsState(initial = null)
    val sequences by app.animationStore.composerSequencesFlow.collectAsState(initial = emptyList())
    var showResetDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        app.utilityEngine.refreshBattery()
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
                    Text(text = "UTILITIES", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = "BATTERY, FOCUS TIMER, TILE & WIDGET",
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

        // Compact live ring preview
        item {
            FrostedCard(padding = 14.dp) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphRingCanvas(
                        frame = liveFrame,
                        masterBrightness = masterBrightness,
                        showCameraModule = true,
                        showArcGuides = true
                    )
                }
            }
        }

        // Battery Progress Gauge (Arc C 0..19)
        item {
            FrostedCard(padding = 14.dp) {
                SectionHeader(
                    title = "Battery Gauge",
                    trailing = if (isCharging) "$batteryPercent% • CHARGING" else "$batteryPercent% • ARC C"
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = "$batteryPercent%",
                        style = MaterialTheme.typography.displaySmall,
                        color = if (isCharging) ConnectedGreen else TextPrimary
                    )
                    Text(
                        text = "Mapped smoothly to C1–C20 (0..19)",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                StudioActionButton(
                    label = if (batteryGaugeActive) "Stop Battery Gauge" else "Show Battery on Arc C",
                    primary = !batteryGaugeActive,
                    danger = batteryGaugeActive,
                    onClick = {
                        if (batteryGaugeActive) {
                            app.utilityEngine.stopBatteryGauge(clearHardware = true)
                        } else {
                            app.stopActiveGenerators(clearHardware = false)
                            app.utilityEngine.startBatteryGauge()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Pomodoro / Focus Countdown Timer
        item {
            val mm = timerRemainingSec / 60
            val ss = timerRemainingSec % 60
            FrostedCard(padding = 14.dp) {
                SectionHeader(
                    title = "Focus Timer",
                    trailing = if (timerRunning) "RUNNING" else "READY",
                    accentRed = timerRunning
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "%02d:%02d".format(mm, ss),
                        style = MaterialTheme.typography.displaySmall,
                        color = if (timerRunning) NothingRed else TextPrimary
                    )
                    Text(
                        text = "Ring shrinks to 00:00\nthen pulses on finish",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StudioChip(
                        label = "15s",
                        selected = timerDurationSec == 15,
                        onClick = { app.utilityEngine.setTimerCustomSeconds(15) },
                        modifier = Modifier.weight(1f)
                    )
                    listOf(5, 15, 25, 45).forEach { mins ->
                        StudioChip(
                            label = "${mins}m",
                            selected = timerDurationSec == mins * 60,
                            onClick = { app.utilityEngine.setTimerPresetMinutes(mins) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StudioActionButton(
                        label = if (timerRunning) "Pause" else "Start Focus",
                        primary = !timerRunning,
                        onClick = {
                            if (timerRunning) {
                                app.utilityEngine.pauseTimer()
                            } else {
                                app.stopActiveGenerators(clearHardware = false)
                                app.utilityEngine.startTimer()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    StudioActionButton(
                        label = "Reset",
                        danger = true,
                        onClick = { app.utilityEngine.stopTimer(clearHardware = true) },
                        modifier = Modifier.weight(0.75f)
                    )
                }
            }
        }

        // Quick Settings Tile ("Glyph3A")
        item {
            val lastSeqName = sequences.find { it.id == lastSequenceId }?.name
                ?: sequences.firstOrNull()?.name
                ?: "Last Animator Preset"
            FrostedCard(padding = 14.dp) {
                SectionHeader(title = "Quick Settings Tile", trailing = "GLYPH3A")
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = when (quickTileMode) {
                        QuickTileMode.VISUALIZER -> "Single tap toggles the Pro FFT Music Visualizer (requires audio permission)."
                        QuickTileMode.TORCH -> "Single tap toggles full 36-LED Glyph Torch."
                        QuickTileMode.LAST_SEQUENCE -> "Single tap replays: $lastSeqName"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickTileMode.entries.forEach { mode ->
                        StudioChip(
                            label = mode.label,
                            selected = mode == quickTileMode,
                            accentColor = NothingRed,
                            selectedTextColor = GlyphWhite,
                            onClick = {
                                scope.launch {
                                    app.animationStore.setQuickTileMode(mode)
                                    GlyphQuickTileService.requestUpdate(context)
                                }
                                Toast.makeText(context, "Glyph3A mode: ${mode.label}", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                StudioActionButton(
                    label = "Add \"Glyph3A\" Tile",
                    onClick = {
                        val sbm = context.getSystemService(StatusBarManager::class.java)
                        if (sbm != null) {
                            sbm.requestAddTileService(
                                ComponentName(context, GlyphQuickTileService::class.java),
                                context.getString(R.string.quick_tile_label),
                                Icon.createWithResource(context, R.drawable.ic_glyph_tile),
                                context.mainExecutor
                            ) { resultCode ->
                                val msg = if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                                    "Glyph3A tile added"
                                } else {
                                    "Tile prompt closed — drag Glyph3A from Edit Tiles"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            Toast.makeText(context, "Add Glyph3A from Quick Settings edit", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Home-Screen Widget (Glance)
        item {
            FrostedCard(padding = 14.dp) {
                SectionHeader(title = "Home-Screen Widget", trailing = "GLANCE 4×1")
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Pin the compact GlyphStudio controller widget to toggle Torch, replay your last preset, or shut off all LEDs from the home screen.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(10.dp))
                // Mini visual preview of the Glance widget
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(VoidBlack)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("GLYPHSTUDIO", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 10.sp, color = GlyphWhite)
                        Text("○ IDLE", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 9.sp, color = TextMuted)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WidgetPreviewPill("TORCH", Modifier.weight(1f))
                        WidgetPreviewPill("PRESET", Modifier.weight(1f))
                        WidgetPreviewPill("OFF", Modifier.weight(1f), danger = true)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                StudioActionButton(
                    label = "Pin Widget to Home Screen",
                    primary = true,
                    onClick = {
                        val awm = AppWidgetManager.getInstance(context)
                        val provider = ComponentName(context, GlyphWidgetReceiver::class.java)
                        if (awm.isRequestPinAppWidgetSupported) {
                            awm.requestPinAppWidget(provider, null, null)
                        } else {
                            Toast.makeText(
                                context,
                                "Long-press your home screen → Widgets → GlyphStudio",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showResetDialog) {
        ResetConfirmDialog(
            tabName = "Utilities",
            summary = "Stops Battery Gauge & Focus Timer, resets timer to 25:00, and reverts the Glyph3A Quick Settings Tile mode to Pro Music Visualizer.",
            onConfirm = {
                app.setQuickTileActiveMode(null)
                app.utilityEngine.resetToDefaults()
                scope.launch {
                    app.animationStore.setQuickTileMode(QuickTileMode.VISUALIZER)
                    GlyphQuickTileService.requestUpdate(context)
                }
                showResetDialog = false
                Toast.makeText(context, "Utilities reset to original settings", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showResetDialog = false }
        )
    }
}

@Composable
private fun WidgetPreviewPill(
    label: String,
    modifier: Modifier = Modifier,
    danger: Boolean = false
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (danger) androidx.compose.ui.graphics.Color(0xFF2B0A0C) else SurfaceElevated)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 9.sp,
            color = if (danger) NothingRed else GlyphWhite
        )
    }
}
