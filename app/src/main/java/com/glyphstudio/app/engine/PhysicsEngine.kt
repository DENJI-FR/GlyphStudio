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
        // Rear-view (back Glyph) coordinate mapping for portrait Nothing Phone (3a):
        // Android TYPE_GRAVITY / TYPE_ACCELEROMETER reports proper acceleration (+Y up when bottom is down,
        // -X left when front-right / back-left edge is down).
        // When looking at the BACK of the phone:
        //   - Bottom down => values[1] > 0  => backY > 0 (+90°, bottom of ring)
        //   - Top down    => values[1] < 0  => backY < 0 (270°, top of ring)
        //   - Back-left down (front-right down)  => values[0] < 0 => backX < 0 (180°, left of ring)
        //   - Back-right down (front-left down)  => values[0] > 0 => backX > 0 (0°, right of ring)
        val rawX = event.values[0]
        val rawY = event.values[1]
        val mag = hypot(rawX, rawY)
        if (mag > 0.35f) {
            val nx = (rawX / mag).coerceIn(-1f, 1f)
            val ny = (rawY / mag).coerceIn(-1f, 1f)
            gx = gx * 0.70f + nx * 0.30f
            gy = gy * 0.70f + ny * 0.30f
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
                val tangentialAccel = sin(deltaRad).toFloat() * 620f * tiltStrength
                ballVel = (ballVel + tangentialAccel * dt) * exp(-2.5f * dt)
                ballAngle = GlyphMapping.normalizeAngle(ballAngle + ballVel * dt)

                // Find real segment closest to ballAngle and render a tight smooth Gaussian glow.
                // Using σ = 28° ensures the lowest real arc glows cleanly even across inter-arc gaps.
                for (i in out.indices) {
                    val d = GlyphMapping.angularDistance(segmentAngles[i], ballAngle)
                    out[i] = exp(-(d * d) / (2f * 28f * 28f)).coerceIn(0f, 1f)
                }
            }

            PhysicsMode.FLUID_SLOSH -> {
                val diff = signedAngleDiff(targetAngleDeg, fluidAngle)
                val spring = diff * 18f * tiltStrength
                fluidVel = (fluidVel + spring * dt) * exp(-2.8f * dt)
                fluidAngle = GlyphMapping.normalizeAngle(fluidAngle + fluidVel * dt)
                val waveWidth = 82f + abs(fluidVel) * 0.14f
                for (i in out.indices) {
                    val d = GlyphMapping.angularDistance(segmentAngles[i], fluidAngle)
                    val level = (1f - d / waveWidth).coerceIn(0f, 1f)
                    val shimmer = 0.88f + 0.12f * sin((System.currentTimeMillis() / 160.0) + i * 0.45).toFloat()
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
                    if (abs(diff) > 100f) {
                        grain.vel += (Random.nextFloat() - 0.5f) * 35f
                    }
                    grain.angle = GlyphMapping.normalizeAngle(grain.angle + grain.vel * dt)

                    for (i in out.indices) {
                        val d = GlyphMapping.angularDistance(segmentAngles[i], grain.angle)
                        if (d < 16f) {
                            val contribution = grain.energy * (1f - d / 16f)
                            out[i] = (out[i] + contribution).coerceAtMost(1f)
                        }
                    }
                }
            }

            PhysicsMode.PINBALL -> {
                val deltaRad = Math.toRadians((targetAngleDeg - ballAngle).toDouble())
                ballVel += sin(deltaRad).toFloat() * 340f * dt
                if (abs(ballVel) < 120f) {
                    ballVel += if (ballVel >= 0f) 180f * dt else -180f * dt
                }
                ballVel = ballVel.coerceIn(-460f, 460f)
                ballAngle = GlyphMapping.normalizeAngle(ballAngle + ballVel * dt)

                for (i in trailBuffer.indices) {
                    trailBuffer[i] *= exp(-6.5f * dt)
                }

                // Bounce off the real Phone (3a) bottom gap center (~77° between A11 at 34° and B1 at 120°).
                val bumperDist = GlyphMapping.angularDistance(ballAngle, 77f)
                if (bumperDist < 8f) {
                    ballVel = -ballVel * 1.04f
                    ballAngle = if (signedAngleDiff(ballAngle, 77f) >= 0f) 86f else 68f
                    for (i in trailBuffer.indices) {
                        if (GlyphMapping.angularDistance(segmentAngles[i], 77f) < 52f) {
                            trailBuffer[i] = maxOf(trailBuffer[i], 0.9f)
                        }
                    }
                }

                for (i in out.indices) {
                    val d = GlyphMapping.angularDistance(segmentAngles[i], ballAngle)
                    val ballGlow = exp(-(d * d) / (2f * 14f * 14f))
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
