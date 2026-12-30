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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.style.TextOverflow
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
import com.glyphstudio.app.data.ShakeGlyphDefaults
import com.glyphstudio.app.data.ShakeGlyphMode
import com.glyphstudio.app.data.VipGlyphRule
import com.glyphstudio.app.service.CameraWatcherAccessibilityService
import com.glyphstudio.app.service.GlyphNotificationListenerService
import com.glyphstudio.app.service.GlyphQuickTileService
import com.glyphstudio.app.service.RecordingIndicatorService
import com.glyphstudio.app.service.ShakeGlyphService
import com.glyphstudio.app.service.ShakeGlyphTileService
import com.glyphstudio.app.system.GlyphWidgetReceiver
import com.glyphstudio.app.ui.components.ConnectionInfoSheet
import com.glyphstudio.app.ui.components.FrostedCard
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.MinimalTabRow
import com.glyphstudio.app.ui.components.NothingAccordionCard
import com.glyphstudio.app.ui.components.NothingHeroCard
import com.glyphstudio.app.ui.components.NothingPillSwitch
import com.glyphstudio.app.ui.components.NothingSettingRow
import com.glyphstudio.app.ui.components.NothingTopBar
import com.glyphstudio.app.ui.components.ResetConfirmDialog
import com.glyphstudio.app.ui.components.SectionHeader
import com.glyphstudio.app.ui.components.StudioActionButton
import com.glyphstudio.app.ui.components.StudioChip
import com.glyphstudio.app.ui.components.StudioSlider
import com.glyphstudio.app.ui.theme.ConnectedGreen
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.NDotFamily
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.NothingRedDim
import com.glyphstudio.app.ui.theme.SansFamily
import com.glyphstudio.app.ui.theme.SurfaceElevated
import com.glyphstudio.app.ui.theme.SurfaceObsidian
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UtilitiesScreen(app: GlyphStudioApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var section by remember { mutableIntStateOf(0) } // 0 = System, 1 = Flex, 2 = Bridge
    var showResetDialog by remember { mutableStateOf(false) }
    var showConnectionSheet by remember { mutableStateOf(false) }

    // Clean progressive-disclosure sheets & accordions
    var showRecConfigSheet by remember { mutableStateOf(false) }
    var recDiagnosticsExpanded by remember { mutableStateOf(false) }
    var showTimerSheet by remember { mutableStateOf(false) }
    var showTileModeSheet by remember { mutableStateOf(false) }
    var showShutterSheet by remember { mutableStateOf(false) }
    var bridgeIntentsExpanded by remember { mutableStateOf(false) }

    val connectionState by app.glyphController.connectionState.collectAsState()
    val lastError by app.glyphController.lastError.collectAsState()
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

    // Shake to Glyph state
    val shakeEnabled by app.animationStore.shakeToGlyphEnabledFlow.collectAsState(initial = ShakeGlyphDefaults.DEFAULT_ENABLED)
    val shakeMode by app.animationStore.shakeGlyphModeFlow.collectAsState(initial = ShakeGlyphMode.TORCH_TOGGLE)
    val shakeSensitivity by app.animationStore.shakeGlyphSensitivityFlow.collectAsState(initial = ShakeGlyphDefaults.DEFAULT_SENSITIVITY)
    val shakeBrightness by app.animationStore.shakeGlyphBrightnessFlow.collectAsState(initial = ShakeGlyphDefaults.DEFAULT_BRIGHTNESS)
    val shakeAllowLocked by app.animationStore.shakeGlyphAllowLockedFlow.collectAsState(initial = ShakeGlyphDefaults.DEFAULT_ALLOW_LOCKED)
    val shakeServiceRunning by ShakeGlyphService.isServiceRunning.collectAsState()
    val shakeOutputActive by ShakeGlyphService.isOutputActive.collectAsState()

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

    val shakeNotifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            scope.launch {
                app.animationStore.setShakeToGlyphEnabled(true)
                val started = ShakeGlyphService.start(context)
                ShakeGlyphTileService.requestUpdate(context)
                Toast.makeText(
                    context,
                    if (started) "Shake to Glyph armed" else "Could not start service",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            scope.launch {
                app.animationStore.setShakeToGlyphEnabled(false)
                ShakeGlyphTileService.requestUpdate(context)
            }
            Toast.makeText(
                context,
                "Notification permission is required for Shake to Glyph",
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
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                NothingTopBar(
                    title = "TOOLS",
                    connectionState = connectionState,
                    isRecordingActive = recBlinking,
                    onStatusDotClick = { showConnectionSheet = true },
                    onResetClick = { showResetDialog = true }
                )
                MinimalTabRow(
                    tabs = listOf("System", "Flex", "Bridge"),
                    selectedIndex = section,
                    onSelect = { idx -> section = idx }
                )
            }
        }

        // Compact breathable hero ring preview
        item {
            NothingHeroCard {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 64.dp),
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
        }

        if (section == 0) {
            // ==================== SYSTEM ====================

            // Spotless Recording Indicator Card (secondary options moved into ModalBottomSheet)
            item {
                val briPct = (recBrightness * 100f).roundToInt()
                val targetLabel = if (recPixel == RecordingIndicatorDefaults.FULL_B_STRIP) {
                    "Full B"
                } else {
                    "B${recPixel - 30}"
                }
                val recSubtitle = when {
                    recBlinking -> "Blinking live on $targetLabel"
                    recYielding -> "Yielding to active session"
                    recServiceRunning || recEnabled -> "Armed · ${recMode.label}"
                    else -> "Tally light on Strip B"
                }

                FrostedCard(
                    borderColor = if (recBlinking || recPreviewRunning) NothingRed else HairlineBorder
                ) {
                    SectionHeader(
                        title = "REC INDICATOR",
                        trailing = when {
                            recBlinking -> "LIVE"
                            recServiceRunning || recEnabled -> "ARMED"
                            else -> "OFF"
                        },
                        accentRed = recBlinking || recServiceRunning || recEnabled
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    NothingSettingRow(
                        title = "Recording Indicator",
                        subtitle = recSubtitle,
                        trailingContent = {
                            NothingPillSwitch(
                                checked = recEnabled,
                                accentRed = recBlinking,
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
                        }
                    )
                    HorizontalDivider(
                        color = HairlineBorder,
                        thickness = 1.dp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                    NothingSettingRow(
                        title = "Configure tally",
                        subtitle = "Target, blink style, mode & watcher",
                        trailingText = "$targetLabel · $briPct%",
                        showChevron = true,
                        onClick = { showRecConfigSheet = true }
                    )
                }
            }

            // Collapsed-by-default Diagnostics Accordion (raw logs tucked cleanly away)
            item {
                val watcherActive = watcherConnected || cameraWatcherEnabled
                NothingAccordionCard(
                    title = "Diagnostics",
                    subtitle = if (watcherActive) "Watcher enabled · tap for live logs" else "Tap to inspect camera & mic logs",
                    expanded = recDiagnosticsExpanded,
                    onToggle = { recDiagnosticsExpanded = !recDiagnosticsExpanded }
                ) {
                    val displayFgPkg = if (watcherConnected && watcherFgPkg != "NONE") watcherFgPkg else recFgPkg
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(VoidBlack)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                            .padding(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            DiagLine("Service", if (recServiceRunning) "Running" else "Stopped", recServiceRunning)
                            DiagLine("Rear Cam", if (recRearCamOpen) "Open" else "Closed", recRearCamOpen)
                            DiagLine("micActive", "$recMicActive", recMicActive)
                            DiagLine("Glyph", if (recBlinking || recPreviewRunning) "Blinking" else "Idle", recBlinking || recPreviewRunning, red = true)
                            DiagLine("fgPkg", displayFgPkg, displayFgPkg == CameraWatcherAccessibilityService.STOCK_CAMERA_PACKAGE, red = displayFgPkg == CameraWatcherAccessibilityService.STOCK_CAMERA_PACKAGE)
                            DiagLine("lastCameraEvent", recLastCameraEvent, recLastCameraEvent != "NONE")
                            DiagLine(
                                "activeCamIds",
                                if (recActiveCamIds.isEmpty()) "[]" else recActiveCamIds.sorted().joinToString(prefix = "[", postfix = "]"),
                                recActiveCamIds.isNotEmpty()
                            )
                            if (watcherConnected || usageAccessGranted) {
                                DiagLine("Nothing Cam", if (recNothingCamActive) "Yes" else "No", recNothingCamActive, red = recNothingCamActive)
                            }
                            DiagLine("stockRec", "$stockRec", stockRec, red = stockRec)
                            DiagLine("matchedText", "\"$matchedText\"", matchedText.isNotEmpty())
                        }
                    }
                    StudioActionButton(
                        label = if (watcherActive) "Watcher Enabled" else "Enable Stock Camera Watcher",
                        primary = !watcherActive,
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    "Settings → Accessibility → Glyph3A Stock Camera Watcher",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Clean Nothing OS Shake to Glyph Card (secondary controls collapse when OFF)
            item {
                val sensPct = (shakeSensitivity * 100f).roundToInt()
                val briPct = (shakeBrightness * 100f).roundToInt()
                val shakeSubtitle = when {
                    shakeOutputActive -> "Triggered · ${shakeMode.label}"
                    shakeServiceRunning || shakeEnabled -> "Armed · ${shakeMode.label}"
                    else -> "Shake phone to trigger rear LEDs"
                }

                FrostedCard(
                    borderColor = if (shakeOutputActive) NothingRed else HairlineBorder
                ) {
                    SectionHeader(
                        title = "SHAKE TO GLYPH",
                        trailing = when {
                            shakeOutputActive -> "LIVE"
                            shakeServiceRunning || shakeEnabled -> "ON"
                            else -> "OFF"
                        },
                        accentRed = shakeEnabled || shakeServiceRunning || shakeOutputActive
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    NothingSettingRow(
                        title = "Shake to Glyph",
                        subtitle = shakeSubtitle,
                        trailingContent = {
                            NothingPillSwitch(
                                checked = shakeEnabled,
                                accentRed = shakeOutputActive,
                                onCheckedChange = { checked ->
                                    if (checked) {
                                        if (ShakeGlyphService.hasNotificationPermission(context)) {
                                            scope.launch {
                                                app.animationStore.setShakeToGlyphEnabled(true)
                                                val started = ShakeGlyphService.start(context)
                                                if (!started) {
                                                    app.animationStore.setShakeToGlyphEnabled(false)
                                                    Toast.makeText(
                                                        context,
                                                        "Could not start Shake to Glyph",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                                ShakeGlyphTileService.requestUpdate(context)
                                            }
                                        } else {
                                            shakeNotifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    } else {
                                        scope.launch {
                                            app.animationStore.setShakeToGlyphEnabled(false)
                                            ShakeGlyphService.stop(context)
                                            ShakeGlyphTileService.requestUpdate(context)
                                        }
                                    }
                                }
                            )
                        }
                    )

                    AnimatedVisibility(
                        visible = shakeEnabled,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            HorizontalDivider(
                                color = HairlineBorder,
                                thickness = 1.dp,
                                modifier = Modifier.padding(top = 10.dp)
                            )

                            // Shake Mode selector
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SectionHeader(title = "SHAKE MODE")
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ShakeGlyphMode.entries.forEach { mode ->
                                        StudioChip(
                                            label = mode.label,
                                            selected = shakeMode == mode,
                                            onClick = {
                                                scope.launch {
                                                    app.animationStore.setShakeGlyphMode(mode)
                                                    ShakeGlyphTileService.requestUpdate(context)
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                Text(
                                    text = shakeMode.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            // Sensitivity slider
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                SectionHeader(title = "SENSITIVITY", trailing = "$sensPct%")
                                StudioSlider(
                                    value = shakeSensitivity,
                                    valueRange = 0f..1f,
                                    onValueChange = { value ->
                                        scope.launch { app.animationStore.setShakeGlyphSensitivity(value) }
                                    }
                                )
                            }

                            // Brightness slider
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                SectionHeader(title = "BRIGHTNESS", trailing = "$briPct%")
                                StudioSlider(
                                    value = shakeBrightness,
                                    valueRange = 0.15f..1.0f,
                                    onValueChange = { value ->
                                        scope.launch { app.animationStore.setShakeGlyphBrightness(value) }
                                    }
                                )
                            }

                            // Allow when screen is locked toggle
                            NothingSettingRow(
                                title = "Allow when locked",
                                subtitle = "Detect shakes with screen off or locked",
                                trailingContent = {
                                    NothingPillSwitch(
                                        checked = shakeAllowLocked,
                                        onCheckedChange = { allowed ->
                                            scope.launch { app.animationStore.setShakeGlyphAllowLocked(allowed) }
                                        }
                                    )
                                }
                            )

                            HorizontalDivider(color = HairlineBorder, thickness = 1.dp)

                            // Optional 1-tap Quick Settings Tile pin shortcut
                            NothingSettingRow(
                                title = "Add Shake Glyph tile",
                                subtitle = "Toggle directly from Quick Settings",
                                trailingText = "Pin",
                                showChevron = true,
                                onClick = {
                                    val sbm = context.getSystemService(StatusBarManager::class.java)
                                    if (sbm != null) {
                                        sbm.requestAddTileService(
                                            ComponentName(context, ShakeGlyphTileService::class.java),
                                            context.getString(R.string.shake_tile_label),
                                            Icon.createWithResource(context, R.drawable.ic_glyph_tile),
                                            context.mainExecutor
                                        ) { resultCode ->
                                            val msg = if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) {
                                                "Shake Glyph tile added"
                                            } else {
                                                "Drag Shake Glyph from Edit Tiles"
                                            }
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        Toast.makeText(context, "Add Shake Glyph from Quick Settings edit", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Battery Gauge
            item {
                FrostedCard {
                    SectionHeader(
                        title = "BATTERY",
                        trailing = if (isCharging) "CHARGING" else "ARC C"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    NothingSettingRow(
                        title = "$batteryPercent%",
                        subtitle = "Map live battery level onto C1–C20",
                        trailingContent = {
                            NothingPillSwitch(
                                checked = batteryGaugeActive,
                                onCheckedChange = { on ->
                                    if (on) {
                                        app.stopActiveGenerators(clearHardware = false)
                                        app.utilityEngine.startBatteryGauge()
                                    } else {
                                        app.utilityEngine.stopBatteryGauge(clearHardware = true)
                                    }
                                }
                            )
                        }
                    )
                }
            }

            // Focus Timer
            item {
                val mm = timerRemainingSec / 60
                val ss = timerRemainingSec % 60
                FrostedCard {
                    SectionHeader(
                        title = "FOCUS TIMER",
                        trailing = if (timerRunning) "RUNNING" else "READY",
                        accentRed = timerRunning
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "%02d:%02d".format(mm, ss),
                            style = MaterialTheme.typography.displaySmall,
                            color = if (timerRunning) NothingRed else TextPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                        StudioActionButton(
                            label = if (timerRunning) "Pause" else "Start",
                            primary = !timerRunning,
                            onClick = {
                                if (timerRunning) {
                                    app.utilityEngine.pauseTimer()
                                } else {
                                    app.stopActiveGenerators(clearHardware = false)
                                    app.utilityEngine.startTimer()
                                }
                            }
                        )
                    }
                    HorizontalDivider(
                        color = HairlineBorder,
                        thickness = 1.dp,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                    NothingSettingRow(
                        title = "Timer options",
                        subtitle = if (flipToGlyphEnabled) "Flip-to-Glyph on · presets & reset" else "Presets, Flip-to-Glyph & reset",
                        trailingText = if (timerDurationSec < 60) "${timerDurationSec}s" else "${timerDurationSec / 60}m",
                        showChevron = true,
                        onClick = { showTimerSheet = true }
                    )
                }
            }

            // System Gauges (clean single-column capsule rows)
            item {
                FrostedCard {
                    SectionHeader(
                        title = "SYSTEM",
                        trailing = if (notifAccessGranted) "ON" else "OPTIONAL"
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    NothingSettingRow(
                        title = "Volume mirror",
                        subtitle = "Show media volume on Arc C",
                        trailingContent = {
                            NothingPillSwitch(
                                checked = volumeMirrorEnabled,
                                onCheckedChange = { checked ->
                                    app.systemFeedbackEngine.setVolumeMirrorEnabled(checked)
                                    scope.launch { app.animationStore.setVolumeMirrorEnabled(checked) }
                                }
                            )
                        }
                    )
                    HorizontalDivider(color = HairlineBorder, thickness = 1.dp, modifier = Modifier.padding(vertical = 6.dp))
                    NothingSettingRow(
                        title = "Progress mirror",
                        subtitle = "Downloads & transfers on Arc C",
                        trailingContent = {
                            NothingPillSwitch(
                                checked = notifProgressEnabled,
                                onCheckedChange = { checked ->
                                    scope.launch { app.animationStore.setNotifProgressEnabled(checked) }
                                }
                            )
                        }
                    )
                    HorizontalDivider(color = HairlineBorder, thickness = 1.dp, modifier = Modifier.padding(vertical = 6.dp))
                    NothingSettingRow(
                        title = "Notification access",
                        subtitle = if (notifAccessGranted) "Listener active" else "Required for progress & VIP rules",
                        trailingText = if (notifAccessGranted) "On" else "Grant",
                        showChevron = true,
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    )
                    HorizontalDivider(color = HairlineBorder, thickness = 1.dp, modifier = Modifier.padding(vertical = 6.dp))
                    NothingSettingRow(
                        title = "VIP rules",
                        subtitle = if (vipRules.isEmpty()) "Bind sender or app to a pattern" else "${vipRules.size} active rule(s)",
                        trailingText = "Add",
                        showChevron = true,
                        onClick = {
                            vipKeyword = ""
                            selectedVipTargetIdx = 0
                            showAddVipDialog = true
                        }
                    )
                    if (vipRules.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            vipRules.forEach { rule ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(VoidBlack)
                                        .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp))
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = rule.matchText,
                                            fontFamily = SansFamily,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 13.sp,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = rule.sequenceName,
                                            fontFamily = SansFamily,
                                            fontSize = 11.5.sp,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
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

            // Quick Settings Tile + Widget
            item {
                val lastSeqName = sequences.find { it.id == lastSequenceId }?.name
                    ?: sequences.firstOrNull()?.name
                    ?: "Last preset"
                FrostedCard {
                    SectionHeader(title = "SHORTCUTS", trailing = "GLYPH3A")
                    Spacer(modifier = Modifier.height(8.dp))
                    NothingSettingRow(
                        title = "Quick Settings tile",
                        subtitle = if (quickTileMode == QuickTileMode.LAST_SEQUENCE) lastSeqName else quickTileMode.label,
                        trailingText = "Change",
                        showChevron = true,
                        onClick = { showTileModeSheet = true }
                    )
                    HorizontalDivider(color = HairlineBorder, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))
                    NothingSettingRow(
                        title = "Add Glyph3A tile",
                        subtitle = "Pin to notification shade",
                        showChevron = true,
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
                        }
                    )
                    HorizontalDivider(color = HairlineBorder, thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))
                    NothingSettingRow(
                        title = "Home-screen widget",
                        subtitle = "Torch, preset & all-off (4×1)",
                        trailingText = "Pin",
                        showChevron = true,
                        onClick = {
                            val awm = AppWidgetManager.getInstance(context)
                            val provider = ComponentName(context, GlyphWidgetReceiver::class.java)
                            if (awm.isRequestPinAppWidgetSupported) {
                                awm.requestPinAppWidget(provider, null, null)
                            } else {
                                Toast.makeText(
                                    context,
                                    "Long-press home screen → Widgets → GlyphStudio",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    )
                }
            }
        } else if (section == 1) {
            // ==================== FLEX ====================

            item {
                FrostedCard {
                    SectionHeader(
                        title = "EXTRAS",
                        trailing = if (bedsidePreview) "PREVIEW" else "AMBIENT",
                        accentRed = bedsidePreview
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    NothingSettingRow(
                        title = "Bedside charging",
                        subtitle = bedsideStatus,
                        trailingContent = {
                            NothingPillSwitch(
                                checked = bedsideEnabled,
                                onCheckedChange = { checked ->
                                    app.flexEngine.setBedsideEnabled(checked)
                                    scope.launch { app.animationStore.setBedsideModeEnabled(checked) }
                                }
                            )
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

            item {
                FrostedCard {
                    SectionHeader(
                        title = "RADAR",
                        trailing = if (radarRunning) "$radarDeviceCount FOUND" else "A + C",
                        accentRed = radarRunning
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    NothingSettingRow(
                        title = "Wi-Fi & BLE sweep",
                        subtitle = radarStatus,
                        trailingContent = {
                            NothingPillSwitch(
                                checked = radarRunning,
                                accentRed = radarRunning,
                                onCheckedChange = { on ->
                                    if (!on) {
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
                                }
                            )
                        }
                    )
                }
            }

            item {
                FrostedCard {
                    SectionHeader(
                        title = "CAMERA",
                        trailing = shutterStatus.uppercase(),
                        accentRed = shutterRunning
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    NothingSettingRow(
                        title = "Shutter countdown",
                        subtitle = "Circular sweep ending in 36-LED flash",
                        trailingText = "${shutterCountdownSec}s",
                        showChevron = true,
                        onClick = { showShutterSheet = true }
                    )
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

            item {
                val pct = (softboxBrightness * 100f).roundToInt()
                FrostedCard {
                    SectionHeader(
                        title = "SOFTBOX",
                        trailing = "$pct%",
                        accentRed = softboxActive
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    NothingSettingRow(
                        title = "Ring fill light",
                        subtitle = "Flicker-free solid 36-LED glow",
                        trailingContent = {
                            NothingPillSwitch(
                                checked = softboxActive,
                                onCheckedChange = { on ->
                                    if (on) app.stopActiveGenerators(clearHardware = false)
                                    app.flexEngine.toggleSoftbox(on)
                                }
                            )
                        }
                    )
                    StudioSlider(
                        value = softboxBrightness,
                        valueRange = 0.10f..1.0f,
                        onValueChange = { value ->
                            app.flexEngine.setSoftboxBrightness(value)
                            scope.launch { app.animationStore.setSoftboxBrightness(value) }
                        }
                    )
                }
            }

            item {
                val morseRunning by app.playEngine.morseRunning.collectAsState()
                FrostedCard {
                    SectionHeader(title = "BEACON", trailing = if (morseRunning) "TX" else "SOS")
                    Spacer(modifier = Modifier.height(8.dp))
                    NothingSettingRow(
                        title = "Quick SOS Morse",
                        subtitle = "Custom text available under Play → Extras",
                        trailingContent = {
                            NothingPillSwitch(
                                checked = morseRunning,
                                accentRed = morseRunning,
                                onCheckedChange = { on ->
                                    if (on) {
                                        app.stopActiveGenerators(clearHardware = false)
                                        app.playEngine.startMorse("SOS")
                                    } else {
                                        app.playEngine.stopMorse(clearHardware = true)
                                    }
                                }
                            )
                        }
                    )
                }
            }
        } else {
            // ==================== BRIDGE (JARVISAGENT) ====================

            item {
                FrostedCard {
                    SectionHeader(
                        title = "BRIDGE",
                        trailing = if (thermalActive) "ALERT" else if (jarvisEnabled) "READY" else "PAUSED",
                        accentRed = thermalActive || lastTtsLevel > 0.02f
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    NothingSettingRow(
                        title = "JarvisAgent bridge",
                        subtitle = bridgeStatus + (lastTempC?.let { " · ${"%.1f".format(it)}°C" } ?: ""),
                        trailingContent = {
                            NothingPillSwitch(
                                checked = jarvisEnabled,
                                onCheckedChange = { checked ->
                                    scope.launch { app.animationStore.setJarvisBridgeEnabled(checked) }
                                    if (!checked) app.systemFeedbackEngine.clearJarvisOverride()
                                }
                            )
                        }
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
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

                NothingAccordionCard(
                    title = "Intent actions",
                    subtitle = "ADB broadcast commands for testing",
                    expanded = bridgeIntentsExpanded,
                    onToggle = { bridgeIntentsExpanded = !bridgeIntentsExpanded }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(VoidBlack)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                            .padding(14.dp)
                    ) {
                        Text(
                            text = cmdSpec,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = TextSecondary,
                            lineHeight = 15.sp
                        )
                    }
                    StudioActionButton(
                        label = "Copy commands",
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

        item { Spacer(modifier = Modifier.height(6.dp)) }
    }

    // ==================== BOTTOM SHEETS ====================

    if (showRecConfigSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val briPct = (recBrightness * 100f).roundToInt()
        val watcherActive = watcherConnected || cameraWatcherEnabled

        ModalBottomSheet(
            onDismissRequest = { showRecConfigSheet = false },
            sheetState = sheetState,
            containerColor = SurfaceObsidian,
            scrimColor = Color.Black.copy(alpha = 0.72f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 10.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "REC INDICATOR",
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    softWrap = false
                )

                // Target Pixel Picker (31..35 or Full B)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(
                        title = "TARGET PIXEL",
                        trailing = if (recPixel == RecordingIndicatorDefaults.FULL_B_STRIP) "B1–B5" else "B${recPixel - 30}"
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        (31..35).forEach { idx ->
                            StudioChip(
                                label = "$idx",
                                selected = recPixel == idx,
                                padding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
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
                            padding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                            onClick = {
                                scope.launch {
                                    app.animationStore.setRecIndicatorPixel(RecordingIndicatorDefaults.FULL_B_STRIP)
                                }
                                app.flashIndicatorPixel(RecordingIndicatorDefaults.FULL_B_STRIP, recBrightness)
                            },
                            modifier = Modifier.weight(1.35f)
                        )
                    }
                }

                // Blink Style
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(title = "BLINK STYLE")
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
                }

                // Brightness
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SectionHeader(title = "BRIGHTNESS", trailing = "$briPct%")
                    StudioSlider(
                        value = recBrightness,
                        valueRange = 0.10f..1.0f,
                        onValueChange = { value ->
                            scope.launch { app.animationStore.setRecIndicatorBrightness(value) }
                        }
                    )
                }

                // Detection Mode
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(title = "DETECTION")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RecordingDetectionMode.entries.forEach { mode ->
                            StudioChip(
                                label = mode.label,
                                selected = recMode == mode,
                                padding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                                onClick = {
                                    scope.launch { app.animationStore.setRecIndicatorMode(mode) }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Text(
                        text = recMode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }

                // Stock Camera Watcher
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(VoidBlack)
                        .border(
                            1.dp,
                            if (watcherActive) ConnectedGreen.copy(alpha = 0.55f) else HairlineBorder,
                            RoundedCornerShape(18.dp)
                        )
                        .clickable {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    "Settings → Accessibility → Glyph3A Stock Camera Watcher",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    NothingSettingRow(
                        title = "Stock Camera Watcher",
                        subtitle = "Required for Nothing Camera video-only",
                        trailingText = if (watcherActive) "On" else "Enable",
                        accentRed = !watcherActive
                    )
                }

                StudioActionButton(
                    label = if (recPreviewRunning) "Testing…" else "Test Blink (3s)",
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
        }
    }

    if (showTimerSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showTimerSheet = false },
            sheetState = sheetState,
            containerColor = SurfaceObsidian,
            scrimColor = Color.Black.copy(alpha = 0.72f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 10.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "FOCUS TIMER",
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    softWrap = false
                )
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
                NothingSettingRow(
                    title = "Flip-to-Glyph trigger",
                    subtitle = "Auto-starts countdown face-down",
                    trailingContent = {
                        NothingPillSwitch(
                            checked = flipToGlyphEnabled,
                            onCheckedChange = { checked ->
                                app.utilityEngine.setFlipToGlyphEnabled(checked)
                                scope.launch { app.animationStore.setFlipFocusEnabled(checked) }
                            }
                        )
                    }
                )
                StudioActionButton(
                    label = "Reset timer",
                    danger = true,
                    onClick = {
                        app.utilityEngine.stopTimer(clearHardware = true)
                        showTimerSheet = false
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showTileModeSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showTileModeSheet = false },
            sheetState = sheetState,
            containerColor = SurfaceObsidian,
            scrimColor = Color.Black.copy(alpha = 0.72f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 10.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "TILE MODE",
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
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
                            showTileModeSheet = false
                            Toast.makeText(context, "Glyph3A mode: ${mode.label}", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (showShutterSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showShutterSheet = false },
            sheetState = sheetState,
            containerColor = SurfaceObsidian,
            scrimColor = Color.Black.copy(alpha = 0.72f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 10.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "SHUTTER DELAY",
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    softWrap = false
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    listOf(3, 5, 10).forEach { sec ->
                        StudioChip(
                            label = "${sec}s",
                            selected = shutterCountdownSec == sec,
                            onClick = {
                                app.flexEngine.setShutterCountdownSeconds(sec)
                                showShutterSheet = false
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }

    if (showConnectionSheet) {
        ConnectionInfoSheet(
            connectionState = connectionState,
            lastError = lastError,
            onReconnect = { app.glyphController.reconnect() },
            onDismiss = { showConnectionSheet = false }
        )
    }

    if (showAddVipDialog) {
        val targets = remember(sequences, animations) {
            sequences.map { Triple(it.id, it.name, true) } +
                animations.map { Triple(it.id, it.name, false) }
        }
        AlertDialog(
            onDismissRequest = { showAddVipDialog = false },
            containerColor = SurfaceObsidian,
            shape = RoundedCornerShape(26.dp),
            title = {
                Text(
                    text = "Add VIP rule",
                    fontFamily = SansFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 18.sp,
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
                    Text("Pattern", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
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
                    Text("Save", color = GlyphWhite, maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddVipDialog = false }) {
                    Text("Cancel", color = TextSecondary, maxLines = 1, softWrap = false)
                }
            }
        )
    }

    if (showResetDialog) {
        ResetConfirmDialog(
            tabName = "Tools",
            summary = "Stops Recording Indicator, Shake to Glyph & active gauges, resets Focus Timer to 25:00, clears VIP rules & system toggles, turns off Bedside/Softbox, and reverts Glyph3A tile mode to Visualizer.",
            onConfirm = {
                app.setQuickTileActiveMode(null)
                RecordingIndicatorService.stop(context)
                ShakeGlyphService.stop(context)
                app.stopIndicatorPreview()
                app.utilityEngine.resetToDefaults()
                app.flexEngine.resetToDefaults()
                app.systemFeedbackEngine.setVolumeMirrorEnabled(false)
                app.systemFeedbackEngine.clearJarvisOverride()
                scope.launch {
                    app.animationStore.setQuickTileMode(QuickTileMode.VISUALIZER)
                    app.animationStore.resetSystemFeedbackSettings()
                    GlyphQuickTileService.requestUpdate(context)
                    ShakeGlyphTileService.requestUpdate(context)
                }
                showResetDialog = false
                Toast.makeText(context, "Tools reset to original settings", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showResetDialog = false }
        )
    }
}

@Composable
private fun DiagLine(
    label: String,
    value: String,
    active: Boolean,
    red: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = TextSecondary,
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = value,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = when {
                active && red -> NothingRed
                active -> TextPrimary
                else -> TextSecondary
            },
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}
