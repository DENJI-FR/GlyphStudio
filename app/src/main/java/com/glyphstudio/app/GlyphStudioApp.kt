package com.glyphstudio.app

import android.app.Application
import com.glyphstudio.app.data.AnimationStore
import com.glyphstudio.app.data.QuickTileMode
import com.glyphstudio.app.data.RecordingBlinkStyle
import com.glyphstudio.app.data.RecordingIndicatorDefaults
import com.glyphstudio.app.engine.AudioVisualizerEngine
import com.glyphstudio.app.engine.ComposerEngine
import com.glyphstudio.app.engine.FlexEngine
import com.glyphstudio.app.engine.PhysicsEngine
import com.glyphstudio.app.engine.PlayEngine
import com.glyphstudio.app.engine.PlaybackEngine
import com.glyphstudio.app.engine.SystemFeedbackEngine
import com.glyphstudio.app.engine.UtilityEngine
import com.glyphstudio.app.glyph.GlyphController
import com.glyphstudio.app.service.GlyphQuickTileService
import com.glyphstudio.app.service.RecordingIndicatorService
import com.glyphstudio.app.service.ShakeGlyphService
import com.glyphstudio.app.toys.GlyphToysEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Shared Application container keeping a single hardware Glyph session, store, and real-time engines
 * across Activity tabs, the Glyph3A Quick Settings Tile, Notification Listener, JarvisAgent bridge,
 * Recording Indicator Service, and Glance Home-Screen Widget.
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
    lateinit var flexEngine: FlexEngine
        private set
    lateinit var systemFeedbackEngine: SystemFeedbackEngine
        private set

    private var indicatorPreviewJob: Job? = null
    private val _isIndicatorPreviewRunning = MutableStateFlow(false)
    val isIndicatorPreviewRunning: StateFlow<Boolean> = _isIndicatorPreviewRunning.asStateFlow()

    private val _quickTileActiveMode = MutableStateFlow<QuickTileMode?>(null)
    val quickTileActiveMode: StateFlow<QuickTileMode?> = _quickTileActiveMode.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        glyphController = GlyphController(applicationContext)
        glyphController.keepAlivePredicate = { shouldKeepHardwareAliveInBackground() }
        glyphController.protectBackgroundOutputPredicate = {
            glyphController.isRecordingActive.value ||
                glyphController.isShakeTorchOn.value ||
                RecordingIndicatorService.isBlinking.value
        }
        animationStore = AnimationStore(applicationContext)
        playbackEngine = PlaybackEngine(appScope, glyphController)
        composerEngine = ComposerEngine(this, appScope, glyphController)
        glyphToysEngine = GlyphToysEngine(this, appScope, glyphController)
        physicsEngine = PhysicsEngine(this, appScope, glyphController)
        audioVisualizerEngine = AudioVisualizerEngine(appScope, glyphController)
        playEngine = PlayEngine(appScope, glyphController)
        utilityEngine = UtilityEngine(this, appScope, glyphController)
        flexEngine = FlexEngine(this, appScope, glyphController)
        systemFeedbackEngine = SystemFeedbackEngine(
            context = this,
            scope = appScope,
            glyphController = glyphController,
            animationStore = animationStore,
            onPlayComposerSequence = { seqId ->
                appScope.launch {
                    val seq = animationStore.composerSequencesFlow.first().find { it.id == seqId }
                    if (seq != null) {
                        stopActiveGenerators(clearHardware = false)
                        composerEngine.loadSequence(seq, autoPlay = true)
                    }
                }
                true
            },
            onPlayAnimationPreset = { animId ->
                appScope.launch {
                    val anim = animationStore.animationsFlow.first().find { it.id == animId }
                    if (anim != null) {
                        stopActiveGenerators(clearHardware = false)
                        playbackEngine.play(anim)
                    }
                }
                true
            }
        )

        appScope.launch {
            val savedBrightness = animationStore.masterBrightnessFlow.first()
            glyphController.setMasterBrightness(savedBrightness)
            flexEngine.setSoftboxBrightness(animationStore.softboxBrightnessFlow.first())
            if (animationStore.bedsideModeEnabledFlow.first()) {
                flexEngine.setBedsideEnabled(true)
            }
            if (animationStore.volumeMirrorEnabledFlow.first()) {
                systemFeedbackEngine.setVolumeMirrorEnabled(true)
            }
            if (animationStore.flipFocusEnabledFlow.first()) {
                utilityEngine.setFlipToGlyphEnabled(true)
            }
            if (animationStore.recIndicatorEnabledFlow.first() &&
                glyphController.isHardwarePhone3a &&
                RecordingIndicatorService.hasNotificationPermission(this@GlyphStudioApp)
            ) {
                RecordingIndicatorService.start(this@GlyphStudioApp)
            }
            if (animationStore.shakeToGlyphEnabledFlow.first() &&
                glyphController.isHardwarePhone3a &&
                ShakeGlyphService.hasNotificationPermission(this@GlyphStudioApp)
            ) {
                ShakeGlyphService.start(this@GlyphStudioApp)
            }
        }
    }

    fun setQuickTileActiveMode(mode: QuickTileMode?) {
        _quickTileActiveMode.value = mode
        GlyphQuickTileService.requestUpdate(this)
    }

    fun isQuickTileActive(): Boolean = _quickTileActiveMode.value != null

    /**
     * Priority guard for [RecordingIndicatorService]: returns `true` only when a foreground
     * creative/utility session (Visualizer, Composer, Toys, Animations, etc.) owns the LEDs.
     * Shake Torch / Torch do NOT block Recording Indicator because [GlyphController]'s Priority 1
     * arbiter blinks Strip B (`31..35`) while keeping `0..30` solidly lit when both are active.
     */
    fun isPrioritySessionActiveForIndicator(): Boolean {
        return audioVisualizerEngine.isRunning.value ||
            composerEngine.isPlaying.value ||
            composerEngine.isRecording.value ||
            playbackEngine.isPlaying.value ||
            glyphToysEngine.activeToy.value != null ||
            (isQuickTileActive() && _quickTileActiveMode.value != QuickTileMode.TORCH) ||
            systemFeedbackEngine.thermalAlertActive.value ||
            flexEngine.radarRunning.value ||
            flexEngine.shutterRunning.value ||
            flexEngine.softboxActive.value ||
            utilityEngine.batteryGaugeActive.value ||
            utilityEngine.timerRunning.value ||
            physicsEngine.isRunning.value ||
            _isIndicatorPreviewRunning.value
    }

    /**
     * Flashes a single Strip B pixel (`31..35`) or `Full B Strip` (`-1`) for ~1 second so the user
     * can easily locate the exact segment to place translucent red film over.
     */
    fun flashIndicatorPixel(
        pixel: Int,
        brightness: Float = RecordingIndicatorDefaults.DEFAULT_BRIGHTNESS
    ) {
        if (glyphController.torchEnabled.value || audioVisualizerEngine.isRunning.value ||
            composerEngine.isPlaying.value || composerEngine.isRecording.value
        ) {
            return
        }
        indicatorPreviewJob?.cancel()
        glyphController.init()
        _isIndicatorPreviewRunning.value = true
        indicatorPreviewJob = appScope.launch {
            try {
                RecordingIndicatorService.pushStripBFrame(this@GlyphStudioApp, pixel, brightness)
                delay(1_000L)
                RecordingIndicatorService.pushStripBFrame(this@GlyphStudioApp, pixel, 0f)
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _isIndicatorPreviewRunning.value = false
            }
        }
    }

    /**
     * Runs a 3-second preview of the selected Recording Indicator blink style on Strip B.
     */
    fun testIndicatorBlink(
        pixel: Int,
        style: RecordingBlinkStyle,
        brightness: Float
    ) {
        stopActiveGenerators(clearHardware = false)
        indicatorPreviewJob?.cancel()
        glyphController.init()
        _isIndicatorPreviewRunning.value = true
        indicatorPreviewJob = appScope.launch {
            try {
                val maxBri = brightness.coerceIn(0.10f, 1.0f)
                val endAt = System.currentTimeMillis() + 3_000L
                val startMs = System.currentTimeMillis()
                when (style) {
                    RecordingBlinkStyle.SMOOTH_PULSE -> {
                        val periodMs = 1_100L
                        while (isActive && System.currentTimeMillis() < endAt) {
                            val elapsed = (System.currentTimeMillis() - startMs) % periodMs
                            val phase = (elapsed.toFloat() / periodMs.toFloat()) * 2f * PI.toFloat()
                            val wave = ((sin(phase - (PI.toFloat() / 2f)) + 1f) * 0.5f).coerceIn(0f, 1f)
                            RecordingIndicatorService.pushStripBFrame(this@GlyphStudioApp, pixel, wave * maxBri)
                            delay(33L)
                        }
                    }

                    RecordingBlinkStyle.CRISP_TALLY -> {
                        while (isActive && System.currentTimeMillis() < endAt) {
                            RecordingIndicatorService.pushStripBFrame(this@GlyphStudioApp, pixel, maxBri)
                            delay(500L)
                            if (System.currentTimeMillis() >= endAt) break
                            RecordingIndicatorService.pushStripBFrame(this@GlyphStudioApp, pixel, 0f)
                            delay(500L)
                        }
                    }
                }
                RecordingIndicatorService.pushStripBFrame(this@GlyphStudioApp, pixel, 0f)
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                _isIndicatorPreviewRunning.value = false
            }
        }
    }

    fun stopIndicatorPreview() {
        indicatorPreviewJob?.cancel()
        indicatorPreviewJob = null
        _isIndicatorPreviewRunning.value = false
    }

    fun keepForegroundMediaAlive(): Boolean {
        return glyphController.torchEnabled.value ||
            isQuickTileActive() ||
            flexEngine.isBedsideHoldingHardware() ||
            systemFeedbackEngine.thermalAlertActive.value
    }

    fun shouldKeepHardwareAliveInBackground(): Boolean {
        return keepForegroundMediaAlive() ||
            glyphController.isRecordingActive.value ||
            glyphController.isShakeTorchOn.value ||
            RecordingIndicatorService.isEnabled.value ||
            RecordingIndicatorService.isServiceRunning.value ||
            ShakeGlyphService.isEnabled.value ||
            ShakeGlyphService.isServiceRunning.value
    }

    /**
     * Stops any currently running dynamic LED generator (animation, composer, toys, physics, audio,
     * play extras, utility gauges, or flex effects) before starting another so they never contend
     * over the 36 Glyph channels.
     */
    fun stopActiveGenerators(clearHardware: Boolean = false) {
        stopIndicatorPreview()
        playbackEngine.stop(clearHardware = false)
        composerEngine.stop(clearHardware = false)
        glyphToysEngine.stop(clearHardware = false)
        physicsEngine.stop(clearHardware = false)
        audioVisualizerEngine.stop(clearHardware = false)
        playEngine.stopAll(clearHardware = false)
        utilityEngine.stopAll(clearHardware = false)
        flexEngine.stopForegroundOnly(clearHardware = false)
        systemFeedbackEngine.stopTransient(clearHardware = false)
        if (clearHardware) {
            _quickTileActiveMode.value = null
            flexEngine.setBedsidePreview(false)
            systemFeedbackEngine.stopThermalAlert(clearHardware = false)
            glyphController.turnOff(force = true)
            GlyphQuickTileService.requestUpdate(this)
        }
    }

    /**
     * Always stops foreground-only sensor/game/toy/radar/shutter/preview loops during `onPause()`,
     * and stops foreground animations/composer/visualizer unless Torch, Quick Settings Tile,
     * Bedside Charging, or Thermal Alert owns them (so they never block `RecordingIndicatorService`
     * when the user switches to Nothing Camera!).
     * Never closes or turns off the shared `GlyphController` session while
     * `RecordingIndicatorService` is enabled or running.
     */
    fun pauseForegroundOnlyEngines() {
        stopIndicatorPreview()
        physicsEngine.stop(clearHardware = false)
        playEngine.stopAll(clearHardware = false)
        utilityEngine.stopAll(clearHardware = false)
        flexEngine.stopForegroundOnly(clearHardware = false)
        if (_quickTileActiveMode.value != QuickTileMode.GLYPH_TOYS) {
            glyphToysEngine.stop(clearHardware = false)
        }
        if (!keepForegroundMediaAlive()) {
            playbackEngine.stop(clearHardware = false)
            composerEngine.stop(clearHardware = false)
            audioVisualizerEngine.stop(clearHardware = false)
            systemFeedbackEngine.stopTransient(clearHardware = false)
        }
        if (!shouldKeepHardwareAliveInBackground()) {
            glyphController.pause()
        }
    }
}
