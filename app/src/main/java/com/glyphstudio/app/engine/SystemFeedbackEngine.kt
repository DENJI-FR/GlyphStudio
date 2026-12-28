package com.glyphstudio.app.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.VibrationEffect
import android.os.VibratorManager
import com.glyphstudio.app.data.AnimationStore
import com.glyphstudio.app.glyph.GlyphController
import com.glyphstudio.app.glyph.GlyphMapping
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.exp

/**
 * Coordinates optional transient system gauges and the local JarvisAgent Telemetry Bridge:
 * - **Volume Mirror**: mirrors `STREAM_MUSIC` volume changes onto Arc C for `1.5s`.
 * - **Notification Progress Mirror**: mirrors ongoing download/transfer progress onto Arc C.
 * - **VIP App / Sender Binding**: plays a bound Composer sequence or Animation preset on match.
 * - **JarvisAgent Telemetry Bridge**:
 *   - Live TTS voice/amplitude bar on Arc C (auto-clears after `1.2s` silence).
 *   - Named sequence trigger (e.g. *House Party Protocol*).
 *   - Urgent thermal warning pulse on Strip B when device temp exceeds `41°C`.
 */
class SystemFeedbackEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val glyphController: GlyphController,
    private val animationStore: AnimationStore,
    private val onPlayComposerSequence: (String) -> Boolean,
    private val onPlayAnimationPreset: (String) -> Boolean
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val vibrator = runCatching {
        (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    }.getOrNull()

    private var volumeReceiverRegistered = false
    private var volumeJob: Job? = null
    private var progressJob: Job? = null
    private var ttsTimeoutJob: Job? = null
    private var thermalJob: Job? = null
    private var bridgeSeqJob: Job? = null
    private var lastVipTriggerMs = 0L

    private val _volumeMirrorEnabled = MutableStateFlow(false)
    val volumeMirrorEnabled: StateFlow<Boolean> = _volumeMirrorEnabled.asStateFlow()

    private val _thermalAlertActive = MutableStateFlow(false)
    val thermalAlertActive: StateFlow<Boolean> = _thermalAlertActive.asStateFlow()

    private val _lastTempC = MutableStateFlow<Float?>(null)
    val lastTempC: StateFlow<Float?> = _lastTempC.asStateFlow()

    private val _lastTtsLevel = MutableStateFlow(0f)
    val lastTtsLevel: StateFlow<Float> = _lastTtsLevel.asStateFlow()

    private val _bridgeStatus = MutableStateFlow("Listening for intents")
    val bridgeStatus: StateFlow<String> = _bridgeStatus.asStateFlow()

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!_volumeMirrorEnabled.value) return
            if (intent?.action != VOLUME_CHANGED_ACTION) return
            val stream = intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1)
            if (stream != AudioManager.STREAM_MUSIC && stream != AudioManager.STREAM_RING) return
            val cur = audioManager.getStreamVolume(stream)
            val max = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
            showVolumeBar(cur.toFloat() / max.toFloat())
        }
    }

    fun setVolumeMirrorEnabled(enabled: Boolean) {
        _volumeMirrorEnabled.value = enabled
        if (enabled && !volumeReceiverRegistered) {
            runCatching {
                appContext.registerReceiver(volumeReceiver, IntentFilter(VOLUME_CHANGED_ACTION))
                volumeReceiverRegistered = true
            }
        } else if (!enabled && volumeReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(volumeReceiver) }
            volumeReceiverRegistered = false
            volumeJob?.cancel()
            volumeJob = null
        }
    }

    fun showVolumeBar(fraction: Float) {
        if (_thermalAlertActive.value) return
        volumeJob?.cancel()
        volumeJob = scope.launch {
            try {
                pushArcCBar(fraction, brightness = 0.88f)
                delay(1_500L)
                glyphController.turnOff(force = false)
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun onNotificationProgress(progress: Int, max: Int) {
        if (_thermalAlertActive.value) return
        if (max <= 0) return
        val fraction = (progress.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        progressJob?.cancel()
        progressJob = scope.launch {
            try {
                if (fraction >= 0.999f) {
                    pushArcCBar(1f, brightness = 1f)
                    delay(900L)
                    glyphController.turnOff(force = false)
                } else {
                    pushArcCBar(fraction, brightness = 0.72f)
                    delay(4_000L)
                    glyphController.turnOff(force = false)
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun onNotificationPostedForVip(packageName: String, title: String, text: String) {
        val now = System.currentTimeMillis()
        if (now - lastVipTriggerMs < VIP_COOLDOWN_MS) return

        scope.launch {
            val rules = animationStore.vipRulesFlow.first()
            if (rules.isEmpty()) return@launch
            val haystack = "$packageName $title $text".lowercase()
            val match = rules.firstOrNull { rule ->
                rule.matchText.isNotBlank() && haystack.contains(rule.matchText.trim().lowercase())
            } ?: return@launch

            lastVipTriggerMs = System.currentTimeMillis()
            if (match.isComposerSequence) {
                if (!onPlayComposerSequence(match.sequenceId)) {
                    onPlayAnimationPreset(match.sequenceId)
                }
            } else {
                onPlayAnimationPreset(match.sequenceId)
            }
        }
    }

    // ==================== JARVISAGENT TELEMETRY BRIDGE ====================

    fun onJarvisTtsLevel(level01: Float) {
        val clamped = level01.coerceIn(0f, 1f)
        _lastTtsLevel.value = clamped
        _bridgeStatus.value = "TTS level ${(clamped * 100).toInt()}%"
        if (_thermalAlertActive.value) return

        ttsTimeoutJob?.cancel()
        if (clamped <= 0.01f) {
            glyphController.turnOff(force = false)
            return
        }
        pushArcCBar(clamped, brightness = 0.92f)
        ttsTimeoutJob = scope.launch {
            delay(1_200L)
            _lastTtsLevel.value = 0f
            _bridgeStatus.value = "Listening for intents"
            glyphController.turnOff(force = false)
        }
    }

    fun onJarvisPlaySequence(nameOrId: String, durationMs: Long? = null) {
        val query = nameOrId.trim()
        if (query.isEmpty()) return
        _bridgeStatus.value = "Sequence: $query"
        bridgeSeqJob?.cancel()
        ttsTimeoutJob?.cancel()

        scope.launch {
            val sequences = animationStore.composerSequencesFlow.first()
            val matchedSeq = sequences.firstOrNull {
                it.id.equals(query, ignoreCase = true) ||
                    it.name.equals(query, ignoreCase = true) ||
                    it.name.contains(query, ignoreCase = true)
            }
            if (matchedSeq != null) {
                onPlayComposerSequence(matchedSeq.id)
                return@launch
            }

            val animations = animationStore.animationsFlow.first()
            val matchedAnim = animations.firstOrNull {
                it.id.equals(query, ignoreCase = true) ||
                    it.name.equals(query, ignoreCase = true) ||
                    it.name.contains(query, ignoreCase = true)
            }
            if (matchedAnim != null) {
                onPlayAnimationPreset(matchedAnim.id)
                return@launch
            }

            // Built-in fallback spectacle for "House Party Protocol" or unmatched Jarvis cue.
            if (query.contains("party", ignoreCase = true) || query.contains("house", ignoreCase = true)) {
                runHousePartySpectacle(durationMs ?: 5_500L)
            } else {
                _bridgeStatus.value = "No match for \"$query\""
            }
        }
    }

    fun onJarvisThermalAlert(tempC: Float?, explicitActive: Boolean?) {
        if (tempC != null) {
            _lastTempC.value = tempC
        }
        val shouldAlert = when {
            explicitActive != null -> explicitActive
            tempC != null -> tempC > THERMAL_THRESHOLD_C
            else -> true
        }

        if (!shouldAlert) {
            stopThermalAlert(clearHardware = true)
            _bridgeStatus.value = if (tempC != null) "Thermal normal (${"%.1f".format(tempC)}°C)" else "Thermal cleared"
            return
        }

        _thermalAlertActive.value = true
        _bridgeStatus.value = if (tempC != null) {
            "THERMAL ALERT ${"%.1f".format(tempC)}°C (>41°C)"
        } else {
            "THERMAL ALERT on Strip B"
        }

        if (thermalJob?.isActive == true) return
        thermalJob = scope.launch {
            try {
                val stripB = FloatArray(GlyphMapping.CHANNEL_COUNT)
                for (i in GlyphMapping.B_RANGE) stripB[i] = 1f
                val off = FloatArray(GlyphMapping.CHANNEL_COUNT)
                while (isActive && _thermalAlertActive.value) {
                    glyphController.setChannels(stripB)
                    hapticHeavy()
                    delay(140L)
                    glyphController.setChannels(off)
                    delay(100L)
                    glyphController.setChannels(stripB)
                    delay(140L)
                    glyphController.setChannels(off)
                    delay(420L)
                }
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun clearJarvisOverride() {
        bridgeSeqJob?.cancel()
        bridgeSeqJob = null
        ttsTimeoutJob?.cancel()
        ttsTimeoutJob = null
        _lastTtsLevel.value = 0f
        stopThermalAlert(clearHardware = true)
        _bridgeStatus.value = "Listening for intents"
    }

    fun stopThermalAlert(clearHardware: Boolean = false) {
        thermalJob?.cancel()
        thermalJob = null
        _thermalAlertActive.value = false
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun runHousePartySpectacle(durationMs: Long = 5_500L) {
        bridgeSeqJob?.cancel()
        bridgeSeqJob = scope.launch {
            val endAt = System.currentTimeMillis() + durationMs.coerceIn(1_500L, 15_000L)
            var step = 0
            try {
                while (isActive && System.currentTimeMillis() < endAt && !_thermalAlertActive.value) {
                    val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
                    val head = (step * 2) % GlyphMapping.CHANNEL_COUNT
                    val opp = (head + 18) % GlyphMapping.CHANNEL_COUNT
                    for (t in 0..4) {
                        val fade = exp(-t * 0.5f)
                        frame[(head - t + 36) % 36] = maxOf(frame[(head - t + 36) % 36], fade)
                        frame[(opp - t + 36) % 36] = maxOf(frame[(opp - t + 36) % 36], fade)
                    }
                    if (step % 6 == 0) {
                        for (i in GlyphMapping.B_RANGE) frame[i] = 1f
                    }
                    glyphController.setChannels(frame)
                    delay(40L)
                    step++
                }
                glyphController.turnOff(force = false)
                _bridgeStatus.value = "House Party finished"
            } catch (ce: CancellationException) {
                throw ce
            }
        }
    }

    fun stopTransient(clearHardware: Boolean = false) {
        volumeJob?.cancel()
        progressJob?.cancel()
        ttsTimeoutJob?.cancel()
        bridgeSeqJob?.cancel()
        if (!_thermalAlertActive.value && clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun destroy() {
        stopTransient(clearHardware = false)
        stopThermalAlert(clearHardware = false)
        setVolumeMirrorEnabled(false)
    }

    private fun pushArcCBar(fraction: Float, brightness: Float) {
        val exactLit = fraction.coerceIn(0f, 1f) * GlyphMapping.C_RANGE.count()
        val frame = FloatArray(GlyphMapping.CHANNEL_COUNT)
        for (k in 0 until GlyphMapping.C_RANGE.count()) {
            val diff = exactLit - k
            frame[GlyphMapping.C_RANGE.first + k] = when {
                diff >= 1f -> brightness
                diff > 0f -> diff * brightness
                else -> 0f
            }
        }
        glyphController.setChannels(frame)
    }

    private fun hapticHeavy() {
        runCatching {
            vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
        }
    }

    companion object {
        const val THERMAL_THRESHOLD_C = 41.0f
        private const val VIP_COOLDOWN_MS = 1_500L
        private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    }
}
