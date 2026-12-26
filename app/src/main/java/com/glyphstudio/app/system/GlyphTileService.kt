package com.glyphstudio.app.system

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.glyphstudio.app.GlyphStudioApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Quick Settings Tile (`TileService`) for one-tap toggling of the user's favorite Glyph preset
 * or Torch directly from the notification shade.
 */
class GlyphTileService : TileService() {

    private val app: GlyphStudioApp
        get() = application as GlyphStudioApp

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val controller = app.glyphController
        controller.init()

        val currentlyActive = controller.torchEnabled.value || app.playbackEngine.isPlaying.value
        if (currentlyActive) {
            app.stopActiveGenerators(clearHardware = true)
            updateTileState()
            return
        }

        app.appScope.launch {
            val favoriteId = app.animationStore.favoritePresetIdFlow.first()
            val animations = app.animationStore.animationsFlow.first()
            val preset = animations.find { it.id == favoriteId }

            app.stopActiveGenerators(clearHardware = false)
            if (preset != null) {
                app.playbackEngine.play(preset)
                app.animationStore.setLastPresetId(preset.id)
            } else {
                controller.setTorch(true)
            }
            updateTileState()
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val torch = app.glyphController.torchEnabled.value
        val playing = app.playbackEngine.isPlaying.value
        val active = torch || playing

        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "GlyphStudio"
        tile.subtitle = when {
            torch -> "Torch ON"
            playing -> "Preset ON"
            else -> "Tap to toggle"
        }
        tile.updateTile()
    }
}
