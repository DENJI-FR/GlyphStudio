package com.glyphstudio.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.RingtoneManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.data.ComposerHit
import com.glyphstudio.app.data.QrDropPayload
import com.glyphstudio.app.data.QrPatternCodec
import com.glyphstudio.app.ui.components.FrostedCard
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.MinimalTabRow
import com.glyphstudio.app.ui.components.ResetConfirmDialog
import com.glyphstudio.app.ui.components.ResetSettingsButton
import com.glyphstudio.app.ui.components.SectionHeader
import com.glyphstudio.app.ui.components.StudioActionButton
import com.glyphstudio.app.ui.components.StudioChip
import com.glyphstudio.app.ui.components.StudioSlider
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.NothingRedDim
import com.glyphstudio.app.ui.theme.SurfaceElevated
import com.glyphstudio.app.ui.theme.SurfaceFrosted
import com.glyphstudio.app.ui.theme.TextMuted
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class SystemRingtoneItem(val title: String, val uri: Uri)

/**
 * Composer tab combining:
 * 1. Ringtone / Audio Import & Live Tap-to-Record 36-Pixel Sequencer
 * 2. Existing Frame-by-Frame Animator (accessible cleanly via top pill switcher)
 */
@Composable
fun ComposerScreen(app: GlyphStudioApp) {
    var section by remember { mutableIntStateOf(0) } // 0 = Sequencer, 1 = Frames

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack)
    ) {
        MinimalTabRow(
            tabs = listOf("Sequencer", "Frames"),
            selectedIndex = section,
            onSelect = { idx ->
                section = idx
                if (idx == 0) {
                    app.playbackEngine.stop(clearHardware = false)
                } else {
                    app.composerEngine.pause()
                }
            },
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 6.dp)
        )

        if (section == 0) {
            RingtoneSequencerContent(app = app)
        } else {
            AnimatorScreen(app = app)
        }
    }
}

