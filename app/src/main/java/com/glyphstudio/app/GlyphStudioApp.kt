package com.glyphstudio.app

import android.app.Application
import com.glyphstudio.app.data.AnimationStore
import com.glyphstudio.app.data.QuickTileMode
import com.glyphstudio.app.engine.AudioVisualizerEngine
import com.glyphstudio.app.engine.ComposerEngine
import com.glyphstudio.app.engine.PhysicsEngine
import com.glyphstudio.app.engine.PlayEngine
import com.glyphstudio.app.engine.PlaybackEngine
import com.glyphstudio.app.engine.UtilityEngine
import com.glyphstudio.app.glyph.GlyphController
import com.glyphstudio.app.service.GlyphQuickTileService
import com.glyphstudio.app.toys.GlyphToysEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Shared Application container keeping a single hardware Glyph session, store, and real-time engines
 * across Activity tabs, the Glyph3A Quick Settings Tile, and Glance Home-Screen Widget.
 */
class GlyphStudioApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var glyphController: GlyphController
        private set
    lateinit var animationStore: AnimationStore
        private set
    lateinit var playbackEngine: PlaybackEngine
        private set
    lateinit var composerEngine: ComposerEngine
        private set
    lateinit var glyphToysEngine: GlyphToysEngine
        private set
    lateinit var physicsEngine: PhysicsEngine
        private set
    lateinit var audioVisualizerEngine: AudioVisualizerEngine
        private set
    lateinit var playEngine: PlayEngine
        private set
    lateinit var utilityEngine: UtilityEngine
        private set

    private val _quickTileActiveMode = MutableStateFlow<QuickTileMode?>(null)
    val quickTileActiveMode: StateFlow<QuickTileMode?> = _quickTileActiveMode.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        glyphController = GlyphController(this)
        animationStore = AnimationStore(this)
        playbackEngine = PlaybackEngine(appScope, glyphController)
        composerEngine = ComposerEngine(this, appScope, glyphController)
        glyphToysEngine = GlyphToysEngine(this, appScope, glyphController)
        physicsEngine = PhysicsEngine(this, appScope, glyphController)
        audioVisualizerEngine = AudioVisualizerEngine(appScope, glyphController)
        playEngine = PlayEngine(appScope, glyphController)
        utilityEngine = UtilityEngine(this, appScope, glyphController)

        appScope.launch {
            val savedBrightness = animationStore.masterBrightnessFlow.first()
            glyphController.setMasterBrightness(savedBrightness)
        }
    }

    fun setQuickTileActiveMode(mode: QuickTileMode?) {
        _quickTileActiveMode.value = mode
        GlyphQuickTileService.requestUpdate(this)
    }

    fun isQuickTileActive(): Boolean = _quickTileActiveMode.value != null

    /**
     * Stops any currently running dynamic LED generator (animation, composer, toys, physics, audio,
     * play extras, or utility gauge) before starting another so they never contend over the
     * 36 Glyph channels.
     */
    fun stopActiveGenerators(clearHardware: Boolean = false) {
        playbackEngine.stop(clearHardware = false)
        composerEngine.stop(clearHardware = false)
        glyphToysEngine.stop(clearHardware = false)
        physicsEngine.stop(clearHardware = false)
        audioVisualizerEngine.stop(clearHardware = false)
        playEngine.stopAll(clearHardware = false)
        utilityEngine.stopAll(clearHardware = false)
        if (clearHardware) {
            _quickTileActiveMode.value = null
            glyphController.turnOff(force = true)
            GlyphQuickTileService.requestUpdate(this)
        }
    }

    /**
     * Always stops foreground-only sensor/game/toy loops during `onPause()`, while allowing Torch or
     * a Quick Settings Tile-launched mode to keep running cleanly in the background.
     */
    fun pauseForegroundOnlyEngines() {
        physicsEngine.stop(clearHardware = false)
        playEngine.stopAll(clearHardware = false)
        utilityEngine.stopAll(clearHardware = false)
        if (_quickTileActiveMode.value != QuickTileMode.GLYPH_TOYS) {
            glyphToysEngine.stop(clearHardware = false)
        }
        val keepAlive = glyphController.torchEnabled.value || isQuickTileActive()
        if (!keepAlive) {
            playbackEngine.stop(clearHardware = false)
            composerEngine.stop(clearHardware = false)
            audioVisualizerEngine.stop(clearHardware = false)
            glyphController.pause()
        }
    }
}
