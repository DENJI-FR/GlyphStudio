package com.glyphstudio.app.engine

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.glyphstudio.app.data.PhysicsMode
import com.glyphstudio.app.glyph.GlyphController
import com.glyphstudio.app.glyph.GlyphMapping
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Sensor-driven ring physics simulator constrained to the 36-channel Phone (3a) A/B/C arcs.
 * Cleanly registers and unregisters [SensorManager] listeners when started/stopped or paused.
 */
class PhysicsEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val glyphController: GlyphController
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gravitySensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var job: Job? = null
    private var sensorRegistered = false

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _mode = MutableStateFlow(PhysicsMode.GRAVITY_ROLL)
    val mode: StateFlow<PhysicsMode> = _mode.asStateFlow()

    private val _tiltX = MutableStateFlow(0f)
    val tiltX: StateFlow<Float> = _tiltX.asStateFlow()

    private val _tiltY = MutableStateFlow(1f)
    val tiltY: StateFlow<Float> = _tiltY.asStateFlow()

    val hasHardwareSensor: Boolean
        get() = gravitySensor != null

    // Continuous gravity vector in screen-normalized space (x right, y down).
    @Volatile
    private var gx = 0f

    @Volatile
    private var gy = 1f

    // Single bead state (Gravity Roll / Pinball)
    private var ballAngle = 90f
    private var ballVel = 40f

    // Fluid slosh state
    private var fluidAngle = 90f
    private var fluidVel = 0f

    // Sand drop grains (angle in degrees, angular velocity)
    private class Grain(var angle: Float, var vel: Float, var energy: Float)
    private val grains = List(10) { i ->
        Grain(
            angle = (i * 36f) % 360f,
            vel = 0f,
            energy = 0.65f + (i % 3) * 0.17f
        )
    }

    // Zero-G drifting orbs
    private class Orb(var angle: Float, var vel: Float, var width: Float)
    private val orbs = listOf(
        Orb(angle = 30f, vel = 55f, width = 20f),
        Orb(angle = 175f, vel = -42f, width = 24f),
        Orb(angle = 290f, vel = 31f, width = 16f)
    )

    // Precomputed ring segment angle table for fast frame rasterization
    private val segmentAngles = FloatArray(GlyphMapping.CHANNEL_COUNT) { i ->
        GlyphMapping.segments[i].centerAngleDeg
    }

    private val trailBuffer = FloatArray(GlyphMapping.CHANNEL_COUNT)

    fun setMode(newMode: PhysicsMode) {
        _mode.value = newMode
        if (newMode == PhysicsMode.PINBALL && abs(ballVel) < 90f) {
            ballVel = 240f
        }
        trailBuffer.fill(0f)
    }

    /**
     * Allows manual virtual tilt nudging when testing on an emulator or flat desk.
     */
    fun nudgeTilt(dx: Float, dy: Float) {
        val len = hypot(dx, dy).coerceAtLeast(0.001f)
        gx = (dx / len).coerceIn(-1f, 1f)
        gy = (dy / len).coerceIn(-1f, 1f)
        _tiltX.value = gx
        _tiltY.value = gy
        if (_mode.value == PhysicsMode.PINBALL) {
            ballVel += (dx - dy) * 90f
        }
    }

    fun start(selectedMode: PhysicsMode = _mode.value) {
        _mode.value = selectedMode
        if (!sensorRegistered && gravitySensor != null) {
            sensorRegistered = sensorManager.registerListener(
                this,
                gravitySensor,
                SensorManager.SENSOR_DELAY_GAME
            )
        }
        if (_isRunning.value) return
        _isRunning.value = true

        job?.cancel()
        job = scope.launch {
            var lastNs = System.nanoTime()
            while (isActive) {
                val nowNs = System.nanoTime()
                val dt = ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.008f, 0.05f)
                lastNs = nowNs

                val frame = stepSimulation(_mode.value, dt)
                glyphController.setChannels(frame)
                delay(28L) // ~35fps smooth hardware updates
            }
        }
    }

    fun stop(clearHardware: Boolean = false) {
        job?.cancel()
        job = null
        _isRunning.value = false
        if (sensorRegistered) {
            sensorManager.unregisterListener(this)
            sensorRegistered = false
        }
        if (clearHardware) {
            glyphController.turnOff(force = false)
        }
    }

    fun resetToDefaults() {
        stop(clearHardware = true)
        _mode.value = PhysicsMode.GRAVITY_ROLL
        gx = 0f
        gy = 1f
        _tiltX.value = 0f
        _tiltY.value = 1f
        ballAngle = 90f
        ballVel = 40f
        fluidAngle = 90f
        fluidVel = 0f
        trailBuffer.fill(0f)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        // On Android portrait phones, +X points right (screen right), +Y points up (screen up).
        // Invert Y to align with Canvas screen coordinates (+Y down).
        val rawX = -event.values[0]
        val rawY = event.values[1]
        val mag = hypot(rawX, rawY)
        if (mag > 0.35f) {
            val nx = (rawX / mag).coerceIn(-1f, 1f)
            val ny = (rawY / mag).coerceIn(-1f, 1f)
            // Light low-pass filter to eliminate sensor jitter.
            gx = gx * 0.72f + nx * 0.28f
            gy = gy * 0.72f + ny * 0.28f
            _tiltX.value = gx
            _tiltY.value = gy
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun stepSimulation(currentMode: PhysicsMode, dt: Float): FloatArray {
        val out = FloatArray(GlyphMapping.CHANNEL_COUNT)
        val targetAngleDeg = GlyphMapping.normalizeAngle(
            Math.toDegrees(atan2(gy.toDouble(), gx.toDouble())).toFloat()
        )
        val tiltStrength = hypot(gx, gy).coerceIn(0.15f, 1f)

        when (currentMode) {
            PhysicsMode.GRAVITY_ROLL -> {
                val deltaRad = Math.toRadians((targetAngleDeg - ballAngle).toDouble())
                val tangentialAccel = sin(deltaRad).toFloat() * 580f * tiltStrength
                ballVel = (ballVel + tangentialAccel * dt) * exp(-2.4f * dt)
                ballAngle = GlyphMapping.normalizeAngle(ballAngle + ballVel * dt)

                for (i in out.indices) {
                    val d = GlyphMapping.angularDistance(segmentAngles[i], ballAngle)
                    out[i] = exp(-(d * d) / (2f * 13f * 13f)).coerceIn(0f, 1f)
                }
            }

            PhysicsMode.FLUID_SLOSH -> {
                val diff = signedAngleDiff(targetAngleDeg, fluidAngle)
                val spring = diff * 18f * tiltStrength
                fluidVel = (fluidVel + spring * dt) * exp(-2.8f * dt)
                fluidAngle = GlyphMapping.normalizeAngle(fluidAngle + fluidVel * dt)
                val waveWidth = 58f + abs(fluidVel) * 0.14f
                for (i in out.indices) {
                    val d = GlyphMapping.angularDistance(segmentAngles[i], fluidAngle)
                    val level = (1f - d / waveWidth).coerceIn(0f, 1f)
                    val shimmer = 0.88f + 0.12f * sin((System.currentTimeMillis() / 160.0) + i * 0.5).toFloat()
                    out[i] = (level * level * shimmer).coerceIn(0f, 1f)
                }
            }

            PhysicsMode.SAND_DROP -> {
                val spacing = 10.5f
                grains.forEachIndexed { idx, grain ->
                    val diff = signedAngleDiff(targetAngleDeg, grain.angle)
                    val spreadOffset = (idx - grains.size / 2f) * spacing
                    val goal = GlyphMapping.normalizeAngle(targetAngleDeg + spreadOffset * 0.9f)
                    val gDiff = signedAngleDiff(goal, grain.angle)
                    grain.vel = (grain.vel + sin(Math.toRadians(gDiff.toDouble())).toFloat() * 500f * dt) *
                        exp(-3.6f * dt)
                    // Micro-scatter if tilted rapidly
                    if (abs(diff) > 100f) {
                        grain.vel += (Random.nextFloat() - 0.5f) * 35f
                    }
                    grain.angle = GlyphMapping.normalizeAngle(grain.angle + grain.vel * dt)

                    for (i in out.indices) {
                        val d = GlyphMapping.angularDistance(segmentAngles[i], grain.angle)
                        if (d < 10f) {
                            val contribution = grain.energy * (1f - d / 10f)
                            out[i] = (out[i] + contribution).coerceAtMost(1f)
                        }
                    }
                }
            }

            PhysicsMode.PINBALL -> {
                val deltaRad = Math.toRadians((targetAngleDeg - ballAngle).toDouble())
                ballVel += sin(deltaRad).toFloat() * 340f * dt
                // Keep energetic pinball momentum around the ring
                if (abs(ballVel) < 120f) {
                    ballVel += if (ballVel >= 0f) 180f * dt else -180f * dt
                }
                ballVel = ballVel.coerceIn(-460f, 460f)
                ballAngle = GlyphMapping.normalizeAngle(ballAngle + ballVel * dt)

                // Decay previous trails for sparks
                for (i in trailBuffer.indices) {
                    trailBuffer[i] *= exp(-6.5f * dt)
                }

                // Bounce off the bottom B/C gap (around 129°) for authentic bumper feel
                val bumperDist = GlyphMapping.angularDistance(ballAngle, 129f)
                if (bumperDist < 6f) {
                    ballVel = -ballVel * 1.05f
                    ballAngle = if (signedAngleDiff(ballAngle, 129f) >= 0f) 136f else 122f
                    // Bumper flash on nearby segments
                    for (i in trailBuffer.indices) {
                        if (GlyphMapping.angularDistance(segmentAngles[i], 129f) < 18f) {
                            trailBuffer[i] = 1f
                        }
                    }
                }

                for (i in out.indices) {
                    val d = GlyphMapping.angularDistance(segmentAngles[i], ballAngle)
                    val ballGlow = exp(-(d * d) / (2f * 9f * 9f))
                    trailBuffer[i] = maxOf(trailBuffer[i], ballGlow)
                    out[i] = trailBuffer[i].coerceIn(0f, 1f)
                }
            }

            PhysicsMode.MAGNET -> {
                val oppAngle = GlyphMapping.normalizeAngle(targetAngleDeg + 180f)
                val pulse = 0.72f + 0.28f * sin(System.currentTimeMillis() / 180.0).toFloat()
                for (i in out.indices) {
                    val d1 = GlyphMapping.angularDistance(segmentAngles[i], targetAngleDeg)
                    val d2 = GlyphMapping.angularDistance(segmentAngles[i], oppAngle)
                    val pole1 = exp(-(d1 * d1) / (2f * 22f * 22f))
                    val pole2 = exp(-(d2 * d2) / (2f * 18f * 18f)) * 0.75f
                    out[i] = (maxOf(pole1, pole2) * pulse).coerceIn(0f, 1f)
                }
            }

            PhysicsMode.ZERO_G -> {
                val nudge = (gx - gy) * 18f * dt
                orbs.forEach { orb ->
                    orb.vel = (orb.vel + nudge).coerceIn(-120f, 120f)
                    orb.angle = GlyphMapping.normalizeAngle(orb.angle + orb.vel * dt)
                    for (i in out.indices) {
                        val d = GlyphMapping.angularDistance(segmentAngles[i], orb.angle)
                        val v = exp(-(d * d) / (2f * orb.width * orb.width))
                        out[i] = maxOf(out[i], v)
                    }
                }
            }
        }
        return out
    }

    private fun signedAngleDiff(target: Float, current: Float): Float {
        var diff = (target - current) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return diff
    }
}
