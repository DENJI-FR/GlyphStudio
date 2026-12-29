package com.glyphstudio.app.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.data.AnimationStore
import com.glyphstudio.app.glyph.GlyphConnectionState
import com.glyphstudio.app.glyph.GlyphMapping
import com.glyphstudio.app.service.RecordingIndicatorService
import com.glyphstudio.app.ui.components.ADB_DEBUG_COMMAND
import com.glyphstudio.app.ui.components.ConnectionInfoSheet
import com.glyphstudio.app.ui.components.FrostedCard
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.NothingAccordionCard
import com.glyphstudio.app.ui.components.NothingHeroCard
import com.glyphstudio.app.ui.components.NothingQuickTile
import com.glyphstudio.app.ui.components.NothingSettingRow
import com.glyphstudio.app.ui.components.NothingTopBar
import com.glyphstudio.app.ui.components.ResetConfirmDialog
import com.glyphstudio.app.ui.components.SectionHeader
import com.glyphstudio.app.ui.components.StudioActionButton
import com.glyphstudio.app.ui.components.StudioSlider
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.NDotFamily
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SansFamily
import com.glyphstudio.app.ui.theme.SurfaceElevated
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun DashboardScreen(
    app: GlyphStudioApp,
    onOpenToys: () -> Unit = {},
    onOpenVisualizer: () -> Unit = {},
    onOpenTools: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val connectionState by app.glyphController.connectionState.collectAsState()
    val liveFrame by app.glyphController.frame.collectAsState()
    val masterBrightness by app.glyphController.masterBrightness.collectAsState()
    val torchOn by app.glyphController.torchEnabled.collectAsState()
    val lastError by app.glyphController.lastError.collectAsState()

    val animations by app.animationStore.animationsFlow.collectAsState(initial = emptyList())
    val activeAnimId by app.playbackEngine.activeAnimationId.collectAsState()
    val isPlaying by app.playbackEngine.isPlaying.collectAsState()

    val recEnabled by app.animationStore.recIndicatorEnabledFlow.collectAsState(initial = false)
    val recRunning by RecordingIndicatorService.isServiceRunning.collectAsState()
    val recBlinking by RecordingIndicatorService.isBlinking.collectAsState()
    val vizRunning by app.audioVisualizerEngine.isRunning.collectAsState()
    val activeToy by app.glyphToysEngine.activeToy.collectAsState()

    var showResetDialog by remember { mutableStateOf(false) }
    var showConnectionSheet by remember { mutableStateOf(false) }
    var diagnosticsExpanded by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            scope.launch { app.animationStore.setRecIndicatorEnabled(true) }
            val started = RecordingIndicatorService.start(context)
            Toast.makeText(
                context,
                if (started) "Rec light armed" else "Could not start service",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            scope.launch { app.animationStore.setRecIndicatorEnabled(false) }
            Toast.makeText(context, "Notification permission required", Toast.LENGTH_SHORT).show()
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Minimal Left-Aligned N-Dot Top Bar + Single Status Dot
        item {
            NothingTopBar(
                title = "GLYPH 3A",
                connectionState = connectionState,
                isRecordingActive = recBlinking,
                onStatusDotClick = { showConnectionSheet = true },
                onResetClick = { showResetDialog = true }
            )
        }

        // Spacious Hero Preview Card — Nothing Phone (3a) curved A/B/C LED tubes
        item {
            NothingHeroCard {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 26.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphRingCanvas(
                        frame = liveFrame,
                        masterBrightness = masterBrightness,
                        interactive = true,
                        showCameraModule = true,
                        showArcGuides = false,
                        onSegmentTap = { segIdx ->
                            app.stopActiveGenerators(clearHardware = false)
                            app.glyphController.toggleChannel(segIdx, 1f)
                        }
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ZoneStat("C", liveFrame.slice(GlyphMapping.C_RANGE).count { it > 0.02f }, 20)
                    Text(
                        text = "   ·   ",
                        fontFamily = NDotFamily,
                        fontSize = 11.sp,
                        color = HairlineBorder
                    )
                    ZoneStat("A", liveFrame.slice(GlyphMapping.A_RANGE).count { it > 0.02f }, 11)
                    Text(
                        text = "   ·   ",
                        fontFamily = NDotFamily,
                        fontSize = 11.sp,
                        color = HairlineBorder
                    )
                    ZoneStat("B", liveFrame.slice(GlyphMapping.B_RANGE).count { it > 0.02f }, 5)
                }
            }
        }

        // 2×2 Nothing OS Quick Toggle Grid
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    NothingQuickTile(
                        title = "Torch",
                        valueLabel = if (torchOn) "On" else "Off",
                        icon = Icons.Outlined.FlashlightOn,
                        active = torchOn,
                        onClick = {
                            val next = !torchOn
                            app.stopActiveGenerators(clearHardware = false)
                            app.glyphController.setTorch(next)
                        },
                        modifier = Modifier.weight(1f)
                    )
                    NothingQuickTile(
                        title = "Rec Light",
                        valueLabel = when {
                            recBlinking -> "Live"
                            recEnabled || recRunning -> "Armed"
                            else -> "Off"
                        },
                        icon = Icons.Outlined.FiberManualRecord,
                        active = recEnabled || recRunning,
                        liveRedDot = recBlinking,
                        onClick = {
                            val next = !(recEnabled || recRunning)
                            if (next) {
                                if (RecordingIndicatorService.hasNotificationPermission(context)) {
                                    scope.launch { app.animationStore.setRecIndicatorEnabled(true) }
                                    RecordingIndicatorService.start(context)
                                } else {
                                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            } else {
                                scope.launch { app.animationStore.setRecIndicatorEnabled(false) }
                                RecordingIndicatorService.stop(context)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    NothingQuickTile(
                        title = "Toys",
                        valueLabel = activeToy?.shortLabel ?: "Deck",
                        icon = Icons.Outlined.AutoAwesome,
                        active = activeToy != null,
                        onClick = onOpenToys,
                        modifier = Modifier.weight(1f)
                    )
                    NothingQuickTile(
                        title = "Visualizer",
                        valueLabel = if (vizRunning) "Live" else "Audio",
                        icon = Icons.Outlined.GraphicEq,
                        active = vizRunning,
                        liveRedDot = vizRunning,
                        onClick = onOpenVisualizer,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Single-Column Hardware Card (Brightness + All Off)
        item {
            FrostedCard {
                SectionHeader(
                    title = "Hardware",
                    trailing = "${(masterBrightness * 100).roundToInt()}%"
                )
                Spacer(modifier = Modifier.height(6.dp))
                StudioSlider(
                    value = masterBrightness,
                    valueRange = 0.05f..1f,
                    onValueChange = { app.glyphController.setMasterBrightness(it) },
                    onValueChangeFinished = {
                        scope.launch { app.animationStore.setMasterBrightness(masterBrightness) }
                    }
                )
                Spacer(modifier = Modifier.height(6.dp))
                NothingSettingRow(
                    title = "Turn off all LEDs",
                    subtitle = "Stops active patterns and Torch",
                    trailingText = "Off",
                    showChevron = true,
                    onClick = { app.stopActiveGenerators(clearHardware = true) }
                )
            }
        }

        // Quick Presets Strip
        if (animations.isNotEmpty()) {
            item {
                FrostedCard {
                    SectionHeader(title = "Presets", accentRed = isPlaying)
                    Spacer(modifier = Modifier.height(14.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(animations, key = { it.id }) { preset ->
                            val active = isPlaying && activeAnimId == preset.id
                            Column(
                                modifier = Modifier
                                    .width(82.dp)
                                    .clickable {
                                        if (active) {
                                            app.playbackEngine.stop(clearHardware = true)
                                        } else {
                                            app.stopActiveGenerators(clearHardware = false)
                                            app.playbackEngine.play(preset)
                                            scope.launch { app.animationStore.setLastPresetId(preset.id) }
                                        }
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(VoidBlack)
                                        .border(
                                            1.dp,
                                            if (active) NothingRed else HairlineBorder,
                                            RoundedCornerShape(20.dp)
                                        )
                                        .padding(10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    GlyphRingCanvas(
                                        frame = preset.frames.firstOrNull()?.toFloatArray()
                                            ?: FloatArray(GlyphMapping.CHANNEL_COUNT),
                                        showCameraModule = true
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = preset.name,
                                    fontFamily = SansFamily,
                                    fontSize = 11.5.sp,
                                    color = if (active) TextPrimary else TextSecondary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Diagnostics hidden by default inside a sleek collapsed accordion
        item {
            NothingAccordionCard(
                title = "Diagnostics",
                subtitle = when (connectionState) {
                    GlyphConnectionState.Connected -> "Phone (3a) connected · tap to inspect"
                    GlyphConnectionState.Connecting -> "Connecting to Glyph service…"
                    is GlyphConnectionState.Simulator -> "Simulator / ADB debug info"
                },
                expanded = diagnosticsExpanded,
                onToggle = { diagnosticsExpanded = !diagnosticsExpanded }
            ) {
                Text(
                    text = lastError ?: when (connectionState) {
                        GlyphConnectionState.Connected -> "Hardware session active (DEVICE_24111)."
                        GlyphConnectionState.Connecting -> "Waiting for Nothing Glyph service binder…"
                        is GlyphConnectionState.Simulator -> (connectionState as GlyphConnectionState.Simulator).reason
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(VoidBlack)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                        .clickable { copyToClipboard(context, ADB_DEBUG_COMMAND) }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = ADB_DEBUG_COMMAND,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = TextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = "Copy command",
                            tint = TextPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                    val ageMs = app.glyphController.lastPushAgeMs
                    val ageLabel = when {
                        ageMs < 0L -> "none yet"
                        ageMs < 1_000L -> "${ageMs}ms ago"
                        else -> "${ageMs / 1_000L}s ago"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Service: ${if (app.glyphController.isServiceConnected) "Bound" else "Idle"}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = TextSecondary
                        )
                        Text(
                            text = "Session: ${if (app.glyphController.isSessionOpen) "Open" else "Closed"}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = if (app.glyphController.isSessionOpen) TextPrimary else TextSecondary
                        )
                        Text(
                            text = "Push: $ageLabel",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = TextSecondary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StudioActionButton(
                            label = "Reconnect",
                            primary = connectionState !is GlyphConnectionState.Connected,
                            onClick = {
                                app.glyphController.reconnect()
                                Toast.makeText(context, "Reconnecting Glyph service…", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f)
                        )
                        StudioActionButton(
                            label = "Open Tools",
                            onClick = onOpenTools,
                            modifier = Modifier.weight(1f)
                        )
                    }
            }
        }

        item { Spacer(modifier = Modifier.height(6.dp)) }
    }

    if (showConnectionSheet) {
        ConnectionInfoSheet(
            connectionState = connectionState,
            lastError = lastError,
            onReconnect = { app.glyphController.reconnect() },
            onDismiss = { showConnectionSheet = false }
        )
    }

    if (showResetDialog) {
        ResetConfirmDialog(
            tabName = "Home",
            summary = "Stops active effects, turns off Torch and all 36 LEDs, and resets Master Brightness back to 85%.",
            onConfirm = {
                app.stopActiveGenerators(clearHardware = true)
                app.glyphController.setMasterBrightness(AnimationStore.DEFAULT_MASTER_BRIGHTNESS)
                scope.launch {
                    app.animationStore.setMasterBrightness(AnimationStore.DEFAULT_MASTER_BRIGHTNESS)
                }
                showResetDialog = false
                Toast.makeText(context, "Home reset to defaults", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showResetDialog = false }
        )
    }
}

@Composable
private fun ZoneStat(zone: String, lit: Int, total: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = zone,
            fontFamily = NDotFamily,
            fontSize = 10.5.sp,
            color = TextSecondary,
            maxLines = 1,
            softWrap = false
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "$lit/$total",
            fontFamily = NDotFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 11.5.sp,
            color = TextPrimary,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("ADB Command", text))
    Toast.makeText(context, "Command copied", Toast.LENGTH_SHORT).show()
}
