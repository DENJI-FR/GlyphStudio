package com.glyphstudio.app.data

import com.glyphstudio.app.glyph.GlyphMapping
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * 7 built-in editable starter presets tuned specifically for the 36-channel Phone (3a) Glyph ring.
 */
object StarterPresets {

    val all: List<GlyphAnimation> by lazy {
        listOf(
            arcWave(),
            cometSweep(),
            doubleChase(),
            pixelRain(),
            heartbeat(),
            equalizerBounce(),
            sosBeacon()
        )
    }

    private fun arcWave(): GlyphAnimation {
        val frameCount = 24
        val frames = List(frameCount) { f ->
            val phase = (f.toFloat() / frameCount) * 2f * PI.toFloat()
            val arr = FloatArray(GlyphMapping.CHANNEL_COUNT) { i ->
                val angle = (i.toFloat() / GlyphMapping.CHANNEL_COUNT) * 2f * PI.toFloat()
                val raw = (sin(angle * 2f - phase) + 1f) * 0.5f
                (raw * raw * 0.95f + 0.05f).coerceIn(0f, 1f)
            }
            GlyphFrameData.fromFloatArray(arr, id = "arcwave_$f")
        }
        return GlyphAnimation(
            id = "preset_arc_wave",
            name = "Arc Wave",
            frames = frames,
            frameDurationMs = 70,
            loop = true,
            pingPong = false,
            isBuiltIn = true
        )
    }

    private fun cometSweep(): GlyphAnimation {
        val n = GlyphMapping.CHANNEL_COUNT
        val tailLen = 8
        val frames = List(n) { head ->
            val arr = FloatArray(n)
            for (t in 0 until tailLen) {
                val idx = (head - t + n) % n
                val falloff = exp(-t * 0.42f)
                arr[idx] = falloff.coerceIn(0f, 1f)
            }
            GlyphFrameData.fromFloatArray(arr, id = "comet_$head")
        }
        return GlyphAnimation(
            id = "preset_comet_sweep",
            name = "Comet Sweep",
            frames = frames,
            frameDurationMs = 45,
            loop = true,
            pingPong = false,
            isBuiltIn = true
        )
    }

    private fun doubleChase(): GlyphAnimation {
        val n = GlyphMapping.CHANNEL_COUNT
        val frames = List(n) { step ->
            val h1 = step
            val h2 = (step + n / 2) % n
            val arr = FloatArray(n)
            for (t in 0..5) {
                val i1 = (h1 - t + n) % n
                val i2 = (h2 - t + n) % n
                val v = exp(-t * 0.55f)
                arr[i1] = maxOf(arr[i1], v)
                arr[i2] = maxOf(arr[i2], v)
            }
            GlyphFrameData.fromFloatArray(arr, id = "double_$step")
        }
        return GlyphAnimation(
            id = "preset_double_chase",
            name = "Double Chase",
            frames = frames,
            frameDurationMs = 55,
            loop = true,
            pingPong = false,
            isBuiltIn = true
        )
    }

    private fun pixelRain(): GlyphAnimation {
        val total = 18
        // Deterministic pseudo-rain cascading from top (C15/C16/A1) down toward bottom (C1/A11/B1..B5).
        val dropsLeft = listOf(14, 12, 10, 8, 6, 4, 2, 0, 35, 34)
        val dropsRight = listOf(16, 18, 20, 22, 24, 26, 28, 30, 31, 32)
        val frames = List(total) { f ->
            val arr = FloatArray(GlyphMapping.CHANNEL_COUNT)
            for (d in 0 until 3) {
                val pL = (f + d * 4) % (dropsLeft.size + 4)
                if (pL in dropsLeft.indices) {
                    arr[dropsLeft[pL]] = 1f
                    if (pL - 1 in dropsLeft.indices) arr[dropsLeft[pL - 1]] = maxOf(arr[dropsLeft[pL - 1]], 0.45f)
                    if (pL - 2 in dropsLeft.indices) arr[dropsLeft[pL - 2]] = maxOf(arr[dropsLeft[pL - 2]], 0.16f)
                }
                val pR = (f + d * 5 + 2) % (dropsRight.size + 4)
                if (pR in dropsRight.indices) {
                    arr[dropsRight[pR]] = 1f
                    if (pR - 1 in dropsRight.indices) arr[dropsRight[pR - 1]] = maxOf(arr[dropsRight[pR - 1]], 0.45f)
                    if (pR - 2 in dropsRight.indices) arr[dropsRight[pR - 2]] = maxOf(arr[dropsRight[pR - 2]], 0.16f)
                }
            }
            GlyphFrameData.fromFloatArray(arr, id = "rain_$f")
        }
        return GlyphAnimation(
            id = "preset_pixel_rain",
            name = "Pixel Rain",
            frames = frames,
            frameDurationMs = 95,
            loop = true,
            pingPong = false,
            isBuiltIn = true
        )
    }

