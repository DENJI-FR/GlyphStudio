package com.glyphstudio.app.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Processed output frame produced by [FftProcessor] for a single audio buffer.
 */
data class FftBands(
    val subBass: Float,
    val bass: Float,
    val mids: Float,
    val treble: Float,
    val subBassPeak: Float,
    val bassPeak: Float,
    val midsPeak: Float,
    val treblePeak: Float,
    val beatDrop: Boolean,
    val dropIntensity: Float,
    val agcGain: Float
)

/**
 * Pure Kotlin Hann-windowed radix-2 Cooley-Tukey FFT analyzer with:
 * - 4 perceptual frequency bands:
 *   - Sub-Bass:  20–90 Hz
 *   - Bass:      90–250 Hz
 *   - Mids:      250–2500 Hz
 *   - Treble:    2500–12000 Hz
 * - Adaptive AGC (automatic gain control) so quiet and loud tracks both fill the Glyph ring cleanly.
 * - Beat-Drop onset detection using positive low-frequency spectral flux + cooldown.
 * - Smooth Peak-Hold decay per band.
 */
class FftProcessor(private val fftSize: Int = 1024) {

    init {
        require(fftSize >= 64 && (fftSize and (fftSize - 1)) == 0) {
            "FFT size must be a power of 2 >= 64"
        }
    }

