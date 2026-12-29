package com.glyphstudio.app.ui

import android.Manifest
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.provider.Settings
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.R
import com.glyphstudio.app.data.QuickTileMode
import com.glyphstudio.app.data.RecordingBlinkStyle
import com.glyphstudio.app.data.RecordingDetectionMode
import com.glyphstudio.app.data.RecordingIndicatorDefaults
import com.glyphstudio.app.data.VipGlyphRule
import com.glyphstudio.app.service.CameraWatcherAccessibilityService
import com.glyphstudio.app.service.GlyphNotificationListenerService
import com.glyphstudio.app.service.GlyphQuickTileService
import com.glyphstudio.app.service.RecordingIndicatorService
import com.glyphstudio.app.system.GlyphWidgetReceiver
import com.glyphstudio.app.ui.components.FrostedCard
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.MinimalTabRow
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

@Composable
fun UtilitiesScreen(app: GlyphStudioApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var section by remember { mutableIntStateOf(0) } // 0 = System, 1 = Flex, 2 = Bridge
    var showResetDialog by remember { mutableStateOf(false) }

    val liveFrame by app.glyphController.frame.collectAsState()
    val masterBrightness by app.glyphController.masterBrightness.collectAsState()

    // System state
    val batteryPercent by app.utilityEngine.batteryPercent.collectAsState()
    val isCharging by app.utilityEngine.isCharging.collectAsState()
    val batteryGaugeActive by app.utilityEngine.batteryGaugeActive.collectAsState()
    val timerDurationSec by app.utilityEngine.timerDurationSec.collectAsState()
    val timerRemainingSec by app.utilityEngine.timerRemainingSec.collectAsState()
    val timerRunning by app.utilityEngine.timerRunning.collectAsState()
    val flipToGlyphEnabled by app.utilityEngine.flipToGlyphEnabled.collectAsState()

    val quickTileMode by app.animationStore.quickTileModeFlow.collectAsState(initial = QuickTileMode.VISUALIZER)
    val lastSequenceId by app.animationStore.lastSequenceIdFlow.collectAsState(initial = null)
    val sequences by app.animationStore.composerSequencesFlow.collectAsState(initial = emptyList())
    val animations by app.animationStore.animationsFlow.collectAsState(initial = emptyList())
    val volumeMirrorEnabled by app.animationStore.volumeMirrorEnabledFlow.collectAsState(initial = false)
    val notifProgressEnabled by app.animationStore.notifProgressEnabledFlow.collectAsState(initial = false)
    val vipRules by app.animationStore.vipRulesFlow.collectAsState(initial = emptyList())

    var notifAccessGranted by remember { mutableStateOf(GlyphNotificationListenerService.isAccessGranted(context)) }
    var showAddVipDialog by remember { mutableStateOf(false) }
    var vipKeyword by remember { mutableStateOf("") }
    var selectedVipTargetIdx by remember { mutableIntStateOf(0) }

    // Flex state
    val bedsideEnabled by app.flexEngine.bedsideEnabled.collectAsState()
    val bedsidePreview by app.flexEngine.bedsidePreview.collectAsState()
    val bedsideStatus by app.flexEngine.bedsideStatus.collectAsState()
    val radarRunning by app.flexEngine.radarRunning.collectAsState()
    val radarStatus by app.flexEngine.radarStatus.collectAsState()
    val radarDeviceCount by app.flexEngine.radarDeviceCount.collectAsState()
    val shutterRunning by app.flexEngine.shutterRunning.collectAsState()
    val shutterCountdownSec by app.flexEngine.shutterCountdownSec.collectAsState()
    val shutterStatus by app.flexEngine.shutterStatus.collectAsState()
    val softboxActive by app.flexEngine.softboxActive.collectAsState()
    val softboxBrightness by app.flexEngine.softboxBrightness.collectAsState()

    // Bridge state
    val jarvisEnabled by app.animationStore.jarvisBridgeEnabledFlow.collectAsState(initial = true)
    val bridgeStatus by app.systemFeedbackEngine.bridgeStatus.collectAsState()
    val thermalActive by app.systemFeedbackEngine.thermalAlertActive.collectAsState()
    val lastTempC by app.systemFeedbackEngine.lastTempC.collectAsState()
    val lastTtsLevel by app.systemFeedbackEngine.lastTtsLevel.collectAsState()

    // Recording Indicator state
    val recEnabled by app.animationStore.recIndicatorEnabledFlow.collectAsState(initial = false)
    val recPixel by app.animationStore.recIndicatorPixelFlow.collectAsState(initial = RecordingIndicatorDefaults.DEFAULT_PIXEL)
    val recStyle by app.animationStore.recIndicatorStyleFlow.collectAsState(initial = RecordingBlinkStyle.SMOOTH_PULSE)
    val recBrightness by app.animationStore.recIndicatorBrightnessFlow.collectAsState(initial = RecordingIndicatorDefaults.DEFAULT_BRIGHTNESS)
    val recMode by app.animationStore.recIndicatorModeFlow.collectAsState(initial = RecordingDetectionMode.CAMERA_ACTIVE)
    val recServiceRunning by RecordingIndicatorService.isServiceRunning.collectAsState()
    val recRearCamOpen by RecordingIndicatorService.isRearCameraOpen.collectAsState()
    val recMicActive by RecordingIndicatorService.isMicActive.collectAsState()
    val recNothingCamActive by RecordingIndicatorService.isNothingCameraActive.collectAsState()
    val recLastCameraEvent by RecordingIndicatorService.lastCameraEvent.collectAsState()
    val recActiveCamIds by RecordingIndicatorService.activeCamIds.collectAsState()
    val recFgPkg by RecordingIndicatorService.fgPkg.collectAsState()
    val watcherConnected by CameraWatcherAccessibilityService.isServiceConnected.collectAsState()
    val watcherFgPkg by CameraWatcherAccessibilityService.foregroundPackage.collectAsState()
    val stockRec by CameraWatcherAccessibilityService.isStockCameraRecording.collectAsState()
    val matchedText by CameraWatcherAccessibilityService.matchedRecordingText.collectAsState()
    val recBlinking by RecordingIndicatorService.isBlinking.collectAsState()
    val recYielding by RecordingIndicatorService.isYieldingToPriority.collectAsState()
    val recPreviewRunning by app.isIndicatorPreviewRunning.collectAsState()
    var usageAccessGranted by remember { mutableStateOf(RecordingIndicatorService.hasUsageAccess(context)) }
    var cameraWatcherEnabled by remember {
        mutableStateOf(CameraWatcherAccessibilityService.isEnabledInSettings(context))
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            scope.launch { app.animationStore.setRecIndicatorEnabled(true) }
            val started = RecordingIndicatorService.start(context)
            Toast.makeText(
                context,
                if (started) "Recording Indicator armed" else "Could not start service",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            scope.launch { app.animationStore.setRecIndicatorEnabled(false) }
            Toast.makeText(
                context,
                "Notification permission is required for background monitoring",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val radarPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        app.stopActiveGenerators(clearHardware = false)
        app.flexEngine.startRadar()
    }

    // Refresh Notification Access, Usage Access & Accessibility watcher states on returning from Settings.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifAccessGranted = GlyphNotificationListenerService.isAccessGranted(context)
                usageAccessGranted = RecordingIndicatorService.hasUsageAccess(context)
                cameraWatcherEnabled = CameraWatcherAccessibilityService.isEnabledInSettings(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        app.utilityEngine.refreshBattery()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Utilities", style = MaterialTheme.typography.headlineSmall)
                ResetSettingsButton(
                    compact = true,
                    onClick = { showResetDialog = true }
                )
            }
        }

        item {
            MinimalTabRow(
                tabs = listOf("System", "Flex", "Bridge"),
                selectedIndex = section,
                onSelect = { idx -> section = idx },
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
            )
        }

        // Shared open-space live ring preview
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 64.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                GlyphRingCanvas(
                    frame = liveFrame,
                    masterBrightness = masterBrightness,
                    showCameraModule = true,
                    showArcGuides = false
                )
            }
        }

        if (section == 0) {
            // ==================== SYSTEM ====================

            // Recording Indicator Light (Strip B single-pixel camcorder tally)
            item {
                val recStatusText = when {
                    recBlinking -> "Recording — Strip B tally blinking"
                    recYielding -> "Recording detected — yielding to active session"
                    recServiceRunning || recEnabled -> "Standing by (${recMode.label})"
                    else -> "Off · Full Strip B tally (31–35)"
                }
                val briPct = (recBrightness * 100f).roundToInt()

                FrostedCard(
                    padding = 14.dp,
                    borderColor = if (recBlinking || recPreviewRunning) NothingRed else HairlineBorder,
                    backgroundColor = VoidBlack
                ) {
                    SectionHeader(
                        title = "Recording Indicator",
                        trailing = when {
                            recBlinking -> "LIVE"
                            recServiceRunning || recEnabled -> "ARMED"
                            else -> "STRIP B"
                        },
                        accentRed = recBlinking || recServiceRunning || recEnabled
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    ToggleRow(
                        title = "Camcorder Tally Light",
                        subtitle = recStatusText,
                        checked = recEnabled,
                        onCheckedChange = { checked ->
                            if (checked) {
                                if (RecordingIndicatorService.hasNotificationPermission(context)) {
                                    scope.launch { app.animationStore.setRecIndicatorEnabled(true) }
                                    val started = RecordingIndicatorService.start(context)
                                    if (!started) {
                                        Toast.makeText(context, "Could not start Recording Indicator", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            } else {
                                scope.launch { app.animationStore.setRecIndicatorEnabled(false) }
                                RecordingIndicatorService.stop(context)
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Service: ${if (recServiceRunning) "Running" else "Stopped"}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = if (recServiceRunning) TextPrimary else TextMuted
                                )
                                Text(
                                    text = "Rear Cam: ${if (recRearCamOpen) "Open" else "Closed"}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = if (recRearCamOpen) TextPrimary else TextMuted
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "micActive: $recMicActive",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = if (recMicActive) TextPrimary else TextMuted
                                )
                                Text(
                                    text = "Glyph: ${if (recBlinking || recPreviewRunning) "Blinking" else "Idle"}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = if (recBlinking || recPreviewRunning) NothingRed else TextMuted
                                )
                            }
                            val displayFgPkg = if (watcherConnected && watcherFgPkg != "NONE") watcherFgPkg else recFgPkg
                            Text(
                                text = "fgPkg: $displayFgPkg",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = if (displayFgPkg == CameraWatcherAccessibilityService.STOCK_CAMERA_PACKAGE) {
                                    NothingRed
                                } else if (displayFgPkg != "NONE") {
                                    TextPrimary
                                } else {
                                    TextMuted
                                }
                            )
                            Text(
                                text = "lastCameraEvent: $recLastCameraEvent",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = if (recLastCameraEvent != "NONE") TextPrimary else TextMuted
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "activeCamIds: ${
                                        if (recActiveCamIds.isEmpty()) "[]"
                                        else recActiveCamIds.sorted().joinToString(prefix = "[", postfix = "]")
                                    }",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = if (recActiveCamIds.isNotEmpty()) TextPrimary else TextMuted
                                )
                                if (watcherConnected || usageAccessGranted) {
                                    Text(
                                        text = "Nothing Cam: ${if (recNothingCamActive) "Yes" else "No"}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = if (recNothingCamActive) NothingRed else TextMuted
                                    )
                                }
                            }
                            Text(
                                text = "stockRec: $stockRec",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = if (stockRec) NothingRed else TextMuted
                            )
                            Text(
                                text = "matchedText: \"$matchedText\"",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = if (matchedText.isNotEmpty()) TextPrimary else TextMuted,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    val watcherActive = watcherConnected || cameraWatcherEnabled
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceElevated)
                            .border(
                                width = 1.dp,
                                color = if (watcherActive) ConnectedGreen.copy(alpha = 0.55f) else HairlineBorder,
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        "Open Settings → Accessibility → Glyph3A Stock Camera Watcher",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Stock Camera Watcher",
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            color = TextPrimary
                        )
                        Text(
                            text = if (watcherActive) "Enabled" else "Tap to Enable",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = if (watcherActive) ConnectedGreen else NothingRed
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Target Pixel (tap to flash ~1s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        (31..35).forEach { idx ->
                            StudioChip(
                                label = "$idx",
                                selected = recPixel == idx,
                                accentColor = GlyphWhite,
                                selectedTextColor = VoidBlack,
                                padding = PaddingValues(horizontal = 4.dp, vertical = 9.dp),
                                onClick = {
                                    scope.launch { app.animationStore.setRecIndicatorPixel(idx) }
                                    app.flashIndicatorPixel(idx, recBrightness)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        StudioChip(
                            label = "Full B",
                            selected = recPixel == RecordingIndicatorDefaults.FULL_B_STRIP,
                            accentColor = GlyphWhite,
                            selectedTextColor = VoidBlack,
                            padding = PaddingValues(horizontal = 6.dp, vertical = 9.dp),
                            onClick = {
                                scope.launch {
                                    app.animationStore.setRecIndicatorPixel(RecordingIndicatorDefaults.FULL_B_STRIP)
                                }
                                app.flashIndicatorPixel(RecordingIndicatorDefaults.FULL_B_STRIP, recBrightness)
                            },
                            modifier = Modifier.weight(1.35f)
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (recPixel == RecordingIndicatorDefaults.FULL_B_STRIP) {
                            "Target: Full Strip B (B1–B5 · indices 31..35)"
                        } else {
                            "Target: B${recPixel - 30} (SDK index $recPixel)"
                        },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = TextMuted
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Blink Style",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RecordingBlinkStyle.entries.forEach { style ->
                            StudioChip(
                                label = style.label,
                                selected = recStyle == style,
                                onClick = {
                                    scope.launch { app.animationStore.setRecIndicatorStyle(style) }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Brightness",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                        Text(
                            text = "$briPct%",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = TextPrimary
                        )
                    }
                    StudioSlider(
                        value = recBrightness,
                        valueRange = 0.10f..1.0f,
                        onValueChange = { value ->
                            scope.launch { app.animationStore.setRecIndicatorBrightness(value) }
                        }
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Detection Mode",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RecordingDetectionMode.entries.forEach { mode ->
                            StudioChip(
                                label = mode.label,
                                selected = recMode == mode,
                                padding = PaddingValues(horizontal = 4.dp, vertical = 9.dp),
                                onClick = {
                                    scope.launch { app.animationStore.setRecIndicatorMode(mode) }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = recMode.subtitle,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = TextMuted
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    StudioActionButton(
                        label = if (recPreviewRunning) "Testing Blink…" else "Test Blink (3s)",
                        primary = !recPreviewRunning,
                        enabled = !recPreviewRunning,
                        onClick = {
                            app.testIndicatorBlink(
                                pixel = recPixel,
                                style = recStyle,
                                brightness = recBrightness
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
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

            // Pomodoro / Focus Countdown Timer + Flip-to-Glyph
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
                    Spacer(modifier = Modifier.height(10.dp))
                    ToggleRow(
                        title = "Flip-to-Glyph Trigger",
                        subtitle = "Starts timer automatically when placed face-down",
                        checked = flipToGlyphEnabled,
                        onCheckedChange = { checked ->
                            app.utilityEngine.setFlipToGlyphEnabled(checked)
                            scope.launch { app.animationStore.setFlipFocusEnabled(checked) }
                        }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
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

            // System Gauges: Volume Mirror, Notification Progress, VIP App/Sender Bindings
            item {
                FrostedCard(padding = 14.dp) {
                    SectionHeader(
                        title = "System Gauges",
                        trailing = if (notifAccessGranted) "ACCESS ON" else "OPTIONAL"
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ToggleRow(
                        title = "Volume Change Mirror",
                        subtitle = "Mirrors media/ring volume onto Arc C for 1.5s",
                        checked = volumeMirrorEnabled,
                        onCheckedChange = { checked ->
                            app.systemFeedbackEngine.setVolumeMirrorEnabled(checked)
                            scope.launch { app.animationStore.setVolumeMirrorEnabled(checked) }
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ToggleRow(
                        title = "Ongoing Progress Mirror",
                        subtitle = "Downloads & transfers show on Arc C",
                        checked = notifProgressEnabled,
                        onCheckedChange = { checked ->
                            scope.launch { app.animationStore.setNotifProgressEnabled(checked) }
                        }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StudioActionButton(
                            label = if (notifAccessGranted) "Access Active" else "Notification Access",
                            primary = !notifAccessGranted,
                            onClick = {
                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            },
                            modifier = Modifier.weight(1f)
                        )
                        StudioActionButton(
                            label = "Add VIP Rule",
                            onClick = {
                                vipKeyword = ""
                                selectedVipTargetIdx = 0
                                showAddVipDialog = true
                            },
                            modifier = Modifier.weight(0.85f)
                        )
                    }

                    if (vipRules.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            vipRules.forEach { rule ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(SurfaceElevated)
                                        .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = rule.matchText,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = TextPrimary
                                        )
                                        Text(
                                            text = "→ ${rule.sequenceName}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextSecondary
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Delete VIP rule",
                                        tint = NothingRed,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clickable {
                                                scope.launch { app.animationStore.deleteVipRule(rule.id) }
                                            }
                                    )
                                }
                            }
                        }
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
                            QuickTileMode.GLYPH_TOYS -> "Single tap cycles: 8-Ball → Spin → Dice → Level → Tug → Sun → Pet → Lie → Drums → Off."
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
                                label = if (mode == QuickTileMode.GLYPH_TOYS) "Cycle Glyph Toy" else mode.label,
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
        } else if (section == 1) {
            // ==================== FLEX ====================

            // Breathing Horizon (Bedside Mode)
            item {
                FrostedCard(padding = 14.dp) {
                    SectionHeader(
                        title = "Breathing Horizon",
                        trailing = if (bedsideEnabled) "ARMED" else "BEDSIDE",
                        accentRed = bedsidePreview
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = bedsideStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (bedsideEnabled || bedsidePreview) TextPrimary else TextSecondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ToggleRow(
                        title = "Night Bedside Charging",
                        subtitle = "Ultra-dim 3%–8% Arc C tide face-down · auto-off at 100%",
                        checked = bedsideEnabled,
                        onCheckedChange = { checked ->
                            app.flexEngine.setBedsideEnabled(checked)
                            scope.launch { app.animationStore.setBedsideModeEnabled(checked) }
                        }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    StudioActionButton(
                        label = if (bedsidePreview) "Stop Preview" else "Preview 3%–8% Tide",
                        onClick = {
                            val next = !bedsidePreview
                            if (next) app.stopActiveGenerators(clearHardware = false)
                            app.flexEngine.setBedsidePreview(next)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Radar Sweep (Wi-Fi / BT Scanner)
            item {
                FrostedCard(padding = 14.dp) {
                    SectionHeader(
                        title = "Radar Sweep",
                        trailing = if (radarRunning) "$radarDeviceCount SIGNALS" else "A + C",
                        accentRed = radarRunning
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = radarStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (radarRunning) TextPrimary else TextSecondary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    StudioActionButton(
                        label = if (radarRunning) "Stop Radar" else "Start Wi-Fi / BT Radar",
                        primary = !radarRunning,
                        danger = radarRunning,
                        onClick = {
                            if (radarRunning) {
                                app.flexEngine.stopRadar(clearHardware = true)
                            } else {
                                radarPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.BLUETOOTH_SCAN,
                                        Manifest.permission.BLUETOOTH_CONNECT,
                                        Manifest.permission.ACCESS_FINE_LOCATION
                                    )
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Rear Shutter Countdown & Cinema Clapboard Sync
            item {
                FrostedCard(padding = 14.dp) {
                    SectionHeader(
                        title = "Shutter & Clapboard",
                        trailing = shutterStatus.uppercase(),
                        accentRed = shutterRunning
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(3, 5, 10).forEach { sec ->
                            StudioChip(
                                label = "${sec}s",
                                selected = shutterCountdownSec == sec,
                                onClick = { app.flexEngine.setShutterCountdownSeconds(sec) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StudioActionButton(
                            label = if (shutterRunning) "Cancel" else "Start ${shutterCountdownSec}s",
                            primary = !shutterRunning,
                            danger = shutterRunning,
                            onClick = {
                                if (shutterRunning) {
                                    app.flexEngine.stopShutter(clearHardware = true)
                                } else {
                                    app.stopActiveGenerators(clearHardware = false)
                                    app.flexEngine.startShutterCountdown(shutterCountdownSec)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        StudioActionButton(
                            label = "Clapboard",
                            enabled = !shutterRunning,
                            onClick = {
                                app.stopActiveGenerators(clearHardware = false)
                                app.flexEngine.triggerCinemaClapboard()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Studio Softbox / Ring Fill
            item {
                val pct = (softboxBrightness * 100f).roundToInt()
                FrostedCard(padding = 14.dp) {
                    SectionHeader(
                        title = "Studio Softbox",
                        trailing = "$pct%",
                        accentRed = softboxActive
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Flicker-free solid 36-LED ring fill light (10%–100%).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    StudioSlider(
                        value = softboxBrightness,
                        valueRange = 0.10f..1.0f,
                        onValueChange = { value ->
                            app.flexEngine.setSoftboxBrightness(value)
                            scope.launch { app.animationStore.setSoftboxBrightness(value) }
                        }
                    )
                    StudioActionButton(
                        label = if (softboxActive) "Turn Off Softbox" else "Light Softbox",
                        primary = !softboxActive,
                        danger = softboxActive,
                        onClick = {
                            if (!softboxActive) app.stopActiveGenerators(clearHardware = false)
                            app.flexEngine.toggleSoftbox(!softboxActive)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Secret Cipher / Morse quick launch (reuses PlayEngine)
            item {
                val morseRunning by app.playEngine.morseRunning.collectAsState()
                FrostedCard(padding = 14.dp) {
                    SectionHeader(title = "Morse Beacon", trailing = "PLAY → MORSE")
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Type custom text & adjust WPM inside the Play tab, or fire an instant SOS flash.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    StudioActionButton(
                        label = if (morseRunning) "Stop Morse" else "Transmit Quick SOS",
                        onClick = {
                            if (morseRunning) {
                                app.playEngine.stopMorse(clearHardware = true)
                            } else {
                                app.stopActiveGenerators(clearHardware = false)
                                app.playEngine.startMorse("SOS")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            // ==================== BRIDGE (JARVISAGENT) ====================

            item {
                FrostedCard(padding = 14.dp) {
                    SectionHeader(
                        title = "JarvisAgent Bridge",
                        trailing = if (thermalActive) "ALERT >41°C" else if (jarvisEnabled) "READY" else "PAUSED",
                        accentRed = thermalActive || lastTtsLevel > 0.02f
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ToggleRow(
                        title = "Accept Local Broadcasts",
                        subtitle = "Allows JarvisAgent intents to drive the 36 LEDs",
                        checked = jarvisEnabled,
                        onCheckedChange = { checked ->
                            scope.launch { app.animationStore.setJarvisBridgeEnabled(checked) }
                            if (!checked) app.systemFeedbackEngine.clearJarvisOverride()
                        }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Status: $bridgeStatus" + (lastTempC?.let { " · ${"%.1f".format(it)}°C" } ?: ""),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = if (thermalActive) NothingRed else TextSecondary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StudioActionButton(
                            label = "TTS 75%",
                            onClick = { app.systemFeedbackEngine.onJarvisTtsLevel(0.75f) },
                            modifier = Modifier.weight(1f)
                        )
                        StudioActionButton(
                            label = "House Party",
                            onClick = { app.systemFeedbackEngine.onJarvisPlaySequence("House Party Protocol") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StudioActionButton(
                            label = "Test 42.5°C",
                            danger = true,
                            onClick = { app.systemFeedbackEngine.onJarvisThermalAlert(42.5f, null) },
                            modifier = Modifier.weight(1f)
                        )
                        StudioActionButton(
                            label = "Clear",
                            onClick = { app.systemFeedbackEngine.clearJarvisOverride() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            item {
                val cmdSpec = """
                    adb shell am broadcast -a com.glyphstudio.app.action.TTS_LEVEL --ef level 0.72
                    adb shell am broadcast -a com.glyphstudio.app.action.PLAY_SEQUENCE --es name "House Party Protocol"
                    adb shell am broadcast -a com.glyphstudio.app.action.THERMAL_ALERT --ef temp_c 42.5
                    adb shell am broadcast -a com.glyphstudio.app.action.CLEAR
                """.trimIndent()

                FrostedCard(padding = 14.dp) {
                    SectionHeader(title = "Intent Actions", trailing = "ADB TEST")
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    ) {
                        Text(
                            text = cmdSpec,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = TextSecondary,
                            lineHeight = 15.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    StudioActionButton(
                        label = "Copy Broadcast Commands",
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Glyph3A Jarvis Intents", cmdSpec))
                            Toast.makeText(context, "Commands copied", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (showAddVipDialog) {
        val targets = remember(sequences, animations) {
            sequences.map { Triple(it.id, it.name, true) } +
                animations.map { Triple(it.id, it.name, false) }
        }
        AlertDialog(
            onDismissRequest = { showAddVipDialog = false },
            containerColor = SurfaceElevated,
            title = {
                Text(
                    text = "Add VIP Rule",
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Medium,
                    fontSize = 17.sp,
                    color = TextPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = vipKeyword,
                        onValueChange = { vipKeyword = it },
                        label = { Text("App package or sender name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Sequence to play:", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        targets.take(5).forEachIndexed { idx, (_, name, isSeq) ->
                            StudioChip(
                                label = if (isSeq) "Seq: $name" else name,
                                selected = idx == selectedVipTargetIdx,
                                onClick = { selectedVipTargetIdx = idx },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = vipKeyword.trim()
                    val target = targets.getOrNull(selectedVipTargetIdx)
                    if (clean.isNotEmpty() && target != null) {
                        scope.launch {
                            app.animationStore.upsertVipRule(
                                VipGlyphRule(
                                    matchText = clean,
                                    sequenceId = target.first,
                                    sequenceName = target.second,
                                    isComposerSequence = target.third
                                )
                            )
                        }
                        showAddVipDialog = false
                    } else {
                        Toast.makeText(context, "Enter a keyword and pick a sequence", Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Text("Save", color = GlyphWhite)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddVipDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    if (showResetDialog) {
        ResetConfirmDialog(
            tabName = "Utilities",
            summary = "Stops Recording Indicator & active gauges, resets Focus Timer to 25:00, clears VIP rules & system toggles, turns off Bedside/Softbox, and reverts Glyph3A tile mode to Visualizer.",
            onConfirm = {
                app.setQuickTileActiveMode(null)
                RecordingIndicatorService.stop(context)
                app.stopIndicatorPreview()
                app.utilityEngine.resetToDefaults()
                app.flexEngine.resetToDefaults()
                app.systemFeedbackEngine.setVolumeMirrorEnabled(false)
                app.systemFeedbackEngine.clearJarvisOverride()
                scope.launch {
                    app.animationStore.setQuickTileMode(QuickTileMode.VISUALIZER)
                    app.animationStore.resetSystemFeedbackSettings()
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
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                color = TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = VoidBlack,
                checkedTrackColor = GlyphWhite,
                uncheckedThumbColor = TextMuted,
                uncheckedTrackColor = SurfaceElevated,
                uncheckedBorderColor = HairlineBorder
            )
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
            .background(if (danger) Color(0xFF2B0A0C) else SurfaceElevated)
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
