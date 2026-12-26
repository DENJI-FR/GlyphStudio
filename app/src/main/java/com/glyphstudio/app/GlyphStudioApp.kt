package com.glyphstudio.app

import android.app.Application
import com.glyphstudio.app.data.AnimationStore
import com.glyphstudio.app.engine.AudioVisualizerEngine
import com.glyphstudio.app.engine.PhysicsEngine
import com.glyphstudio.app.engine.PlaybackEngine
import com.glyphstudio.app.engine.UtilityEngine
import com.glyphstudio.app.glyph.GlyphController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Shared Application container keeping a single hardware Glyph session, store, and real-time engines
 * across Activity tabs, Quick Settings Tile, and Glance Home-Screen Widget.
 */
class GlyphStudioApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var glyphController: GlyphController
        private set
    lateinit var animationStore: AnimationStore
        private set
    lateinit var playbackEngine: PlaybackEngine
        private set
    lateinit var physicsEngine: PhysicsEngine
        private set
    lateinit var audioVisualizerEngine: AudioVisualizerEngine
        private set
    lateinit var utilityEngine: UtilityEngine
        private set

    override fun onCreate() {
        super.onCreate()
        glyphController = GlyphController(this)
        animationStore = AnimationStore(this)
        playbackEngine = PlaybackEngine(appScope, glyphController)
        physicsEngine = PhysicsEngine(this, appScope, glyphController)
        audioVisualizerEngine = AudioVisualizerEngine(appScope, glyphController)
        utilityEngine = UtilityEngine(this, appScope, glyphController)

        appScope.launch {
            val savedBrightness = animationStore.masterBrightnessFlow.first()
            glyphController.setMasterBrightness(savedBrightness)
        }
    }

    /**
     * Stops any currently running dynamic LED generator (animation, physics, audio, or utility gauge)
     * before starting another so they never contend over the 36 Glyph channels.
     */
    fun stopActiveGenerators(clearHardware: Boolean = false) {
        playbackEngine.stop(clearHardware = false)
        physicsEngine.stop(clearHardware = false)
        audioVisualizerEngine.stop(clearHardware = false)
        utilityEngine.stopAll(clearHardware = false)
        if (clearHardware) {
            glyphController.turnOff(force = true)
        }
    }
}
