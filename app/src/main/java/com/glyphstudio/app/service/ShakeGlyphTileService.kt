package com.glyphstudio.app.service

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.data.ShakeGlyphMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Optional 1-tap Quick Settings Tile (**"Shake Glyph"**) to toggle Shake to Glyph ON/OFF
 * directly from the Nothing OS Quick Settings shade, staying synced with DataStore.
 */
class ShakeGlyphTileService : TileService() {

    private val app: GlyphStudioApp
        get() = application as GlyphStudioApp

    override fun onStartListening() {
        super.onStartListening()
        app.appScope.launch {
            val enabled = app.animationStore.shakeToGlyphEnabledFlow.first()
            val mode = app.animationStore.shakeGlyphModeFlow.first()
            updateTile(enabled = enabled, mode = mode)
        }
    }

    override fun onClick() {
        super.onClick()
        app.appScope.launch {
            val currentlyEnabled = app.animationStore.shakeToGlyphEnabledFlow.first()
            val mode = app.animationStore.shakeGlyphModeFlow.first()
            val nextEnabled = !currentlyEnabled

            if (nextEnabled) {
                if (!ShakeGlyphService.hasNotificationPermission(this@ShakeGlyphTileService)) {
                    updateTile(
                        enabled = false,
                        mode = mode,
                        overrideSubtitle = "Allow notifications"
                    )
                    return@launch
                }
                app.animationStore.setShakeToGlyphEnabled(true)
                val started = ShakeGlyphService.start(this@ShakeGlyphTileService)
                if (!started) {
                    app.animationStore.setShakeToGlyphEnabled(false)
                }
                updateTile(enabled = started, mode = mode)
            } else {
                app.animationStore.setShakeToGlyphEnabled(false)
                ShakeGlyphService.stop(this@ShakeGlyphTileService)
                updateTile(enabled = false, mode = mode)
            }
        }
    }

    private fun updateTile(
        enabled: Boolean,
        mode: ShakeGlyphMode,
        overrideSubtitle: String? = null
    ) {
        val tile = qsTile ?: return
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = TILE_LABEL
        tile.subtitle = overrideSubtitle ?: if (enabled) mode.label else "Off"
        tile.updateTile()
    }

    companion object {
        const val TILE_LABEL = "Shake Glyph"

        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, ShakeGlyphTileService::class.java)
                )
            }
        }
    }
}