@Composable
private fun RingtoneSequencerContent(app: GlyphStudioApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = app.composerEngine

    val sequence by engine.sequence.collectAsState()
    val waveform by engine.waveform.collectAsState()
    val isLoadingWave by engine.isLoadingWaveform.collectAsState()
    val isPlaying by engine.isPlaying.collectAsState()
    val isRecording by engine.isRecording.collectAsState()
    val isLooping by engine.isLooping.collectAsState()
    val overdub by engine.overdubEnabled.collectAsState()
    val eraseMode by engine.eraseMode.collectAsState()
    val speed by engine.playbackSpeed.collectAsState()
    val brushBrightness by engine.brushBrightness.collectAsState()
    val positionMs by engine.positionMs.collectAsState()
    val statusMessage by engine.statusMessage.collectAsState()

    val liveFrame by app.glyphController.frame.collectAsState()
    val masterBrightness by app.glyphController.masterBrightness.collectAsState()
    val savedSequences by app.animationStore.composerSequencesFlow.collectAsState(initial = emptyList())

    var showRingtonePicker by remember { mutableStateOf(false) }
    var ringtones by remember { mutableStateOf<List<SystemRingtoneItem>>(emptyList()) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportJson by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }
    var importJson by remember { mutableStateOf("") }
    var showResetDialog by remember { mutableStateOf(false) }
    var showQrExportDialog by remember { mutableStateOf(false) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var qrSubtitle by remember { mutableStateOf("") }
    var showQrScanDialog by remember { mutableStateOf(false) }

    val handleQrBitmap: (Bitmap?) -> Unit = { bmp ->
        if (bmp != null) {
            QrPatternCodec.scanBitmap(bmp)
                .onSuccess { raw ->
                    QrPatternCodec.decodePayload(raw)
                        .onSuccess { payload ->
                            when (payload) {
                                is QrDropPayload.StaticFrame -> {
                                    app.stopActiveGenerators(clearHardware = false)
                                    app.glyphController.setChannels(payload.channels)
                                    Toast.makeText(context, "QR 36-pixel pattern applied", Toast.LENGTH_SHORT).show()
                                }

                                is QrDropPayload.Sequence -> {
                                    app.stopActiveGenerators(clearHardware = false)
                                    engine.loadSequence(payload.sequence, autoPlay = false)
                                    scope.launch { app.animationStore.upsertComposerSequence(payload.sequence) }
                                    Toast.makeText(context, "QR sequence \"${payload.sequence.name}\" imported", Toast.LENGTH_SHORT).show()
                                }

                                is QrDropPayload.Animation -> {
                                    scope.launch {
                                        app.animationStore.upsertAnimation(payload.animation)
                                        app.stopActiveGenerators(clearHardware = false)
                                        app.playbackEngine.play(payload.animation)
                                    }
                                    Toast.makeText(context, "QR animation \"${payload.animation.name}\" playing", Toast.LENGTH_SHORT).show()
                                }
                            }
                            showQrScanDialog = false
                        }
                        .onFailure { err ->
                            Toast.makeText(context, "Invalid QR payload: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                }
                .onFailure {
                    Toast.makeText(context, "No QR code found in image", Toast.LENGTH_SHORT).show()
                }
        }
    }

    val qrCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bmp -> handleQrBitmap(bmp) }

    val qrGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val bmp = runCatching {
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
            handleQrBitmap(bmp)
        }
    }

    val openAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            app.stopActiveGenerators(clearHardware = false)
            engine.loadAudio(uri)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            // Pause recorder cleanly when leaving screen unless launched by Quick Settings Tile.
            if (!app.isQuickTileActive()) {
                engine.pause()
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Header + Status
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Composer", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = statusMessage ?: "Tap or drag pixels to record",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isRecording) NothingRed else TextMuted,
                        maxLines = 1
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StudioChip(
                        label = "New",
                        selected = false,
                        onClick = { engine.newEmptySequence() }
                    )
                    ResetSettingsButton(
                        compact = true,
                        onClick = { showResetDialog = true }
                    )
                }
            }
        }

        // Audio Import Row (SAF OpenDocument + RingtoneManager)
        item {
            FrostedCard(padding = 12.dp) {
                SectionHeader(
                    title = "Audio Source",
                    trailing = formatMs(sequence.durationMs)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = sequence.audioName,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = TextPrimary,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconActionPill(
                        icon = Icons.Outlined.AudioFile,
                        label = "Audio File",
                        onClick = {
                            openAudioLauncher.launch(arrayOf("audio/*", "application/ogg"))
                        },
                        modifier = Modifier.weight(1f)
                    )
                    IconActionPill(
                        icon = Icons.Outlined.LibraryMusic,
                        label = "Ringtones",
                        onClick = {
                            ringtones = loadSystemRingtones(context)
                            showRingtonePicker = true
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Minimal Waveform Bar with Hit Markers & Scrub Playhead
        item {
            FrostedCard(padding = 12.dp, borderColor = if (isRecording) NothingRed.copy(alpha = 0.7f) else HairlineBorder) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isLoadingWave) "ANALYZING WAVEFORM…" else "${formatMs(positionMs)} / ${formatMs(sequence.durationMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isRecording) NothingRed else TextPrimary
                    )
                    Text(
                        text = "${sequence.hits.size} HITS • ${speed}x",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))

                WaveformScrubBar(
                    peaks = waveform,
                    hits = sequence.hits,
                    positionMs = positionMs,
                    durationMs = sequence.durationMs,
                    isRecording = isRecording,
                    onSeek = { ms -> engine.seekTo(ms) }
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Transport Bar: Record / Play-Pause / Stop / Loop / 0.5x Speed
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Nothing Red ● Record button
                    Box(
                        modifier = Modifier
                            .weight(1.15f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isRecording) NothingRed else NothingRedDim)
                            .border(1.dp, NothingRed, RoundedCornerShape(12.dp))
                            .clickable {
                                if (isRecording) {
                                    engine.pause()
                                } else {
                                    app.stopActiveGenerators(clearHardware = false)
                                    engine.play(record = true)
                                }
                            }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.FiberManualRecord,
                                contentDescription = "Record",
                                tint = if (isRecording) GlyphWhite else NothingRed,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (isRecording) "STOP REC" else "REC",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                color = if (isRecording) GlyphWhite else NothingRed
                            )
                        }
                    }

                    // Play / Pause
                    Box(
                        modifier = Modifier
                            .weight(1.05f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isPlaying && !isRecording) GlyphWhite else SurfaceElevated)
                            .border(1.dp, if (isPlaying && !isRecording) GlyphWhite else HairlineBorder, RoundedCornerShape(12.dp))
                            .clickable {
                                if (isPlaying) {
                                    engine.pause()
                                } else {
                                    app.stopActiveGenerators(clearHardware = false)
                                    engine.play(record = false)
                                }
                            }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (isPlaying && !isRecording) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = "Play or Pause",
                                tint = if (isPlaying && !isRecording) VoidBlack else TextPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isPlaying && !isRecording) "PAUSE" else "PLAY",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                color = if (isPlaying && !isRecording) VoidBlack else TextPrimary
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                            .clickable { engine.stop(clearHardware = true) }
                            .padding(10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Stop,
                            contentDescription = "Stop",
                            tint = TextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    StudioChip(
                        label = if (speed < 0.75f) "0.5x" else "1.0x",
                        selected = speed < 0.75f,
                        accentColor = GlyphWhite,
                        selectedTextColor = VoidBlack,
                        onClick = { engine.setPlaybackSpeed(if (speed < 0.75f) 1.0f else 0.5f) }
                    )

                    StudioChip(
                        label = "Loop",
                        selected = isLooping,
                        onClick = { engine.setLooping(!isLooping) }
                    )
                }
            }
        }

        // Live 36-Segment Tap/Hold/Drag Recording Canvas
        item {
            FrostedCard(
                padding = 12.dp,
                borderColor = if (isRecording) NothingRed.copy(alpha = 0.75f) else HairlineBorder
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isRecording) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(NothingRed)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = when {
                                eraseMode -> "ERASE MODE • TAP HIT SEGMENT"
                                isRecording -> "LIVE REC • TAP, HOLD OR DRAG"
                                else -> "LIVE PREVIEW • TAP OR DRAG"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isRecording || eraseMode) NothingRed else TextSecondary
                        )
                    }
                    Text(
                        text = "BRI ${(brushBrightness * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextPrimary
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphRingCanvas(
                        frame = liveFrame,
                        masterBrightness = masterBrightness,
                        interactive = true,
                        showCameraModule = true,
                        showLabels = true,
                        showArcGuides = true,
                        onSegmentPressStart = { ch -> engine.onSegmentPressStart(ch) },
                        onSegmentPressMove = { prev, next -> engine.onSegmentPressMove(prev, next) },
                        onSegmentPressEnd = { ch -> engine.onSegmentPressEnd(ch) }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Record tools: Overdub / Erase / Undo Last Hit / Clear + Brightness
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StudioChip(
                        label = "Overdub",
                        selected = overdub,
                        accentColor = NothingRed,
                        selectedTextColor = GlyphWhite,
                        onClick = { engine.setOverdub(!overdub) },
                        modifier = Modifier.weight(1f)
                    )
                    StudioChip(
                        label = "Erase",
                        selected = eraseMode,
                        accentColor = NothingRed,
                        selectedTextColor = GlyphWhite,
                        onClick = { engine.setEraseMode(!eraseMode) },
                        modifier = Modifier.weight(0.9f)
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                            .clickable(enabled = sequence.hits.isNotEmpty()) { engine.undoLastHit() }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Undo,
                                contentDescription = "Undo last hit",
                                tint = if (sequence.hits.isNotEmpty()) TextPrimary else TextMuted,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "UNDO",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                color = if (sequence.hits.isNotEmpty()) TextPrimary else TextMuted
                            )
                        }
                    }
                    StudioChip(
                        label = "Clear",
                        selected = false,
                        onClick = { engine.clearHits() }
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
                StudioSlider(
                    value = brushBrightness,
                    valueRange = 0.1f..1f,
                    onValueChange = { engine.setBrushBrightness(it) }
                )
            }
        }

        // Save / Export / Import JSON & Saved Sequences
        item {
            FrostedCard(padding = 12.dp) {
                SectionHeader(title = "Sequences & JSON", trailing = "${savedSequences.size} SAVED")
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StudioActionButton(
                        label = "Save",
                        primary = true,
                        onClick = {
                            saveName = sequence.name.ifBlank { "Ringtone ${savedSequences.size + 1}" }
                            showSaveDialog = true
                        },
                        modifier = Modifier.weight(1f)
                    )
                    IconActionPill(
                        icon = Icons.Outlined.Upload,
                        label = "Export",
                        onClick = {
                            exportJson = app.animationStore.exportSequenceAsJson(sequence)
                            showExportDialog = true
                        },
                        modifier = Modifier.weight(1f)
                    )
                    IconActionPill(
                        icon = Icons.Outlined.Download,
                        label = "Import",
                        onClick = {
                            importJson = ""
                            showImportDialog = true
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconActionPill(
                        icon = Icons.Outlined.QrCode2,
                        label = "QR Seq",
                        onClick = {
                            QrPatternCodec.encodeSequence(sequence)
                                .onSuccess { payload ->
                                    QrPatternCodec.renderQrBitmap(payload)
                                        .onSuccess { bmp ->
                                            qrBitmap = bmp
                                            qrSubtitle = "${sequence.name} (${sequence.hits.size} hits)"
                                            showQrExportDialog = true
                                        }
                                        .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                                }
                                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    IconActionPill(
                        icon = Icons.Outlined.QrCode2,
                        label = "QR Frame",
                        onClick = {
                            val payload = QrPatternCodec.encodeFrame(liveFrame)
                            QrPatternCodec.renderQrBitmap(payload)
                                .onSuccess { bmp ->
                                    qrBitmap = bmp
                                    qrSubtitle = "36-pixel snapshot (GPF1)"
                                    showQrExportDialog = true
                                }
                                .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show() }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    IconActionPill(
                        icon = Icons.Outlined.QrCodeScanner,
                        label = "Scan QR",
                        onClick = { showQrScanDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (savedSequences.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(savedSequences, key = { it.id }) { item ->
                            val isCurrent = item.id == sequence.id
                            Column(
                                modifier = Modifier
                                    .width(142.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(VoidBlack)
                                    .border(1.dp, if (isCurrent) NothingRed else HairlineBorder, RoundedCornerShape(12.dp))
                                    .clickable {
                                        app.stopActiveGenerators(clearHardware = false)
                                        engine.loadSequence(item, autoPlay = false)
                                        scope.launch { app.animationStore.setLastSequenceId(item.id) }
                                    }
                                    .padding(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = item.name,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp,
                                        color = if (isCurrent) NothingRed else TextPrimary,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Delete sequence",
                                        tint = NothingRed,
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable {
                                                scope.launch { app.animationStore.deleteComposerSequence(item.id) }
                                            }
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${item.hits.size} hits • ${formatMs(item.durationMs)}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                    color = TextMuted
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRingtonePicker) {
        AlertDialog(
            onDismissRequest = { showRingtonePicker = false },
            containerColor = SurfaceElevated,
            title = {
                Text("SYSTEM RINGTONES", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            },
            text = {
                if (ringtones.isEmpty()) {
                    Text("No system ringtones found.", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.height(280.dp)) {
                        items(ringtones, key = { it.uri.toString() }) { item ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showRingtonePicker = false
                                        app.stopActiveGenerators(clearHardware = false)
                                        engine.loadAudio(item.uri, explicitName = item.title)
                                    }
                                    .padding(vertical = 10.dp)
                            ) {
                                Text(
                                    text = item.title,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = TextPrimary,
                                    maxLines = 1
                                )
                            }
                            HorizontalDivider(color = HairlineBorder, thickness = 0.5.dp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRingtonePicker = false }) {
                    Text("CLOSE", color = TextSecondary, fontFamily = FontFamily.Monospace)
                }
            }
        )
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = SurfaceElevated,
            title = { Text("SAVE SEQUENCE", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp) },
            text = {
                OutlinedTextField(
                    value = saveName,
                    onValueChange = { saveName = it },
                    label = { Text("Sequence name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = saveName.trim().ifBlank { "Ringtone Sequence" }
                    engine.setSequenceName(clean)
                    val snapshot = engine.sequence.value.copy(name = clean)
                    scope.launch { app.animationStore.upsertComposerSequence(snapshot) }
                    showSaveDialog = false
                    Toast.makeText(context, "Saved \"$clean\"", Toast.LENGTH_SHORT).show()
                }) {
                    Text("SAVE", color = GlyphWhite, fontFamily = FontFamily.Monospace)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text("CANCEL", color = TextSecondary, fontFamily = FontFamily.Monospace)
                }
            }
        )
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            containerColor = SurfaceElevated,
            title = { Text("EXPORT SEQUENCE JSON", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = exportJson,
                        onValueChange = {},
                        readOnly = true,
                        maxLines = 8,
                        textStyle = MaterialTheme.typography.labelSmall.copy(color = TextPrimary)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Glyph3A Sequence JSON", exportJson))
                            Toast.makeText(context, "JSON copied", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Outlined.ContentCopy, null, tint = GlyphWhite, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("COPY", color = GlyphWhite, fontFamily = FontFamily.Monospace)
                        }
                        TextButton(onClick = {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, exportJson)
                                putExtra(Intent.EXTRA_SUBJECT, "Glyph3A: ${sequence.name}")
                            }
                            context.startActivity(Intent.createChooser(intent, "Share Sequence JSON"))
                        }) {
                            Icon(Icons.Outlined.Share, null, tint = NothingRed, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("SHARE", color = NothingRed, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("DONE", color = GlyphWhite, fontFamily = FontFamily.Monospace)
                }
            }
        )
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = SurfaceElevated,
            title = { Text("IMPORT SEQUENCE JSON", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp) },
            text = {
                OutlinedTextField(
                    value = importJson,
                    onValueChange = { importJson = it },
                    label = { Text("Paste Composer JSON") },
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        app.animationStore.importSequenceFromJson(importJson)
                            .onSuccess { imported ->
                                engine.loadSequence(imported, autoPlay = false)
                                Toast.makeText(context, "Imported \"${imported.name}\"", Toast.LENGTH_SHORT).show()
                                showImportDialog = false
                            }
                            .onFailure { err ->
                                Toast.makeText(context, "Import failed: ${err.message}", Toast.LENGTH_LONG).show()
                            }
                    }
                }) {
                    Text("IMPORT", color = GlyphWhite, fontFamily = FontFamily.Monospace)
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) {
                    Text("CANCEL", color = TextSecondary, fontFamily = FontFamily.Monospace)
                }
            }
        )
    }

    if (showQrExportDialog && qrBitmap != null) {
        AlertDialog(
            onDismissRequest = { showQrExportDialog = false },
            containerColor = SurfaceElevated,
            title = {
                Text(
                    text = "QR Pattern Drop",
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Medium,
                    fontSize = 17.sp,
                    color = TextPrimary
                )
            },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(224.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White)
                            .padding(10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = qrBitmap!!.asImageBitmap(),
                            contentDescription = "GlyphStudio QR code",
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Text(
                        text = qrSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Text(
                        text = "Scan from another Phone (3a) via Composer → Scan QR.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showQrExportDialog = false }) {
                    Text("Done", color = GlyphWhite)
                }
            }
        )
    }

    if (showQrScanDialog) {
        AlertDialog(
            onDismissRequest = { showQrScanDialog = false },
            containerColor = SurfaceElevated,
            title = {
                Text(
                    text = "Scan QR Pattern",
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Medium,
                    fontSize = 17.sp,
                    color = TextPrimary
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Decode a GPF1 frame, GPS1 sequence, or GPA1 animation from another Phone (3a).",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    StudioActionButton(
                        label = "Take Photo of QR",
                        primary = true,
                        onClick = { qrCameraLauncher.launch(null) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    StudioActionButton(
                        label = "Pick QR Image",
                        onClick = { qrGalleryLauncher.launch("image/*") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showQrScanDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    if (showResetDialog) {
        ResetConfirmDialog(
            tabName = "Composer",
            summary = "Stops playback/recording, resets speed to 1.0x, Loop ON, Overdub ON, Erase OFF, brightness to 100%, unloads the current track, and clears unsaved hits. Your saved sequences are kept.",
            onConfirm = {
                app.setQuickTileActiveMode(null)
                engine.resetToDefaults()
                showResetDialog = false
                Toast.makeText(context, "Composer reset to original settings", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showResetDialog = false }
        )
    }
}

@Composable
private fun WaveformScrubBar(
    peaks: FloatArray,
    hits: List<ComposerHit>,
    positionMs: Long,
    durationMs: Long,
    isRecording: Boolean,
    onSeek: (Long) -> Unit
) {
    val safeDur = durationMs.coerceAtLeast(1L)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(VoidBlack)
            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
            .pointerInput(safeDur) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek((frac * safeDur).toLong())
                }
            }
            .pointerInput(safeDur) {
                detectHorizontalDragGestures { change, _ ->
                    val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek((frac * safeDur).toLong())
                    change.consume()
                }
            }
            .padding(horizontal = 6.dp, vertical = 8.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val count = peaks.size.coerceAtLeast(1)
            val step = w / count
            val barW = (step * 0.56f).coerceAtLeast(2f)
            val midY = h * 0.45f
            val playFrac = (positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
            val playX = w * playFrac

            // Minimal monochrome waveform bars
            for (i in 0 until count) {
                val amp = peaks[i].coerceIn(0.08f, 1f)
                val barH = amp * (h * 0.66f)
                val x = i * step + (step - barW) * 0.5f
                val passed = x <= playX
                drawRoundRect(
                    color = when {
                        passed && isRecording -> NothingRed.copy(alpha = 0.8f)
                        passed -> GlyphWhite
                        else -> Color(0xFF333333)
                    },
                    topLeft = Offset(x, midY - barH * 0.5f),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
                )
            }

            // Recorded Glyph hit event track along bottom edge
            val trackY = h - 7f
            for (hit in hits) {
                val x1 = (hit.startMs.toFloat() / safeDur) * w
                val x2 = (hit.endMs.toFloat() / safeDur) * w
                drawRoundRect(
                    color = GlyphWhite.copy(alpha = (0.35f + hit.brightness * 0.65f).coerceIn(0.3f, 1f)),
                    topLeft = Offset(x1, trackY),
                    size = Size((x2 - x1).coerceAtLeast(3f), 5f),
                    cornerRadius = CornerRadius(2.5f, 2.5f)
                )
            }

            // Playhead needle
            drawLine(
                color = NothingRed,
                start = Offset(playX, 0f),
                end = Offset(playX, h),
                strokeWidth = 2.5f
            )
            drawCircle(
                color = NothingRed,
                radius = 4.5f,
                center = Offset(playX, 4f)
            )
        }
    }
}

@Composable
private fun IconActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceElevated)
            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = TextPrimary, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label.uppercase(),
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                color = TextPrimary,
                maxLines = 1
            )
        }
    }
}

private fun loadSystemRingtones(context: Context): List<SystemRingtoneItem> {
    return runCatching {
        val rm = RingtoneManager(context).apply {
            setType(RingtoneManager.TYPE_RINGTONE or RingtoneManager.TYPE_NOTIFICATION or RingtoneManager.TYPE_ALARM)
        }
        val list = mutableListOf<SystemRingtoneItem>()
        val cursor = rm.cursor
        if (cursor != null) {
            while (cursor.moveToNext()) {
                val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX) ?: "Tone ${list.size + 1}"
                val uri = rm.getRingtoneUri(cursor.position)
                if (uri != null) {
                    list.add(SystemRingtoneItem(title = title, uri = uri))
                }
            }
        }
        list
    }.getOrDefault(emptyList())
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val tenths = ((ms % 1000L) / 100L).coerceIn(0L, 9L)
    return "%d:%02d.%d".format(totalSec / 60L, totalSec % 60L, tenths)
}
