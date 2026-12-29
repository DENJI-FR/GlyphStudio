package com.glyphstudio.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.PowerSettingsNew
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
import com.glyphstudio.app.ui.components.StudioSlider
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.HairlineSubtle
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SurfaceElevated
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

    var showResetDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Minimal Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "GlyphStudio",
                    style = MaterialTheme.typography.headlineSmall
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ConnectionStatusPill(state = connectionState)
                    ResetSettingsButton(compact = true, onClick = { showResetDialog = true })
                }
            }
        }

        // Open-space hero Phone (3a) Glyph mirror (no enclosing box!)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 26.dp),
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

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ZoneStat("C", liveFrame.slice(GlyphMapping.C_RANGE).count { it > 0.02f }, 20)
                    Text("   ·   ", color = HairlineBorder, fontSize = 12.sp)
                    ZoneStat("A", liveFrame.slice(GlyphMapping.A_RANGE).count { it > 0.02f }, 11)
                    Text("   ·   ", color = HairlineBorder, fontSize = 12.sp)
                    ZoneStat("B", liveFrame.slice(GlyphMapping.B_RANGE).count { it > 0.02f }, 5)
                }
            }
        }

        // Quiet diagnostic note + Reconnect action when service is disconnected or needs ADB debug enabled
        if (connectionState is GlyphConnectionState.Simulator) {
            val sim = connectionState as GlyphConnectionState.Simulator
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = lastError ?: sim.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    )
                    Text(
                        text = "Reconnect",
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        color = GlyphWhite,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                            .clickable {
                                app.glyphController.reconnect()
                                Toast.makeText(context, "Reconnecting Glyph service…", Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Master Controls
        item {
            FrostedCard {
                SectionHeader(
                    title = "Brightness",
                    trailing = "${(masterBrightness * 100).roundToInt()}%"
                )
                StudioSlider(
                    value = masterBrightness,
                    valueRange = 0.05f..1f,
                    onValueChange = { app.glyphController.setMasterBrightness(it) },
                    onValueChangeFinished = {
                        scope.launch { app.animationStore.setMasterBrightness(masterBrightness) }
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (torchOn) GlyphWhite else SurfaceElevated)
                            .border(
                                1.dp,
                                if (torchOn) GlyphWhite else HairlineBorder,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                val next = !torchOn
                                app.stopActiveGenerators(clearHardware = false)
                                app.glyphController.setTorch(next)
                            }
                            .padding(vertical = 12.dp),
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
                                text = if (torchOn) "Torch on" else "Torch",
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = if (torchOn) VoidBlack else TextPrimary
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
                            .clickable { app.stopActiveGenerators(clearHardware = true) }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.PowerSettingsNew,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "All off",
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                color = TextPrimary
                            )
                        }
                    }
                }
            }
        }

        // Quick Presets Strip
        item {
            FrostedCard {
                SectionHeader(title = "Presets", accentRed = isPlaying)
                Spacer(modifier = Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(animations, key = { it.id }) { preset ->
                        val active = isPlaying && activeAnimId == preset.id
                        Column(
                            modifier = Modifier
                                .width(88.dp)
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
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(VoidBlack)
                                    .border(
                                        1.dp,
                                        if (active) NothingRed else HairlineSubtle,
                                        RoundedCornerShape(14.dp)
                                    )
                                    .padding(8.dp),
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
                                fontFamily = FontFamily.SansSerif,
                                fontSize = 11.sp,
                                color = if (active) TextPrimary else TextSecondary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Minimal ADB Debug Row
        item {
            FrostedCard {
                SectionHeader(title = "Debug mode", trailing = "48h")
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SurfaceElevated)
                        .border(1.dp, HairlineSubtle, RoundedCornerShape(10.dp))
                        .clickable { copyToClipboard(context, ADB_DEBUG_COMMAND) }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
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
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = TextMuted
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = "$lit/$total",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = TextPrimary
        )
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("ADB Command", text))
    Toast.makeText(context, "Command copied", Toast.LENGTH_SHORT).show()
}
