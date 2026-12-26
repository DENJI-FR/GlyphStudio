package com.glyphstudio.app.engine

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.Visualizer
import android.util.Log
import com.glyphstudio.app.data.VisualizerMode
import com.glyphstudio.app.data.VisualizerSource
import com.glyphstudio.app.glyph.GlyphController
import com.glyphstudio.app.glyph.GlyphMapping
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Upgraded Pro Music Visualizer strictly on-device (never recorded or uploaded):
 * - Primary source: Android [Visualizer] on output mix (session `0`)
 * - Automatic fallback: [AudioRecord] microphone capture
 * - Pure Kotlin Hann-windowed radix-2 FFT (`FftProcessor`) extracting:
 *   Sub-Bass (20–90 Hz), Bass (90–250 Hz), Mids (250–2500 Hz), Treble (2500–12000 Hz)
 * - Adaptive AGC, Beat-Drop Detection, and smooth Peak-Hold Decay
 * - 4 modes: Spectrum Split, Drop Shockwave, Peak Meter, Liquid Pulse
 * - Live controls: Sensitivity, Decay Smoothness, and Max Brightness
 */
class AudioVisualizerEngine(
    private val scope: CoroutineScope,
    private val glyphController: GlyphController
) {
    private val fft = FftProcessor(FFT_SIZE)
    private var job: Job? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _mode = MutableStateFlow(VisualizerMode.SPECTRUM_SPLIT)
    val mode: StateFlow<VisualizerMode> = _mode.asStateFlow()

    private val _sourcePreference = MutableStateFlow(VisualizerSource.AUTO)
    val sourcePreference: StateFlow<VisualizerSource> = _sourcePreference.asStateFlow()

    private val _activeSourceLabel = MutableStateFlow("IDLE")
    val activeSourceLabel: StateFlow<String> = _activeSourceLabel.asStateFlow()

    private val _sensitivity = MutableStateFlow(1.15f)
    val sensitivity: StateFlow<Float> = _sensitivity.asStateFlow()

    private val _decaySmoothness = MutableStateFlow(0.62f)
    val decaySmoothness: StateFlow<Float> = _decaySmoothness.asStateFlow()

    private val _maxBrightness = MutableStateFlow(1.0f)
    val maxBrightness: StateFlow<Float> = _maxBrightness.asStateFlow()

    private val _subBassEnergy = MutableStateFlow(0f)
    val subBassEnergy: StateFlow<Float> = _subBassEnergy.asStateFlow()

    private val _bassEnergy = MutableStateFlow(0f)
    val bassEnergy: StateFlow<Float> = _bassEnergy.asStateFlow()

    private val _midEnergy = MutableStateFlow(0f)
    val midEnergy: StateFlow<Float> = _midEnergy.asStateFlow()

    private val _trebleEnergy = MutableStateFlow(0f)
    val trebleEnergy: StateFlow<Float> = _trebleEnergy.asStateFlow()

    private val _subBassPeak = MutableStateFlow(0f)
    val subBassPeak: StateFlow<Float> = _subBassPeak.asStateFlow()

    private val _bassPeak = MutableStateFlow(0f)
    val bassPeak: StateFlow<Float> = _bassPeak.asStateFlow()

    private val _midPeak = MutableStateFlow(0f)
    val midPeak: StateFlow<Float> = _midPeak.asStateFlow()

    private val _treblePeak = MutableStateFlow(0f)
    val treblePeak: StateFlow<Float> = _treblePeak.asStateFlow()

    private val _beatDropFlash = MutableStateFlow(0f)
    val beatDropFlash: StateFlow<Float> = _beatDropFlash.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    // Ring animation state for Drop Shockwave & Liquid Pulse
    private var shockwaveProgress = 2f // > 1 means inactive
    private var wavePhase = 0f
    private val channelPeaks = FloatArray(GlyphMapping.CHANNEL_COUNT)

    fun setMode(newMode: VisualizerMode) {
        _mode.value = newMode
    }

    fun setSourcePreference(source: VisualizerSource) {
        val changed = _sourcePreference.value != source
        _sourcePreference.value = source
        if (changed && _isRunning.value) {
            stop(clearHardware = false)
            start(_mode.value)
        }
    }

    fun setSensitivity(value: Float) {
        _sensitivity.value = value.coerceIn(0.3f, 2.5f)
    }

    fun setDecaySmoothness(value: Float) {
        _decaySmoothness.value = value.coerceIn(0.1f, 0.95f)
    }

    fun setMaxBrightness(value: Float) {
        _maxBrightness.value = value.coerceIn(0.1f, 1.0f)
    }

    fun resetToDefaults() {
        stop(clearHardware = true)
        fft.reset()
        channelPeaks.fill(0f)
        shockwaveProgress = 2f
        _sourcePreference.value = VisualizerSource.AUTO
        _mode.value = VisualizerMode.SPECTRUM_SPLIT
        _sensitivity.value = 1.15f
        _decaySmoothness.value = 0.62f
        _maxBrightness.value = 1.0f
        _statusMessage.value = null
    }

    /**
     * Starts local FFT visualization using `Visualizer(0)` output mix with automatic fallback
     * to `AudioRecord` mic capture. Caller must ensure `RECORD_AUDIO` permission is granted.
     */
    @SuppressLint("MissingPermission")
    fun start(selectedMode: VisualizerMode = _mode.value) {
        _mode.value = selectedMode
        if (_isRunning.value) return

        fft.reset()
        channelPeaks.fill(0f)
        shockwaveProgress = 2f
        _isRunning.value = true

        job?.cancel()
        job = scope.launch(Dispatchers.Default) {
            val pref = _sourcePreference.value
            when (pref) {
                VisualizerSource.OUTPUT_MIX -> runOutputMixLoop(allowFallback = false)
                VisualizerSource.MIC -> runMicLoop()
                VisualizerSource.AUTO -> {
                    val fellBack = runOutputMixLoop(allowFallback = true)
                    if (fellBack && isActive && _isRunning.value) {
                        _statusMessage.value = "Output mix silent/restricted — switched to mic (local)"
                        runMicLoop()
                    }
                }
            }
            resetMeters()
            _activeSourceLabel.value = "IDLE"
            _isRunning.value = false
        }
    }

    fun stop(clearHardware: Boolean = false) {
        job?.cancel()
        job = null
        _isRunning.value = false
        _activeSourceLabel.value = "IDLE"
        resetMeters()
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    /**
     * Polls Android `Visualizer(0)` output-mix waveform and runs the windowed FFT engine.
     * Returns `true` if output mix failed or stayed silent and should fall back to mic capture.
     */
    private suspend fun runOutputMixLoop(allowFallback: Boolean): Boolean {
        var visualizer: Visualizer? = null
        try {
            val sizeRange = Visualizer.getCaptureSizeRange()
            val captureSize = FFT_SIZE.coerceIn(sizeRange[0], sizeRange[1])
            visualizer = Visualizer(0).apply {
                this.captureSize = captureSize
                scalingMode = Visualizer.SCALING_MODE_NORMALIZED
                enabled = true
            }
            val waveBytes = ByteArray(captureSize)
            val pcmFloat = FloatArray(FFT_SIZE)
            val sampleRateHz = runCatching { (visualizer.samplingRate / 1000).coerceIn(8000, 96000) }
                .getOrDefault(44100)

            _activeSourceLabel.value = "OUTPUT MIX"
            _statusMessage.value = "Output mix FFT session 0 • strictly on-device"

            var silentFrames = 0
            while (scope.isActive && _isRunning.value) {
                val status = runCatching { visualizer.getWaveForm(waveBytes) }.getOrDefault(Visualizer.ERROR)
                if (status != Visualizer.SUCCESS) {
                    if (allowFallback) return true
                    delay(28L)
                    continue
                }

                var peak = 0f
                for (i in 0 until captureSize) {
                    val sample = ((waveBytes[i].toInt() and 0xFF) - 128) / 128f
                    pcmFloat[i] = sample
                    val a = abs(sample)
                    if (a > peak) peak = a
                }
                for (i in captureSize until FFT_SIZE) pcmFloat[i] = 0f

                if (peak < 0.004f) {
                    silentFrames++
                    if (allowFallback && silentFrames >= SILENCE_FALLBACK_FRAMES) {
                        Log.i(TAG, "Output mix silent; auto-falling back to AudioRecord mic")
                        return true
                    }
                } else {
                    silentFrames = 0
                }

                processAndPush(pcmFloat, captureSize, sampleRateHz)
                delay(24L) // ~40 fps
            }
            return false
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Visualizer(0) unavailable (${t.message})")
            if (!allowFallback) {
                _statusMessage.value = "Output mix blocked on this device — switch to Auto or Mic"
            }
            return allowFallback
        } finally {
            runCatching {
                visualizer?.enabled = false
                visualizer?.release()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun runMicLoop() {
        val sampleRate = chooseSupportedSampleRate()
        val bufferSize = maxOf(
            AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ),
            FFT_SIZE * 2
        )

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (t: Throwable) {
            _statusMessage.value = "Mic unavailable: ${t.message}"
            Log.e(TAG, "AudioRecord creation failed", t)
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            _statusMessage.value = "Could not initialize microphone"
            return
        }

        _activeSourceLabel.value = if (_sourcePreference.value == VisualizerSource.AUTO) "MIC FALLBACK" else "MIC LIVE"
        _statusMessage.value = "Live FFT mic capture (${sampleRate / 1000} kHz) • never recorded"

        val pcmShort = ShortArray(FFT_SIZE)
        val pcmFloat = FloatArray(FFT_SIZE)
        try {
            recorder.startRecording()
            while (scope.isActive && _isRunning.value) {
                val read = recorder.read(pcmShort, 0, pcmShort.size)
                if (read <= 0) continue
                for (i in 0 until read) {
                    pcmFloat[i] = pcmShort[i] / 32768f
                }
                for (i in read until FFT_SIZE) pcmFloat[i] = 0f

                processAndPush(pcmFloat, read, sampleRate)
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Mic FFT capture loop failed", t)
            _statusMessage.value = "Audio stopped: ${t.message}"
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
    }

    private fun processAndPush(samples: FloatArray, count: Int, sampleRateHz: Int) {
        val bands = fft.analyze(
            samples = samples,
            sampleCount = count,
            sampleRateHz = sampleRateHz,
            sensitivity = _sensitivity.value,
            decaySmoothness = _decaySmoothness.value
        )

        _subBassEnergy.value = bands.subBass
        _bassEnergy.value = bands.bass
        _midEnergy.value = bands.mids
        _trebleEnergy.value = bands.treble

        _subBassPeak.value = bands.subBassPeak
        _bassPeak.value = bands.bassPeak
        _midPeak.value = bands.midsPeak
        _treblePeak.value = bands.treblePeak

        _beatDropFlash.value = bands.dropIntensity

        if (bands.beatDrop) {
            shockwaveProgress = 0f
        } else if (shockwaveProgress < 1.5f) {
            shockwaveProgress += 0.095f + (1f - _decaySmoothness.value) * 0.05f
        }

        wavePhase = (wavePhase + 0.14f + bands.subBass * 0.24f) % (2f * PI.toFloat())

        val frame = renderMode(_mode.value, bands)
        val brightnessCap = _maxBrightness.value
        for (i in frame.indices) {
            frame[i] = (frame[i] * brightnessCap).coerceIn(0f, 1f)
        }
        glyphController.setChannels(frame)
    }

    private fun renderMode(mode: VisualizerMode, b: FftBands): FloatArray {
        val out = FloatArray(GlyphMapping.CHANNEL_COUNT)
        val peakDecay = 0.85f + _decaySmoothness.value * 0.13f

        when (mode) {
            VisualizerMode.SPECTRUM_SPLIT -> {
                // Sub-Bass (C1..C10), Bass (C11..C20), Mids (A11->A1), Treble (B center outward)
                fillRange(out, 0..9, b.subBass, b.subBassPeak, reverse = false)
                fillRange(out, 10..19, b.bass, b.bassPeak, reverse = false)
                fillRange(out, GlyphMapping.A_RANGE, b.mids, b.midsPeak, reverse = true)
                fillSymmetricCenter(out, GlyphMapping.B_RANGE, b.treble, b.treblePeak)
            }

            VisualizerMode.DROP_SHOCKWAVE -> {
                val baseGlow = (b.subBass * 0.35f + b.bass * 0.25f).coerceIn(0f, 0.55f)
                // Ambient foundation
                for (i in GlyphMapping.C_RANGE) out[i] = baseGlow * 0.7f
                for (i in GlyphMapping.A_RANGE) out[i] = b.mids * 0.55f
                for (i in GlyphMapping.B_RANGE) out[i] = max(b.treble * 0.85f, b.dropIntensity)

                // Expanding shockwave blasting outward from real Strip B (center angle ~138°).
                if (shockwaveProgress <= 1.2f) {
                    val frontDistDeg = shockwaveProgress * 185f
                    val strength = (1f - shockwaveProgress / 1.2f).coerceIn(0f, 1f)
                    for (seg in GlyphMapping.segments) {
                        val angDist = GlyphMapping.angularDistance(seg.centerAngleDeg, 138f)
                        val wave = exp(-((angDist - frontDistDeg) * (angDist - frontDistDeg)) / (2f * 20f * 20f))
                        out[seg.index] = max(out[seg.index], wave * strength)
                    }
                }
            }

            VisualizerMode.PEAK_METER -> {
                val combinedBass = (b.subBass * 0.55f + b.bass * 0.45f).coerceIn(0f, 1f)
                fillRange(out, GlyphMapping.C_RANGE, combinedBass, max(b.subBassPeak, b.bassPeak), reverse = false)
                fillRange(out, GlyphMapping.A_RANGE, b.mids, b.midsPeak, reverse = true)
                fillRange(out, GlyphMapping.B_RANGE, b.treble, b.treblePeak, reverse = true)

                // Per-channel smooth floating peak dots
                for (i in out.indices) {
                    if (out[i] >= channelPeaks[i]) {
                        channelPeaks[i] = out[i]
                    } else {
                        channelPeaks[i] *= peakDecay
                    }
                    out[i] = max(out[i], channelPeaks[i] * 0.85f)
                }
            }

            VisualizerMode.LIQUID_PULSE -> {
                val n = GlyphMapping.CHANNEL_COUNT
                for (i in 0 until n) {
                    val u = i.toFloat() / n
                    val primary = (sin(u * 2f * PI.toFloat() * 2f - wavePhase) + 1f) * 0.5f
                    val ripple = (sin(u * 2f * PI.toFloat() * 5f + wavePhase * 1.6f) + 1f) * 0.5f
                    val band = when (i) {
                        in GlyphMapping.C_RANGE -> b.subBass * 0.65f + b.bass * 0.45f
                        in GlyphMapping.A_RANGE -> b.mids * 0.80f + b.bass * 0.25f
                        else -> b.treble * 0.90f + b.dropIntensity * 0.4f
                    }
                    out[i] = ((primary * 0.72f + ripple * 0.28f) * band * 1.15f + b.dropIntensity * 0.25f)
                        .coerceIn(0f, 1f)
                }
            }
        }
        return out
    }

    private fun fillRange(
        out: FloatArray,
        range: IntRange,
        level: Float,
        peak: Float,
        reverse: Boolean
    ) {
        val len = range.count()
        val exact = level.coerceIn(0f, 1f) * len
        val peakIdx = ((peak.coerceIn(0f, 1f) * (len - 1)).toInt()).coerceIn(0, len - 1)
        for (k in 0 until len) {
            val idx = if (reverse) range.last - k else range.first + k
            val diff = exact - k
            out[idx] = when {
                diff >= 1f -> 0.86f
                diff > 0f -> diff * 0.9f
                else -> 0f
            }
            if (peak > 0.08f && k == peakIdx) {
                out[idx] = max(out[idx], 1.0f)
            }
        }
    }

    private fun fillSymmetricCenter(
        out: FloatArray,
        range: IntRange,
        level: Float,
        peak: Float
    ) {
        val len = range.count()
        val center = (len - 1) / 2f
        val maxDist = center.coerceAtLeast(1f)
        for (k in 0 until len) {
            val normDist = abs(k - center) / maxDist
            val v = (level * 1.25f - normDist * 0.85f).coerceIn(0f, 1f)
            out[range.first + k] = max(v, if (peak > 0.6f && normDist <= peak) 0.55f else 0f)
        }
    }

    private fun chooseSupportedSampleRate(): Int {
        for (rate in intArrayOf(44100, 48000, 22050, 16000)) {
            val minBuf = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf > 0) return rate
        }
        return 16000
    }

    private fun resetMeters() {
        _subBassEnergy.value = 0f
        _bassEnergy.value = 0f
        _midEnergy.value = 0f
        _trebleEnergy.value = 0f
        _subBassPeak.value = 0f
        _bassPeak.value = 0f
        _midPeak.value = 0f
        _treblePeak.value = 0f
        _beatDropFlash.value = 0f
    }

    companion object {
        private const val TAG = "AudioVisualizerEngine"
        private const val FFT_SIZE = 1024
        private const val SILENCE_FALLBACK_FRAMES = 75 // ~1.8s flat silence triggers auto mic fallback
    }
}