    private fun heartbeat(): GlyphAnimation {
        val levels = listOf(
            0.05f, 0.25f, 0.95f, 0.40f, 0.12f,
            0.35f, 1.00f, 0.65f, 0.30f, 0.12f,
            0.05f, 0.04f, 0.04f, 0.04f
        )
        val frames = levels.mapIndexed { idx, level ->
            val arr = FloatArray(GlyphMapping.CHANNEL_COUNT) { i ->
                // Strip B subtly leads the pulse.
                val boost = if (i in GlyphMapping.B_RANGE) 1.0f else 0.92f
                (level * boost).coerceIn(0f, 1f)
            }
            GlyphFrameData.fromFloatArray(arr, id = "hb_$idx")
        }
        return GlyphAnimation(
            id = "preset_heartbeat",
            name = "Heartbeat",
            frames = frames,
            frameDurationMs = 85,
            loop = true,
            pingPong = false,
            isBuiltIn = true
        )
    }

    private fun equalizerBounce(): GlyphAnimation {
        val cLevels = listOf(0.25f, 0.55f, 0.90f, 0.65f, 1.00f, 0.40f, 0.75f, 0.30f, 0.85f, 0.50f)
        val aLevels = listOf(0.60f, 0.95f, 0.35f, 0.80f, 0.45f, 1.00f, 0.55f, 0.25f, 0.70f, 0.85f)
        val bLevels = listOf(0.40f, 0.80f, 1.00f, 0.60f, 0.30f, 0.70f, 1.00f, 0.40f, 0.90f, 0.60f)

        val frames = List(cLevels.size) { f ->
            val arr = FloatArray(GlyphMapping.CHANNEL_COUNT)
            val cLit = (cLevels[f] * GlyphMapping.C_RANGE.count()).toInt()
            for (k in 0 until GlyphMapping.C_RANGE.count()) {
                val idx = GlyphMapping.C_RANGE.first + k
                if (k < cLit) {
                    arr[idx] = if (k == cLit - 1) 1f else 0.65f
                }
            }
            val aLit = (aLevels[f] * GlyphMapping.A_RANGE.count()).toInt()
            for (k in 0 until GlyphMapping.A_RANGE.count()) {
                // Fill A from bottom (A11) upward toward A1.
                val idx = GlyphMapping.A_RANGE.last - k
                if (k < aLit) {
                    arr[idx] = if (k == aLit - 1) 1f else 0.65f
                }
            }
            val bHalf = GlyphMapping.B_RANGE.count() / 2
            val bSpan = (bLevels[f] * (bHalf + 1)).toInt()
            for (k in 0 until GlyphMapping.B_RANGE.count()) {
                val dist = abs(k - bHalf)
                if (dist < bSpan) {
                    arr[GlyphMapping.B_RANGE.first + k] = 1f - dist * 0.22f
                }
            }
            GlyphFrameData.fromFloatArray(arr, id = "eq_$f")
        }
        return GlyphAnimation(
            id = "preset_equalizer_bounce",
            name = "Equalizer Bounce",
            frames = frames,
            frameDurationMs = 95,
            loop = true,
            pingPong = true,
            isBuiltIn = true
        )
    }

    private fun sosBeacon(): GlyphAnimation {
        // Classic Morse SOS: ... --- ...
        val pattern = listOf(
            // S (. . .)
            1f, 0f, 1f, 0f, 1f, 0f, 0f,
            // O (- - -)
            1f, 1f, 0f, 1f, 1f, 0f, 1f, 1f, 0f, 0f,
            // S (. . .)
            1f, 0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f
        )
        val frames = pattern.mapIndexed { idx, on ->
            val arr = FloatArray(GlyphMapping.CHANNEL_COUNT) { on }
            GlyphFrameData.fromFloatArray(arr, id = "sos_$idx")
        }
        return GlyphAnimation(
            id = "preset_sos_beacon",
            name = "SOS Beacon",
            frames = frames,
            frameDurationMs = 150,
            loop = true,
            pingPong = false,
            isBuiltIn = true
        )
    }
}
