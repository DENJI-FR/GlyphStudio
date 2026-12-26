package com.glyphstudio.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.glyphstudio.app.data.GlyphAnimation
import com.glyphstudio.app.data.GlyphFrameData
import com.glyphstudio.app.data.StarterPresets
import com.glyphstudio.app.glyph.GlyphMapping
import com.glyphstudio.app.ui.components.FrostedCard
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.ResetConfirmDialog
import com.glyphstudio.app.ui.components.ResetSettingsButton
import com.glyphstudio.app.ui.components.SectionHeader
import com.glyphstudio.app.ui.components.StudioActionButton
import com.glyphstudio.app.ui.components.StudioChip
import com.glyphstudio.app.ui.components.StudioSlider
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SurfaceElevated
import com.glyphstudio.app.ui.theme.SurfaceFrosted
import com.glyphstudio.app.ui.theme.TextMuted
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

@Composable
fun AnimatorScreen(app: GlyphStudioApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val animations by app.animationStore.animationsFlow.collectAsState(initial = StarterPresets.all)
    val favoriteId by app.animationStore.favoritePresetIdFlow.collectAsState(initial = StarterPresets.all.first().id)
    val isPlaying by app.playbackEngine.isPlaying.collectAsState()
    val playingAnimId by app.playbackEngine.activeAnimationId.collectAsState()
    val playingFrameIdx by app.playbackEngine.currentFrameIndex.collectAsState()
    val masterBrightness by app.glyphController.masterBrightness.collectAsState()

    var selectedAnim by remember { mutableStateOf(animations.firstOrNull() ?: StarterPresets.all.first()) }
    var selectedFrameIdx by remember { mutableIntStateOf(0) }

    var showNewDialog by remember { mutableStateOf(false) }
    var newAnimName by remember { mutableStateOf("") }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportJson by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }
    var importJson by remember { mutableStateOf("") }
    var showResetDialog by remember { mutableStateOf(false) }

    // Keep selectedAnim synced with persisted list updates when not mid-edit
    LaunchedEffect(animations) {
        val found = animations.find { it.id == selectedAnim.id }
        if (found == null && animations.isNotEmpty()) {
            selectedAnim = animations.first()
            selectedFrameIdx = 0
        }
    }

    val safeFrameIdx = selectedFrameIdx.coerceIn(0, selectedAnim.frames.lastIndex.coerceAtLeast(0))
    val previewFrameIdx = if (isPlaying && playingAnimId == selectedAnim.id) {
        playingFrameIdx.coerceIn(0, selectedAnim.frames.lastIndex.coerceAtLeast(0))
    } else {
        safeFrameIdx
    }
    val displayedFrame = selectedAnim.frames.getOrNull(previewFrameIdx)?.toFloatArray()
        ?: FloatArray(GlyphMapping.CHANNEL_COUNT)

    fun updateAnimation(updated: GlyphAnimation) {
        val norm = updated.normalized()
        selectedAnim = norm
        app.playbackEngine.updateActive(norm)
        scope.launch { app.animationStore.upsertAnimation(norm) }
    }

    fun editCurrentFrame(transform: (FloatArray) -> FloatArray) {
        val frames = selectedAnim.frames.toMutableList()
        if (frames.isEmpty()) return
        val nextArr = transform(frames[safeFrameIdx].toFloatArray())
        frames[safeFrameIdx] = GlyphFrameData.fromFloatArray(nextArr, id = frames[safeFrameIdx].id)
        val updated = selectedAnim.copy(frames = frames)
        updateAnimation(updated)
        if (!isPlaying) {
            app.glyphController.setChannels(nextArr)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Animator", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = "${selectedAnim.name} · ${selectedAnim.frames.size} frames",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconChip(
                        icon = if (favoriteId == selectedAnim.id) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                        tint = if (favoriteId == selectedAnim.id) NothingRed else TextPrimary,
                        contentDescription = "Set favorite for QS Tile",
                        onClick = {
                            scope.launch { app.animationStore.setFavoritePresetId(selectedAnim.id) }
                            Toast.makeText(context, "Set as QS Tile favorite", Toast.LENGTH_SHORT).show()
                        }
                    )
                    IconChip(
                        icon = Icons.Outlined.Add,
                        contentDescription = "New animation",
                        onClick = {
                            newAnimName = "Sequence ${animations.size + 1}"
                            showNewDialog = true
                        }
                    )
                    ResetSettingsButton(
                        compact = true,
                        onClick = { showResetDialog = true }
                    )
                }
            }
        }

        // Preset Picker Bar
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(animations, key = { it.id }) { anim ->
                    val isSel = anim.id == selectedAnim.id
                    StudioChip(
                        label = anim.name,
                        selected = isSel,
                        accentColor = if (isPlaying && playingAnimId == anim.id) NothingRed else GlyphWhite,
                        selectedTextColor = if (isPlaying && playingAnimId == anim.id) GlyphWhite else VoidBlack,
                        onClick = {
                            selectedAnim = anim
                            selectedFrameIdx = 0
                            if (isPlaying) {
                                app.stopActiveGenerators(clearHardware = false)
                                app.playbackEngine.play(anim, 0)
                            } else {
                                app.glyphController.setChannels(
                                    anim.frames.firstOrNull()?.toFloatArray()
                                        ?: FloatArray(GlyphMapping.CHANNEL_COUNT)
                                )
                            }
                            scope.launch { app.animationStore.setLastPresetId(anim.id) }
                        }
                    )
                }
            }
        }

        // Live Frame Stage (Interactive!)
        item {
            FrostedCard(padding = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isPlaying && playingAnimId == selectedAnim.id) {
                            "PLAYING F${previewFrameIdx + 1}"
                        } else {
                            "EDITING F${safeFrameIdx + 1} (TAP/DRAG)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isPlaying) NothingRed else TextSecondary
                    )
                    Text(
                        text = "${selectedAnim.frameDurationMs} MS / FRAME",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextPrimary
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphRingCanvas(
                        frame = displayedFrame,
                        masterBrightness = masterBrightness,
                        interactive = !isPlaying,
                        showCameraModule = true,
                        showArcGuides = true,
                        onSegmentTap = { idx ->
                            editCurrentFrame { arr ->
                                arr[idx] = if (arr[idx] > 0.05f) 0f else 1f
                                arr
                            }
                        },
                        onSegmentDrag = { idx, _ ->
                            editCurrentFrame { arr ->
                                arr[idx] = 1f
                                arr
                            }
                        }
                    )
                }
            }
        }

        // Horizontal Frame Timeline Thumbnails
        item {
            FrostedCard(padding = 12.dp) {
                SectionHeader(
                    title = "Timeline",
                    trailing = "F${safeFrameIdx + 1} / ${selectedAnim.frames.size}"
                )
                Spacer(modifier = Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(selectedAnim.frames, key = { _, f -> f.id }) { index, frameData ->
                        val active = index == previewFrameIdx
                        Surface(
                            modifier = Modifier
                                .width(66.dp)
                                .clickable {
                                    selectedFrameIdx = index
                                    if (!isPlaying) {
                                        app.glyphController.setChannels(frameData.toFloatArray())
                                    }
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = VoidBlack,
                            border = BorderStroke(
                                width = if (active) 2.dp else 1.dp,
                                color = if (active) NothingRed else HairlineBorder
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                GlyphRingCanvas(
                                    frame = frameData.toFloatArray(),
                                    modifier = Modifier.size(46.dp),
                                    showCameraModule = true
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = "F${index + 1}",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 9.sp,
                                    color = if (active) NothingRed else TextMuted
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Frame operations: Add / Duplicate / Delete / Reorder
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconChip(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Move frame left",
                        enabled = safeFrameIdx > 0,
                        onClick = {
                            val list = selectedAnim.frames.toMutableList()
                            val item = list.removeAt(safeFrameIdx)
                            list.add(safeFrameIdx - 1, item)
                            selectedFrameIdx = safeFrameIdx - 1
                            updateAnimation(selectedAnim.copy(frames = list))
                        }
                    )
                    IconChip(
                        icon = Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = "Move frame right",
                        enabled = safeFrameIdx < selectedAnim.frames.lastIndex,
                        onClick = {
                            val list = selectedAnim.frames.toMutableList()
                            val item = list.removeAt(safeFrameIdx)
                            list.add(safeFrameIdx + 1, item)
                            selectedFrameIdx = safeFrameIdx + 1
                            updateAnimation(selectedAnim.copy(frames = list))
                        }
                    )
                    StudioActionButton(
                        label = "+ Add",
                        onClick = {
                            val list = selectedAnim.frames.toMutableList()
                            list.add(safeFrameIdx + 1, GlyphFrameData.empty())
                            selectedFrameIdx = safeFrameIdx + 1
                            updateAnimation(selectedAnim.copy(frames = list))
                        },
                        modifier = Modifier.weight(1f)
                    )
                    StudioActionButton(
                        label = "Dup",
                        onClick = {
                            val list = selectedAnim.frames.toMutableList()
                            val copy = list[safeFrameIdx].copy(id = UUID.randomUUID().toString())
                            list.add(safeFrameIdx + 1, copy)
                            selectedFrameIdx = safeFrameIdx + 1
                            updateAnimation(selectedAnim.copy(frames = list))
                        },
                        modifier = Modifier.weight(0.9f)
                    )
                    IconChip(
                        icon = Icons.Outlined.DeleteOutline,
                        tint = NothingRed,
                        enabled = selectedAnim.frames.size > 1,
                        contentDescription = "Delete frame",
                        onClick = {
                            val list = selectedAnim.frames.toMutableList()
                            list.removeAt(safeFrameIdx)
                            selectedFrameIdx = (safeFrameIdx - 1).coerceAtLeast(0)
                            updateAnimation(selectedAnim.copy(frames = list))
                        }
                    )
                }
            }
        }

        // Playback Controls + Speed Slider
        item {
            FrostedCard(padding = 14.dp) {
                SectionHeader(
                    title = "Playback & Timing",
                    trailing = "${selectedAnim.frameDurationMs} MS"
                )
                Spacer(modifier = Modifier.height(8.dp))
                StudioSlider(
                    value = selectedAnim.frameDurationMs.toFloat(),
                    valueRange = 40f..1000f,
                    onValueChange = { ms ->
                        val updated = selectedAnim.copy(frameDurationMs = ms.roundToInt())
                        selectedAnim = updated
                        app.playbackEngine.updateActive(updated)
                    },
                    onValueChangeFinished = {
                        updateAnimation(selectedAnim)
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val activeHere = isPlaying && playingAnimId == selectedAnim.id
                    Box(
                        modifier = Modifier
                            .weight(1.3f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (activeHere) NothingRed else GlyphWhite)
                            .clickable {
                                if (activeHere) {
                                    app.playbackEngine.stop(clearHardware = false)
                                } else {
                                    app.stopActiveGenerators(clearHardware = false)
                                    app.playbackEngine.play(selectedAnim, safeFrameIdx)
                                    scope.launch { app.animationStore.setLastPresetId(selectedAnim.id) }
                                }
                            }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (activeHere) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                tint = if (activeHere) GlyphWhite else VoidBlack,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (activeHere) "PAUSE" else "PLAY",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = if (activeHere) GlyphWhite else VoidBlack
                            )
                        }
                    }

                    StudioChip(
                        label = "Loop",
                        selected = selectedAnim.loop,
                        onClick = { updateAnimation(selectedAnim.copy(loop = !selectedAnim.loop)) },
                        modifier = Modifier.weight(1f)
                    )

                    StudioChip(
                        label = "Ping-Pong",
                        selected = selectedAnim.pingPong,
                        accentColor = NothingRed,
                        selectedTextColor = GlyphWhite,
                        onClick = { updateAnimation(selectedAnim.copy(pingPong = !selectedAnim.pingPong)) },
                        modifier = Modifier.weight(1.1f)
                    )
                }
            }
        }

        // Export / Import JSON & Delete Custom Sequence
        item {
            FrostedCard(padding = 14.dp) {
                SectionHeader(title = "Library & JSON", trailing = "DATASTORE")
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                            .clickable {
                                exportJson = app.animationStore.exportAnimationAsJson(selectedAnim)
                                showExportDialog = true
                            }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Upload, null, tint = TextPrimary, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("EXPORT JSON", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 10.sp, color = TextPrimary)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                            .clickable {
                                importJson = ""
                                showImportDialog = true
                            }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Download, null, tint = TextPrimary, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("IMPORT JSON", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 10.sp, color = TextPrimary)
                        }
                    }
                }
                if (!selectedAnim.isBuiltIn) {
                    Spacer(modifier = Modifier.height(8.dp))
                    StudioActionButton(
                        label = "Delete Custom Sequence",
                        danger = true,
                        onClick = {
                            val delId = selectedAnim.id
                            if (playingAnimId == delId) app.playbackEngine.stop(clearHardware = true)
                            scope.launch { app.animationStore.deleteAnimation(delId) }
                            Toast.makeText(context, "Deleted sequence", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Spacer(modifier = Modifier.height(8.dp))
                    StudioActionButton(
                        label = "Restore Built-In Presets",
                        onClick = {
                            scope.launch { app.animationStore.resetStarterPresets() }
                            Toast.makeText(context, "Starter presets restored", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }

    if (showNewDialog) {
        AlertDialog(
            onDismissRequest = { showNewDialog = false },
            containerColor = SurfaceElevated,
            title = { Text("NEW ANIMATION", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newAnimName,
                    onValueChange = { newAnimName = it },
                    label = { Text("Animation name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val created = GlyphAnimation(
                        name = newAnimName.trim().ifBlank { "Custom Sequence" },
                        frames = listOf(GlyphFrameData.empty(), GlyphFrameData.empty()),
                        frameDurationMs = 120,
                        loop = true,
                        pingPong = false,
                        isBuiltIn = false
                    )
                    selectedAnim = created
                    selectedFrameIdx = 0
                    scope.launch { app.animationStore.upsertAnimation(created) }
                    showNewDialog = false
                }) {
                    Text("CREATE", color = GlyphWhite, fontFamily = FontFamily.Monospace)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewDialog = false }) {
                    Text("CANCEL", color = TextSecondary, fontFamily = FontFamily.Monospace)
                }
            }
        )
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            containerColor = SurfaceElevated,
            title = { Text("EXPORT JSON", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Copy or share this Phone (3a) Glyph JSON bundle:",
                        style = MaterialTheme.typography.bodySmall
                    )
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
                            cm.setPrimaryClip(ClipData.newPlainText("GlyphStudio JSON", exportJson))
                            Toast.makeText(context, "JSON copied", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(16.dp), tint = GlyphWhite)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("COPY", color = GlyphWhite, fontFamily = FontFamily.Monospace)
                        }
                        TextButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, exportJson)
                                putExtra(Intent.EXTRA_SUBJECT, "GlyphStudio: ${selectedAnim.name}")
                            }
                            context.startActivity(Intent.createChooser(send, "Share Glyph JSON"))
                        }) {
                            Icon(Icons.Outlined.Share, null, modifier = Modifier.size(16.dp), tint = NothingRed)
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
            title = { Text("IMPORT JSON", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = importJson,
                    onValueChange = { importJson = it },
                    label = { Text("Paste GlyphStudio JSON") },
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val res = app.animationStore.importFromJson(importJson)
                        res.onSuccess { count ->
                            Toast.makeText(context, "Imported $count item(s)", Toast.LENGTH_SHORT).show()
                            showImportDialog = false
                        }.onFailure { err ->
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

    if (showResetDialog) {
        ResetConfirmDialog(
            tabName = "Animator",
            summary = "Stops playback, restores all 7 built-in presets to factory timing and patterns, resets favorite to Arc Wave, and returns to frame F1. Your custom sequences are kept.",
            onConfirm = {
                app.playbackEngine.stop(clearHardware = true)
                val defaultPreset = StarterPresets.all.first()
                selectedAnim = defaultPreset
                selectedFrameIdx = 0
                scope.launch {
                    app.animationStore.resetStarterPresets()
                    app.animationStore.setFavoritePresetId(defaultPreset.id)
                    app.animationStore.setLastPresetId(defaultPreset.id)
                }
                showResetDialog = false
                Toast.makeText(context, "Animator reset to original settings", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showResetDialog = false }
        )
    }
}

@Composable
private fun IconChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: androidx.compose.ui.graphics.Color = TextPrimary
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceFrosted)
            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else TextMuted,
            modifier = Modifier.size(18.dp)
        )
    }
}
