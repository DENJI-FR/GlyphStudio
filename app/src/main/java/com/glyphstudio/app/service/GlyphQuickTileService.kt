package com.glyphstudio.app.service

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.data.QuickTileMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Native Quick Settings Tile labeled **"Glyph3A"** registered in `AndroidManifest.xml`.
 *
 * Single tap in the notification shade toggles the user's selected [QuickTileMode]:
 * - [QuickTileMode.VISUALIZER]: Pro Music Visualizer (output mix + mic fallback)
 * - [QuickTileMode.TORCH]: Full 36-LED Glyph Torch
 * - [QuickTileMode.LAST_SEQUENCE]: Last recorded Composer sequence (or last Animator preset fallback)
 *
 * Updates tile state (`ACTIVE` / `INACTIVE`) and subtitle live.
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

        app.appScope.launch {
            val selectedMode = app.animationStore.quickTileModeFlow.first()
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
                        // Graceful fallback to last Animator preset if no ringtone sequence exists yet.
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
            }
        }
    }

    private fun isModeActive(): Boolean {
        return app.quickTileActiveMode.value != null ||
            app.glyphController.torchEnabled.value ||
            app.audioVisualizerEngine.isRunning.value ||
            app.composerEngine.isPlaying.value ||
            app.playbackEngine.isPlaying.value
    }

    private fun updateTileState(selectedMode: QuickTileMode) {
        val tile = qsTile ?: return
        val torch = app.glyphController.torchEnabled.value
        val viz = app.audioVisualizerEngine.isRunning.value
        val seq = app.composerEngine.isPlaying.value || app.playbackEngine.isPlaying.value
        val active = torch || viz || seq

        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = TILE_LABEL
        tile.subtitle = when {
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
