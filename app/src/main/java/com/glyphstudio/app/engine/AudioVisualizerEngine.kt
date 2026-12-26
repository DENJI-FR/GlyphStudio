package com.glyphstudio.app.engine

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.glyphstudio.app.data.VisualizerMode
import com.glyphstudio.app.glyph.GlyphController
import com.glyphstudio.app.glyph.GlyphMapping
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Strictly on-device microphone visualizer using [AudioRecord].
 * No audio samples are ever saved or transmitted off-device.
 * Extracts Bass / Mid / Treble energy bands via Goertzel resonators and maps them onto Arcs C, A, B.
 */
class AudioVisualizerEngine(
    private val scope: CoroutineScope,
    private val glyphController: GlyphController
) {
    private var job: Job? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _mode = MutableStateFlow(VisualizerMode.WAVE)
    val mode: StateFlow<VisualizerMode> = _mode.asStateFlow()

    private val _bassEnergy = MutableStateFlow(0f)
    val bassEnergy: StateFlow<Float> = _bassEnergy.asStateFlow()

    private val _midEnergy = MutableStateFlow(0f)
    val midEnergy: StateFlow<Float> = _midEnergy.asStateFlow()

    private val _trebleEnergy = MutableStateFlow(0f)
    val trebleEnergy: StateFlow<Float> = _trebleEnergy.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private var smoothBass = 0f
    private var smoothMid = 0f
    private var smoothTreble = 0f
    private var beatFlash = 0f
    private var bassBaseline = 0.08f
    private var wavePhase = 0f

    fun setMode(newMode: VisualizerMode) {
        _mode.value = newMode
    }

    /**
     * Starts local microphone capture. Caller must ensure `RECORD_AUDIO` permission is granted.
     */
    @SuppressLint("MissingPermission")
    fun start(selectedMode: VisualizerMode = _mode.value) {
        _mode.value = selectedMode
        if (_isRunning.value) return

        val sampleRate = 16000
        val bufferSize = maxOf(
            AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ),
            1024 * 2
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

        _statusMessage.value = "Live on-device audio (local only)"
        _isRunning.value = true

        job?.cancel()
        job = scope.launch(Dispatchers.Default) {
            val pcm = ShortArray(512)
            val norm = FloatArray(pcm.size)
            try {
                recorder.startRecording()
                while (isActive) {
                    val read = recorder.read(pcm, 0, pcm.size)
                    if (read <= 0) continue
                    for (i in 0 until read) {
                        norm[i] = pcm[i] / 32768f
                    }

                    val bass = (
                        goertzel(norm, read, 80.0, sampleRate) +
                            goertzel(norm, read, 140.0, sampleRate) +
                            goertzel(norm, read, 210.0, sampleRate)
                        ) / 3f * 3.8f

                    val mid = (
                        goertzel(norm, read, 450.0, sampleRate) +
                            goertzel(norm, read, 950.0, sampleRate) +
                            goertzel(norm, read, 1750.0, sampleRate)
                        ) / 3f * 5.2f

                    val treble = (
                        goertzel(norm, read, 2600.0, sampleRate) +
                            goertzel(norm, read, 4200.0, sampleRate) +
                            goertzel(norm, read, 6200.0, sampleRate)
                        ) / 3f * 6.5f

                    smoothBass = smoothBass * 0.55f + bass.coerceIn(0f, 1f) * 0.45f
                    smoothMid = smoothMid * 0.55f + mid.coerceIn(0f, 1f) * 0.45f
                    smoothTreble = smoothTreble * 0.50f + treble.coerceIn(0f, 1f) * 0.50f

                    _bassEnergy.value = smoothBass
                    _midEnergy.value = smoothMid
                    _trebleEnergy.value = smoothTreble

                    // Adaptive bass onset detector for Beat mode.
                    bassBaseline = bassBaseline * 0.96f + smoothBass * 0.04f
                    if (smoothBass > bassBaseline * 1.48f && smoothBass > 0.22f) {
                        beatFlash = 1f
                    } else {
                        beatFlash *= 0.80f
                    }

                    wavePhase = (wavePhase + 0.16f + smoothBass * 0.25f) % (2f * PI.toFloat())

                    val frame = renderMode(_mode.value, smoothBass, smoothMid, smoothTreble, beatFlash)
                    glyphController.setChannels(frame)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Audio capture loop failed", t)
                _statusMessage.value = "Audio stopped: ${t.message}"
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                _isRunning.value = false
                _bassEnergy.value = 0f
                _midEnergy.value = 0f
                _trebleEnergy.value = 0f
            }
        }
    }

    fun stop(clearHardware: Boolean = false) {
        job?.cancel()
        job = null
        _isRunning.value = false
        _bassEnergy.value = 0f
        _midEnergy.value = 0f
        _trebleEnergy.value = 0f
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    private fun renderMode(
        mode: VisualizerMode,
        bass: Float,
        mid: Float,
        treble: Float,
        beat: Float
    ): FloatArray {
        val out = FloatArray(GlyphMapping.CHANNEL_COUNT)
        when (mode) {
            VisualizerMode.PULSE -> {
                for (i in GlyphMapping.C_RANGE) out[i] = bass.coerceIn(0f, 1f)
                for (i in GlyphMapping.A_RANGE) out[i] = (bass * 0.45f + mid * 0.65f).coerceIn(0f, 1f)
                for (i in GlyphMapping.B_RANGE) out[i] = (treble * 0.85f + beat * 0.35f).coerceIn(0f, 1f)
            }

            VisualizerMode.WAVE -> {
                val n = GlyphMapping.CHANNEL_COUNT
                for (i in 0 until n) {
                    val pos = i.toFloat() / n
                    val wave = (sin(pos * 2f * PI.toFloat() * 3f - wavePhase) + 1f) * 0.5f
                    val band = when (i) {
                        in GlyphMapping.C_RANGE -> bass * 0.85f + mid * 0.25f
                        in GlyphMapping.A_RANGE -> mid * 0.9f + treble * 0.2f
                        else -> treble * 0.95f + bass * 0.2f
                    }
                    out[i] = (wave * band * 1.15f).coerceIn(0f, 1f)
                }
            }

            VisualizerMode.BEAT -> {
                val cFill = (bass * GlyphMapping.C_RANGE.count()).toInt()
                val aFill = (mid * GlyphMapping.A_RANGE.count()).toInt()
                for (k in 0 until GlyphMapping.C_RANGE.count()) {
                    val idx = GlyphMapping.C_RANGE.first + k
                    out[idx] = maxOf(beat, if (k < cFill) 0.55f else 0f)
                }
                for (k in 0 until GlyphMapping.A_RANGE.count()) {
                    val idx = GlyphMapping.A_RANGE.last - k
                    out[idx] = maxOf(beat * 0.9f, if (k < aFill) 0.6f else 0f)
                }
                for (i in GlyphMapping.B_RANGE) {
                    out[i] = maxOf(beat, treble)
                }
            }

            VisualizerMode.GLOW -> {
                val cLit = bass * GlyphMapping.C_RANGE.count()
                for (k in 0 until GlyphMapping.C_RANGE.count()) {
                    val dist = cLit - k
                    out[GlyphMapping.C_RANGE.first + k] = when {
                        dist >= 1f -> 0.88f
                        dist > 0f -> dist
                        else -> 0f
                    }
                }
                val aLit = mid * GlyphMapping.A_RANGE.count()
                for (k in 0 until GlyphMapping.A_RANGE.count()) {
                    val dist = aLit - k
                    out[GlyphMapping.A_RANGE.last - k] = when {
                        dist >= 1f -> 0.9f
                        dist > 0f -> dist
                        else -> 0f
                    }
                }
                val center = (GlyphMapping.B_RANGE.count() - 1) / 2f
                for (k in 0 until GlyphMapping.B_RANGE.count()) {
                    val dist = kotlin.math.abs(k - center)
                    out[GlyphMapping.B_RANGE.first + k] =
                        (exp(-(dist * dist) / 2.2f) * (treble * 1.25f)).coerceIn(0f, 1f)
                }
            }
        }
        return out
    }

    /**
     * Single-bin Goertzel magnitude resonator for low-latency frequency energy estimation.
     */
    private fun goertzel(samples: FloatArray, count: Int, targetHz: Double, sampleRate: Int): Float {
        if (count <= 0) return 0f
        val omega = 2.0 * PI * targetHz / sampleRate
        val coeff = 2.0 * cos(omega)
        var s0: Double
        var s1 = 0.0
        var s2 = 0.0
        for (i in 0 until count) {
            // Hann window for cleaner spectral separation.
            val window = 0.5 * (1.0 - cos(2.0 * PI * i / (count - 1).coerceAtLeast(1)))
            s0 = samples[i] * window + coeff * s1 - s2
            s2 = s1
            s1 = s0
        }
        val power = (s1 * s1 + s2 * s2 - coeff * s1 * s2).coerceAtLeast(0.0)
        return (sqrt(power) / (count * 0.35)).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        private const val TAG = "AudioVisualizerEngine"
    }
}
