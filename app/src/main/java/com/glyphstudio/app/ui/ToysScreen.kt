package com.glyphstudio.app.ui

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.data.GlyphToyType
import com.glyphstudio.app.data.QuickTileMode
import com.glyphstudio.app.glyph.GlyphMapping
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.ResetConfirmDialog
import com.glyphstudio.app.ui.components.ResetSettingsButton
import com.glyphstudio.app.ui.components.StudioActionButton
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.HairlineSubtle
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SurfaceElevated
import com.glyphstudio.app.ui.theme.SurfaceObsidian
import com.glyphstudio.app.ui.theme.TextMuted
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack
import kotlinx.coroutines.launch

/**
 * Swipeable Nothing OS-style Glyph Toys deck hosting all 7 interactive rear-Glyph mini-apps.
 * Registers sensors strictly while a toy is active and unregisters cleanly on tab exit.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ToysScreen(app: GlyphStudioApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = app.glyphToysEngine

    val toys = GlyphToyType.entries
    val pagerState = rememberPagerState(pageCount = { toys.size })

    val activeToy by engine.activeToy.collectAsState()
    val liveFrame by app.glyphController.frame.collectAsState()
    val masterBrightness by app.glyphController.masterBrightness.collectAsState()
    val headlineValue by engine.headlineValue.collectAsState()
    val statusText by engine.statusText.collectAsState()
    val isBusy by engine.isBusy.collectAsState()
    val levelLocked by engine.isLevelLocked.collectAsState()
    val tugFrontier by engine.tugFrontier.collectAsState()
    val tugWinner by engine.tugWinner.collectAsState()

    var showResetDialog by remember { mutableStateOf(false) }

    // Scroll deck to active toy when launched from Quick Settings Tile.
    LaunchedEffect(activeToy) {
        val current = activeToy ?: return@LaunchedEffect
        val idx = toys.indexOf(current)
        if (idx >= 0 && pagerState.currentPage != idx) {
            pagerState.animateScrollToPage(idx)
        }
    }

    // Strict sensor hygiene: unregister sensors on leaving the Toys tab, and only clear LEDs
    // if neither Glyph Toys QS Tile nor Recording Indicator owns the hardware output.
    DisposableEffect(Unit) {
        onDispose {
            val keepViaTile = app.quickTileActiveMode.value == QuickTileMode.GLYPH_TOYS
            val keepViaIndicator = com.glyphstudio.app.service.RecordingIndicatorService.isEnabled.value ||
                com.glyphstudio.app.service.RecordingIndicatorService.isServiceRunning.value ||
                com.glyphstudio.app.service.RecordingIndicatorService.isBlinking.value
            if (!keepViaTile) {
                engine.stop(clearHardware = !keepViaIndicator)
            }
        }
    }

    // Full split-screen Tug-of-War tap arena when Tug-of-War is active!
    if (activeToy == GlyphToyType.TUG_OF_WAR) {
        TugOfWarArena(
            frontier = tugFrontier,
            winner = tugWinner,
            liveFrame = liveFrame,
            masterBrightness = masterBrightness,
            onP1Tap = { engine.player1Tap() },
            onP2Tap = { engine.player2Tap() },
            onRematch = { engine.resetTugOfWar() },
            onExit = {
                app.setQuickTileActiveMode(null)
                engine.stop(clearHardware = true)
            }
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack)
            .padding(top = 6.dp, bottom = 8.dp)
    ) {
        // Compact Sub-Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (activeToy != null) "${activeToy!!.shortLabel.uppercase()} ACTIVE" else "SWIPE TO CHOOSE",
                style = MaterialTheme.typography.labelSmall,
                color = if (activeToy != null) NothingRed else TextMuted,
                maxLines = 1,
                softWrap = false
            )
            ResetSettingsButton(
                compact = true,
                onClick = { showResetDialog = true }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Swipeable Nothing OS Card Deck
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 28.dp),
            pageSpacing = 14.dp,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) { page ->
            val toy = toys[page]
            val isThisActive = activeToy == toy
            val preview = remember(toy) { engine.previewFrame(toy) }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(28.dp))
                    .background(SurfaceObsidian)
                    .border(
                        width = 1.dp,
                        color = if (isThisActive) NothingRed else HairlineBorder,
                        shape = RoundedCornerShape(28.dp)
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 22.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // Card Top Meta
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "%02d / %02d".format(page + 1, toys.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = TextMuted,
                            maxLines = 1,
                            softWrap = false
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isThisActive) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(NothingRed)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Live",
                                    fontFamily = FontFamily.SansSerif,
                                    fontSize = 11.sp,
                                    color = NothingRed
                                )
                            } else if (toy.usesSensor) {
                                Text(
                                    text = "Motion",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = TextMuted
                                )
                            }
                        }
                    }

                    // Floating Phone (3a) rear camera visor preview / live mirror
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .clickable {
                                if (isThisActive && toy.actionLabel != null) {
                                    engine.triggerAction()
                                } else if (!isThisActive) {
                                    app.stopActiveGenerators(clearHardware = false)
                                    engine.start(toy)
                                    scope.launch { app.animationStore.setActiveToyIndex(page) }
                                }
                            }
                    ) {
                        GlyphRingCanvas(
                            frame = if (isThisActive) liveFrame else preview,
                            modifier = Modifier.fillMaxWidth(0.86f),
                            masterBrightness = if (isThisActive) masterBrightness else 0.9f,
                            showCameraModule = true,
                            showArcGuides = false
                        )

                        Spacer(modifier = Modifier.height(18.dp))

                        // Big live readout when active
                        if (isThisActive && headlineValue.isNotBlank()) {
                            Text(
                                text = headlineValue,
                                style = MaterialTheme.typography.displaySmall,
                                color = when {
                                    toy == GlyphToyType.SPIRIT_LEVEL && levelLocked -> GlyphWhite
                                    toy == GlyphToyType.LIE_DETECTOR && headlineValue == "LIE" -> NothingRed
                                    else -> TextPrimary
                                }
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                        }

                        Text(
                            text = toy.title,
                            style = MaterialTheme.typography.headlineSmall.copy(fontSize = 21.sp),
                            color = TextPrimary,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (isThisActive) statusText else toy.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            textAlign = TextAlign.Center
                        )
                    }

                    // Card Action Bar (plus Air-Drum manual pads when active)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isThisActive && toy == GlyphToyType.AIR_DRUM) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                StudioActionButton(
                                    label = "Kick · C",
                                    onClick = { engine.triggerDrumHit(com.glyphstudio.app.toys.DrumPad.KICK) },
                                    modifier = Modifier.weight(1f)
                                )
                                StudioActionButton(
                                    label = "Snare · A",
                                    onClick = { engine.triggerDrumHit(com.glyphstudio.app.toys.DrumPad.SNARE) },
                                    modifier = Modifier.weight(1f)
                                )
                                StudioActionButton(
                                    label = "Hat · B",
                                    onClick = { engine.triggerDrumHit(com.glyphstudio.app.toys.DrumPad.HI_HAT) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        if (isThisActive && toy == GlyphToyType.STOPWATCH) {
                            val swRunning by engine.stopwatchRunning.collectAsState()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                StudioActionButton(
                                    label = if (swRunning) "Pause" else "Start",
                                    primary = !swRunning,
                                    onClick = { engine.triggerAction() },
                                    modifier = Modifier.weight(1f)
                                )
                                StudioActionButton(
                                    label = "Reset",
                                    danger = true,
                                    onClick = { engine.resetStopwatch() },
                                    modifier = Modifier.weight(0.75f)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isThisActive && toy.actionLabel != null &&
                                toy != GlyphToyType.AIR_DRUM &&
                                toy != GlyphToyType.STOPWATCH
                            ) {
                                StudioActionButton(
                                    label = toy.actionLabel,
                                    primary = true,
                                    enabled = !isBusy,
                                    onClick = { engine.triggerAction() },
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            StudioActionButton(
                                label = if (isThisActive) "Stop" else "Activate",
                                primary = !isThisActive,
                                onClick = {
                                    if (isThisActive) {
                                        app.setQuickTileActiveMode(null)
                                        engine.stop(clearHardware = true)
                                    } else {
                                        app.stopActiveGenerators(clearHardware = false)
                                        engine.start(toy)
                                        scope.launch { app.animationStore.setActiveToyIndex(page) }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Invisible secret corner overrides for Lie Detector:
                // Top-left corner = TRUTH, Top-right corner = LIE.
                if (isThisActive && toy == GlyphToyType.LIE_DETECTOR) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .size(width = 76.dp, height = 64.dp)
                            .clickable {
                                engine.setLieDetectorOutcome(isTruth = true)
                            }
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(width = 76.dp, height = 64.dp)
                            .clickable {
                                engine.setLieDetectorOutcome(isTruth = false)
                            }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Minimal Deck Pagination Dots
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            toys.forEachIndexed { idx, toy ->
                val isCurrent = pagerState.currentPage == idx
                val isRunning = activeToy == toy
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .size(if (isCurrent) 7.dp else 4.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isRunning -> NothingRed
                                isCurrent -> GlyphWhite
                                else -> HairlineBorder
                            }
                        )
                        .clickable {
                            scope.launch { pagerState.animateScrollToPage(idx) }
                        }
                )
            }
        }
    }

    if (showResetDialog) {
        ResetConfirmDialog(
            tabName = "Toys",
            summary = "Stops the active toy, unregisters accelerometer and charging listeners, turns off all LEDs, and returns the deck to Magic 8-Ball.",
            onConfirm = {
                app.setQuickTileActiveMode(null)
                engine.stop(clearHardware = true)
                scope.launch {
                    app.animationStore.setActiveToyIndex(0)
                    pagerState.animateScrollToPage(0)
                }
                showResetDialog = false
                Toast.makeText(context, "Toys reset to defaults", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showResetDialog = false }
        )
    }
}

@Composable
private fun TugOfWarArena(
    frontier: Int,
    winner: Int?,
    liveFrame: FloatArray,
    masterBrightness: Float,
    onP1Tap: () -> Unit,
    onP2Tap: () -> Unit,
    onRematch: () -> Unit,
    onExit: () -> Unit
) {
    val total = GlyphMapping.CHANNEL_COUNT
    val p2Count = total - frontier

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Player 2 Tap Zone (rotated 180° for face-to-face play)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .background(if (winner == 2) GlyphWhite else SurfaceElevated)
                .border(1.dp, HairlineBorder, RoundedCornerShape(18.dp))
                .clickable(enabled = winner == null) { onP2Tap() },
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.rotate(180f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "$p2Count",
                    style = MaterialTheme.typography.displaySmall.copy(fontSize = 42.sp),
                    color = if (winner == 2) VoidBlack else TextPrimary
                )
                Text(
                    text = if (winner == 2) "Player 2 wins" else "Player 2 · tap",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (winner == 2) VoidBlack.copy(alpha = 0.7f) else TextSecondary
                )
            }
        }

        // Center Frontier Bar & Live Glyph Mirror
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp),
                contentAlignment = Alignment.Center
            ) {
                GlyphRingCanvas(
                    frame = liveFrame,
                    masterBrightness = masterBrightness,
                    showCameraModule = true
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(SurfaceElevated)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(4.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((frontier.toFloat() / total).coerceIn(0f, 1f))
                            .height(8.dp)
                            .background(if (winner != null) NothingRed else GlyphWhite)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (winner != null) {
                        StudioActionButton(
                            label = "Rematch",
                            primary = true,
                            onClick = onRematch,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    StudioActionButton(
                        label = "Exit",
                        onClick = onExit,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Player 1 Tap Zone
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(18.dp))
                .background(if (winner == 1) GlyphWhite else SurfaceElevated)
                .border(1.dp, HairlineBorder, RoundedCornerShape(18.dp))
                .clickable(enabled = winner == null) { onP1Tap() },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "$frontier",
                    style = MaterialTheme.typography.displaySmall.copy(fontSize = 42.sp),
                    color = if (winner == 1) VoidBlack else TextPrimary
                )
                Text(
                    text = if (winner == 1) "Player 1 wins" else "Player 1 · tap",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (winner == 1) VoidBlack.copy(alpha = 0.7f) else TextSecondary
                )
            }
        }
    }
}
