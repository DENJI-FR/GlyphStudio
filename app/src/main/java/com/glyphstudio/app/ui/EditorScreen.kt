package com.glyphstudio.app.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import com.glyphstudio.app.data.AnimationStore
import com.glyphstudio.app.data.EditorTool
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
import com.glyphstudio.app.ui.theme.TextMuted
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun EditorScreen(app: GlyphStudioApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val savedDesigns by app.animationStore.staticDesignsFlow.collectAsState(initial = emptyList())
    val liveSync by app.animationStore.liveHardwareSyncFlow.collectAsState(initial = true)
    val masterBrightness by app.glyphController.masterBrightness.collectAsState()

    var canvasFrame by remember {
        mutableStateOf(app.glyphController.frame.value.copyOf())
    }
    var canvasRevision by remember { mutableIntStateOf(0) }
    var activeTool by remember { mutableStateOf(EditorTool.PAINT) }
    var brushBrightness by remember { mutableFloatStateOf(1f) }
    var mirrorEnabled by remember { mutableStateOf(false) }
    var selectedSegment by remember { mutableStateOf<Int?>(null) }

    val undoStack = remember { mutableStateListOf<FloatArray>() }
    val redoStack = remember { mutableStateListOf<FloatArray>() }

    var showSaveDialog by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }
    var showResetDialog by remember { mutableStateOf(false) }

    fun pushHistory(previous: FloatArray) {
        undoStack.add(previous.copyOf())
        if (undoStack.size > 40) undoStack.removeAt(0)
        redoStack.clear()
    }

    fun commitFrame(next: FloatArray, syncToHw: Boolean = liveSync, singleToggleIndex: Int? = null) {
        canvasFrame = next
        canvasRevision++
        if (syncToHw) {
            app.stopActiveGenerators(clearHardware = false)
            if (singleToggleIndex != null && !mirrorEnabled && brushBrightness >= 0.99f &&
                next.contentEquals(app.glyphController.frame.value.copyOf().also {
                    it[singleToggleIndex] = next[singleToggleIndex]
                })
            ) {
                app.glyphController.toggleChannel(singleToggleIndex, brushBrightness)
            } else {
                app.glyphController.setChannels(next)
            }
        }
    }

    fun applyAtSegment(idx: Int, isTap: Boolean, pushUndo: Boolean) {
        val prev = canvasFrame.copyOf()
        val next = canvasFrame.copyOf()
        val targets = if (mirrorEnabled) {
            setOf(idx, GlyphMapping.mirrorIndex[idx])
        } else {
            setOf(idx)
        }

        when (activeTool) {
            EditorTool.PAINT -> {
                if (isTap) {
                    val turnOn = next[idx] < 0.05f || kotlin.math.abs(next[idx] - brushBrightness) > 0.08f
                    targets.forEach { next[it] = if (turnOn) brushBrightness else 0f }
                } else {
                    targets.forEach { next[it] = brushBrightness }
                }
            }

            EditorTool.ERASE -> {
                targets.forEach { next[it] = 0f }
            }

            EditorTool.FILL_ARC -> {
                val arc = GlyphMapping.arcOf(idx)
                val arcAlreadyLit = arc.range.all { next[it] > 0.05f }
                val fillValue = if (isTap && arcAlreadyLit) 0f else brushBrightness
                for (i in arc.range) {
                    next[i] = fillValue
                    if (mirrorEnabled) {
                        next[GlyphMapping.mirrorIndex[i]] = fillValue
                    }
                }
            }
        }

        if (!prev.contentEquals(next)) {
            if (pushUndo) pushHistory(prev)
            selectedSegment = idx
            val singleToggle = if (isTap && activeTool == EditorTool.PAINT && targets.size == 1) idx else null
            commitFrame(next, singleToggleIndex = singleToggle)
        } else {
            selectedSegment = idx
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + Live Hardware Sync switch + Reset
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "SEGMENT EDITOR", style = MaterialTheme.typography.headlineSmall)
                    val segInfo = selectedSegment?.let {
                        "${GlyphMapping.labelOf(it)} (CH $it) • ${(canvasFrame[it] * 100).roundToInt()}%"
                    } ?: "TAP OR DRAG ACROSS 36 SEGMENTS"
                    Text(
                        text = segInfo,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selectedSegment != null) NothingRed else TextSecondary
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SYNC",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (liveSync) TextPrimary else TextMuted
                    )
                    Switch(
                        checked = liveSync,
                        onCheckedChange = { enabled ->
                            scope.launch { app.animationStore.setLiveHardwareSync(enabled) }
                            if (enabled) {
                                app.stopActiveGenerators(clearHardware = false)
                                app.glyphController.setChannels(canvasFrame)
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = VoidBlack,
                            checkedTrackColor = GlyphWhite,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = SurfaceElevated
                        )
                    )
                    ResetSettingsButton(
                        compact = true,
                        onClick = { showResetDialog = true }
                    )
                }
            }
        }

        // Main Interactive 36-Segment Canvas
        item(key = "editor_canvas") {
            FrostedCard(padding = 14.dp) {
                // Force redraw cleanly via revision read
                val displayFrame = remember(canvasRevision) { canvasFrame }
                GlyphRingCanvas(
                    frame = displayFrame,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    masterBrightness = masterBrightness,
                    interactive = true,
                    showCameraModule = true,
                    showLabels = true,
                    showArcGuides = true,
                    selectedSegment = selectedSegment,
                    onSegmentTap = { idx -> applyAtSegment(idx, isTap = true, pushUndo = true) },
                    onSegmentDrag = { idx, isFirstDragSample ->
                        applyAtSegment(idx, isTap = false, pushUndo = isFirstDragSample)
                    }
                )
            }
        }

        // Tool Palette + Undo/Redo + Mirror
        item {
            FrostedCard(padding = 14.dp) {
                SectionHeader(title = "Tools", trailing = activeTool.label)
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EditorTool.entries.forEach { tool ->
                        StudioChip(
                            label = tool.label,
                            selected = activeTool == tool,
                            onClick = { activeTool = tool },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    StudioChip(
                        label = "Mirror",
                        selected = mirrorEnabled,
                        accentColor = NothingRed,
                        selectedTextColor = GlyphWhite,
                        onClick = { mirrorEnabled = !mirrorEnabled },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Quick transforms + Undo/Redo
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                            .clickable(enabled = undoStack.isNotEmpty()) {
                                val prev = undoStack.removeAt(undoStack.lastIndex)
                                redoStack.add(canvasFrame.copyOf())
                                commitFrame(prev)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Undo,
                            contentDescription = "Undo",
                            tint = if (undoStack.isNotEmpty()) TextPrimary else TextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                            .clickable(enabled = redoStack.isNotEmpty()) {
                                val next = redoStack.removeAt(redoStack.lastIndex)
                                undoStack.add(canvasFrame.copyOf())
                                commitFrame(next)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Redo,
                            contentDescription = "Redo",
                            tint = if (redoStack.isNotEmpty()) TextPrimary else TextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    StudioActionButton(
                        label = "Invert",
                        onClick = {
                            pushHistory(canvasFrame)
                            val inv = FloatArray(GlyphMapping.CHANNEL_COUNT) { i ->
                                if (canvasFrame[i] > 0.05f) 0f else brushBrightness
                            }
                            commitFrame(inv)
                        },
                        modifier = Modifier.weight(1f)
                    )

                    StudioActionButton(
                        label = "Clear",
                        danger = true,
                        onClick = {
                            pushHistory(canvasFrame)
                            commitFrame(FloatArray(GlyphMapping.CHANNEL_COUNT))
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Per-Segment Brightness (0%–100% for gradient tails)
        item {
            FrostedCard(padding = 14.dp) {
                SectionHeader(
                    title = "Brush Brightness",
                    trailing = "${(brushBrightness * 100).roundToInt()}%"
                )
                StudioSlider(
                    value = brushBrightness,
                    valueRange = 0f..1f,
                    onValueChange = { value ->
                        brushBrightness = value
                        selectedSegment?.let { idx ->
                            val next = canvasFrame.copyOf()
                            next[idx] = value
                            if (mirrorEnabled) next[GlyphMapping.mirrorIndex[idx]] = value
                            commitFrame(next)
                        }
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0.15f, 0.35f, 0.65f, 1.0f).forEach { level ->
                        StudioChip(
                            label = "${(level * 100).roundToInt()}%",
                            selected = kotlin.math.abs(brushBrightness - level) < 0.03f,
                            onClick = { brushBrightness = level },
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
                        label = "Push to HW",
                        primary = true,
                        onClick = {
                            app.stopActiveGenerators(clearHardware = false)
                            app.glyphController.setChannels(canvasFrame)
                            Toast.makeText(context, "Synced 36 channels to Glyph", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    StudioActionButton(
                        label = "Save Design",
                        onClick = {
                            saveName = "Design ${savedDesigns.size + 1}"
                            showSaveDialog = true
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Saved Static Designs
        if (savedDesigns.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeader(title = "Saved Designs", trailing = "${savedDesigns.size}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(savedDesigns, key = { it.id }) { design ->
                            Column(
                                modifier = Modifier
                                    .width(104.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(SurfaceElevated)
                                    .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                                    .clickable {
                                        pushHistory(canvasFrame)
                                        commitFrame(design.frame.toFloatArray())
                                    }
                                    .padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                GlyphRingCanvas(
                                    frame = design.frame.toFloatArray(),
                                    modifier = Modifier.size(56.dp),
                                    showCameraModule = true
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = design.name,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 9.sp,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Delete design",
                                        tint = NothingRed,
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable {
                                                scope.launch { app.animationStore.deleteStaticDesign(design.id) }
                                            }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = SurfaceElevated,
            title = {
                Text("SAVE STATIC DESIGN", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            },
            text = {
                OutlinedTextField(
                    value = saveName,
                    onValueChange = { saveName = it },
                    label = { Text("Design name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = saveName.trim().ifBlank { "Untitled Design" }
                    val snapshot = canvasFrame.copyOf()
                    scope.launch {
                        app.animationStore.saveStaticDesign(name, snapshot)
                    }
                    showSaveDialog = false
                    Toast.makeText(context, "Saved \"$name\"", Toast.LENGTH_SHORT).show()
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

    if (showResetDialog) {
        ResetConfirmDialog(
            tabName = "Editor",
            summary = "Resets tool to Paint, brush brightness to 100%, Mirror OFF, Live Sync ON, and clears the canvas & undo history. Your saved static designs are kept.",
            onConfirm = {
                activeTool = EditorTool.PAINT
                brushBrightness = 1f
                mirrorEnabled = false
                selectedSegment = null
                undoStack.clear()
                redoStack.clear()
                val blank = FloatArray(GlyphMapping.CHANNEL_COUNT)
                canvasFrame = blank
                canvasRevision++
                app.stopActiveGenerators(clearHardware = true)
                scope.launch {
                    app.animationStore.setLiveHardwareSync(AnimationStore.DEFAULT_LIVE_HARDWARE_SYNC)
                }
                showResetDialog = false
                Toast.makeText(context, "Editor reset to original settings", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showResetDialog = false }
        )
    }
}
