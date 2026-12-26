package com.glyphstudio.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.data.AnimationStore
import com.glyphstudio.app.glyph.GlyphConnectionState
import com.glyphstudio.app.glyph.GlyphMapping
import com.glyphstudio.app.ui.components.ConnectionStatusPill
import com.glyphstudio.app.ui.components.FrostedCard
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.ResetConfirmDialog
import com.glyphstudio.app.ui.components.ResetSettingsButton
import com.glyphstudio.app.ui.components.SectionHeader
import com.glyphstudio.app.ui.components.StudioActionButton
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
import kotlin.math.roundToInt

private const val ADB_DEBUG_COMMAND =
    "adb shell settings put global nt_glyph_interface_debug_enable 1"

@Composable
fun DashboardScreen(app: GlyphStudioApp) {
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

    val litCount = liveFrame.count { it > 0.02f }
    var showResetDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Top Brand Bar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "GLYPHSTUDIO",
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = "PHONE (3A) / (3A) PRO • 36-CH",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ConnectionStatusPill(state = connectionState)
                    ResetSettingsButton(
                        compact = true,
                        onClick = { showResetDialog = true }
                    )
                }
            }
        }

        // Live Hero Ring Preview
        item {
            FrostedCard(padding = 18.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (torchOn) "TORCH OVERRIDE" else if (isPlaying) "ANIMATION LIVE" else "LIVE MIRROR",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (torchOn || isPlaying) NothingRed else TextSecondary
                    )
                    Text(
                        text = "$litCount / ${GlyphMapping.CHANNEL_COUNT} LEDS",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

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
                        showArcGuides = true,
                        onSegmentTap = { segIdx ->
                            app.stopActiveGenerators(clearHardware = false)
                            app.glyphController.toggleChannel(segIdx, 1f)
                        }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    ZoneStat("ARC C", "00–19", liveFrame.slice(GlyphMapping.C_RANGE).count { it > 0.02f }, 20)
                    ZoneStat("ARC A", "20–30", liveFrame.slice(GlyphMapping.A_RANGE).count { it > 0.02f }, 11)
                    ZoneStat("STRIP B", "31–35", liveFrame.slice(GlyphMapping.B_RANGE).count { it > 0.02f }, 5)
                }
            }
        }

        // Diagnostics hint when running in Simulator Mode
        if (connectionState is GlyphConnectionState.Simulator) {
            val sim = connectionState as GlyphConnectionState.Simulator
            item {
                FrostedCard(
                    padding = 12.dp,
                    borderColor = NothingRed.copy(alpha = 0.35f)
                ) {
                    Text(
                        text = "PREVIEWING IN SIMULATOR MODE",
                        style = MaterialTheme.typography.labelSmall,
                        color = NothingRed
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = lastError ?: sim.reason + ". Tap any tube above to test live rendering.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }

        // Master Controls (Brightness, Torch, Turn Off All)
        item {
            FrostedCard {
                SectionHeader(
                    title = "Master Control",
                    trailing = "${(masterBrightness * 100).roundToInt()}% OUTPUT"
                )
                Spacer(modifier = Modifier.height(8.dp))
                StudioSlider(
                    value = masterBrightness,
                    valueRange = 0.05f..1f,
                    onValueChange = { app.glyphController.setMasterBrightness(it) },
                    onValueChangeFinished = {
                        scope.launch {
                            app.animationStore.setMasterBrightness(masterBrightness)
                        }
                    }
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (torchOn) GlyphWhite else SurfaceElevated)
                            .border(
                                1.dp,
                                if (torchOn) GlyphWhite else HairlineBorder,
                                RoundedCornerShape(14.dp)
                            )
                            .clickable {
                                val next = !torchOn
                                app.stopActiveGenerators(clearHardware = false)
                                app.glyphController.setTorch(next)
                            }
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.FlashlightOn,
                                contentDescription = null,
                                tint = if (torchOn) VoidBlack else TextPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (torchOn) "TORCH ON" else "TORCH",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = if (torchOn) VoidBlack else TextPrimary
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, NothingRed.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                            .clickable { app.stopActiveGenerators(clearHardware = true) }
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.PowerSettingsNew,
                                contentDescription = null,
                                tint = NothingRed,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "TURN OFF ALL",
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = NothingRed
                            )
                        }
                    }
                }
            }
        }

        // Quick Presets Carousel
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(title = "Quick Presets", trailing = "${animations.size} READY", accentRed = true)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(animations, key = { it.id }) { preset ->
                        val active = isPlaying && activeAnimId == preset.id
                        Surface(
                            modifier = Modifier
                                .width(126.dp)
                                .clickable {
                                    if (active) {
                                        app.playbackEngine.stop(clearHardware = true)
                                    } else {
                                        app.stopActiveGenerators(clearHardware = false)
                                        app.playbackEngine.play(preset)
                                        scope.launch { app.animationStore.setLastPresetId(preset.id) }
                                    }
                                },
                            shape = RoundedCornerShape(16.dp),
                            color = SurfaceFrosted,
                            border = BorderStroke(1.dp, if (active) NothingRed else HairlineBorder)
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                GlyphRingCanvas(
                                    frame = preset.frames.firstOrNull()?.toFloatArray()
                                        ?: FloatArray(GlyphMapping.CHANNEL_COUNT),
                                    modifier = Modifier.size(64.dp),
                                    showCameraModule = true
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = preset.name,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    color = if (active) NothingRed else TextPrimary,
                                    maxLines = 1
                                )
                                Text(
                                    text = if (active) "PLAYING" else "${preset.frames.size}F • ${preset.frameDurationMs}ms",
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

        // Copyable ADB Debug Command Card
        item {
            FrostedCard {
                SectionHeader(title = "ADB Debug Mode", trailing = "48H WINDOW")
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Run this once from your computer while debugging on Phone (3a) with NothingKey=\"test\":",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(VoidBlack)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                        .clickable { copyToClipboard(context, ADB_DEBUG_COMMAND) }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = ADB_DEBUG_COMMAND,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = GlyphWhite,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = "Copy ADB command",
                        tint = NothingRed,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                StudioActionButton(
                    label = "Copy ADB Command",
                    onClick = { copyToClipboard(context, ADB_DEBUG_COMMAND) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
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
                Toast.makeText(context, "Home reset to original settings", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showResetDialog = false }
        )
    }
}

@Composable
private fun ZoneStat(title: String, range: String, lit: Int, total: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "$lit/$total",
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            color = TextPrimary
        )
        Text(
            text = title,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = TextSecondary
        )
        Text(
            text = range,
            fontFamily = FontFamily.Monospace,
            fontSize = 9.sp,
            color = TextMuted
        )
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("ADB Command", text))
    Toast.makeText(context, "Copied ADB command to clipboard", Toast.LENGTH_SHORT).show()
}