    private val hannWindow = FloatArray(fftSize) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1)))).toFloat()
    }
    private val real = FloatArray(fftSize)
    private val imag = FloatArray(fftSize)
    private val magnitudes = FloatArray(fftSize / 2)

    // Precomputed bit-reversal lookup for fast iterative FFT.
    private val bitReversed = IntArray(fftSize).apply {
        val bits = Integer.numberOfTrailingZeros(fftSize)
        for (i in 0 until fftSize) {
            var rev = 0
            var x = i
            repeat(bits) {
                rev = (rev shl 1) or (x and 1)
                x = x ushr 1
            }
            this[i] = rev
        }
    }

    // Adaptive AGC & smoothing state
    private var agcEnvelope = 0.08f
    private var smoothSub = 0f
    private var smoothBass = 0f
    private var smoothMid = 0f
    private var smoothTreble = 0f

    private var peakSub = 0f
    private var peakBass = 0f
    private var peakMid = 0f
    private var peakTreble = 0f

    private var holdSub = 0
    private var holdBass = 0
    private var holdMid = 0
    private var holdTreble = 0

    // Beat-drop detector state
    private var lowBaseline = 0.15f
    private var prevLow = 0f
    private var lastDropMs = 0L
    private var dropEnvelope = 0f

    fun reset() {
        agcEnvelope = 0.08f
        smoothSub = 0f
        smoothBass = 0f
        smoothMid = 0f
        smoothTreble = 0f
        peakSub = 0f
        peakBass = 0f
        peakMid = 0f
        peakTreble = 0f
        holdSub = 0
        holdBass = 0
        holdMid = 0
        holdTreble = 0
        lowBaseline = 0.15f
        prevLow = 0f
        lastDropMs = 0L
        dropEnvelope = 0f
    }

    fun analyze(
        samples: FloatArray,
        sampleCount: Int,
        sampleRateHz: Int,
        sensitivity: Float,
        decaySmoothness: Float,
        nowMs: Long = System.currentTimeMillis()
    ): FftBands {
        val count = min(sampleCount, fftSize)
        var mean = 0f
        for (i in 0 until count) mean += samples[i]
        if (count > 0) mean /= count

        var rmsSum = 0f
        for (i in 0 until fftSize) {
            val s = if (i < count) (samples[i] - mean) else 0f
            rmsSum += s * s
            val dst = bitReversed[i]
            real[dst] = s * hannWindow[i]
            imag[dst] = 0f
        }
        val rms = sqrt(rmsSum / count.coerceAtLeast(1))

        computeRadix2Fft()

        val normFactor = 2f / fftSize
        for (k in 0 until fftSize / 2) {
            magnitudes[k] = hypot(real[k], imag[k]) * normFactor
        }

        val sr = sampleRateHz.coerceIn(8000, 96000).toFloat()
        val binHz = sr / fftSize

        // Band energy with gentle pink-spectrum tilt compensation.
        val rawSub = bandEnergy(20f, 90f, binHz) * 1.15f
        val rawBass = bandEnergy(90f, 250f, binHz) * 1.35f
        val rawMid = bandEnergy(250f, 2500f, binHz) * 2.1f
        val rawTreble = bandEnergy(2500f, 12000f, binHz) * 3.4f

        val frameMax = max(max(rawSub, rawBass), max(rawMid, rawTreble))

        // Adaptive AGC: tracks rolling envelope peak smoothly without crushing silence into noise.
        val noiseFloor = 0.008f
        if (rms > 0.003f && frameMax > agcEnvelope) {
            agcEnvelope = agcEnvelope * 0.72f + frameMax * 0.28f
        } else {
            agcEnvelope = max(agcEnvelope * 0.992f, noiseFloor * 3.5f)
        }
        val agcGain = (1f / agcEnvelope).coerceIn(0.6f, 26f)

        val gated = rms < 0.0025f
        val targetSub = if (gated) 0f else (rawSub * agcGain * sensitivity).coerceIn(0f, 1f)
        val targetBass = if (gated) 0f else (rawBass * agcGain * sensitivity).coerceIn(0f, 1f)
        val targetMid = if (gated) 0f else (rawMid * agcGain * sensitivity).coerceIn(0f, 1f)
        val targetTreble = if (gated) 0f else (rawTreble * agcGain * sensitivity).coerceIn(0f, 1f)

        // Asymmetric attack/release controlled by user's Decay Smoothness slider.
        val releaseKeep = decaySmoothness.coerceIn(0.1f, 0.95f)
        smoothSub = smoothAttackRelease(smoothSub, targetSub, attack = 0.65f, releaseKeep = releaseKeep)
        smoothBass = smoothAttackRelease(smoothBass, targetBass, attack = 0.62f, releaseKeep = releaseKeep)
        smoothMid = smoothAttackRelease(smoothMid, targetMid, attack = 0.58f, releaseKeep = releaseKeep * 0.96f)
        smoothTreble = smoothAttackRelease(smoothTreble, targetTreble, attack = 0.68f, releaseKeep = releaseKeep * 0.93f)

        val peakDecay = 0.86f + releaseKeep * 0.125f
        val (pS, hS) = updatePeak(peakSub, holdSub, smoothSub, peakDecay)
        val (pB, hB) = updatePeak(peakBass, holdBass, smoothBass, peakDecay)
        val (pM, hM) = updatePeak(peakMid, holdMid, smoothMid, peakDecay)
        val (pT, hT) = updatePeak(peakTreble, holdTreble, smoothTreble, peakDecay)
        peakSub = pS; holdSub = hS
        peakBass = pB; holdBass = hB
        peakMid = pM; holdMid = hM
        peakTreble = pT; holdTreble = hT

        // Beat-drop detector on combined Sub-Bass + Bass energy.
        val lowEnergy = smoothSub * 0.65f + smoothBass * 0.35f
        val flux = (lowEnergy - prevLow).coerceAtLeast(0f)
        prevLow = lowEnergy
        lowBaseline = lowBaseline * 0.94f + lowEnergy * 0.06f

        val isDrop = !gated &&
            (nowMs - lastDropMs) > 230L &&
            lowEnergy > max(0.36f, lowBaseline * 1.40f) &&
            (flux > 0.12f || lowEnergy > 0.82f)

        if (isDrop) {
            lastDropMs = nowMs
            dropEnvelope = 1f
        } else {
            dropEnvelope *= (0.72f + releaseKeep * 0.20f)
        }

        return FftBands(
            subBass = smoothSub,
            bass = smoothBass,
            mids = smoothMid,
            treble = smoothTreble,
            subBassPeak = peakSub,
            bassPeak = peakBass,
            midsPeak = peakMid,
            treblePeak = peakTreble,
            beatDrop = isDrop,
            dropIntensity = dropEnvelope.coerceIn(0f, 1f),
            agcGain = agcGain
        )
    }

    private fun computeRadix2Fft() {
        var len = 2
        while (len <= fftSize) {
            val half = len / 2
            val angleStep = (-2.0 * PI / len).toFloat()
            val wStepRe = cos(angleStep)
            val wStepIm = sin(angleStep)
            var start = 0
            while (start < fftSize) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val i1 = start + k
                    val i2 = i1 + half
                    val tRe = wRe * real[i2] - wIm * imag[i2]
                    val tIm = wRe * imag[i2] + wIm * real[i2]
                    real[i2] = real[i1] - tRe
                    imag[i2] = imag[i1] - tIm
                    real[i1] += tRe
                    imag[i1] += tIm
                    val nextRe = wRe * wStepRe - wIm * wStepIm
                    wIm = wRe * wStepIm + wIm * wStepRe
                    wRe = nextRe
                }
                start += len
            }
            len = len shl 1
        }
    }

    private fun bandEnergy(lowHz: Float, highHz: Float, binHz: Float): Float {
        val nyquistBin = fftSize / 2 - 1
        val start = max(1, floor(lowHz / binHz).toInt()).coerceAtMost(nyquistBin)
        val end = max(start, ceil(highHz / binHz).toInt()).coerceAtMost(nyquistBin)
        var sumSq = 0f
        var maxVal = 0f
        var count = 0
        for (bin in start..end) {
            val m = magnitudes[bin]
            sumSq += m * m
            if (m > maxVal) maxVal = m
            count++
        }
        if (count == 0) return 0f
        val rms = sqrt(sumSq / count)
        // Blend RMS and local peak so kick drums and hi-hat transients stay punchy.
        return rms * 0.65f + maxVal * 0.35f
    }

    private fun smoothAttackRelease(current: Float, target: Float, attack: Float, releaseKeep: Float): Float {
        return if (target >= current) {
            current * (1f - attack) + target * attack
        } else {
            current * releaseKeep + target * (1f - releaseKeep)
        }
    }

    private fun updatePeak(
        currentPeak: Float,
        currentHold: Int,
        value: Float,
        decayFactor: Float
    ): Pair<Float, Int> {
        return if (value >= currentPeak) {
            value to 4
        } else if (currentHold > 0) {
            currentPeak to (currentHold - 1)
        } else {
            (currentPeak * decayFactor).coerceAtLeast(value) to 0
        }
    }
}
