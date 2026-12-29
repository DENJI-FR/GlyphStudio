package com.glyphstudio.app.service

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.data.GlyphToyType
import com.glyphstudio.app.data.QuickTileMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Native Quick Settings Tile labeled **"Glyph3A"** registered in `AndroidManifest.xml`.
 *
 * Single tap in the notification shade toggles or cycles the selected [QuickTileMode]:
 * - [QuickTileMode.GLYPH_TOYS]: Cycles `8-Ball → Spin → Dice → Level → Tug → Sun → Pet → Lie → Drums → Off`,
 *   updating the tile subtitle live to the active toy's name.
 * - [QuickTileMode.VISUALIZER]: Pro Music Visualizer (output mix + mic fallback).
 * - [QuickTileMode.TORCH]: Full 36-LED Glyph Torch.
 * - [QuickTileMode.LAST_SEQUENCE]: Last recorded Composer sequence (or last Animator preset fallback).
 */
class GlyphQuickTileService : TileService() {

    private val app: GlyphStudioApp
        get() = application as GlyphStudioApp

    override fun onStartListening() {
        super.onStartListening()
        app.appScope.launch {
            val mode = app.animationStore.quickTileModeFlow.first()
            updateTileState(mode)
        }
    }

    override fun onClick() {
        super.onClick()
        val controller = app.glyphController
        controller.init()
        controller.ensureSessionOpen()

        app.appScope.launch {
            val selectedMode = app.animationStore.quickTileModeFlow.first()

            // Dedicated "Cycle Toy" mode for Glyph Toys.
            if (selectedMode == QuickTileMode.GLYPH_TOYS) {
                val toys = GlyphToyType.entries
                val currentToy = app.glyphToysEngine.activeToy.value
                if (currentToy == null) {
                    app.stopActiveGenerators(clearHardware = false)
                    val startIdx = app.animationStore.activeToyIndexFlow.first().coerceIn(0, toys.lastIndex)
                    val toy = toys[startIdx]
                    app.setQuickTileActiveMode(QuickTileMode.GLYPH_TOYS)
                    app.glyphToysEngine.start(toy)
                } else {
                    val curIdx = toys.indexOf(currentToy)
                    val nextIdx = curIdx + 1
                    if (nextIdx >= toys.size) {
                        // Completed full toy cycle -> stop cleanly and turn off all LEDs.
                        app.setQuickTileActiveMode(null)
                        app.animationStore.setActiveToyIndex(0)
                        app.stopActiveGenerators(clearHardware = true)
                    } else {
                        val nextToy = toys[nextIdx]
                        app.animationStore.setActiveToyIndex(nextIdx)
                        app.setQuickTileActiveMode(QuickTileMode.GLYPH_TOYS)
                        app.glyphToysEngine.start(nextToy)
                    }
                }
                updateTileState(selectedMode)
                return@launch
            }

            // Standard toggle behavior for Visualizer / Torch / Last Sequence.
            val isCurrentlyActive = isModeActive()
            if (isCurrentlyActive) {
                app.setQuickTileActiveMode(null)
                app.stopActiveGenerators(clearHardware = true)
                updateTileState(selectedMode)
                return@launch
            }

            app.stopActiveGenerators(clearHardware = false)

            when (selectedMode) {
                QuickTileMode.TORCH -> {
                    controller.setTorch(true)
                    app.setQuickTileActiveMode(QuickTileMode.TORCH)
                    updateTileState(selectedMode)
                }

                QuickTileMode.VISUALIZER -> {
                    val hasMic = ContextCompat.checkSelfPermission(
                        this@GlyphQuickTileService,
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!hasMic) {
                        app.setQuickTileActiveMode(null)
                        qsTile?.apply {
                            state = Tile.STATE_INACTIVE
                            label = TILE_LABEL
                            subtitle = "Grant Mic in app"
                            updateTile()
                        }
                        return@launch
                    }
                    app.setQuickTileActiveMode(QuickTileMode.VISUALIZER)
                    app.audioVisualizerEngine.start()
                    updateTileState(selectedMode)
                }

                QuickTileMode.LAST_SEQUENCE -> {
                    val lastSeqId = app.animationStore.lastSequenceIdFlow.first()
                    val sequences = app.animationStore.composerSequencesFlow.first()
                    val sequence = sequences.find { it.id == lastSeqId } ?: sequences.firstOrNull()
                    if (sequence != null) {
                        app.setQuickTileActiveMode(QuickTileMode.LAST_SEQUENCE)
                        app.composerEngine.loadSequence(sequence, autoPlay = true)
                    } else {
                        val lastPresetId = app.animationStore.lastPresetIdFlow.first()
                        val presets = app.animationStore.animationsFlow.first()
                        val preset = presets.find { it.id == lastPresetId } ?: presets.firstOrNull()
                        if (preset != null) {
                            app.setQuickTileActiveMode(QuickTileMode.LAST_SEQUENCE)
                            app.playbackEngine.play(preset)
                        } else {
                            controller.setTorch(true)
                            app.setQuickTileActiveMode(QuickTileMode.TORCH)
                        }
                    }
                    updateTileState(selectedMode)
                }

                QuickTileMode.GLYPH_TOYS -> Unit // Handled above.
            }
        }
    }

    override fun onDestroy() {
        // Ensure sensors are never left hanging if the system tears down the tile while idle.
        if (app.quickTileActiveMode.value == null) {
            app.glyphToysEngine.stop(clearHardware = false)
        }
        super.onDestroy()
    }

    private fun isModeActive(): Boolean {
        return app.quickTileActiveMode.value != null ||
            app.glyphController.torchEnabled.value ||
            app.glyphToysEngine.activeToy.value != null ||
            app.audioVisualizerEngine.isRunning.value ||
            app.composerEngine.isPlaying.value ||
            app.playbackEngine.isPlaying.value
    }

    private fun updateTileState(selectedMode: QuickTileMode) {
        val tile = qsTile ?: return
        val toy = app.glyphToysEngine.activeToy.value
        val torch = app.glyphController.torchEnabled.value
        val viz = app.audioVisualizerEngine.isRunning.value
        val seq = app.composerEngine.isPlaying.value || app.playbackEngine.isPlaying.value
        val active = toy != null || torch || viz || seq

        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = TILE_LABEL
        tile.subtitle = when {
            toy != null -> toy.shortLabel
            torch -> QuickTileMode.TORCH.subtitleActive
            viz -> QuickTileMode.VISUALIZER.subtitleActive
            seq -> QuickTileMode.LAST_SEQUENCE.subtitleActive
            else -> selectedMode.subtitleIdle
        }
        tile.updateTile()
    }

    companion object {
        const val TILE_LABEL = "Glyph3A"

        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, GlyphQuickTileService::class.java)
                )
            }
        }
    }
}
